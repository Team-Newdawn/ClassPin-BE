begin;
select plan(2);

-- Storage 삭제 API는 SELECT로 보이는 행만 지운다. 이 정책이 없으면 슬라이드 이미지 삭제가 조용히 아무것도 안 한다.
select ok(exists(
  select 1 from pg_policies where schemaname = 'storage' and tablename = 'objects'
    and policyname = 'owners read rendered slides' and cmd = 'SELECT'
), 'owners can see their rendered slides so deletes reach them');

insert into auth.users (instance_id, id, aud, role, email, encrypted_password, email_confirmed_at, raw_app_meta_data, raw_user_meta_data, created_at, updated_at, is_anonymous)
values
  ('00000000-0000-0000-0000-000000000000', 'a0000000-0000-0000-0000-00000000000a', 'authenticated', 'authenticated', 'orphan-owner@test.local', '', now(), '{"provider":"email","providers":["email"]}', '{}', now(), now(), false),
  ('00000000-0000-0000-0000-000000000000', 'b0000000-0000-0000-0000-00000000000b', 'authenticated', 'authenticated', 'other@test.local', '', now(), '{"provider":"email","providers":["email"]}', '{}', now(), now(), false);

insert into public.courses (id, owner_id, title) values ('c0000000-0000-0000-0000-00000000000c', 'a0000000-0000-0000-0000-00000000000a', 'Orphan fixture');
insert into public.lectures (id, course_id, title, join_code) values ('d0000000-0000-0000-0000-00000000000d', 'c0000000-0000-0000-0000-00000000000c', 'Orphan fixture', 'ORPHAN1');
insert into public.materials (id, course_id, lecture_id, type, file_name) values ('e0000000-0000-0000-0000-00000000000e', 'c0000000-0000-0000-0000-00000000000c', 'd0000000-0000-0000-0000-00000000000d', 'pdf', 'deck.pdf');
insert into public.material_versions (id, material_id, source_path) values ('f0000000-0000-0000-0000-00000000000f', 'e0000000-0000-0000-0000-00000000000e', 'a0000000-0000-0000-0000-00000000000a/live/source.pdf');
insert into public.slides (id, material_version_id, page_index, image_path) values ('f1000000-0000-0000-0000-00000000000f', 'f0000000-0000-0000-0000-00000000000f', 0, 'a0000000-0000-0000-0000-00000000000a/render/used.jpg');

insert into storage.objects (bucket_id, name, created_at) values
  ('lecture-slides',   'a0000000-0000-0000-0000-00000000000a/render/used.jpg',      now() - interval '3 days'), -- 쓰는 슬라이드
  ('lecture-slides',   'a0000000-0000-0000-0000-00000000000a/render/abandoned.jpg', now() - interval '3 days'), -- 지울 것
  ('lecture-slides',   'a0000000-0000-0000-0000-00000000000a/render/fresh.jpg',     now() - interval '1 hour'), -- 변환 중일 수 있음
  ('course-materials', 'a0000000-0000-0000-0000-00000000000a/live/source.pdf',      now() - interval '3 days'), -- 쓰는 원본
  ('course-materials', 'a0000000-0000-0000-0000-00000000000a/live/pages/1.jpg',     now() - interval '3 days'), -- 쓰는 원본 옆 페이지
  ('course-materials', 'a0000000-0000-0000-0000-00000000000a/gone/source.pptx',     now() - interval '3 days'), -- 지울 것
  ('course-materials', 'a0000000-0000-0000-0000-00000000000a/gone/pages/1.jpg',     now() - interval '3 days'), -- 지울 것
  ('lecture-slides',   'b0000000-0000-0000-0000-00000000000b/render/other.jpg',     now() - interval '3 days'); -- 남의 파일

-- auth.uid()는 claim만 읽는다. pgTAP은 authenticated 역할로 돌리면 자기 임시 테이블을 못 써서 역할은 바꾸지 않는다.
select set_config('request.jwt.claim.sub', 'a0000000-0000-0000-0000-00000000000a', true);

select results_eq(
  $$select bucket || ':' || object_path from public.ohpin_storage_orphans() order by 1$$,
  $$values
    ('course-materials:a0000000-0000-0000-0000-00000000000a/gone/pages/1.jpg'),
    ('course-materials:a0000000-0000-0000-0000-00000000000a/gone/source.pptx'),
    ('lecture-slides:a0000000-0000-0000-0000-00000000000a/render/abandoned.jpg')$$,
  'only the caller''s day-old unreferenced files are orphans'
);

select * from finish();
rollback;
