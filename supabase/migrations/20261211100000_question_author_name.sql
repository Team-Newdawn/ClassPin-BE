-- 참여자 닉네임: 질문에 선택 입력 닉네임(1~20자)을 저장하고 목록에 돌려준다. null이면 익명이다.
alter table public.questions
  add column author_name text
  constraint questions_author_name_check check (char_length(author_name) between 1 and 20);

-- 참여자는 INSERT 때만 닉네임을 쓸 수 있다. UPDATE 권한은 주지 않는다(제출 뒤 이름 변경 금지).
grant insert (author_name) on public.questions to authenticated;

-- 인자가 늘어나므로 옛 8인자 함수를 지운다. 남겨 두면 PostgREST가 두 함수 중 하나를 고르지 못한다(PGRST203).
drop function public.ohpin_submit_point_question(uuid, uuid, uuid, double precision, double precision, text, text, text);

-- target_author_name 기본값 null: 옛 백엔드가 인자 8개로 불러도 동작하므로 DB를 먼저 배포할 수 있다.
create function public.ohpin_submit_point_question(
  target_id uuid, target_lecture_id uuid, target_slide_id uuid,
  target_x double precision, target_y double precision,
  target_category text, target_marker text, target_text text,
  target_author_name text default null
)
returns uuid
language plpgsql
set search_path to ''
as $function$
declare
  course uuid;
  version uuid;
  region uuid := gen_random_uuid();
  author text := nullif(btrim(target_author_name), '');
begin
  if not (select private.is_participant()) then
    raise exception 'Participant access required' using errcode = '42501';
  end if;
  if target_x is null or target_y is null or not (target_x between 0 and 1) or not (target_y between 0 and 1) then
    raise exception 'Invalid point coordinates' using errcode = '22023';
  end if;
  select m.course_id,s.material_version_id into course,version
  from public.slides s join public.material_versions mv on mv.id=s.material_version_id
  join public.materials m on m.id=mv.material_id join public.lectures l on l.id=m.lecture_id
  where s.id=target_slide_id and l.id=target_lecture_id and l.status='live' and l.presentation_interactions;
  if not found then raise exception 'Live slide unavailable' using errcode = '42501'; end if;
  insert into public.region_anchors(id,slide_id,material_version_id,kind,coords,created_by)
  values(region,target_slide_id,version,'point',jsonb_build_object('x',target_x,'y',target_y),'user');
  insert into public.questions(id,course_id,lecture_id,slide_id,region_id,author_id,is_anonymous,author_name,category,marker,raw_text,status,occurred_in)
  values(target_id,course,target_lecture_id,target_slide_id,region,(select auth.uid()),author is null,author,target_category,target_marker,btrim(target_text),'unanswered','live');
  return target_id;
end;
$function$;

revoke all on function public.ohpin_submit_point_question(uuid, uuid, uuid, double precision, double precision, text, text, text, text) from public, anon, authenticated;
grant execute on function public.ohpin_submit_point_question(uuid, uuid, uuid, double precision, double precision, text, text, text, text) to authenticated;

-- 참여자 질문 목록에 author_name을 더한다. 직전 정의에서 'author_name' 한 줄만 추가했다.
create or replace function private.find_lecture_questions(target_lecture_id uuid)
 RETURNS jsonb
 LANGUAGE sql
 STABLE SECURITY DEFINER
 SET search_path TO ''
AS $$
  select coalesce(jsonb_agg(jsonb_build_object(
    'id', question.id,
    'lecture_id', question.lecture_id,
    'slide_id', question.slide_id,
    'category', question.category,
    'marker', question.marker,
    'raw_text', question.raw_text,
    'status', question.status,
    'reaction_count', question.reaction_count,
    'reacted_by_me', exists (
      select 1
      from public.question_reactions as reaction
      where reaction.question_id = question.id
        and reaction.reactor_id = (select auth.uid())
    ),
    'is_mine', question.author_id = (select auth.uid()),
    'author_name', question.author_name,
    'created_at', question.created_at,
    'region_anchors', case when anchor.id is null then null else jsonb_build_object(
      'kind', anchor.kind,
      'coords', anchor.coords
    ) end,
    'answers', coalesce((
      select jsonb_agg(jsonb_build_object(
        'body', answer.body,
        'created_at', answer.created_at
      ) order by answer.created_at)
      from public.answers as answer
      where answer.question_id = question.id
        and answer.visibility in ('participants', 'public')
    ), '[]'::jsonb)
  ) order by question.created_at desc), '[]'::jsonb)
  from public.questions as question
  left join public.region_anchors as anchor on anchor.id = question.region_id
  where (select auth.uid()) is not null
    and (select private.is_participant())
    and question.lecture_id = target_lecture_id
    and question.status <> 'archived'::public.question_status
    and exists (
      select 1
      from public.lectures as lecture
      where lecture.id = question.lecture_id
        and lecture.status = 'live'::public.lecture_status
    );
$$;
