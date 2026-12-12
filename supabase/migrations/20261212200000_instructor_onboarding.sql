-- 신규 강사 온보딩 설문(4문항). 계정당 응답 한 건만 남기고, 먼저 성공한 제출이 이긴다.

-- 출시 기준 시각: 이 마이그레이션을 적용한 순간(UTC)으로 한 번 정해지고 DB에 남는다. BE 재배포와 무관하다.
-- 이 시각 이후 만들어진 OhPin 강사 계정(profiles.created_at)만 온보딩 대상이다.
-- 기준을 옮겨야 하면: update private.onboarding_launch set launched_at = '2026-12-15 00:00:00+00';
create table private.onboarding_launch (
  singleton boolean primary key default true check (singleton),
  launched_at timestamptz not null
);
insert into private.onboarding_launch (launched_at) values (now());

-- 복수 선택 값: 허용 코드만, 중복 없이. 빈 배열은 '건너뛰기'(무응답)다.
create function private.onboarding_choices_valid(choices text[], allowed text[])
returns boolean
language sql
immutable
set search_path to ''
as $$
  select choices <@ allowed
    and cardinality(choices) = (select count(distinct choice) from unnest(choices) as choice);
$$;

create table public.user_onboarding (
  user_id uuid primary key references public.profiles(id) on delete cascade,
  -- 1/4 설문 역할. 권한 필드 profiles.role과는 무관하다.
  session_roles text[] not null,
  -- 2/4 사용 목적
  usage_purposes text[] not null,
  -- 3/4 인원. 둘 다 null이면 건너뛰기, 'count'면 10~290의 10 단위.
  session_size_kind text,
  session_size_count integer,
  -- 4/4 어려운 점. 'none'(특별히 어려운 점 없음)은 단독 선택만 허용한다.
  difficulties text[] not null,
  finish_reason text not null,
  finished_at timestamptz not null default now(),
  constraint user_onboarding_session_roles_check check (private.onboarding_choices_valid(session_roles, array[
    'professor', 'corporate_trainer', 'speaker', 'lecturer', 'event_organizer', 'instructor', 'team_leader', 'other'])),
  constraint user_onboarding_usage_purposes_check check (private.onboarding_choices_valid(usage_purposes, array[
    'online_lecture', 'corporate_training', 'webinar', 'seminar_conference', 'meeting_workshop', 'product_briefing', 'other'])),
  constraint user_onboarding_session_size_check check (
    (session_size_kind is null and session_size_count is null)
    or (session_size_kind = 'count' and session_size_count between 10 and 290 and session_size_count % 10 = 0)
    or (session_size_kind in ('at_least_300', 'undecided') and session_size_count is null)),
  constraint user_onboarding_difficulties_check check (
    private.onboarding_choices_valid(difficulties, array[
      'low_engagement', 'question_overload', 'flow_interruption', 'audience_understanding',
      'post_session_sharing', 'access_guidance', 'none', 'other'])
    and (cardinality(difficulties) = 1 or not 'none' = any(difficulties))),
  constraint user_onboarding_finish_reason_check check (finish_reason in ('completed', 'started_early'))
);

-- 본인 응답만 읽는다. 쓰기는 아래 RPC로만 한다.
alter table public.user_onboarding enable row level security;
revoke all on public.user_onboarding from public, anon, authenticated;
grant select on public.user_onboarding to authenticated;
create policy "users view own onboarding" on public.user_onboarding for select to authenticated
using ((select auth.uid()) = user_id);

-- 매 호출마다 DB에서 판정한다(인증 필터의 프로필 캐시를 쓰지 않으므로 제출 직후에도 finished).
create function public.ohpin_onboarding_status()
returns text
language plpgsql
stable
security definer
set search_path to ''
as $$
declare
  me uuid := (select auth.uid());
begin
  if not (select private.is_admin()) then
    raise exception 'Instructor access required' using errcode = '42501';
  end if;
  return case
    when exists (select 1 from public.user_onboarding where user_id = me) then 'finished'
    when (select created_at from public.profiles where id = me)
      >= (select launched_at from private.onboarding_launch) then 'required'
    else 'not_required'
  end;
end;
$$;

-- 대상이 아니면 저장하지 않고 'not_required'. 이미 있으면(재시도·다른 탭) 그대로 두고 'finished'.
create function public.ohpin_finish_onboarding(
  target_session_roles text[],
  target_usage_purposes text[],
  target_session_size_kind text,
  target_session_size_count integer,
  target_difficulties text[],
  target_finish_reason text
)
returns text
language plpgsql
security definer
set search_path to ''
as $$
begin
  if public.ohpin_onboarding_status() = 'not_required' then
    return 'not_required';
  end if;
  insert into public.user_onboarding (
    user_id, session_roles, usage_purposes, session_size_kind, session_size_count, difficulties, finish_reason
  ) values (
    (select auth.uid()), target_session_roles, target_usage_purposes, target_session_size_kind,
    target_session_size_count, target_difficulties, target_finish_reason
  )
  on conflict (user_id) do nothing;
  return 'finished';
end;
$$;

revoke all on function public.ohpin_onboarding_status() from public, anon, authenticated;
grant execute on function public.ohpin_onboarding_status() to authenticated;
revoke all on function public.ohpin_finish_onboarding(text[], text[], text, integer, text[], text) from public, anon, authenticated;
grant execute on function public.ohpin_finish_onboarding(text[], text[], text, integer, text[], text) to authenticated;
