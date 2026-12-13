-- profiles is retained until Auth deletes the user. A failed attempt releases its
-- lease, never the write barrier. Auth's profile sync only changes identity fields.
alter table public.profiles
  add column withdrawal_started_at timestamptz,
  add column withdrawal_lease uuid,
  add column withdrawal_until timestamptz;
revoke insert, update, delete on public.profiles from anon, authenticated;

create function private.ohpin_active_user() returns boolean
language sql stable security definer set search_path = '' as $$
  select exists(select from public.profiles where id = (select auth.uid())
                and withdrawal_started_at is null);
$$;
revoke all on function private.ohpin_active_user() from public, anon;
grant execute on function private.ohpin_active_user() to authenticated;

-- Keep own profile readable for authenticated retries. Apply to the application
-- tables present in either the backend-only or the combined FE/BE schema.
do $$
declare t text;
begin
  foreach t in array array[
    'courses','session_folders','lectures','materials','material_versions','slides',
    'slide_instructor_notes','region_anchors','questions','answers','question_reactions',
    'course_brain_memory','platform_experience_responses','storage_cleanup_jobs',
    'user_onboarding','lecture_remotes','lecture_audience_records','lecture_question_groups',
    'deleted_lecture_analysis_results','instructor_reports','ai_insight_reports','material_analyses'
  ] loop
    if to_regclass('public.' || t) is not null then
      execute format('create policy withdrawal_active on public.%I as restrictive to authenticated
        using ((select private.ohpin_active_user())) with check ((select private.ohpin_active_user()))', t);
    end if;
  end loop;
end $$;

-- Synchronize writes with the claim, including worker writes that bypass RLS.
create function private.ohpin_writable(owner_uuid uuid) returns boolean
language plpgsql security definer set search_path = '' as $$
begin
  perform 1 from public.profiles where id = owner_uuid and withdrawal_started_at is null for share;
  return found;
end $$;
revoke all on function private.ohpin_writable(uuid) from public, anon, authenticated;

create function private.ohpin_check_write() returns trigger
language plpgsql security definer set search_path = '' as $$
declare owner_uuid uuid;
begin
  if tg_argv[0] = 'user_id' then
    owner_uuid := new.user_id;
  elsif tg_argv[0] = 'author_id' then
    owner_uuid := new.author_id;
    if owner_uuid is null then return new; end if;
  else
    owner_uuid := new.owner_id;
  end if;
  if not private.ohpin_writable(owner_uuid) then
    raise exception 'Account unavailable' using errcode = '42501';
  end if;
  return new;
end $$;
revoke all on function private.ohpin_check_write() from public, anon, authenticated;

-- These author FKs use SET NULL. Do not allow late writes to survive anonymized.
create trigger withdrawal_write before insert or update of author_id on public.questions
  for each row execute function private.ohpin_check_write('author_id');
create trigger withdrawal_write before insert or update of author_id on public.platform_experience_responses
  for each row execute function private.ohpin_check_write('author_id');

do $$
declare t text;
begin
  foreach t in array array['courses','session_folders','ai_insight_reports','instructor_reports',
    'material_analyses','lecture_audience_records','lecture_question_groups',
    'deleted_lecture_analysis_results','user_onboarding'] loop
    if to_regclass('public.' || t) is not null then
      -- FK SET NULL can update folder/lecture links during the course cascade.
      -- Only ownership changes need this trigger there. RLS covers other edits.
      execute format('create trigger withdrawal_write before insert or update %s on public.%I
        for each row execute function private.ohpin_check_write(%L)',
        case when t in ('courses','session_folders') then 'of owner_id' else '' end, t,
        case when t='user_onboarding' then 'user_id' else 'owner_id' end);
    end if;
  end loop;
end $$;

create function private.ohpin_upload_allowed() returns boolean
language sql security definer set search_path = '' as $$
  select private.ohpin_writable((select auth.uid()));
$$;
revoke all on function private.ohpin_upload_allowed() from public, anon;
grant execute on function private.ohpin_upload_allowed() to authenticated;
-- Pending users may still list their own files so Storage DELETE can use caller RLS.
create policy withdrawal_read on storage.objects as restrictive for select to authenticated
  using ((select private.ohpin_active_user()) or
         (starts_with(name,(select auth.uid())::text || '/') and
          exists(select from public.profiles where id=(select auth.uid()))));
create policy withdrawal_upload on storage.objects as restrictive for insert to authenticated
  with check ((select private.ohpin_upload_allowed()));
create policy withdrawal_replace on storage.objects as restrictive for update to authenticated
  using ((select private.ohpin_upload_allowed())) with check ((select private.ohpin_upload_allowed()));

-- Only the backend can drive the state machine. No client-supplied object keys.
create function private.ohpin_withdrawal(target uuid, lease uuid, action text)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare
  account public.profiles;
  batch jsonb;
  prefix text := target::text || '/';
begin
  if target is null or lease is null then raise exception 'Invalid withdrawal'; end if;
  if action = 'verify' then
    return jsonb_build_object('complete',
      not exists(select from auth.users where id=target)
      and not exists(select from auth.sessions where user_id=target)
      and not exists(select from auth.identities where user_id=target)
      and not exists(select from public.profiles where id=target)
      and not exists(select from public.courses where owner_id=target)
      and not exists(select from public.session_folders where owner_id=target)
      and not exists(select from public.user_onboarding where user_id=target)
      and not exists(select from public.questions where author_id=target)
      and not exists(select from public.platform_experience_responses where author_id=target)
      and not exists(select from public.storage_cleanup_jobs where owner_id=target)
      and not exists(select from storage.objects where owner_id=target::text
        or (bucket_id in ('course-materials','lecture-slides') and starts_with(name,prefix))));
  end if;

  select * into account from public.profiles where id=target for update;
  if not found or account.role is distinct from 'admin' then return '{"status":"denied"}'; end if;

  if action = 'claim' then
    if not exists(select from auth.users where id=target and is_anonymous is false) then
      return '{"status":"denied"}';
    end if;
    if account.withdrawal_until > clock_timestamp() then return '{"status":"busy"}'; end if;
    -- Never delete another user's object or silently abandon an unexpected bucket.
    if exists(select from storage.objects where
        (owner_id=target::text and (bucket_id not in ('course-materials','lecture-slides')
                                   or not starts_with(name,prefix)))
        or (bucket_id in ('course-materials','lecture-slides') and starts_with(name,prefix)
            and owner_id is not null and owner_id<>target::text)) then
      return '{"status":"conflict"}';
    end if;
    update public.profiles set withdrawal_started_at=coalesce(withdrawal_started_at,now()),
      withdrawal_lease=lease, withdrawal_until=clock_timestamp()+interval '3 minutes'
      where id=target;
    return '{"status":"claimed"}';
  end if;

  if account.withdrawal_lease is distinct from lease then return '{"status":"busy"}'; end if;
  if action = 'release' then
    update public.profiles set withdrawal_lease=null, withdrawal_until=null where id=target;
    return '{"status":"released"}';
  end if;
  if action <> 'next' or action is null then raise exception 'Invalid withdrawal step'; end if;
  update public.profiles set withdrawal_until=clock_timestamp()+interval '3 minutes' where id=target;

  -- Drain the first remaining page. Offsets would skip objects as rows disappear.
  select jsonb_agg(b) into batch from (
    select bucket_id, name from storage.objects
    where bucket_id in ('course-materials','lecture-slides') and starts_with(name,prefix)
      and (owner_id=target::text or owner_id is null)
    order by bucket_id, name limit 100
  ) b;
  if batch is not null then return jsonb_build_object('status','files','objects',batch); end if;
  if exists(select from storage.objects where owner_id=target::text
      or (bucket_id in ('course-materials','lecture-slides') and starts_with(name,prefix))) then
    return '{"status":"conflict"}';
  end if;

  -- Most dependent tables cascade from courses. Remove authored content in
  -- other courses explicitly before the two ON DELETE SET NULL relationships.
  delete from public.course_brain_memory where
    (chunk_type='question' and source_id in (select id from public.questions where author_id=target))
    or (chunk_type='answer' and source_id in (select a.id from public.answers a
      join public.questions q on a.question_id=q.id where a.author_id=target or q.author_id=target));
  delete from public.platform_experience_responses where author_id=target;
  delete from public.question_reactions where reactor_id=target;
  delete from public.answers where author_id=target;
  delete from public.questions where author_id=target;
  delete from public.courses where owner_id=target;
  delete from public.session_folders where owner_id=target;
  delete from public.user_onboarding where user_id=target;
  delete from public.storage_cleanup_jobs where owner_id=target;
  return '{"status":"ready"}';
end $$;

revoke all on function private.ohpin_withdrawal(uuid,uuid,text) from public,anon,authenticated;
grant usage on schema private to service_role;
grant execute on function private.ohpin_withdrawal(uuid,uuid,text) to service_role;
create function public.ohpin_withdrawal(target uuid, lease uuid, action text)
returns jsonb language sql security invoker set search_path = '' as $$
  select private.ohpin_withdrawal(target,lease,action);
$$;
revoke all on function public.ohpin_withdrawal(uuid,uuid,text) from public,anon,authenticated;
grant execute on function public.ohpin_withdrawal(uuid,uuid,text) to service_role;
