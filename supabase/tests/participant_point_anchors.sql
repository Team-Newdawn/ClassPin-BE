begin;

select plan(10);

insert into auth.users (
  instance_id, id, aud, role, email, encrypted_password, email_confirmed_at,
  raw_app_meta_data, raw_user_meta_data, created_at, updated_at, is_anonymous
) values
  ('00000000-0000-0000-0000-000000000000', '12000000-0000-0000-0000-000000000001', 'authenticated', 'authenticated', 'point-owner@test.local', '', now(), '{"provider":"email","providers":["email"]}', '{}', now(), now(), false),
  ('00000000-0000-0000-0000-000000000000', '22000000-0000-0000-0000-000000000002', 'authenticated', 'authenticated', null, '', now(), '{"provider":"anonymous","providers":["anonymous"]}', '{}', now(), now(), true);

insert into public.courses (id, owner_id, title)
values ('42000000-0000-0000-0000-000000000004', '12000000-0000-0000-0000-000000000001', 'Point anchor fixture');

insert into public.lectures (id, course_id, title, join_code, status)
values ('52000000-0000-0000-0000-000000000005', '42000000-0000-0000-0000-000000000004', 'Point anchor fixture', 'POINT1', 'live');

insert into public.materials (id, course_id, lecture_id, type, file_name)
values ('62000000-0000-0000-0000-000000000006', '42000000-0000-0000-0000-000000000004', '52000000-0000-0000-0000-000000000005', 'pdf', 'fixture.pdf');

insert into public.material_versions (id, material_id, source_path)
values ('72000000-0000-0000-0000-000000000007', '62000000-0000-0000-0000-000000000006', 'fixture.pdf');

insert into public.slides (id, material_version_id, page_index, image_path)
values ('82000000-0000-0000-0000-000000000008', '72000000-0000-0000-0000-000000000007', 0, 'fixture.jpg');

insert into public.region_anchors (id, slide_id, material_version_id, kind, coords, created_by)
values (
  '92000000-0000-0000-0000-000000000009',
  '82000000-0000-0000-0000-000000000008',
  '72000000-0000-0000-0000-000000000007',
  'path',
  '{"x":0.1,"y":0.1,"points":[[0.1,0.1],[0.2,0.2]]}',
  'user'
);

set local role authenticated;
select set_config('request.jwt.claim.sub', '22000000-0000-0000-0000-000000000002', true);
select set_config('request.jwt.claim.role', 'authenticated', true);

select lives_ok(
  $$insert into public.region_anchors (id, slide_id, material_version_id, kind, coords, created_by)
    values ('92000000-0000-0000-0000-000000000010', '82000000-0000-0000-0000-000000000008', '72000000-0000-0000-0000-000000000007', 'point', '{"x":0.4,"y":0.6}', 'user')$$,
  'participant can create a point anchor in a live lecture'
);

select throws_ok(
  $$insert into public.region_anchors (id, slide_id, material_version_id, kind, coords, created_by)
    values ('92000000-0000-0000-0000-000000000011', '82000000-0000-0000-0000-000000000008', '72000000-0000-0000-0000-000000000007', 'path', '{"x":0.3,"y":0.3,"points":[[0.3,0.3],[0.5,0.5]]}', 'user')$$,
  '42501',
  'new row violates row-level security policy for table "region_anchors"',
  'participant cannot create a path anchor'
);

-- Nickname: optional, trimmed, 1-20 chars, insert-only.
select is(
  public.ohpin_submit_point_question('a2000000-0000-0000-0000-000000000001', '52000000-0000-0000-0000-000000000005', '82000000-0000-0000-0000-000000000008', 0.1, 0.1, 'concept', 'pin', 'named', '  민찬  '),
  'a2000000-0000-0000-0000-000000000001'::uuid,
  'participant can submit a question with a nickname'
);
select lives_ok(
  $$select public.ohpin_submit_point_question('a2000000-0000-0000-0000-000000000002', '52000000-0000-0000-0000-000000000005', '82000000-0000-0000-0000-000000000008', 0.2, 0.2, 'concept', 'pin', 'legacy')$$,
  'legacy eight-argument call still works'
);
select lives_ok(
  $$select public.ohpin_submit_point_question('a2000000-0000-0000-0000-000000000003', '52000000-0000-0000-0000-000000000005', '82000000-0000-0000-0000-000000000008', 0.3, 0.3, 'concept', 'pin', 'blank', '   ');
    select public.ohpin_submit_point_question('a2000000-0000-0000-0000-000000000004', '52000000-0000-0000-0000-000000000005', '82000000-0000-0000-0000-000000000008', 0.4, 0.4, 'concept', 'pin', 'twenty', repeat('가', 20))$$,
  'blank and twenty-character nicknames are accepted'
);
select throws_ok(
  $$select public.ohpin_submit_point_question('a2000000-0000-0000-0000-000000000005', '52000000-0000-0000-0000-000000000005', '82000000-0000-0000-0000-000000000008', 0.5, 0.5, 'concept', 'pin', 'too long', repeat('가', 21))$$,
  '23514',
  null,
  'twenty-one-character nickname is rejected'
);
select is(
  (select q->>'author_name' from jsonb_array_elements(public.find_lecture_questions('52000000-0000-0000-0000-000000000005')) q where q->>'id' = 'a2000000-0000-0000-0000-000000000001'),
  '민찬',
  'participant question list returns author_name'
);
select throws_ok(
  $$update public.questions set author_name = 'renamed' where id = 'a2000000-0000-0000-0000-000000000001'$$,
  '42501',
  null,
  'participant cannot rename a submitted question'
);

reset role;

select results_eq(
  $$select id::text, author_name, is_anonymous from public.questions where id::text like 'a2000000-%' order by id$$,
  $$values ('a2000000-0000-0000-0000-000000000001', '민찬', false),
           ('a2000000-0000-0000-0000-000000000002', null, true),
           ('a2000000-0000-0000-0000-000000000003', null, true),
           ('a2000000-0000-0000-0000-000000000004', repeat('가', 20), false)$$,
  'nicknames are trimmed and blank or missing names stay anonymous'
);

select ok(
  exists (select 1 from public.region_anchors where id = '92000000-0000-0000-0000-000000000009'),
  'historical path anchors remain stored'
);

select * from finish();

rollback;
