-- Operator names for the web dashboard's activity feed.
--
-- `users` is RLS-locked (it holds password hashes), so the publishable key can't read it. This
-- returns only display fields, and only to someone holding a valid app session token.

begin;

create or replace function public.app_user_directory(p_token text)
returns table (id uuid, username text, full_name text, role text)
language plpgsql
security definer
set search_path = ''
as $$
begin
  perform public._session_user(p_token);  -- raises LOGIN_REQUIRED if the token is bad/expired
  return query
    select u.id, u.username::text, u.full_name::text, u.role::text
      from public.users u
     order by u.full_name;
end;
$$;

revoke execute on function public.app_user_directory(text) from public;
grant execute on function public.app_user_directory(text) to anon, authenticated;

commit;
