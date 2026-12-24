-- Run as postgres against the development project. Fixtures and movements roll back.
begin;
do $$ begin
  if exists(select 1 from public.profiles where id like 'intu-qa-wallet-20261220-%') then raise exception 'Fixture collision'; end if;
end $$;
insert into public.profiles(id, first_name, last_name)
select 'intu-qa-wallet-20261220-' || name, 'QA', name from unnest(array['admin', 'driver', 'rider']) name;
insert into private.admins(user_id) values ('intu-qa-wallet-20261220-admin');
insert into public.drivers(id, document_type, document_number, license_number, status)
values ('intu-qa-wallet-20261220-driver', 'dni', '87654329', 'Q87654329', 'approved');
set local role authenticated;

-- Driver: approved top-up, rejected code, bad inputs
select set_config('request.jwt.claims', '{"sub":"intu-qa-wallet-20261220-driver","role":"authenticated"}', true);
do $$ declare r jsonb; begin
  if (public.driver_wallet()->>'balance')::numeric <> 0 then raise exception 'New wallet not empty'; end if;
  r := public.simulate_yape_topup(50, '+51 987 654 321', '123456');
  if r->>'status' <> 'completed' or (r->>'balance')::numeric <> 50 then raise exception 'Top-up not credited: %', r; end if;
  if (r->>'fee')::numeric <> 2.47 or r->>'yape_phone_last3' <> '321' then raise exception 'Fee or phone wrong: %', r; end if;
  r := public.simulate_yape_topup(20, '987654321', '000000');
  if r->>'status' <> 'rejected' or (r->>'balance')::numeric <> 50 then raise exception 'Rejected code credited: %', r; end if;
  if jsonb_array_length(public.driver_wallet()->'transactions') <> 2 then raise exception 'Movements missing'; end if;
  begin perform public.simulate_yape_topup(2, '987654321', '123456'); raise exception 'Small amount accepted';
  exception when sqlstate '22023' then if sqlerrm <> 'invalid_topup_amount' then raise; end if; end;
  begin perform public.simulate_yape_topup(10, '12345', '123456'); raise exception 'Bad phone accepted';
  exception when sqlstate '22023' then if sqlerrm <> 'invalid_yape_phone' then raise; end if; end;
  begin perform public.simulate_yape_topup(10, '987654321', '12a'); raise exception 'Bad code accepted';
  exception when sqlstate '22023' then if sqlerrm <> 'invalid_yape_code' then raise; end if; end;
  begin perform public.admin_wallet_overview(); raise exception 'Driver saw admin overview';
  exception when sqlstate '42501' then null; end;
end $$;

-- A rider without driver record has no wallet
select set_config('request.jwt.claims', '{"sub":"intu-qa-wallet-20261220-rider","role":"authenticated"}', true);
do $$ begin
  begin perform public.simulate_yape_topup(10, '987654321', '123456'); raise exception 'Rider topped up';
  exception when sqlstate '42501' then if sqlerrm <> 'not_driver' then raise; end if; end;
end $$;

-- Admin: overview, adjustments and the home summary
select set_config('request.jwt.claims', '{"sub":"intu-qa-wallet-20261220-admin","role":"authenticated"}', true);
do $$ declare o jsonb; begin
  o := public.admin_wallet_overview();
  if not exists (select 1 from jsonb_array_elements(o->'transactions') t
                 where t->>'driver_id' = 'intu-qa-wallet-20261220-driver' and t->>'status' = 'rejected') then
    raise exception 'Rejected attempt not listed';
  end if;
  if not exists (select 1 from jsonb_array_elements(o->'balances') b
                 where b->>'driver_id' = 'intu-qa-wallet-20261220-driver' and (b->>'balance')::numeric = 50) then
    raise exception 'Balance not listed';
  end if;
  if ((public.admin_adjust_wallet('intu-qa-wallet-20261220-driver', -10, 'Corrección QA'))->>'balance')::numeric <> 40 then
    raise exception 'Adjustment not applied';
  end if;
  begin perform public.admin_adjust_wallet('intu-qa-wallet-20261220-driver', -100, 'Demasiado'); raise exception 'Negative balance';
  exception when sqlstate 'P0001' then if sqlerrm <> 'wallet_negative' then raise; end if; end;
  if (public.admin_dashboard_summary()->>'topups_today_count')::int < 1 then raise exception 'Summary misses the top-up'; end if;
end $$;
reset role;
rollback;
