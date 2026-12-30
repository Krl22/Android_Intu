-- Guide businesses can have Facebook (or a website), Instagram and TikTok at the same time.
-- social_url stays as "Facebook or website": existing data and older app versions keep working.
alter table private.guide_businesses
  add column if not exists instagram_url text constraint guide_businesses_instagram
    check (instagram_url is null or (length(instagram_url) <= 300 and instagram_url ~ '^https://([a-z0-9-]+\.)*instagram\.com/')),
  add column if not exists tiktok_url text constraint guide_businesses_tiktok
    check (tiktok_url is null or (length(tiktok_url) <= 300 and tiktok_url ~ '^https://([a-z0-9-]+\.)*tiktok\.com/'));

-- "create or replace" keeps the existing grants of the four functions.
create or replace function private.submit_guide_business(p_data jsonb, p_ip_hash text, p_secret text)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare
  v_id uuid; v_secret text; v_recipient record;
  v_name text := private.guide_clean(p_data->>'name', 120);
  v_category text := p_data->>'category';
  v_description text := coalesce(private.guide_clean(p_data->>'description', 500), '');
  v_address text := coalesce(private.guide_clean(p_data->>'address', 240), '');
  v_locality text := coalesce(private.guide_clean(p_data->>'locality', 80), 'Satipo');
  v_contact text := private.guide_clean(p_data->>'contact_name', 120);
  v_phone text := regexp_replace(coalesce(p_data->>'phone',''), '[\s()-]', '', 'g');
  v_email text := lower(private.guide_clean(p_data->>'email', 254));
  v_social text := private.guide_clean(p_data->>'social_url', 300);
  v_instagram text := private.guide_clean(p_data->>'instagram_url', 300);
  v_tiktok text := private.guide_clean(p_data->>'tiktok_url', 300);
  v_interest text := coalesce(p_data->>'interest', 'gratis');
  v_lat double precision; v_lng double precision;
begin
  -- Same gateway secret as the tester form: only Pages can reach this RPC.
  if p_secret is null or length(p_secret) <> 64 or not exists (
    select 1 from private.tester_gateway where secret_hash = encode(extensions.digest(p_secret,'sha256'),'hex')
  ) then raise exception 'forbidden' using errcode = '42501'; end if;
  if jsonb_typeof(p_data) is distinct from 'object' or p_ip_hash is null or p_ip_hash !~ '^[a-f0-9]{64}$' then
    raise exception 'invalid_guide_business' using errcode = '22023';
  end if;
  if jsonb_typeof(p_data->'latitude') = 'number' and jsonb_typeof(p_data->'longitude') = 'number' then
    v_lat := (p_data->>'latitude')::double precision; v_lng := (p_data->>'longitude')::double precision;
    -- Only points inside Peru are kept; anything else is dropped, not rejected.
    if v_lat not between -18.5 and 0.1 or v_lng not between -81.5 and -68.5 then v_lat := null; v_lng := null; end if;
  end if;
  if v_name is null or length(v_name) < 2 or v_contact is null or length(v_contact) < 2
    or v_category is null or v_category not in ('hospedaje','restaurante','turismo','tienda','servicios','otro')
    or v_interest not in ('destacado','gratis','info') or length(v_locality) < 2
    or v_phone !~ '^\+?[0-9]{6,15}$'
    or (v_email is not null and v_email !~ '^[a-z0-9.!#$%&''*+/=?^_`{|}~-]+@[a-z0-9]([a-z0-9-]*[a-z0-9])?(\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+$')
    or (v_social is not null and v_social !~ '^https://[^[:space:]]+$')
    or (v_instagram is not null and v_instagram !~ '^https://([a-z0-9-]+\.)*instagram\.com/[^[:space:]]+$')
    or (v_tiktok is not null and v_tiktok !~ '^https://([a-z0-9-]+\.)*tiktok\.com/[^[:space:]]+$')
    or jsonb_typeof(p_data->'show_phone') is distinct from 'boolean'
    or (p_data->'consent') is distinct from 'true'::jsonb then
    raise exception 'invalid_guide_business' using errcode = '22023';
  end if;
  perform pg_advisory_xact_lock(7241060);
  delete from private.guide_business_attempts where created_at < now() - interval '2 days';
  if (select count(*) from private.guide_business_attempts where created_at > now() - interval '1 day') >= 300
    or (select count(*) from private.guide_business_attempts where ip_hash = p_ip_hash and created_at > now() - interval '1 day') >= 20
    or (select count(*) from private.guide_business_attempts where ip_hash = p_ip_hash and created_at > now() - interval '10 minutes') >= 5 then
    raise exception 'too_many_requests' using errcode = 'P0001';
  end if;
  insert into private.guide_business_attempts(ip_hash) values (p_ip_hash);
  insert into private.guide_businesses(name, category, description, address, locality, latitude, longitude,
    contact_name, phone, show_phone, email, social_url, instagram_url, tiktok_url, interest)
  values (v_name, v_category, v_description, v_address, v_locality, v_lat, v_lng,
    v_contact, v_phone, (p_data->>'show_phone')::boolean, v_email, v_social, v_instagram, v_tiktok, v_interest)
  returning id into v_id;
  begin
    select decrypted_secret into v_secret from vault.decrypted_secrets where name = 'push_webhook_secret';
    if v_secret is not null then
      for v_recipient in select * from private.admin_activity_recipients('bug_report') loop
        perform net.http_post(
          url := 'https://us-central1-intu-e8403.cloudfunctions.net/ridePush',
          headers := jsonb_build_object('Content-Type','application/json','X-Intu-Secret',v_secret),
          body := jsonb_build_object('kind','admin_activity','eventType','bug_report','eventId','guide:'||v_id::text,
            'recipientUid',v_recipient.user_id,'tokens',to_jsonb(v_recipient.tokens),
            'title','Nuevo comercio para la guía',
            'body','Un comercio pidió aparecer en Descubre Satipo. Revisa Guía en Administración.'),
          timeout_milliseconds := 8000);
      end loop;
    end if;
  exception when others then raise warning 'guide business notification failed'; end;
  return jsonb_build_object('saved', true);
end $$;

create or replace function private.guide_listings()
returns jsonb language sql stable security definer set search_path = '' as $$
  select jsonb_build_object('businesses', coalesce((select jsonb_agg(jsonb_build_object(
    'id', b.id, 'name', b.name, 'category', b.category, 'description', b.description,
    'address', b.address, 'locality', b.locality, 'latitude', b.latitude, 'longitude', b.longitude,
    'phone', case when b.show_phone then b.phone end, 'social_url', b.social_url,
    'instagram_url', b.instagram_url, 'tiktok_url', b.tiktok_url, 'featured', b.featured
  ) order by b.featured desc, b.name, b.id) from private.guide_businesses b where b.status = 'published'), '[]'::jsonb))
$$;

create or replace function private.admin_guide_businesses()
returns jsonb language plpgsql stable security definer set search_path = '' as $$
begin
  if private.requesting_uid() is null or not public.is_admin() then raise exception 'not_admin' using errcode = '42501'; end if;
  return jsonb_build_object('businesses', coalesce((select jsonb_agg(to_jsonb(r)) from (
    select id, name, category, description, address, locality, latitude, longitude, contact_name, phone,
      show_phone, email, social_url, instagram_url, tiktok_url, interest, status, featured, admin_note, created_at, updated_at
    from private.guide_businesses
    order by case status when 'new' then 0 when 'contacted' then 1 when 'published' then 2 else 3 end, created_at desc
    limit 500) r), '[]'::jsonb));
end $$;

create or replace function private.admin_update_guide_business(p_id uuid, p_patch jsonb)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare v_row private.guide_businesses;
begin
  if private.requesting_uid() is null or not public.is_admin() then raise exception 'not_admin' using errcode = '42501'; end if;
  if jsonb_typeof(p_patch) is distinct from 'object' then raise exception 'invalid_guide_business' using errcode = '22023'; end if;
  select * into v_row from private.guide_businesses where id = p_id for update;
  if not found then raise exception 'guide_business_not_found' using errcode = '22023'; end if;
  if p_patch ? 'name' then v_row.name := private.guide_clean(p_patch->>'name', 120); end if;
  if p_patch ? 'category' then v_row.category := p_patch->>'category'; end if;
  if p_patch ? 'description' then v_row.description := coalesce(private.guide_clean(p_patch->>'description', 500), ''); end if;
  if p_patch ? 'address' then v_row.address := coalesce(private.guide_clean(p_patch->>'address', 240), ''); end if;
  if p_patch ? 'locality' then
    v_row.locality := private.guide_clean(p_patch->>'locality', 80);
    if v_row.locality is null or length(v_row.locality) < 2 then raise exception 'invalid_guide_business' using errcode = '22023'; end if;
  end if;
  if p_patch ? 'contact_name' then
    v_row.contact_name := private.guide_clean(p_patch->>'contact_name', 120);
    if v_row.contact_name is null or length(v_row.contact_name) < 2 then raise exception 'guide_contact_invalid' using errcode = '22023'; end if;
  end if;
  if p_patch ? 'phone' then
    v_row.phone := regexp_replace(coalesce(p_patch->>'phone',''), '[\s()-]', '', 'g');
    if v_row.phone !~ '^\+?[0-9]{6,15}$' then raise exception 'guide_phone_invalid' using errcode = '22023'; end if;
  end if;
  -- Email and links are optional: null or empty removes them.
  if p_patch ? 'email' then
    v_row.email := lower(private.guide_clean(p_patch->>'email', 255));
    if v_row.email is not null and (length(v_row.email) > 254 or v_row.email !~ '^[a-z0-9.!#$%&''*+/=?^_`{|}~-]+@[a-z0-9]([a-z0-9-]*[a-z0-9])?(\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+$') then
      raise exception 'guide_email_invalid' using errcode = '22023';
    end if;
  end if;
  if p_patch ? 'social_url' then
    v_row.social_url := private.guide_clean(p_patch->>'social_url', 301);
    if v_row.social_url is not null and (length(v_row.social_url) > 300 or v_row.social_url !~ '^https://[^[:space:]]+$') then
      raise exception 'guide_link_invalid' using errcode = '22023';
    end if;
  end if;
  if p_patch ? 'instagram_url' then
    v_row.instagram_url := private.guide_clean(p_patch->>'instagram_url', 301);
    if v_row.instagram_url is not null and (length(v_row.instagram_url) > 300 or v_row.instagram_url !~ '^https://([a-z0-9-]+\.)*instagram\.com/[^[:space:]]+$') then
      raise exception 'guide_instagram_invalid' using errcode = '22023';
    end if;
  end if;
  if p_patch ? 'tiktok_url' then
    v_row.tiktok_url := private.guide_clean(p_patch->>'tiktok_url', 301);
    if v_row.tiktok_url is not null and (length(v_row.tiktok_url) > 300 or v_row.tiktok_url !~ '^https://([a-z0-9-]+\.)*tiktok\.com/[^[:space:]]+$') then
      raise exception 'guide_tiktok_invalid' using errcode = '22023';
    end if;
  end if;
  if p_patch ? 'interest' then
    v_row.interest := p_patch->>'interest';
    if v_row.interest is null then raise exception 'invalid_guide_business' using errcode = '22023'; end if;
  end if;
  if p_patch ? 'status' then v_row.status := p_patch->>'status'; end if;
  if p_patch ? 'featured' then
    if jsonb_typeof(p_patch->'featured') <> 'boolean' then raise exception 'invalid_guide_business' using errcode = '22023'; end if;
    v_row.featured := (p_patch->>'featured')::boolean;
  end if;
  if p_patch ? 'show_phone' then
    if jsonb_typeof(p_patch->'show_phone') <> 'boolean' then raise exception 'invalid_guide_business' using errcode = '22023'; end if;
    v_row.show_phone := (p_patch->>'show_phone')::boolean;
  end if;
  if p_patch ? 'admin_note' then v_row.admin_note := coalesce(private.guide_clean(p_patch->>'admin_note', 500), ''); end if;
  if p_patch ? 'latitude' or p_patch ? 'longitude' then
    if jsonb_typeof(p_patch->'latitude') = 'null' and jsonb_typeof(p_patch->'longitude') = 'null' then
      v_row.latitude := null; v_row.longitude := null;
    elsif jsonb_typeof(p_patch->'latitude') = 'number' and jsonb_typeof(p_patch->'longitude') = 'number' then
      v_row.latitude := (p_patch->>'latitude')::double precision; v_row.longitude := (p_patch->>'longitude')::double precision;
      if v_row.latitude not between -18.5 and 0.1 or v_row.longitude not between -81.5 and -68.5 then
        raise exception 'guide_point_outside_peru' using errcode = '22023';
      end if;
    else raise exception 'invalid_guide_business' using errcode = '22023'; end if;
  end if;
  if v_row.name is null or length(v_row.name) < 2 then raise exception 'invalid_guide_business' using errcode = '22023'; end if;
  if v_row.status = 'published' and v_row.latitude is null then
    raise exception 'guide_point_required' using errcode = '22023';
  end if;
  -- Check constraints validate category, interest and status.
  update private.guide_businesses set name = v_row.name, category = v_row.category, description = v_row.description,
    address = v_row.address, status = v_row.status, featured = v_row.featured, show_phone = v_row.show_phone,
    admin_note = v_row.admin_note, latitude = v_row.latitude, longitude = v_row.longitude,
    locality = v_row.locality, contact_name = v_row.contact_name, phone = v_row.phone, email = v_row.email,
    social_url = v_row.social_url, instagram_url = v_row.instagram_url, tiktok_url = v_row.tiktok_url, interest = v_row.interest,
    updated_at = now(), reviewed_by = private.requesting_uid()
  where id = p_id;
  return jsonb_build_object('saved', true);
end $$;
