begin;

select plan(25);

-- 11…01 출시 전 강사, 11…02~04 출시 후 강사, 21…05 익명 수강생
insert into auth.users (
  instance_id, id, aud, role, email, encrypted_password, email_confirmed_at,
  raw_app_meta_data, raw_user_meta_data, created_at, updated_at, is_anonymous
) values
  ('00000000-0000-0000-0000-000000000000', '11000000-0000-0000-0000-000000000001', 'authenticated', 'authenticated', 'onboarding-old@test.local', '', now(), '{"provider":"google","providers":["google"]}', '{}', now(), now(), false),
  ('00000000-0000-0000-0000-000000000000', '11000000-0000-0000-0000-000000000002', 'authenticated', 'authenticated', 'onboarding-a@test.local', '', now(), '{"provider":"google","providers":["google"]}', '{}', now(), now(), false),
  ('00000000-0000-0000-0000-000000000000', '11000000-0000-0000-0000-000000000003', 'authenticated', 'authenticated', 'onboarding-b@test.local', '', now(), '{"provider":"google","providers":["google"]}', '{}', now(), now(), false),
  ('00000000-0000-0000-0000-000000000000', '11000000-0000-0000-0000-000000000004', 'authenticated', 'authenticated', 'onboarding-c@test.local', '', now(), '{"provider":"google","providers":["google"]}', '{}', now(), now(), false),
  ('00000000-0000-0000-0000-000000000000', '21000000-0000-0000-0000-000000000005', 'authenticated', 'authenticated', null, '', now(), '{"provider":"anonymous","providers":["anonymous"]}', '{}', now(), now(), true);

update private.onboarding_launch set launched_at = now() - interval '1 day';
update public.profiles set created_at = now() - interval '2 days' where id = '11000000-0000-0000-0000-000000000001';

create function pg_temp.act_as(target uuid) returns void language sql as $$
  select set_config('request.jwt.claim.sub', target::text, true), set_config('request.jwt.claim.role', 'authenticated', true);
$$;

set local role authenticated;

-- 출시 전 강사: 응답이 없어도 대상 아님, 직접 제출해도 행이 생기지 않음
select pg_temp.act_as('11000000-0000-0000-0000-000000000001');
select is(public.ohpin_onboarding_status(), 'not_required', 'pre-launch instructor is not required');
select is(public.ohpin_finish_onboarding('{professor}', '{}', null, null, '{}', 'completed'), 'not_required', 'pre-launch instructor submission is refused');

-- 신규 강사 A: 최초 조회 required → 복수 선택 제출 → 재조회 finished
select pg_temp.act_as('11000000-0000-0000-0000-000000000002');
select is(public.ohpin_onboarding_status(), 'required', 'new instructor is required on first lookup');
select is(
  public.ohpin_finish_onboarding('{professor,speaker}', '{online_lecture,meeting_workshop}', 'count', 40, '{}', 'completed'),
  'finished', 'new instructor finishes with multiple choices');
select is(public.ohpin_onboarding_status(), 'finished', 'status is finished right after submission');
select is(
  (select row(session_roles, usage_purposes, session_size_kind, session_size_count, difficulties, finish_reason)::text
     from public.user_onboarding where user_id = '11000000-0000-0000-0000-000000000002'),
  row('{professor,speaker}'::text[], '{online_lecture,meeting_workshop}'::text[], 'count', 40, '{}'::text[], 'completed')::text,
  'multiple choices and the headcount are stored as codes');

-- 재시도·다른 탭: 두 번째 제출은 finished를 돌려주지만 첫 답변과 종료 시각을 유지
reset role;
update public.user_onboarding set finished_at = now() - interval '5 minutes' where user_id = '11000000-0000-0000-0000-000000000002';
set local role authenticated;
select pg_temp.act_as('11000000-0000-0000-0000-000000000002');
select is(public.ohpin_finish_onboarding('{other}', '{webinar}', 'undecided', null, '{none}', 'started_early'), 'finished', 'duplicate submission still reports finished');
select is(
  (select row(session_roles, finish_reason, finished_at)::text from public.user_onboarding where user_id = '11000000-0000-0000-0000-000000000002'),
  row('{professor,speaker}'::text[], 'completed', now() - interval '5 minutes')::text,
  'the first successful answers and finish time are kept');

-- 신규 강사 B: 모든 문항을 건너뛰고 바로 시작
select pg_temp.act_as('11000000-0000-0000-0000-000000000003');
select is(public.ohpin_finish_onboarding('{}', '{}', null, null, '{}', 'started_early'), 'finished', 'instructor can start with every question skipped');
select is(
  (select row(session_roles, usage_purposes, session_size_kind, session_size_count, difficulties, finish_reason)::text
     from public.user_onboarding where user_id = '11000000-0000-0000-0000-000000000003'),
  row('{}'::text[], '{}'::text[], null::text, null::integer, '{}'::text[], 'started_early')::text,
  'skipped answers stay empty, distinct from explicit answers');

-- 신규 강사 C: 중간에 바로 시작. '미정'·'어려운 점 없음'은 명시 응답으로 남는다
select pg_temp.act_as('11000000-0000-0000-0000-000000000004');
select throws_ok($$select public.ohpin_finish_onboarding('{dean}', '{}', null, null, '{}', 'completed')$$, '23514', null, 'unknown role code is rejected');
select throws_ok($$select public.ohpin_finish_onboarding('{}', '{webinar,webinar}', null, null, '{}', 'completed')$$, '23514', null, 'duplicate choice is rejected');
select throws_ok($$select public.ohpin_finish_onboarding('{}', '{}', 'count', 35, '{}', 'completed')$$, '23514', null, 'headcount off the 10-step grid is rejected');
select throws_ok($$select public.ohpin_finish_onboarding('{}', '{}', 'count', 300, '{}', 'completed')$$, '23514', null, 'headcount 300 must use at_least_300');
select throws_ok($$select public.ohpin_finish_onboarding('{}', '{}', 'undecided', 40, '{}', 'completed')$$, '23514', null, 'undecided with a number is rejected');
select throws_ok($$select public.ohpin_finish_onboarding('{}', '{}', null, null, '{none,other}', 'completed')$$, '23514', null, 'no difficulty cannot be combined with others');
select throws_ok($$select public.ohpin_finish_onboarding('{}', '{}', null, null, '{}', 'closed')$$, '23514', null, 'unknown finish reason is rejected');
select is(public.ohpin_onboarding_status(), 'required', 'rejected submissions leave the instructor required');
select is(public.ohpin_finish_onboarding('{team_leader}', '{}', 'undecided', null, '{none}', 'started_early'), 'finished', 'instructor can start early mid-survey');
select is(
  (select row(session_size_kind, session_size_count, difficulties)::text from public.user_onboarding where user_id = '11000000-0000-0000-0000-000000000004'),
  row('undecided', null::integer, '{none}'::text[])::text,
  'undecided and no-difficulty are stored as explicit answers');

-- 본인 행만 보이고, 테이블 직접 쓰기는 막힌다
select is((select count(*)::integer from public.user_onboarding), 1, 'instructors see only their own answers');
select throws_ok(
  $$insert into public.user_onboarding (user_id, session_roles, usage_purposes, difficulties, finish_reason)
    values ('11000000-0000-0000-0000-000000000001', '{}', '{}', '{}', 'completed')$$,
  '42501', null, 'direct writes are blocked');

-- 익명 수강생은 조회·제출 모두 거부
select pg_temp.act_as('21000000-0000-0000-0000-000000000005');
select throws_ok($$select public.ohpin_onboarding_status()$$, '42501', null, 'anonymous participant cannot read onboarding status');
select throws_ok($$select public.ohpin_finish_onboarding('{}', '{}', null, null, '{}', 'completed')$$, '42501', null, 'anonymous participant cannot submit onboarding');

reset role;
select is((select count(*)::integer from public.user_onboarding where user_id = '11000000-0000-0000-0000-000000000001'), 0, 'pre-launch instructor has no stored row');

select * from finish();

rollback;
