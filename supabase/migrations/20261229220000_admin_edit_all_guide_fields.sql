-- Admins can fix everything a business sent to the guide: a wrong Facebook link, phone, contact, email, district
-- or interest. Same rules as the web form. Older app versions keep working: they simply do not send the new keys.
-- "create or replace" keeps the existing grants.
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
  -- Email and link are optional: null or empty removes them.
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
    social_url = v_row.social_url, interest = v_row.interest,
    updated_at = now(), reviewed_by = private.requesting_uid()
  where id = p_id;
  return jsonb_build_object('saved', true);
end $$;
