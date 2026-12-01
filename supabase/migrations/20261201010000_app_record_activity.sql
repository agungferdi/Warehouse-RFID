-- Record-activity (stock opname / transfer / outbound) for the C72, rebuilt for the normalized
-- schema and token auth — mirrors app_register_items.
--
-- Why: the old record_stock_opname / record_transfer / record_outbound still targeted the flat
-- `products(epc, quantity, location, status)` table and failed with `column "epc" does not exist`.
-- They were also SECURITY DEFINER granted to anon with no auth, and inserted into activities
-- without a user_id (now NOT NULL), so they could not work against the live schema at all.
--
-- Model (one physical tag = one `items` row):
--   * stock_opname : item was physically counted here -> set items.location, and if it had been
--                    'missing' mark it 'available' again. activity_type 'stock_opname'.
--   * transfer     : move the item -> set items.location to the destination. activity_type 'move'.
--   * outbound     : item leaves the warehouse -> status 'checked_out'. activity_type 'stock_out'.
--   A 'void' item is rejected; an EPC not in `items` is UNKNOWN_EPC.

begin;

create or replace function public.app_record_activity(
  p_token           text,
  p_client_batch_id text,
  p_activity_type   text,   -- 'stock_opname' | 'transfer' | 'outbound'
  p_location        text,
  p_items           jsonb,  -- ["E2801160...", ...]
  p_reader_id       text default null
)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_user         public.users;
  v_location     text := nullif(trim(coalesce(p_location, '')), '');
  v_batch        public.scan_batches;
  v_act          text;                        -- normalized incoming action
  v_batch_type   text;                        -- enum label stored on activities/scan_batches
  v_entry        jsonb;
  v_epc          text;
  v_item         record;
  v_new_status   public.item_status;
  v_seen         text[] := '{}';
  v_results      jsonb := '[]'::jsonb;
  v_accepted     int := 0;
  v_unknown      int := 0;
  v_rejected     int := 0;
  v_response     jsonb;
begin
  v_user := public._session_user(p_token);
  if v_user.role not in ('admin', 'operator') then
    raise exception 'Your role (%) cannot record activity', v_user.role using errcode = '42501';
  end if;

  v_act := lower(trim(coalesce(p_activity_type, '')));
  v_batch_type := case v_act
    when 'stock_opname' then 'stock_opname'
    when 'transfer'     then 'move'
    when 'outbound'     then 'stock_out'
    else null
  end;
  if v_batch_type is null then
    raise exception 'Unknown activity type: %', p_activity_type using errcode = '22023';
  end if;

  if coalesce(trim(p_client_batch_id), '') = '' then
    raise exception 'client batch id is required' using errcode = '22023';
  end if;

  -- Idempotent replay (lost response on a flaky link): return the stored result, don't re-apply.
  select * into v_batch from public.scan_batches where client_batch_id = p_client_batch_id;
  if found then
    return coalesce(v_batch.response_json, '{}'::jsonb) || jsonb_build_object('idempotentReplay', true);
  end if;

  -- Location is where the count/move happened; outbound items may leave with no location.
  if v_location is null and v_act in ('stock_opname', 'transfer') then
    raise exception 'Location is required' using errcode = '22023';
  end if;
  if p_items is null or jsonb_typeof(p_items) <> 'array' or jsonb_array_length(p_items) = 0 then
    raise exception 'No tags to record' using errcode = '22023';
  end if;
  if jsonb_array_length(p_items) > 2000 then
    raise exception 'Too many tags in one batch (max 2000)' using errcode = '22023';
  end if;

  insert into public.scan_batches (client_batch_id, activity_type, location, reader_id, user_id, item_count)
  values (p_client_batch_id, v_batch_type::public.activity_type, v_location, left(p_reader_id, 64), v_user.id, jsonb_array_length(p_items))
  returning * into v_batch;

  for v_entry in select * from jsonb_array_elements(p_items) loop
    -- Accept either ["EPC", ...] or [{"epc":"EPC"}, ...].
    v_epc := upper(regexp_replace(
      coalesce(case jsonb_typeof(v_entry) when 'string' then v_entry #>> '{}' else v_entry->>'epc' end, ''),
      '\s', '', 'g'));

    if v_epc = '' or v_epc = any(v_seen) then
      continue;
    end if;
    v_seen := v_seen || v_epc;

    select i.epc, i.status, i.location, p.sku, p.product_name
      into v_item
      from public.items i
      join public.products p on p.id = i.product_id
     where i.epc = v_epc;

    if not found then
      v_unknown := v_unknown + 1;
      v_results := v_results || jsonb_build_object(
        'epc', v_epc, 'status', 'UNKNOWN_EPC', 'reason', 'EPC is not registered in the warehouse.');
      continue;
    end if;

    if v_item.status = 'void' then
      v_rejected := v_rejected + 1;
      v_results := v_results || jsonb_build_object(
        'epc', v_epc, 'status', 'REJECTED', 'reason', 'Item has been voided.',
        'sku', v_item.sku, 'productName', v_item.product_name);
      continue;
    end if;

    v_new_status := case v_act
      when 'stock_opname' then case when v_item.status = 'missing' then 'available'::public.item_status else v_item.status end
      when 'transfer'     then v_item.status
      when 'outbound'     then 'checked_out'::public.item_status
    end;

    update public.items
       set status   = v_new_status,
           location = case when v_act = 'outbound' then coalesce(v_location, location) else v_location end,
           updated_at = now()
     where epc = v_epc;

    insert into public.activities (epc, activity_type, location, user_id, batch_id, notes)
    values (
      v_epc,
      v_batch_type::public.activity_type,
      case when v_act = 'outbound' then coalesce(v_location, v_item.location) else v_location end,
      v_user.id,
      v_batch.id,
      'recorded via handheld'
    );

    v_accepted := v_accepted + 1;
    v_results := v_results || jsonb_build_object(
      'epc', v_epc, 'status', 'ACCEPTED',
      'sku', v_item.sku, 'productName', v_item.product_name,
      'location', case when v_act = 'outbound' then coalesce(v_location, v_item.location) else v_location end);
  end loop;

  v_response := jsonb_build_object(
    'batchId', v_batch.id,
    'idempotentReplay', false,
    'acceptedCount', v_accepted,
    'unknownCount', v_unknown,
    'rejectedCount', v_rejected,
    'items', v_results
  );

  update public.scan_batches
     set response_json = v_response,
         item_count = cardinality(v_seen)
   where id = v_batch.id;

  return v_response;
end;
$$;

revoke execute on function public.app_record_activity(text, text, text, text, jsonb, text) from public;
grant execute on function public.app_record_activity(text, text, text, text, jsonb, text) to anon, authenticated;

-- Retire the broken, unauthenticated RPCs so nothing can call the old flat-schema versions.
drop function if exists public.record_stock_opname(text, text);
drop function if exists public.record_stock_opname(text, text, integer);
drop function if exists public.record_transfer(text, text);
drop function if exists public.record_transfer(text, text, integer);
drop function if exists public.record_outbound(text, text);
drop function if exists public.record_outbound(text, text, integer);
drop function if exists public.register_product_tag(text, text, text, integer, text);

commit;
