-- Storage 삭제 API는 SELECT 권한으로 보이는 행만 지운다. lecture-slides에는 SELECT 정책이 없어서
-- 슬라이드 삭제, 강의 삭제, 변환 실패 정리가 모두 이미지를 남기고 조용히 성공해 왔다.
-- 버킷이 공개라 읽기 범위는 넓어지지 않는다. 소유자가 자기 폴더를 지울 수 있게만 한다.
create policy "owners read rendered slides" on storage.objects for select to authenticated
using (bucket_id = 'lecture-slides' and (storage.foldername(name))[1] = (select auth.uid())::text);

-- 호출자 폴더에 있는 파일 중 하루가 지났고 DB가 가리키지 않는 것을 돌려준다. 백엔드가 Storage API로 지운다.
-- 업로드를 먼저 하고 자료를 나중에 저장하므로, 변환 뒤 취소하거나 탭을 닫으면 파일만 남는다.
-- lecture-slides: slides.image_path가 가리키는 파일만 쓴다.
-- course-materials: 원본 옆에 PDF 페이지 이미지(pages/*.jpg)가 있으므로 업로드 폴더 단위로 본다.
create or replace function public.ohpin_storage_orphans()
returns table(bucket text, object_path text)
language sql stable security definer set search_path to ''
as $$
  select o.bucket_id, o.name
  from storage.objects o
  where o.name like (select auth.uid())::text || '/%'
    and o.created_at < now() - interval '1 day'
    and case o.bucket_id
      when 'lecture-slides' then not exists (
        select 1 from public.slides s where s.image_path = o.name)
      when 'course-materials' then not exists (
        select 1 from public.material_versions v
        where split_part(v.source_path, '/', 1) = split_part(o.name, '/', 1)
          and split_part(v.source_path, '/', 2) = split_part(o.name, '/', 2))
      else false
    end
  order by o.created_at
  limit 500;
$$;

revoke all on function public.ohpin_storage_orphans() from public, anon, authenticated;
grant execute on function public.ohpin_storage_orphans() to authenticated;
