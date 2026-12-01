-- C72 handheld: operator login + bulk tag registration against the normalized schema
-- (products = catalog, items = one row per physical RFID tag).
--
-- Why: register_product_tag / record_* still targeted the old flat `products(epc, quantity, ...)`
-- table and failed with `column "epc" does not exist`, and every table had RLS enabled with no
-- policies, so the app's publishable key read every table as empty.
--
-- Model:
--   * The app logs in with a users row (bcrypt hash checked in-DB via pgcrypto) and gets an opaque
--     session token. Only its SHA-256 is stored. Every write RPC takes that token and resolves the
--     acting user from it, so items.registered_by / activities.user_id are always the real operator.
--   * Writes only go through SECURITY DEFINER RPCs. Tables stay RLS-locked for writes; the app's
--     dashboard / lookup screens get read-only SELECT policies on products, items, activities.
--   * Tags keep their factory EPC (must be 96-bit = 24 hex, enforced by items_epc_check). Each newly
--     registered tag gets the product's next serial_number.

begin;

-- ---------------------------------------------------------------------------------------------
-- Sessions
-- ---------------------------------------------------------------------------------------------
create table if not exists public.app_sessions (
  token_hash   text primary key,
  user_id      uuid not null references public.users(id) on delete cascade,
  device_label text,
  created_at   timestamptz not null default now(),
  last_seen_at timestamptz not null default now(),
  expires_at   timestamptz not null default now() + interval '30 days',
  revoked_at   timestamptz
);
create index if not exists app_sessions_user_id_idx on public.app_sessions(user_id);
alter table public.app_sessions enable row level security;
revoke all on public.app_sessions from anon, authenticated;

-- Resolves the session token to an active user, or raises SQLSTATE 28000 with hint LOGIN_REQUIRED
-- (PostgREST -> HTTP 403), which the app treats as "send the operator back to the login screen".
create or replace function public._session_user(p_token text)
returns public.users
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_hash text;
  v_user public.users;
begin
  if coalesce(p_token, '') = '' then
    raise exception 'Not logged in' using errcode = '28000', hint = 'LOGIN_REQUIRED';
  end if;

  v_hash := encode(extensions.digest(p_token, 'sha256'), 'hex');

  select u.* into v_user
    from public.app_sessions s
    join public.users u on u.id = s.user_id
   where s.token_hash = v_hash
     and s.revoked_at is null
     and s.expires_at > now()
     and u.is_active;

  if not found then
    raise exception 'Session expired, please log in again' using errcode = '28000', hint = 'LOGIN_REQUIRED';
  end if;

  update public.app_sessions set last_seen_at = now() where token_hash = v_hash;
  return v_user;
end;
$$;
revoke execute on function public._session_user(text) from public, anon, authenticated;

create or replace function public._user_json(p_user public.users)
returns jsonb
language sql
immutable
set search_path = ''
as $$
  select jsonb_build_object(
    'id', p_user.id,
    'username', p_user.username,
    'fullName', p_user.full_name,
    'role', p_user.role
  );
$$;
revoke execute on function public._user_json(public.users) from public, anon, authenticated;

create or replace function public.app_login(p_username text, p_password text, p_device text default null)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_user  public.users;
  v_token text;
begin
  select * into v_user
    from public.users
   where lower(username) = lower(trim(coalesce(p_username, '')))
     and is_active;

  if not found
     or coalesce(p_password, '') = ''
     or v_user.password_hash <> extensions.crypt(p_password, v_user.password_hash) then
    raise exception 'Wrong username or password' using errcode = '28P01';
  end if;

  -- Housekeeping: drop this user's dead sessions so the table doesn't grow forever.
  delete from public.app_sessions
   where user_id = v_user.id
     and (revoked_at is not null or expires_at < now());

  v_token := encode(extensions.gen_random_bytes(32), 'hex');
  insert into public.app_sessions (token_hash, user_id, device_label)
  values (encode(extensions.digest(v_token, 'sha256'), 'hex'), v_user.id, left(p_device, 100));

  return jsonb_build_object('token', v_token, 'user', public._user_json(v_user));
end;
$$;

create or replace function public.app_me(p_token text)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
begin
  return public._user_json(public._session_user(p_token));
end;
$$;

create or replace function public.app_logout(p_token text)
returns void
language sql
security definer
set search_path = ''
as $$
  update public.app_sessions
     set revoked_at = now()
   where token_hash = encode(extensions.digest(coalesce(p_token, ''), 'sha256'), 'hex')
     and revoked_at is null;
$$;

-- ---------------------------------------------------------------------------------------------
-- Product catalog: create from the handheld
-- ---------------------------------------------------------------------------------------------
create or replace function public.app_create_product(
  p_token        text,
  p_sku          text,
  p_part_number  text,
  p_product_name text,
  p_description  text default null
)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_user    public.users;
  v_sku     text := upper(trim(coalesce(p_sku, '')));
  v_part    text := trim(coalesce(p_part_number, ''));
  v_name    text := trim(coalesce(p_product_name, ''));
  v_product public.products;
begin
  v_user := public._session_user(p_token);
  if v_user.role not in ('admin', 'operator') then
    raise exception 'Your role (%) cannot create products', v_user.role using errcode = '42501';
  end if;

  if v_sku = '' or v_part = '' or v_name = '' then
    raise exception 'SKU, part number and product name are required' using errcode = '22023';
  end if;
  if length(v_sku) > 64 or length(v_part) > 64 or length(v_name) > 255 then
    raise exception 'SKU/part number max 64 chars, product name max 255 chars' using errcode = '22023';
  end if;
  if exists (select 1 from public.products where upper(sku) = v_sku) then
    raise exception 'SKU % already exists, pick it from the catalog instead', v_sku using errcode = '23505';
  end if;

  insert into public.products (sku, part_number, product_name, description, created_by)
  values (v_sku, v_part, v_name, nullif(trim(coalesce(p_description, '')), ''), v_user.id)
  returning * into v_product;

  return jsonb_build_object(
    'id', v_product.id,
    'productCode', v_product.product_code,
    'sku', v_product.sku,
    'partNumber', v_product.part_number,
    'productName', v_product.product_name
  );
end;
$$;

-- ---------------------------------------------------------------------------------------------
-- Bulk registration (one call, one transaction, one scan_batches row per Send)
-- ---------------------------------------------------------------------------------------------
-- p_items: [{"epc": "E280...", "productId": "<uuid>"}, ...]
-- Per-tag result status: ACCEPTED | DUPLICATE_EPC | INVALID_EPC | INVALID_PRODUCT
-- Retrying with the same p_client_batch_id returns the stored response instead of re-registering.
create or replace function public.app_register_items(
  p_token           text,
  p_client_batch_id text,
  p_location        text,
  p_items           jsonb,
  p_reader_id       text default null
)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_user       public.users;
  v_location   text := nullif(trim(coalesce(p_location, '')), '');
  v_batch      public.scan_batches;
  v_entry      jsonb;
  v_epc        text;
  v_product_id uuid;
  v_product    public.products;
  v_serial     bigint;
  v_existing   record;
  v_seen       text[] := '{}';
  v_results    jsonb := '[]'::jsonb;
  v_accepted   int := 0;
  v_duplicate  int := 0;
  v_invalid    int := 0;
  v_response   jsonb;
begin
  v_user := public._session_user(p_token);
  if v_user.role not in ('admin', 'operator') then
    raise exception 'Your role (%) cannot register tags', v_user.role using errcode = '42501';
  end if;

  if coalesce(trim(p_client_batch_id), '') = '' then
    raise exception 'client batch id is required' using errcode = '22023';
  end if;

  -- Idempotent replay: the handheld retried after a timeout but the first attempt had committed.
  select * into v_batch from public.scan_batches where client_batch_id = p_client_batch_id;
  if found then
    return coalesce(v_batch.response_json, '{}'::jsonb) || jsonb_build_object('idempotentReplay', true);
  end if;

  if v_location is null then
    raise exception 'Location is required' using errcode = '22023';
  end if;
  if p_items is null or jsonb_typeof(p_items) <> 'array' or jsonb_array_length(p_items) = 0 then
    raise exception 'No tags to register' using errcode = '22023';
  end if;
  if jsonb_array_length(p_items) > 2000 then
    raise exception 'Too many tags in one batch (max 2000)' using errcode = '22023';
  end if;

  -- Lock every product touched, in a fixed order, so concurrent handhelds registering the same
  -- product serialize on last_serial instead of deadlocking or colliding on serial_number.
  perform 1
     from public.products
    where id in (
      select (e->>'productId')::uuid
        from jsonb_array_elements(p_items) e
       where (e->>'productId') ~* '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$'
    )
    order by id
    for update;

  insert into public.scan_batches (client_batch_id, activity_type, location, reader_id, user_id, item_count)
  values (p_client_batch_id, 'register', v_location, left(p_reader_id, 64), v_user.id, jsonb_array_length(p_items))
  returning * into v_batch;

  for v_entry in select * from jsonb_array_elements(p_items) loop
    v_epc := upper(regexp_replace(coalesce(v_entry->>'epc', ''), '\s', '', 'g'));

    -- Same tag listed twice in one batch: register once, report once.
    if v_epc = any(v_seen) then
      continue;
    end if;
    v_seen := v_seen || v_epc;

    if v_epc !~ '^[0-9A-F]{24}$' then
      v_invalid := v_invalid + 1;
      v_results := v_results || jsonb_build_object(
        'epc', v_epc, 'status', 'INVALID_EPC',
        'reason', format('EPC must be 96-bit (24 hex characters), this tag has %s', length(v_epc)));
      continue;
    end if;

    select i.status, i.location, p.sku, p.product_name into v_existing
      from public.items i
      join public.products p on p.id = i.product_id
     where i.epc = v_epc;
    if found then
      v_duplicate := v_duplicate + 1;
      v_results := v_results || jsonb_build_object(
        'epc', v_epc, 'status', 'DUPLICATE_EPC',
        'reason', format('Already registered as %s (%s)', v_existing.sku, v_existing.product_name),
        'sku', v_existing.sku, 'productName', v_existing.product_name, 'location', v_existing.location);
      continue;
    end if;

    v_product_id := null;
    if (v_entry->>'productId') ~* '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$' then
      v_product_id := (v_entry->>'productId')::uuid;
    end if;
    select * into v_product from public.products where id = v_product_id and is_active;
    if not found then
      v_invalid := v_invalid + 1;
      v_results := v_results || jsonb_build_object(
        'epc', v_epc, 'status', 'INVALID_PRODUCT', 'reason', 'Product not found or inactive');
      continue;
    end if;

    if v_product.last_serial + 1 > 99999999999999 then
      raise exception 'Serial number overflow for product %', v_product.sku;
    end if;

    -- ON CONFLICT covers a second handheld registering the same EPC at the same moment: that tag
    -- is reported as a duplicate instead of aborting this whole batch.
    insert into public.items (epc, product_id, serial_number, status, location, registered_by, registered_at)
    values (v_epc, v_product.id, v_product.last_serial + 1, 'available', v_location, v_user.id, now())
    on conflict (epc) do nothing
    returning serial_number into v_serial;

    if not found then
      v_duplicate := v_duplicate + 1;
      v_results := v_results || jsonb_build_object(
        'epc', v_epc, 'status', 'DUPLICATE_EPC', 'reason', 'Registered by another device just now');
      continue;
    end if;

    update public.products set last_serial = v_serial where id = v_product.id;

    insert into public.activities (epc, activity_type, location, user_id, batch_id, notes)
    values (v_epc, 'register', v_location, v_user.id, v_batch.id, 'bulk registered via handheld');

    v_accepted := v_accepted + 1;
    v_results := v_results || jsonb_build_object(
      'epc', v_epc, 'status', 'ACCEPTED',
      'sku', v_product.sku, 'productName', v_product.product_name,
      'serialNumber', v_serial, 'location', v_location);
  end loop;

  v_response := jsonb_build_object(
    'batchId', v_batch.id,
    'idempotentReplay', false,
    'acceptedCount', v_accepted,
    'duplicateCount', v_duplicate,
    'invalidCount', v_invalid,
    'items', v_results
  );

  update public.scan_batches
     set response_json = v_response,
         item_count = cardinality(v_seen)
   where id = v_batch.id;

  return v_response;
end;
$$;

revoke execute on function public.app_login(text, text, text) from public;
revoke execute on function public.app_me(text) from public;
revoke execute on function public.app_logout(text) from public;
revoke execute on function public.app_create_product(text, text, text, text, text) from public;
revoke execute on function public.app_register_items(text, text, text, jsonb, text) from public;
grant execute on function public.app_login(text, text, text) to anon, authenticated;
grant execute on function public.app_me(text) to anon, authenticated;
grant execute on function public.app_logout(text) to anon, authenticated;
grant execute on function public.app_create_product(text, text, text, text, text) to anon, authenticated;
grant execute on function public.app_register_items(text, text, text, jsonb, text) to anon, authenticated;

-- ---------------------------------------------------------------------------------------------
-- Read access for the app (dashboard, lookups, Find Product, Locate). Writes stay RPC-only.
-- ---------------------------------------------------------------------------------------------
drop policy if exists app_read_products on public.products;
create policy app_read_products on public.products for select to anon, authenticated using (true);

drop policy if exists app_read_items on public.items;
create policy app_read_items on public.items for select to anon, authenticated using (true);

drop policy if exists app_read_activities on public.activities;
create policy app_read_activities on public.activities for select to anon, authenticated using (true);

-- _prisma_migrations had no RLS and full anon/authenticated grants, i.e. anyone holding the
-- publishable key could rewrite or truncate the migration history through the REST API.
revoke all on public._prisma_migrations from anon, authenticated;

commit;
