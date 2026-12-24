-- Driver wallet with simulated Yape top-ups.
-- Drivers top up their Intu balance from Cuenta. For now no money moves: the "payment" is simulated
-- on the server (approval code 000000 simulates a rejected payment) so the team can test the flow and
-- see top-ups in the admin panel before connecting a real gateway (Culqi/Niubiz/Mercado Pago with Yape).
-- Every movement is a row in private.wallet_transactions; the balance is the sum of completed rows.
-- The estimated gateway fee (Culqi's published 3.44% + US$0.20, about S/0.75) is stored for the admin
-- view only: the driver is credited the full amount.
create table private.wallet_transactions (
  id uuid primary key default gen_random_uuid(),
  driver_id text not null references public.profiles(id) on delete cascade,
  kind text not null check (kind in ('topup', 'adjustment')),
  method text not null check (method in ('yape', 'admin')),
  amount numeric(10,2) not null check (amount <> 0),
  fee numeric(10,2) not null default 0 check (fee >= 0),
  status text not null check (status in ('completed', 'rejected')),
  yape_phone_last3 text check (yape_phone_last3 is null or yape_phone_last3 ~ '^[0-9]{3}$'),
  failure_reason text check (char_length(failure_reason) <= 200),
  note text check (char_length(note) <= 200),
  simulated boolean not null default true,
  created_by text references public.profiles(id) on delete set null,
  created_at timestamptz not null default now(),
  check (kind <> 'topup' or (method = 'yape' and amount > 0)),
  check (kind <> 'adjustment' or (method = 'admin' and status = 'completed' and note is not null))
);
create index wallet_transactions_driver_idx on private.wallet_transactions(driver_id, created_at desc);
create index wallet_transactions_created_idx on private.wallet_transactions(created_at desc);
alter table private.wallet_transactions enable row level security;
revoke all on private.wallet_transactions from public, anon, authenticated;

create or replace function private.wallet_balance(p_driver_id text)
returns numeric language sql stable security definer set search_path = '' as $$
  select coalesce(sum(amount), 0)::numeric(10,2) from private.wallet_transactions
   where driver_id = p_driver_id and status = 'completed'
$$;
revoke execute on function private.wallet_balance(text) from public, anon, authenticated;

create or replace function private.wallet_topup_fee(p_amount numeric)
returns numeric language sql immutable set search_path = '' as $$
  select round(p_amount * 0.0344 + 0.75, 2)
$$;

create or replace function private.wallet_transaction_json(t private.wallet_transactions)
returns jsonb language sql stable set search_path = '' as $$
  select jsonb_build_object('id', t.id, 'kind', t.kind, 'method', t.method, 'amount', t.amount, 'fee', t.fee,
    'status', t.status, 'yape_phone_last3', t.yape_phone_last3, 'failure_reason', t.failure_reason,
    'note', t.note, 'simulated', t.simulated, 'created_at', t.created_at)
$$;
revoke execute on function private.wallet_transaction_json(private.wallet_transactions) from public, anon, authenticated;

-- The signed-in driver's balance and last 30 movements.
create or replace function public.driver_wallet()
returns jsonb language plpgsql stable security definer set search_path = '' as $$
declare v_uid text := private.requesting_uid();
begin
  if v_uid is null then raise exception 'not_authenticated' using errcode = '28000'; end if;
  if not exists (select 1 from public.drivers where id = v_uid) then
    raise exception 'not_driver' using errcode = '42501';
  end if;
  return jsonb_build_object(
    'balance', private.wallet_balance(v_uid),
    'transactions', coalesce((select jsonb_agg(private.wallet_transaction_json(s.w) order by (s.w).created_at desc)
      from (select w from private.wallet_transactions w where w.driver_id = v_uid
             order by w.created_at desc limit 30) s), '[]'::jsonb));
end $$;
revoke execute on function public.driver_wallet() from public, anon;
grant execute on function public.driver_wallet() to authenticated;

-- Simulated Yape payment. The driver enters the Yape phone and the 6-digit approval code from Yape;
-- 000000 simulates a rejected code. A rejected attempt is kept (and returned, not raised) so the admin
-- panel shows it.
create or replace function public.simulate_yape_topup(p_amount numeric, p_phone text, p_approval_code text)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare v_uid text := private.requesting_uid(); v_phone text; v_row private.wallet_transactions; v_recent integer;
begin
  if v_uid is null then raise exception 'not_authenticated' using errcode = '28000'; end if;
  if not exists (select 1 from public.drivers where id = v_uid) then
    raise exception 'not_driver' using errcode = '42501';
  end if;
  if p_amount is null or p_amount < 5 or p_amount > 500 or p_amount <> round(p_amount, 2) then
    raise exception 'invalid_topup_amount' using errcode = '22023';
  end if;
  v_phone := regexp_replace(coalesce(p_phone, ''), '[^0-9]', '', 'g');
  if length(v_phone) = 11 and v_phone like '51%' then v_phone := substr(v_phone, 3); end if;
  if v_phone !~ '^9[0-9]{8}$' then raise exception 'invalid_yape_phone' using errcode = '22023'; end if;
  if coalesce(p_approval_code, '') !~ '^[0-9]{6}$' then raise exception 'invalid_yape_code' using errcode = '22023'; end if;
  -- One top-up at a time per driver, and at most 10 attempts an hour
  perform pg_advisory_xact_lock(hashtext('wallet_topup:' || v_uid));
  select count(*) into v_recent from private.wallet_transactions
   where driver_id = v_uid and kind = 'topup' and created_at > now() - interval '1 hour';
  if v_recent >= 10 then raise exception 'too_many_requests' using errcode = 'P0001'; end if;

  insert into private.wallet_transactions(driver_id, kind, method, amount, fee, status, yape_phone_last3,
    failure_reason, simulated, created_by)
  values (v_uid, 'topup', 'yape', p_amount,
    case when p_approval_code = '000000' then 0 else private.wallet_topup_fee(p_amount) end,
    case when p_approval_code = '000000' then 'rejected' else 'completed' end,
    right(v_phone, 3),
    case when p_approval_code = '000000' then 'Código de aprobación vencido o incorrecto' end,
    true, v_uid)
  returning * into v_row;
  return private.wallet_transaction_json(v_row) || jsonb_build_object('balance', private.wallet_balance(v_uid));
end $$;
revoke execute on function public.simulate_yape_topup(numeric, text, text) from public, anon;
grant execute on function public.simulate_yape_topup(numeric, text, text) to authenticated;

-- Admin: totals, the latest movements of every driver and each driver's balance.
create or replace function public.admin_wallet_overview(p_limit integer default 200)
returns jsonb language plpgsql stable security definer set search_path = '' as $$
declare v_today timestamptz := date_trunc('day', now() at time zone 'America/Lima') at time zone 'America/Lima';
begin
  if private.requesting_uid() is null or not public.is_admin() then
    raise exception 'not_admin' using errcode = '42501';
  end if;
  return jsonb_build_object(
    'totals', (select jsonb_build_object(
        'today_count', count(*) filter (where kind = 'topup' and status = 'completed' and created_at >= v_today),
        'today_amount', coalesce(sum(amount) filter (where kind = 'topup' and status = 'completed' and created_at >= v_today), 0),
        'month_count', count(*) filter (where kind = 'topup' and status = 'completed' and created_at > now() - interval '30 days'),
        'month_amount', coalesce(sum(amount) filter (where kind = 'topup' and status = 'completed' and created_at > now() - interval '30 days'), 0),
        'month_fees', coalesce(sum(fee) filter (where kind = 'topup' and status = 'completed' and created_at > now() - interval '30 days'), 0),
        'month_rejected', count(*) filter (where kind = 'topup' and status = 'rejected' and created_at > now() - interval '30 days'),
        'total_balance', coalesce(sum(amount) filter (where status = 'completed'), 0))
      from private.wallet_transactions),
    'transactions', coalesce((select jsonb_agg(private.wallet_transaction_json(s.w) || jsonb_build_object(
          'driver_id', (s.w).driver_id,
          'driver_name', btrim(coalesce(p.first_name, '') || ' ' || coalesce(p.last_name, '')),
          'driver_phone', p.phone, 'photo_url', p.photo_url,
          'created_by_name', btrim(coalesce(a.first_name, '') || ' ' || coalesce(a.last_name, '')))
        order by (s.w).created_at desc)
      from (select w from private.wallet_transactions w order by w.created_at desc
             limit least(greatest(coalesce(p_limit, 200), 1), 500)) s
      join public.profiles p on p.id = (s.w).driver_id
      left join public.profiles a on a.id = (s.w).created_by and (s.w).kind = 'adjustment'), '[]'::jsonb),
    'balances', coalesce((select jsonb_agg(jsonb_build_object('driver_id', d.id,
          'driver_name', btrim(coalesce(p.first_name, '') || ' ' || coalesce(p.last_name, '')),
          'driver_phone', p.phone, 'photo_url', p.photo_url, 'driver_status', d.status,
          'balance', private.wallet_balance(d.id),
          'last_movement_at', (select max(created_at) from private.wallet_transactions w where w.driver_id = d.id))
        order by private.wallet_balance(d.id) desc, p.first_name)
      from public.drivers d join public.profiles p on p.id = d.id), '[]'::jsonb));
end $$;
revoke execute on function public.admin_wallet_overview(integer) from public, anon;
grant execute on function public.admin_wallet_overview(integer) to authenticated;

-- Admin: add or subtract balance by hand (e.g. to correct a test). The balance cannot go below zero.
create or replace function public.admin_adjust_wallet(p_driver_id text, p_amount numeric, p_note text)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare v_uid text := private.requesting_uid(); v_balance numeric;
begin
  if v_uid is null or not public.is_admin() then raise exception 'not_admin' using errcode = '42501'; end if;
  if not exists (select 1 from public.drivers where id = p_driver_id) then
    raise exception 'driver_not_found' using errcode = 'P0002';
  end if;
  if p_amount is null or p_amount = 0 or abs(p_amount) > 1000 or p_amount <> round(p_amount, 2) then
    raise exception 'invalid_adjust_amount' using errcode = '22023';
  end if;
  if char_length(btrim(coalesce(p_note, ''))) not between 3 and 200 then
    raise exception 'invalid_adjust_note' using errcode = '22023';
  end if;
  perform pg_advisory_xact_lock(hashtext('wallet_topup:' || p_driver_id));
  v_balance := private.wallet_balance(p_driver_id);
  if v_balance + p_amount < 0 then raise exception 'wallet_negative' using errcode = 'P0001'; end if;
  insert into private.wallet_transactions(driver_id, kind, method, amount, status, note, simulated, created_by)
  values (p_driver_id, 'adjustment', 'admin', p_amount, 'completed', btrim(p_note), true, v_uid);
  return jsonb_build_object('balance', v_balance + p_amount);
end $$;
revoke execute on function public.admin_adjust_wallet(text, numeric, text) from public, anon;
grant execute on function public.admin_adjust_wallet(text, numeric, text) to authenticated;

-- Admin home: what needs attention, in one call.
create or replace function public.admin_dashboard_summary()
returns jsonb language plpgsql stable security definer set search_path = '' as $$
declare v_today timestamptz := date_trunc('day', now() at time zone 'America/Lima') at time zone 'America/Lima';
begin
  if private.requesting_uid() is null or not public.is_admin() then
    raise exception 'not_admin' using errcode = '42501';
  end if;
  return jsonb_build_object(
    'pending_drivers', (select count(*) from public.drivers where status = 'pending'),
    'approved_drivers', (select count(*) from public.drivers where status = 'approved'),
    'users', (select count(*) from public.profiles),
    'active_rides', (select count(*) from public.rides where status in ('searching', 'accepted', 'arrived', 'in_progress')),
    'rides_today', (select count(*) from public.rides where status = 'completed' and completed_at >= v_today),
    'open_bug_reports', (select count(*) from public.bug_reports where status = 'open'),
    'open_service_reports', (select count(*) from private.service_reports where status in ('open', 'in_review')),
    'new_testers', (select count(*) from private.tester_requests where status = 'new'),
    'new_guide_businesses', (select count(*) from private.guide_businesses where status = 'new'),
    'topups_today_count', (select count(*) from private.wallet_transactions
      where kind = 'topup' and status = 'completed' and created_at >= v_today),
    'topups_today_amount', (select coalesce(sum(amount), 0) from private.wallet_transactions
      where kind = 'topup' and status = 'completed' and created_at >= v_today));
end $$;
revoke execute on function public.admin_dashboard_summary() from public, anon;
grant execute on function public.admin_dashboard_summary() to authenticated;
