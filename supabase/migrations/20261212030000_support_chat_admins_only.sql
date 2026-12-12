-- Help assistant: "admins only" mode, so the team can use it with the owner's Claude key before opening
-- it to everyone, and a per-person usage list (questions, tokens, last use) in the admin panel.
-- While admins_only is on, only accounts in private.admins see and use the assistant and the website
-- chat stays off. It starts on, so the owner's key is only spent on admins until someone opens it to
-- everyone from the admin panel.
alter table private.support_chat_settings
  add column admins_only boolean not null default true;

create or replace function private.support_chat_status()
returns jsonb language plpgsql stable security definer set search_path = '' as $$
declare v_uid text := private.requesting_uid(); s private.support_chat_settings;
begin
  if v_uid is null then raise exception 'not_authenticated' using errcode = '28000'; end if;
  select * into s from private.support_chat_settings where singleton;
  return jsonb_build_object(
    'enabled', s.enabled and btrim(s.knowledge) <> '' and (not s.admins_only or public.is_admin()),
    'remaining_today', greatest(0, s.daily_limit_per_user - (select count(*) from private.support_chat_usage u
      where u.user_id = v_uid and not u.failed and u.created_at > now() - interval '24 hours')));
end $$;

create or replace function private.support_chat_begin()
returns jsonb language plpgsql security definer set search_path = '' as $$
declare v_uid text := private.requesting_uid(); s private.support_chat_settings; v_used integer; v_id bigint;
begin
  if v_uid is null then raise exception 'not_authenticated' using errcode = '28000'; end if;
  select * into s from private.support_chat_settings where singleton;
  if not s.enabled or btrim(s.knowledge) = '' or (s.admins_only and not public.is_admin()) then
    raise exception 'support_chat_disabled' using errcode = 'P0001';
  end if;
  -- One reservation at a time per user, so parallel calls cannot exceed the quota
  perform pg_advisory_xact_lock(hashtext('support_chat:' || v_uid));
  select count(*) into v_used from private.support_chat_usage
   where user_id = v_uid and not failed and created_at > now() - interval '24 hours';
  if v_used >= s.daily_limit_per_user then
    raise exception 'support_chat_limit' using errcode = 'P0001';
  end if;
  insert into private.support_chat_usage(user_id) values (v_uid) returning id into v_id;
  return jsonb_build_object('usage_id', v_id, 'knowledge', s.knowledge,
                            'remaining_today', s.daily_limit_per_user - v_used - 1);
end $$;

-- Website: visitors are never admins, so the web chat is off while the assistant is admins-only.
create or replace function public.support_chat_web_status()
returns jsonb language sql stable security definer set search_path = '' as $$
  select jsonb_build_object('enabled', s.enabled and s.web_enabled and not s.admins_only and btrim(s.knowledge) <> '')
  from private.support_chat_settings s where s.singleton
$$;

create or replace function private.support_chat_web_begin(p_secret text, p_visitor text)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare s private.support_chat_settings; v_visitor text; v_used integer; v_total integer; v_id bigint;
begin
  if not private.support_chat_web_gateway_ok(p_secret) then raise exception 'forbidden' using errcode = '42501'; end if;
  if p_visitor is null or p_visitor !~ '^[0-9a-f]{64}$' then raise exception 'invalid_visitor' using errcode = '22023'; end if;
  select * into s from private.support_chat_settings where singleton;
  if not (s.enabled and s.web_enabled) or s.admins_only or btrim(s.knowledge) = '' then
    raise exception 'support_chat_disabled' using errcode = 'P0001';
  end if;
  v_visitor := 'web:' || p_visitor;
  -- One reservation at a time for all web visitors, so parallel calls cannot exceed either cap
  perform pg_advisory_xact_lock(hashtext('support_chat:web'));
  select count(*) filter (where user_id = v_visitor), count(*) into v_used, v_total
    from private.support_chat_usage
   where user_id like 'web:%' and not failed and created_at > now() - interval '24 hours';
  if v_used >= s.web_daily_limit_per_visitor then raise exception 'support_chat_limit' using errcode = 'P0001'; end if;
  if v_total >= s.web_daily_total then raise exception 'support_chat_busy' using errcode = 'P0001'; end if;
  insert into private.support_chat_usage(user_id) values (v_visitor) returning id into v_id;
  return jsonb_build_object('usage_id', v_id, 'knowledge', s.knowledge,
                            'remaining_today', s.web_daily_limit_per_visitor - v_used - 1);
end $$;

-- Admin settings now include admins_only and the 30-day usage of each account (website visitors are
-- only counted in total; they have no account). Usage rows are purged after 30 days anyway.
create or replace function private.get_support_chat()
returns jsonb language plpgsql stable security definer set search_path = '' as $$
begin
  if private.requesting_uid() is null or not public.is_admin() then
    raise exception 'not_admin' using errcode = '42501';
  end if;
  return (select jsonb_build_object(
    'enabled', s.enabled, 'admins_only', s.admins_only, 'daily_limit_per_user', s.daily_limit_per_user,
    'knowledge', s.knowledge,
    'web_enabled', s.web_enabled, 'web_daily_limit_per_visitor', s.web_daily_limit_per_visitor,
    'web_daily_total', s.web_daily_total,
    'updated_at', s.updated_at,
    'usage_30d', (select jsonb_build_object(
        'questions', count(*), 'people', count(distinct u.user_id), 'failed', count(*) filter (where u.failed),
        'web_questions', count(*) filter (where u.user_id like 'web:%'),
        'input_tokens', coalesce(sum(u.input_tokens), 0), 'output_tokens', coalesce(sum(u.output_tokens), 0),
        'cache_read_tokens', coalesce(sum(u.cache_read_tokens), 0), 'cache_write_tokens', coalesce(sum(u.cache_write_tokens), 0))
      from private.support_chat_usage u where u.created_at > now() - interval '30 days'),
    'people_30d', (select coalesce(jsonb_agg(p.item order by p.questions desc, p.last_at desc), '[]'::jsonb) from (
        select count(*) as questions, max(u.created_at) as last_at, jsonb_build_object(
          'user_id', u.user_id,
          'name', coalesce(nullif(btrim(coalesce(pr.first_name, '') || ' ' || coalesce(pr.last_name, '')), ''),
                           nullif(btrim(pr.email), ''), pr.phone, 'Cuenta sin nombre'),
          'is_admin', exists (select 1 from private.admins a where a.user_id = u.user_id),
          'questions', count(*), 'failed', count(*) filter (where u.failed),
          'input_tokens', coalesce(sum(u.input_tokens), 0), 'output_tokens', coalesce(sum(u.output_tokens), 0),
          'cache_read_tokens', coalesce(sum(u.cache_read_tokens), 0), 'cache_write_tokens', coalesce(sum(u.cache_write_tokens), 0),
          'last_at', max(u.created_at)) as item
        from private.support_chat_usage u
        left join public.profiles pr on pr.id = u.user_id
        where u.created_at > now() - interval '30 days' and u.user_id not like 'web:%'
        group by u.user_id, pr.first_name, pr.last_name, pr.email, pr.phone
        order by count(*) desc, max(u.created_at) desc
        limit 100) p))
    from private.support_chat_settings s where s.singleton);
end $$;

create or replace function private.set_support_chat(p_settings jsonb)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare s jsonb := coalesce(p_settings, '{}'::jsonb);
begin
  if private.requesting_uid() is null or not public.is_admin() then
    raise exception 'not_admin' using errcode = '42501';
  end if;
  if jsonb_typeof(s) <> 'object' or exists (select 1 from jsonb_each(s) e where jsonb_typeof(e.value) = 'null') then
    raise exception 'invalid_preferences' using errcode = '22023';
  end if;
  update private.support_chat_settings set
    enabled = coalesce((s->>'enabled')::boolean, enabled),
    admins_only = coalesce((s->>'admins_only')::boolean, admins_only),
    daily_limit_per_user = coalesce((s->>'daily_limit_per_user')::integer, daily_limit_per_user),
    knowledge = coalesce(s->>'knowledge', knowledge),
    web_enabled = coalesce((s->>'web_enabled')::boolean, web_enabled),
    web_daily_limit_per_visitor = coalesce((s->>'web_daily_limit_per_visitor')::integer, web_daily_limit_per_visitor),
    web_daily_total = coalesce((s->>'web_daily_total')::integer, web_daily_total),
    updated_at = now(), updated_by = private.requesting_uid()
  where singleton;
  if exists (select 1 from private.support_chat_settings where singleton and enabled and btrim(knowledge) = '') then
    raise exception 'support_chat_knowledge_required' using errcode = '22023';
  end if;
  return private.get_support_chat();
end $$;
