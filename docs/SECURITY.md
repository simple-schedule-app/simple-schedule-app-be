# 보안 노트 (SSA)

이번 작업에서 적용한 보안 조치와, **코드 변경만으로는 안전하게 자동 적용할 수 없어 남겨둔 항목**을 정리한다.
상세 근거는 [.planning/codebase/CONCERNS.md](../.planning/codebase/CONCERNS.md) 참고.

## 이번에 적용한 것

| 항목 | 조치 | 위치 |
|---|---|---|
| 시크릿 외부화 | 운영 값(DB/JWT/Redis/CORS)을 환경변수 주입으로 전환, `.env`는 커밋 금지 | `application-prod.yml`, `deploy/.env.example` |
| `/internal/**` 제거 | 호출처 0건인 서버 간 API와 키가 비면 통과하던 공유 키 필터를 지웠다. 그 경로도 이제 회원 인증을 받는다. nginx 403은 예비 방어로 둔다 | `AuthConfig`, nginx |
| FCM 키 취급 | 이미지/저장소 미포함, 서버 마운트 + `@Profile("!test")`로 테스트 분리 | `FcmConfig`, compose |
| nginx 하드닝 | 보안 헤더, `server_tokens off`, rate limit | `deploy/nginx/` |

## 반드시 해야 하는 시크릿 로테이션 (노출 이력 있음)

전부 이미 노출되었으므로 **폐기 후 재발급**한다. git 히스토리·채팅에서 제거해도 유효기간 내엔 위험하다.

1. **JWT 시크릿**: `application-common-local.yml`에 커밋됨. `openssl rand -base64 64 | tr '+/' '-_' | tr -d '=\n'`로 재발급(base64url, 디코딩 64바이트 이상. 짧으면 앱이 기동을 거부한다). 운영은 이 시크릿 대신 서버에서 만든 Ed25519 개인키(`secrets/token-private.pem`)로 서명한다(`deploy/README.md` §1).
2. **DB 자격증명** — `root/1234`가 커밋됨. 운영은 앱 전용 계정 + 강한 비밀번호(`.env`).
3. **WireGuard 개인키/PSK** — 채팅 노출. CI용 피어는 **신규 발급**(개인 노트북 피어 재사용 금지).
4. **SSH 비밀번호(1234)** — 채팅 노출. 키 인증 전환 + `PasswordAuthentication no`.
5. **FCM 서비스 계정 키** — 커밋되진 않았으나(gitignore) 로테이션 권장.

## ✅ 해소: 엔드포인트 인증 (2026-12-06 확인)

이 절은 원래 "인증 장치는 구현돼 있으나 어떤 컨트롤러에도 연결되지 않았다(Critical)"였다. [ADR-0005](adr/0005-auth-hardening.md)(수락됨)로 해소됐다.

- **기본 차단**: `AuthenticationInterceptor`가 모든 핸들러 요청에 유효한 Bearer 토큰을 요구하고, `@PublicEndpoint`가 붙은 곳만 통과시킨다(`common/.../auth/AuthenticationInterceptor.java`, 등록은 `AuthConfig`).
- **신원은 토큰에서만**: 컨트롤러는 `@Auth`로 회원 id를 받는다. 예전 `tutorId`, `studentId` 같은 쿼리 파라미터는 클라이언트를 깨지 않으려고 시그니처에 남겼지만 값을 쓰지 않는다(예: `LectureController.java:42`, `SpecialLectureEnrollmentController.java:28`).
- **SSE와 FCM**: SSE는 경로 변수 없는 `/sse-stream`(`SseController.java:28-29`), FCM 토큰 조회는 `/fcm/token`에 `@Auth`(`FcmController.java:23-25`)다. 타인 스트림 구독 경로는 없어졌다.

남은 일: 레거시 파라미터를 지우는 완전 Phase 3b는 클라이언트 3종 동시 릴리스가 필요해 별도 결정으로 미뤘다(ADR-0005).

## 기타 후속(운영 안전)
- ~~`ddl-auto`를 운영에서 `validate`로 낮추고 Flyway 도입~~ 해소: 운영 `validate`(`application-prod.yml:19`), 스키마는 Flyway(`app/src/main/resources/db/migration/`, V1 운영 기준선).
- 입력 검증(`@Valid`)이 3개 컨트롤러에만 있음 — 나머지에 Bean Validation 확대.
