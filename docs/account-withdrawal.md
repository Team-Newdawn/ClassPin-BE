# 강사 회원탈퇴

## 프론트 연동

강사가 경고문을 읽고 삭제에 동의한 뒤 한 번만 호출한다. 브라우저에서는 기존 Next.js 프록시의
`DELETE /api/rest/me`를 통해 아래 요청을 보낸다. 프록시의 DELETE 전달과 타임아웃은 FE에서 별도로 검증한다.

```http
DELETE /api/me HTTP/1.1
Authorization: Bearer <Supabase access token>
```

본문과 쿼리는 없다. Supabase Auth에서 토큰을 다시 확인하고 해당 사용자의 프로필이
`admin`인지 확인한다. 추가 비밀번호나 최근 로그인 시간은 요구하지 않는다. 유효한 세션만으로
영구 삭제할 수 있으므로 공유 기기에서 이용한다면 재인증 절차 도입을 별도로 검토한다.
Google 계정 자체는 유지된다. 재가입하면 새 사용자 ID가 발급되며 이전 강의는 복구되지 않는다.

| 응답 | 화면 동작 |
|---|---|
| 204 (빈 본문) | 성공 안내 후 로컬 로그아웃, 인증 쿠키·토큰·사용자별 쿼리/영속 캐시·자료 미리보기·진행 중 업로드와 Realtime 구독 정리, 로그인 화면으로 이동 |
| 400 | 본문과 쿼리를 제거한다. 타인의 ID는 전달할 수 없다. |
| 401 | 토큰이 없거나 만료 또는 삭제됐다. 세션을 확인한다. 401만으로 삭제 성공을 표시하지 않는다. |
| 403 | 익명 참여자 또는 강사가 아닌 계정이다. 탈퇴를 제공하지 않는다. |
| 409 | `Withdrawal in progress`는 중복 요청이다. `Withdrawal pending`은 다른 API에서 반환하며 탈퇴 재시도 화면을 제공한다. `Storage ownership conflict`와 `Account unavailable`은 운영 확인이 필요하다. |
| 500, 503 또는 연결 끊김 | 완료 여부 미확인. 기존 세션으로 재시도하고 반복 실패 시 요청 ID로 운영 확인을 요청한다. |

오류는 기존 `{"error":"..."}` 형식이다. 인증 단계의 Supabase 장애는 기존 필터의 429/502 등으로도 전달된다.
강의 수와 파일 수에 따라 처리 시간이 달라진다. 100개 단위로 파일 목록을 다시 읽으며 한 묶음에서
버킷별로 최대 두 번 삭제한다. 개별 관리 호출은 30초, Storage 호출은 60초 제한이다.
전체 요청에 고정 완료 시간 보장은 없다. 프록시가 먼저 끊겨도 백엔드가 작업 중일 수 있다.
짧은 간격의 자동 재호출을 피한다. 204 이외에는 완료로 간주하지 않는다.

## 삭제 순서와 재시도

1. `profiles`의 본인 행을 잠그고 최초 시작 시각과 실행별 UUID를 기록한다. 다른 브라우저에서도
   강사 프로필은 매번 조회한다. 삭제 도중에는 본인 탈퇴 재시도 외의 일반 BE 요청을 거절한다.
   RLS로 업무 테이블 접근과 업로드를 제한하고, 늦게 도착한 AI 작업 결과도 DB 트리거에서 거절한다.
2. 두 버킷의 본인 UUID 폴더를 조회한다. 소유자 값이 다른 객체나 예상 밖 경로에 본인이 소유한 객체가
   있으면 자동 삭제를 멈춘다. 호출자 JWT로 Storage API를 호출하고, 첫 페이지부터 다시 조회한다.
   삭제 응답이 성공이어도 같은 목록이 남으면 실패 처리한다. Storage 메타데이터를 직접 삭제하지 않는다.
3. 파일이 없으면 같은 DB 트랜잭션에서 아래 업무 데이터를 삭제한다. 프로필은 재시도를 위해 남긴다.
4. Auth Admin으로 사용자를 영구 삭제한다. Auth 응답이 유실되더라도 별도 RPC가 계정, 세션,
   연결된 인증 정보, 프로필, 소유 강의·폴더와 파일 등의 부재를 확인해야 204를 반환한다.

| 데이터 | 소유 관계와 처리 |
|---|---|
| `course-materials`, `lecture-slides` | 경로 첫 구간이 본인 UUID. 원본, PDF 페이지, 렌더링 이미지, 미등록 파일까지 Storage API로 삭제 |
| `courses`, `session_folders`, `storage_cleanup_jobs` | `owner_id`로 명시 삭제. 폴더와 파일 정리 기록은 강의 삭제 후 처리 |
| `lectures`, `materials`, `material_versions`, `slides` | 강의 또는 자료 FK로 연쇄 삭제 |
| `region_anchors`, `slide_instructor_notes`, `lecture_remotes` | 슬라이드, 버전 또는 강의 FK로 연쇄 삭제 |
| `questions`, `answers`, `question_reactions`, `course_brain_memory`, `platform_experience_responses` | 소유 강의의 전체 기록은 연쇄 삭제. 다른 강의에 본인이 작성한 기록과 연결된 질문·답변 메모리, 반응도 명시 삭제. 질문과 체험 응답의 작성자 FK는 SET NULL이라 선처리 |
| `instructor_reports`, `ai_insight_reports`, `material_analyses` | 자료 및 Auth 사용자 FK로 연쇄 삭제 |
| `lecture_audience_records`, `lecture_question_groups`, `deleted_lecture_analysis_results` | 강의 및 Auth 사용자 FK로 연쇄 삭제 |
| `user_onboarding`, `profiles` | 설문은 명시 삭제. 프로필은 Auth 사용자 삭제 시 연쇄 삭제 |
| `auth.users`, `auth.identities`, `auth.sessions` | Auth Admin 삭제와 Auth 내부 연쇄 처리 |

실패 시 실행권만 풀고 쓰기 차단은 유지한다. 프로세스가 종료되면 마지막 처리로부터 3분 후 다른
요청이 실행권을 얻는다. 이미 지워진 파일은 되돌릴 수 없다. 자동 재개 작업은 없으므로
재시도하지 않은 계정은 `profiles.withdrawal_started_at is not null`로 점검한다.
Auth 삭제 후 확인 RPC만 실패하면 이전 토큰도 거절되므로 운영자가 잔여 데이터를 확인해야 한다.

## 배포 전 확인

- FE와 BE가 같은 프로젝트에 SQL을 관리한다. 기존 마이그레이션 이력과 FK를 대조하고,
  새 BE 마이그레이션 `20261213124309_instructor_withdrawal.sql`을 먼저 적용한다.
  강사 인증이 새 프로필 열을 조회하므로 서버를 먼저 배포하면 기존 API에도 영향이 있다.
  FE의 AI 테이블이 이미 존재하는 환경에서는 해당 테이블에도 쓰기 차단 트리거가 설치된다.
  이후에 별도로 추가하는 테이블에는 정책과 트리거를 확인한다.
- GitHub Actions에 같은 프로젝트의 `SUPABASE_WITHDRAWAL_SECRET`을 별도 저장소 시크릿으로 등록한다. `ENV_FILE`에는 넣지 않는다.
  서버용 `sb_secret_` 키를 사용한다. 키가 없으면 운영 배포를 중단한다. 로컬에서 키가 없으면 탈퇴 요청에 503을 반환한다.
  이 키는 광범위한 권한이 있으므로 브라우저, 일반 요청, 로그에 전달하지 않는다.
  관리 호출은 `ohpin_withdrawal`과 Auth Admin 사용자 삭제로 제한한다.
- 서버 배포 후 OpenAPI와 격리된 테스트 계정으로 프록시 동작을 확인한 뒤 FE를 연결한다.
  중단하려면 먼저 UI 진입을 막고 진행 중인 요청을 확인한다. DB의 진행 표시를 임의로 제거하지 않는다.
- 외부 AI 제공자의 보존 데이터, CDN 캐시, 다운로드된 사본, 운영 로그와 백업은 이 API로 삭제되지 않는다.
  로그와 백업의 30일 이내 삭제 목표는 운영 설정에서 별도로 확인한다.

## 로컬 검증

`./gradlew clean test bootJar`와 `supabase test db --local`을 실행한다. 탈퇴 HTTP 테스트는
FE·BE 마이그레이션을 시간순으로 합친 일회용 로컬 Supabase와 해당 프로젝트에 연결된 로컬 BE가 필요하다.
CLI의 `supabase status -o env` 결과를 권한 600인 임시 파일에 보관하고 로컬 `SECRET_KEY`를
BE의 `SUPABASE_WITHDRAWAL_SECRET`으로 전달한다. 테스트가 합성 계정을 만들고 삭제한다.

```sh
python3 scripts/withdrawal-test.py --status-file .env.integration.local --api http://127.0.0.1:8080
```

Google OAuth 동의 화면 대신 로컬 이메일 인증으로 재가입을 확인한다. Storage·DB·Auth 장애와 타임아웃은
MockMvc 테스트에서 대역으로 검증한다. 실서비스 규모의 시간과 외부 제공자 장애 복구는 별도 검증 대상이다.
