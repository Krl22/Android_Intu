-- Run as postgres against the development project. Fixtures, settings and usage roll back.
begin;
do $$ begin
  if exists(select 1 from public.profiles where id like 'intu-qa-help-20261212-%') then raise exception 'Fixture collision'; end if;
  if (select admins_only from private.support_chat_settings where singleton) is null then raise exception 'Column missing'; end if;
end $$;
insert into public.profiles(id,first_name,last_name)
select 'intu-qa-help-20261212-' || name, 'QA', name from unnest(array['admin','user']) name;
insert into private.admins(user_id) values ('intu-qa-help-20261212-admin');
-- Known gateway secret (64 hex chars) only inside this transaction
insert into private.support_chat_web_gateway(singleton, secret_hash)
values (true, encode(extensions.digest(repeat('ab', 32), 'sha256'), 'hex'))
on conflict (singleton) do update set secret_hash = excluded.secret_hash;
set local role authenticated;
select set_config('request.jwt.claims','{"sub":"intu-qa-help-20261212-admin","role":"authenticated"}',true);
do $$ declare s jsonb; begin
  s := public.admin_set_support_chat('{"enabled":true,"admins_only":true,"web_enabled":true,"daily_limit_per_user":5}');
  if not (s->>'admins_only')::boolean then raise exception 'admins_only not saved'; end if;
  if not (public.support_chat_status()->>'enabled')::boolean then raise exception 'Admin cannot see the assistant'; end if;
  perform public.support_chat_finish((public.support_chat_begin()->>'usage_id')::bigint, '{"input_tokens":3000,"output_tokens":200}', false);
  perform public.support_chat_finish((public.support_chat_begin()->>'usage_id')::bigint, '{"input_tokens":1000,"output_tokens":100}', false);
end $$;
-- A regular account neither sees nor can ask while the assistant is admins-only
select set_config('request.jwt.claims','{"sub":"intu-qa-help-20261212-user","role":"authenticated"}',true);
do $$ begin
  if (public.support_chat_status()->>'enabled')::boolean then raise exception 'User sees an admins-only assistant'; end if;
  begin perform public.support_chat_begin(); raise exception 'User asked while admins-only';
  exception when raise_exception then if sqlerrm <> 'support_chat_disabled' then raise; end if; end;
end $$;
reset role;
-- The website stays off while admins-only, even with its own switch on
set local role anon;
do $$ begin
  if (public.support_chat_web_status()->>'enabled')::boolean then raise exception 'Web shown while admins-only'; end if;
  begin perform public.support_chat_web_begin(repeat('ab', 32), repeat('1', 64)); raise exception 'Web began while admins-only';
  exception when sqlstate 'P0001' then if sqlerrm <> 'support_chat_disabled' then raise; end if; end;
end $$;
reset role;
-- Per-person usage: the admin's two questions and tokens, marked as admin; turning admins_only off opens it
set local role authenticated;
select set_config('request.jwt.claims','{"sub":"intu-qa-help-20261212-admin","role":"authenticated"}',true);
do $$ declare person jsonb; begin
  select p into person from jsonb_array_elements(public.admin_get_support_chat()->'people_30d') p
   where p->>'user_id' = 'intu-qa-help-20261212-admin';
  if person is null or (person->>'questions')::integer <> 2 or not (person->>'is_admin')::boolean
     or (person->>'input_tokens')::integer <> 4000 or person->>'name' <> 'QA admin' then
    raise exception 'Per-person usage wrong: %', person;
  end if;
  perform public.admin_set_support_chat('{"admins_only":false}');
end $$;
select set_config('request.jwt.claims','{"sub":"intu-qa-help-20261212-user","role":"authenticated"}',true);
do $$ begin
  if not (public.support_chat_status()->>'enabled')::boolean then raise exception 'User hidden after opening to everyone'; end if;
end $$;
reset role;
rollback;
select 'Support assistant admins-only mode, web stays off and per-person usage: PASS' as verification;
