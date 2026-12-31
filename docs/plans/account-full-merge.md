# 계정 전체 병합 계획: GeekChat 계정을 SSA 통합 계정(account)으로

- 상태: **S1 구현(2026-12-28), S2 완료(2026-12-29), S3 구현(2026-12-29, 배포 전), S4 완료(2026-12-31, 두 앱 main), S5 구현(2026-12-31, 배포 전, 10절)**. 2026-12-06 작성. 1절의 "지금 상태"는 작성 시점의 것이다
- 근거 결정: 오너 결정 2026-12-05. GeekChat 계정을 SSA 통합 회원 계정으로 전체 병합하고, 공개 출시 전에 develop에서 진행한다. 범위는 계정과 토큰만이고, SSA가 유일한 토큰 발급자, geekchat은 별도 컨테이너로 남아 SSA 토큰을 검증만 한다. GeekChat 자체 가입, 로그인, refresh, OAuth(Google, Naver)는 닫는다
- 관련: [ADR-0006](../adr/0006-identity-unification.md)(이 계획이 결정 7을 대체하고 결정 4, 9를 다시 연다), [ADR-0005](../adr/0005-auth-hardening.md), ADR-0003 Stage 4

## 0. 결론 먼저

1. **토큰**: SSA가 발급하는 토큰 하나로 SSA API, geekchat REST, geekchat WebSocket을 모두 쓴다. 최소 변경은 SSA 토큰에 `sub`(account id), `iss`를 더하고 geekchat이 그것을 검증하는 것이다. 15분 access와 refresh 회전(ADR-0006 결정 4)은 별도 단계로 떼어 공개 전에 한다(M4).
2. **서명**: geekchat이 별도 컨테이너로 남는 한 공유 HS 키보다 비대칭 키(Ed25519)를 권한다. geekchat이 털려도 SSA 토큰을 위조할 수 없다(M2).
3. **geekchat 쪽 사용자**: FK는 지금처럼 `users.id`(UUID)에 둔다. 요청마다 `users.account_id = sub`로 사용자를 찾고, 없으면 첫 요청에서 행을 만든다(JIT). 그러려면 `users.account_id`에 UNIQUE가 먼저 필요하다(M3, M6, M8).
4. **데이터**: V5는 한 번만 돌았다. 그 뒤 Web 브리지와 Android 채팅 가입이 만든 사용자는 `account_id`가 비어 있다. 오너가 건수 SQL(§2 M9)을 돌린 뒤 연결할 것과 은퇴시킬 것을 정한다.
5. **전환기(ADR-0006 미결 2)**: 실사용자가 없으면 0으로 둘 수 있다. 단 Web은 따로 배포되므로 "0"은 한 릴리스 창 안의 순서(geekchat 두 토큰 수용 → Web 전환 → 옛 경로 닫기)로 실현한다(M1).
6. **기존 테스트**: geekchat 인증을 닫으면 기존 테스트 파일 13개가 깨진다(2개 삭제, 11개 수정. 2026-12-30에 다시 셌다). 대체 하네스를 제안하고 한 번에 승인을 받는다(M12).

오너가 정할 것은 §7 표에 모았다.

## 1. 지금 상태 (사실)

### 1.1 SSA 토큰

| 항목 | 값 | 근거 |
|---|---|---|
| 서명 | HS512, 키는 base64url 디코딩, 64바이트 미만이면 기동 거부 | `common/.../auth/TokenService.java:17,23,26,40` |
| 클레임 | `memberId`(Long), `role`(STUDENT, TUTOR, PARENT), `iat`, `exp`. `sub`, `iss`, `aud` 없음 | `TokenService.java:15-16,35-41`, `Role.java:7-11` |
| 수명 | 24시간(`TOKEN_ACCESSTOKENEXPIRATIONMILLIS` 기본 86400000) | `app/src/main/resources/application-prod.yml:51-52` |
| refresh, 로그아웃, 탈퇴 | 없음 | `TokenService`는 access만 반환, ADR-0006 `:19` |
| 파서 | `memberId` 우선, 없으면 숫자 `sub`를 받는다. 이미 "통합 후 sub = account id"를 대비한 관용 파서다 | `TokenService.java:46-63` |
| 로그인 | `POST /login`, member 기반 | `course/.../member/presentation/MemberController.java:26-32` |
| 키 환경변수 | `JWT_SECRET` → `TOKEN_SECRETKEY` | `deploy/docker-compose.prod.yml:51` |

### 1.2 geekchat 인증

| 항목 | 값 | 근거 |
|---|---|---|
| 발급 | 자체 HMAC JWT. 키는 원문 바이트(`Keys.hmacShaKeyFor`), 32바이트 이상. `sub` = `users.id`(UUID 문자열), `role`(USER, ADMIN), access 15분 | `geekchat/auth/.../security/JwtTokenProvider.kt:21,24-35`, `geekchat/app/src/main/resources/application.yml:75-76` |
| refresh | 불투명 UUID를 평문으로 `refresh_token`에 저장, 쓸 때마다 회전, 재사용 탐지 없음, 14일 | `AuthService.kt:386-430`, `RefreshTokenJpaEntity.kt:16-28` |
| 공개 인증 경로 | `/auth/**` 중 `/auth/me`, `/auth/withdraw`만 인증 필요 | `SecurityConfig.kt:38-40` |
| WebSocket | `/ws?token=` 쿼리, 연결 때 한 번만 검증, 이후 만료 재검증 없음 | `ChatWebSocketHandler.kt:35-54,174-180` |
| 사용자 식별 | principal = JWT `sub` 문자열 = `users.id` | `JwtAuthenticationFilter.kt:26-27` |
| AI 게이트 | `hasRole('ADMIN')`, 역할은 토큰의 `role`에서 온다 | `AiController.kt:23`, `JwtAuthenticationFilter.kt:26` |
| SSA 토큰 수용 | 없음(코드, 설정 모두 0건) | geekchat 전체 grep, 양성 대조로 검색기 동작 확인 |
| 스키마 관리 | 운영 `ddl-auto: validate`, 자체 Flyway 없음. DDL 정본이 저장소에 없다(S1에서 해소) | `geekchat/app/src/main/resources/application.yml:34` |
| 키 환경변수 | `GEEKCHAT_JWT_SECRET` → `JWT_SECRET`, SSA와 다른 값 | `deploy/.env.example:29-30`, `docker-compose.prod.yml:84` |

### 1.3 데이터

- V4가 `account`, `account_link`, 공유 시퀀스 `account_id_seq`를 만들고 `member`를 백필했다. 비밀번호 해시는 옮기지 않았다(`V4__account.sql:8-9,16-77`).
- V5가 `geekchat.users.account_id bigint`를 **NULL 허용, UNIQUE 없음, 인덱스 없음, FK 없음**으로 더했다. 겹치는 username은 `account_link(PENDING)`만 만들고, 나머지 GeekChat 사용자에게는 GeekChat 출신 account를 새로 만들어 `account_id`를 채웠다. 이 account의 `password_hash`는 NULL이다(`V5__geekchat_account_link.sql:30-58`).
- geekchat JPA 엔티티는 `account_id`를 모른다(`UserJpaEntity.kt`). `users.username`은 UNIQUE, 길이 20이고, `email`은 UNIQUE가 아니다(`UserJpaEntity.kt:32-39`).
- `chat_room_member.user_id`, `message.sender_id`, `invite_link.creator_id`, `refresh_token.user_id`, `user_provider.user_id`가 모두 `users.id`를 참조한다.
- 운영 수치(2026-10-03 오너 확인): SSA 출신 account 4, GeekChat 출신 account 4, 연결 대기 0, 고아 0, Flyway V1~V5 성공. **V5 이후에 생긴 GeekChat 사용자는 이 수치에 없다.** Web 브리지가 SSA 로그인마다 GeekChat 계정을 만들거나 로그인하므로(§3) 그 뒤 생긴 사용자가 있을 수 있다.

### 1.4 클라이언트

- **Web**: SSA 로그인과 가입 직후 `ensureChatSession`이 SSA에서 입력한 username(소문자)과 평문 비밀번호로 geekchat `/auth/login`을 부르고, 401이면 `/auth/signup`, 409면 username에 `_ssa`를 붙여 다시 가입한다(`lib/chat-bridge.ts:28-77`, `hooks/use-auth-mutations.ts:68-71,100-104`). geekchat 토큰 쌍은 localStorage `ssa-chat-auth`에 둔다. 파일 머리 주석이 "BE 인증 통일이 배포되면 제거"라고 적는다.
- **Android**: 자동 브리지가 없다. 채팅 탭의 `ChatAuthScreen`에서 사용자가 GeekChat 아이디와 비밀번호를 따로 입력하는 이중 세션이다(`ui/screen/ChatTabScreen.kt:21-29`, `ui/viewmodel/ChatAuthViewModel.kt:37-53`). 401은 `ChatTokenAuthenticator`가 `/auth/refresh`로 갱신하는데, 동시 401을 한 번으로 묶는 장치가 이 파일에 보이지 않는다.
- 두 앱 모두 WebSocket은 `?token=<geekchat access>`다.

## 2. 결정 항목

각 항목은 사실, 선택지와 대가, 추천, 추천이 틀렸을 때와 되돌리는 법 순서다.

### M1. ADR-0006 개정과 전환기(미결 2)

- **사실**: ADR-0006 결정 7은 "P2 이후는 Stage 4 뒤"였다(`:90-94`). 오너가 2026-12-05에 이를 덮어썼다(geekchat을 흡수하지 않고 별도 컨테이너로 둔 채 공개 전에 진행). 같은 ADR의 결정 4(새 단일 시크릿, HS512)와 결정 9(geekchat DDL은 SSA Flyway)는 "흡수 뒤 한 프로세스"를 전제로 쓰였다.
- **전환기 0의 조건**(셋 다 참이어야 한다):
  1. 실사용자가 없다. M9의 건수 SQL과 오너 확인으로 판정한다.
  2. 외부에서 열 수 있는 Web 빌드가 운영 BE에 붙어 있지 않다. 도메인이 없어도 Vercel의 `*.vercel.app` 주소는 공개이므로, 도메인 공개 여부가 아니라 "공개 주소의 Web이 운영 BE를 부르는가"를 오너가 확인한다. 지금은 서버가 없어서 참이지만, 서버가 생긴 뒤에는 따로 확인해야 한다.
  3. Android가 출시되지 않았다(스토어 미등록).
- **실현 방법**: Web은 BE와 따로 배포되므로 한 릴리스 창 안에서 순서를 지킨다.
  1. geekchat이 옛 GeekChat 토큰과 SSA 토큰을 함께 받는다.
  2. Web이 SSA 토큰으로 바꾼다.
  3. geekchat 인증 경로와 옛 토큰 수용을 닫는다.
  옛 토큰을 들고 있던 클라이언트는 다시 로그인하게 된다.
- **추천**: ADR-0006에 개정 절을 더해 결정 7을 대체하고, 결정 4와 9는 이 계획의 M2, M10 결정이 나면 그 결과로 고친다. 미결 2는 위 조건이 확인되면 "0, 한 릴리스 창"으로 닫는다.
- **틀리면**: 조건 1이 거짓(실사용자 있음)이면 그들의 채팅 세션이 한 번 끊긴다. 데이터는 잃지 않는다. 되돌리기는 각 단계의 이미지 롤백이다(§4).

### M2. 토큰 서명 방식

| | (a) 공유 HS512 | (b) 비대칭 Ed25519 (추천) |
|---|---|---|
| 방식 | SSA의 `JWT_SECRET`을 geekchat도 받는다 | SSA가 개인키로 서명, SSA와 geekchat은 공개키로 검증. 헤더에 `kid` |
| geekchat이 털리면 | 아무 회원, 아무 역할의 SSA 토큰을 만들 수 있다 | 검증만 가능, 위조 불가 |
| 형식 함정(A1과 같은 부류) | SSA는 base64url 디코딩 64바이트, geekchat은 원문 바이트. 양쪽 디코딩을 맞추지 않으면 서명이 안 맞는다 | 키 파일 형식(PEM) 하나로 통일. 기동 때 키 종류와 길이 검사 |
| 비용 | 환경변수 하나 공유. 코드 변경 최소 | 개인키 파일 하나(FCM 키처럼 경로로 마운트), 공개키 배포, 테스트용 키 쌍(실행할 때마다 만들어 저장소에 두지 않는다). jjwt 0.13의 `Jwts.SIG.EdDSA`로 확인했다 |
| 키 회전 | 두 서비스 동시 교체 | 새 `kid` 추가 후 옛 키 퇴역 |

- **추천 (b)**. 결정 4의 "단일 시크릿"은 흡수 뒤 한 프로세스가 발급과 검증을 다 할 때의 판단이었고, 이제 검증자가 다른 컨테이너다. 어느 쪽이든 `iss`(예: `ssa`)를 넣고 양쪽이 검사한다.
- **틀리면**: (b)가 과하다고 판단되면 (a)로 내려도 클레임 설계(M3)는 그대로다. 되돌리기는 발급 키 설정 교체이고, 그동안 발급된 토큰은 무효가 되어 재로그인이 필요하다.

### M3. 클레임과 geekchat 사용자 매핑

- **클레임(추천)**: `sub` = account id 문자열, `memberId`(호환, SSA 컨트롤러 계약 유지), `role`(SSA 역할), `username`(account username, M6의 JIT용), `iss`, `iat`, `exp`. `kid`는 클레임이 아니라 JOSE 헤더에 둔다. SSA의 `@Auth Long`은 지금 파서로 그대로 동작한다(`TokenService.java:46-63`, account id = member id, `AccountRegistrationAdapter.java:27-35`).
- **발급 지점**: `TokenService.createToken(memberId, role)`에 username을 더해야 하므로 발급하는 네 곳이 모두 바뀐다. 로그인(`MemberController.java:31`)과 가입 세 곳(`StudentController.java:45`, `TutorController.java:42`, `ParentController.java:33`).
- **geekchat 매핑**:
  - (a) 추천: `JwtAuthenticationFilter`와 WS 핸드셰이크에서 `users.account_id = sub`로 `users`를 찾아 principal을 지금처럼 `users.id`로 둔다. ADR-0006 결정 1(FK는 `users.id` 유지)과 맞고, 바뀌는 곳은 필터, WS 핸들러(`ChatWebSocketHandler.kt:54`), 그리고 principal을 쓰는 `AuthController`, `UserController`다.
  - (b) 기각: FK 컬럼을 account id로 바꾼다. FK 5개와 메시지 이력을 다시 써야 하고(ADR-0006 기각 대안 3과 같은 이유), `bigint`와 UUID 문자열 타입도 다르다.
- **비용**: 요청과 WS 연결마다 점 조회 1회. `users.account_id` 인덱스가 있어야 한다(M8). 출시 규모에서는 캐시 없이 시작하고, 측정 뒤 필요하면 짧은 TTL 캐시를 둔다.

### M4. 토큰 수명과 refresh

| | (a) 최소안 (추천, 병합 단계) | (b) ADR-0006 결정 4 전체 |
|---|---|---|
| access | 지금 SSA처럼 24시간 | 15분 |
| refresh | 없음 | 14일, 회전, `family_id` 재사용 탐지 |
| 클라이언트 | 토큰 출처만 바꾼다 | Web, Android 모두 SSA 갱신 구현. Android는 동시 401을 한 번으로 묶는 장치부터 필요(§1.4) |
| 로그아웃, 탈퇴 즉시 무효화 | 안 됨(24시간 유효) | refresh 폐기로 최대 15분 |

- **추천**: 병합은 (a)로 끝내고, (b)는 별도 계획으로 공개 전에 한다. 병합과 갱신을 한 번에 바꾸면 실패 원인을 가를 수 없다.
- **(b)의 설계 요점**(별도 계획의 입력):
  - SSA 테이블 `refresh_token(id, account_id, family_id, token_hash UNIQUE, expires_at, revoked_at, replaced_by, created_at)`. 토큰은 해시로만 저장한다(geekchat은 평문).
  - 회전은 `UPDATE ... SET revoked_at = now() WHERE token_hash = ? AND revoked_at IS NULL` 한 문장으로 하고, 영향 행이 0이면 재사용으로 보고 그 family 전체를 폐기한다.
  - 클라이언트는 갱신을 한 번만 동시에 보내야 한다. Web은 이미 이 구조가 있고(`lib/chat-client.ts:67,96-101`), Android는 새로 만들어야 한다.
  - A1 정렬: 서명 키 검사(기동 때 형식과 길이)는 M2의 키에 그대로 적용한다.
- **틀리면**: (a)로 공개하게 되면 탈취된 토큰이 24시간 살아 있다. 공개 게이트에 (b)를 올려 막는다.

### M5. WebSocket의 토큰 노출과 연결 뒤 재검증

- **사실**: nginx가 `$request`를 그대로 남긴다(`deploy/nginx/nginx.conf:14-17`). `location /chat/ws`에는 `access_log` 끄기가 없다(`deploy/nginx/conf.d/ssa.conf:61-73`). 지금은 15분짜리 GeekChat 토큰이 로그에 남는데, 병합 뒤에는 모든 SSA API에 쓰이는 24시간 토큰이 남는다. ADR-0005는 같은 이유로 SSE 쿼리 토큰을 기각했다.
- **선택지**:
  - (a) `/chat/ws`에 쿼리 없는 로그 형식(`$request` 대신 `$request_method $uri $server_protocol`)을 쓴다. 연결 시도 기록은 남고 토큰만 빠진다. nginx만 바뀌고 클라이언트 변경 없음. access_log를 끄는 것도 가능하지만 연결 기록까지 잃으므로 고르지 않는다.
  - (b) 짧은 WS 티켓: 클라이언트가 Bearer로 30초 1회용 티켓을 받아 `?ticket=`으로 연결. 서버, 두 앱 모두 변경.
  - (c) 첫 프레임 인증: 프로토콜 변경, 두 앱 모두 변경.
- **추천**: 병합 단계에 (a)의 쿼리 없는 로그 형식을 필수로 넣고, geekchat 앱 로그에 쿼리 문자열이 남지 않는지 같이 확인한다. (b)는 M4(b)와 함께 검토한다.
- **재검증**: geekchat이 연결 때 읽은 `exp`에 맞춰 세션을 닫는다(오류 프레임 `TOKEN_EXPIRED` 뒤 close). 로그아웃이나 탈퇴 뒤에도 열린 세션이 계속 남는 일을 막는다. Web은 이 프레임을 받으면 다음 연결 때 토큰부터 갱신하는 처리가 있고(`lib/chat-socket.ts:71-75,98-103`), Android는 WS 쪽 갱신 처리가 없다. M4(a)에서는 SSA access 만료가 곧 SSA 세션 만료라 두 앱 모두 재로그인으로 이어진다.

### M6. geekchat 사용자 행 생성 (JIT)

- **사실**: 가입과 브리지가 닫히면 새 SSA 회원이 채팅을 열 때 `users` 행이 없고, 그것을 만드는 코드도 없다.
- **선택지**:
  - (a) 추천: geekchat이 인증된 첫 요청 또는 WS 연결에서 `users`를 만든다. `account_id` UNIQUE가 동시 첫 요청 경합을 막는다(삽입 충돌이면 다시 조회).
  - (b) SSA 가입이 `geekchat.users`에 같이 쓴다. SSA가 다른 바운디드 컨텍스트의 스키마에 쓰게 되어 기각한다.
- **채울 값**:
  - `nickname`은 NOT NULL, 길이 20이다. SSA `member.name`은 `varchar(255)`(`V1__baseline.sql:40`)라 그대로 못 넣는다. 토큰에 `username`만 싣고 nickname 기본값을 username으로 두는 안을 추천한다. 이름을 토큰에 싣는 안은 개인정보가 토큰에 늘어나는 대가가 있다.
  - `username`은 UNIQUE, 길이 20이다. account username(V4에서 `varchar(20)`, 소문자)을 쓴다. GeekChat 전용 계정과 겹치면 삽입이 실패하므로, M9에서 그 계정들을 먼저 정리해야 한다. 그래도 겹치면 username을 NULL로 만들고 경고 로그를 남긴다(검색에서만 빠진다).
- **틀리면**: JIT가 실패하면 그 회원은 채팅을 쓰지 못한다. 실패 건수를 메트릭으로 보고(§6), 되돌리기는 이미지 롤백이다.

### M7. 역할(ADMIN)의 출처

- **사실**: SSA `Role`에는 ADMIN이 없는데(`Role.java:7-11`) geekchat AI는 토큰의 `role`이 ADMIN이어야 열린다(`AiController.kt:23`).
- **추천**: geekchat은 권한을 토큰이 아니라 자기 `users.role`에서 읽는다. M3의 조회가 이미 그 행을 가져온다. ADMIN 부여는 오너가 SQL로만 한다(dev-login이 사라지므로).
- **틀리면**: 토큰 역할을 그대로 쓰면 AI 채팅이 모두에게 조용히 잠긴다.

### M8. 백필 재실행과 `users.account_id` 제약

- **순서(추천)**:
  1. `users.account_id`에 UNIQUE 인덱스를 만든다(NULL은 여러 개 허용). M3 조회와 M6 경합 방어가 여기에 기댄다. 병합 구현의 첫 마이그레이션이다.
  2. M9 결정대로 연결할 행을 연결한다(아래).
  3. V5는 다시 돌지 않으므로 새 멱등 마이그레이션이 남은 미연결 행에 GeekChat 출신 account를 만든다(V5의 3단계와 같은 규칙). 단 2에서 연결 후보로 남겨 둔 행은 건드리지 않는다. 먼저 별도 account를 만들어 버리면 나중 연결이 두 계정의 병합이 된다. 오너가 "같은 사람이 아니다"로 판정한 후보는 은퇴(M9(a))시키거나 `username`을 NULL로 둔 account를 만든다. 그대로 만들면 같은 username의 SSA account와 부딪혀 `uk_account_username`(V4) 때문에 마이그레이션이 실패한다.
  - 3의 백필은 `ssa.account`에 행을 만드는 데이터 작업이라 V5처럼 SSA Flyway가 맡는다(M10의 geekchat Flyway는 geekchat DDL만). 번호는 PR을 올릴 때 develop의 최대 번호 + 1로 정한다. FCM 1단계(V6 예정)와 겹치면 늦게 올리는 쪽이 다음 번호를 쓴다. 같은 번호가 둘이면 Flyway가 기동에서 실패하므로 CI가 잡는다.
  4. NOT NULL은 마지막이다(ADR-0006 P4). 미연결 0건을 쿼리로 확인한 뒤, 별도 승인으로 한다. cross-schema FK(`geekchat.users.account_id` → `ssa.account.id`)는 두 스키마의 이력을 묶으므로 넣지 않고, 고아 점검 쿼리로 대신한다.

### M9. GeekChat 전용 계정 처리 (오너 결정, 건수 먼저)

- **사실**: GeekChat 출신 account에는 `member` 행이 없고 `password_hash`도 NULL이다(V5). SSA 로그인은 member 기반이다(`MemberController.java:26-32`). 그래서 GeekChat 로그인이 닫히면 이 계정들은 로그인할 수단이 없다.
- **건수 SQL**(Supabase SQL Editor, 읽기만, 건수만 반환. 테이블 이름은 엔티티의 `@Table`과 같다. 로컬 Postgres 16에서 문법과 분류를 확인했다):

```sql
WITH ssa_acc AS (
  SELECT id, username FROM ssa.account
  WHERE external_uuid IS NULL AND status = 'ACTIVE'
), cls AS (
  SELECT u.id, u.status,
    CASE
      WHEN u.account_id IS NOT NULL AND a.external_uuid = u.id THEN 'linked_geekchat_origin'
      WHEN u.account_id IS NOT NULL THEN 'linked_other'
      WHEN EXISTS (SELECT 1 FROM ssa.account_link l WHERE l.external_uuid = u.id) THEN 'pending_link'
      WHEN EXISTS (SELECT 1 FROM ssa_acc s WHERE s.username = lower(u.username)) THEN 'bridge_same_username'
      WHEN EXISTS (SELECT 1 FROM ssa_acc s WHERE s.username || '_ssa' = lower(u.username)) THEN 'bridge_ssa_suffix'
      ELSE 'geekchat_only_unlinked'
    END AS kind
  FROM geekchat.users u
  LEFT JOIN ssa.account a ON a.id = u.account_id
)
SELECT c.kind, c.status, count(*) AS users, coalesce(sum(mc.n), 0) AS messages
FROM cls c
LEFT JOIN (SELECT sender_id, count(*) AS n FROM geekchat.message GROUP BY sender_id) mc ON mc.sender_id = c.id
GROUP BY c.kind, c.status ORDER BY 1, 2;
```

  - `linked_geekchat_origin`: V5가 만든 GeekChat 전용 계정(10-03 기준 4).
  - `bridge_same_username`, `bridge_ssa_suffix`: V5 뒤 Web 브리지가 SSA 회원 이름으로 만들었을 가능성이 큰 행. 같은 username이라도 다른 사람일 수 있으므로(ADR-0006 결정 2) 후보일 뿐이다.
  - `geekchat_only_unlinked`: V5 뒤 GeekChat에 직접 가입한 행(Android 채팅 가입 등).
- **선택지**(GeekChat 전용 계정):
  - (a) 추천(공개 전, 건수가 작고 테스트 계정이면): 은퇴. ADR-0006 결정 3의 익명화(username, email, password_hash 삭제, WITHDRAWN). 메시지는 남고 발신자는 탈퇴 사용자로 보인다.
  - (b) 해당 사람이 SSA에 가입한 뒤 연결. SSA 가입 화면과 연결 확인 흐름(ADR-0006 P3)이 필요하다.
  - (c) SSA 로그인을 account 기반으로 바꿔 GeekChat 출신도 로그인하게 한다. 비밀번호 해시 이전까지 포함하는 큰 변경이라 이번 범위(계정과 토큰만)를 넘는다.
- **브리지 후보 연결**: 오너가 후보 목록을 SQL Editor에서 보고 본인 것만 확정한다. 확정은 `account_link` CONFIRMED와 `users.account_id` 기록이다. 공개 저장소이므로 사용자 이름이나 id를 마이그레이션 파일에 넣지 않고, 런북 SQL을 오너가 그 자리에서 실행한다.
- **보존 기간**: 이때는 미결이었고, 2026-12-31에 "보관하지 않는다"로 정했다(ADR-0006 결정 3).

### M10. geekchat 스키마 변경 수단

- **사실**: ADR-0006 결정 9는 geekchat DDL을 SSA Flyway에 맡겼고 V5가 그 선례다. geekchat 기본 테이블의 DDL 정본은 저장소에 없다. 운영 compose에서 geekchat에는 `depends_on`이 없어 app(SSA, Flyway 실행)과 함께 뜬다(`docker-compose.prod.yml`. `depends_on`은 nginx, app, kafka에만 있다).

| | (A) SSA Flyway가 계속 맡는다 | (B) geekchat에 자체 Flyway (추천) |
|---|---|---|
| 정본 | geekchat 기본 테이블 DDL은 여전히 저장소 밖 | V1 = 운영 스키마 덤프(`pg_dump -s -n geekchat`)를 기준선으로, 이후 V2+ |
| 배포 순서 | geekchat 엔티티가 새 컬럼을 요구하면 SSA 마이그레이션 전에 geekchat이 `validate`로 실패하고 `restart: always`로 재시작을 반복한다(결국 붙지만 스모크가 그 사이를 볼 수 있다) | geekchat 프로세스가 자기 마이그레이션을 먼저 적용한 뒤 `validate`한다 |
| 결합 | geekchat 변경마다 SSA 릴리스가 필요 | cross-schema 객체(FK)를 만들지 않는 규칙이 필요 |
| Stage 4 | 흡수 때 그대로 | 흡수 때 이력 두 개를 합쳐야 한다 |

- **추천 (B)**. 오케스트레이터 검증 공백(geekchat 스키마 정본 없음)을 닫고, 배포 순서 문제를 없앤다. 이번 병합의 geekchat 쪽 변경(UNIQUE, NOT NULL)은 엔티티 컬럼 추가 없이도 되므로 (A)로도 진행은 가능하다. 그래서 (B) 도입은 병합의 선행 조건이 아니라 병합 첫 단계에 같이 넣는 것을 권한다.
- **(구현, 2026-12-28)** 덤프 없이 만들었다. 2026-12-25에 읽은 아래 구조 조회 4개의 결과(컬럼 62, 제약 26, 인덱스 18, 시퀀스 0)가 이름과 정의를 모두 담고 있었고, 그것으로 만든 V1을 빈 PostgreSQL 16에 실행해 같은 조회를 돌리니 네 결과가 모두 같았다. 조회가 보지 않는 것(트리거, 뷰, RLS, 권한, 주석)은 기준선에 없다. 운영에서 V1은 실행되지 않으므로 영향은 새 환경뿐이다. 아래 덤프 절차는 기록으로 남긴다.
- **(B)의 기준선 얻는 법**(당시 판단, 위 "구현"이 대신한다): V1에는 인덱스, 기본값, FK까지 든 전체 DDL이 필요하다. 아래 구조 조회로는 모자란다. SSA P0(ADR-0006 결정 6)와 같은 방식으로, 오너가 자기 자격 증명으로 구조만 덤프해 파일 경로로 넘긴다. 비밀번호는 명령줄에 쓰지 않고 프롬프트로 넣으며, 덤프 파일에는 데이터가 없다.

  ```bash
  pg_dump --schema-only --no-owner --no-privileges -n geekchat \
    "host=<세션 풀러 호스트> port=5432 dbname=postgres user=<사용자> sslmode=require" \
    -f <저장 경로>/geekchat-schema.sql
  ```

  `pg_dump`의 메이저 버전은 서버와 같거나 높아야 한다. 받은 파일에서 `SET` 줄과 확장 생성 줄을 걷어 V1로 만들고, `geekchat.users.account_id`(SSA V5가 더한 것)도 기준선에 그대로 둔다. 이 플래그 조합은 로컬 Postgres 16에서 돌려 보았다.
- **(B)의 기준선 확인**: 운영 덤프와 엔티티의 기대 스키마(로컬 Postgres 16에서 `create`로 띄운 것)를 아래 같은 구조 조회로 비교한다. SSA의 `SchemaBaselineValidationTest`와 같은 테스트를 geekchat에도 둔다. 기대 스키마는 배포할 커밋이 정해진 뒤 그 커밋으로 만든다(병합이 먼저 들어가면 엔티티가 바뀐다).
- **운영 구조 조회**(오너, Supabase Restore 뒤, SQL Editor, 읽기만. 로컬 Postgres 16에서 문법 확인):

```sql
-- 1) 컬럼
SELECT table_name, column_name, data_type, character_maximum_length, is_nullable, column_default
FROM information_schema.columns
WHERE table_schema = 'geekchat'
ORDER BY table_name, ordinal_position;

-- 2) 제약(PK, UNIQUE, FK, CHECK)
SELECT c.conrelid::regclass::text AS table_name, c.conname, c.contype, pg_get_constraintdef(c.oid) AS definition
FROM pg_constraint c
JOIN pg_namespace n ON n.oid = c.connamespace
WHERE n.nspname = 'geekchat'
ORDER BY 1, 2;

-- 3) 인덱스
SELECT tablename, indexname, indexdef
FROM pg_indexes
WHERE schemaname = 'geekchat'
ORDER BY 1, 2;

-- 4) 시퀀스
SELECT sequence_name, data_type
FROM information_schema.sequences
WHERE sequence_schema = 'geekchat'
ORDER BY 1;
```

- **판정 기준**: Hibernate `validate`는 테이블과 컬럼이 있는지, 타입이 맞는지(시퀀스를 쓰면 시퀀스도)만 본다. nullable은 보지 않는다. 그래서 엔티티가 요구하는 테이블, 컬럼이 없거나 타입이 다르면 기동 실패 후보다. nullable 차이는 기동 실패가 아니라 런타임 위험이다(DB는 NOT NULL인데 엔티티가 null을 쓰면 INSERT가 실패한다). 따로 적는다. 운영에만 있는 컬럼은 `validate`를 막지 않으므로 기록만 한다.
- **(B)의 설정 필수 사항**: [deploy/README.md](../../deploy/README.md) §5가 적은 위험(Flyway에 `schemas`가 없으면 Supabase 풀러의 `search_path`에 기대어, 성공을 보고하면서 아무것도 하지 않을 수 있다)을 geekchat도 그대로 물려받는다. geekchat도 `currentSchema=${DB_SCHEMA:geekchat}`에 기대기 때문이다(`geekchat/app/src/main/resources/application.yml:19`). 그래서 `spring.flyway.schemas`와 `default-schema`를 `geekchat`으로 명시하고, 이력 테이블도 `geekchat` 스키마에 둔다. 테스트 프로파일(H2 `create-drop`)에서는 SSA처럼 Flyway를 끈다.
- **틀리면**: (B)의 기준선이 운영과 다르면 첫 기동에서 Flyway나 `validate`가 실패한다. 되돌리기는 이전 이미지다(Flyway가 없다). 운영에서 기준선은 BASELINE으로만 기록되고 실행되지 않는다.

### M11. 닫을 geekchat 경로와 남길 것

| 경로 | 처분 |
|---|---|
| `POST /auth/signup`, `POST /auth/login` | 닫음(코드 삭제) |
| `GET /auth/google`, `GET /auth/naver`, `GET /auth/callback`, `POST /auth/link-provider`, `POST /auth/oauth/complete-signup` | 닫음. OAuth 클라이언트 설정과 시크릿도 배포 환경에서 뺀다 |
| `POST /auth/refresh`, `POST /auth/logout` | 닫음. GeekChat refresh 토큰은 쓸모가 없어진다 |
| `POST /auth/withdraw` | 닫음(M13). 탈퇴는 SSA로 옮겨야 하는데 SSA에는 아직 탈퇴가 없다(ADR-0006 P3). 그동안 탈퇴 수단이 없다는 공백을 기록한다 |
| `GET /auth/dev-login`(dev, local 프로필) | 삭제. geekchat이 토큰을 만들 수 없게 된다. 테스트는 M12 하네스로 |
| `GET /auth/me` | 남김. 두 앱이 내 id와 닉네임을 여기서 읽는다(Web `lib/api/chat-auth.ts:37-39`, Android `ChatApi.kt:19`). 이름 정리는 나중 |
| `/api/**`, `/ws` | 남김. 인증만 SSA 토큰으로 바뀐다 |
| 테이블 `refresh_token`, `user_provider`, 컬럼 `users.email`, `users.password_hash` | 읽고 쓰는 코드는 지우고 JPA 엔티티의 매핑만 S6까지 남긴다. 엔티티를 먼저 지우면 마이그레이션이 만든 스키마와 달라져 `FlywayNewDatabaseTest`가 실패한다. 삭제는 되돌릴 수 없으므로 S6에서 별도 승인 |
| 환경변수 `GEEKCHAT_JWT_SECRET` | S5의 앱은 읽지 않지만 compose와 서버 `.env`에는 S6까지 남긴다. S5 전 이미지는 이 값(32바이트 이상)이 없으면 기동하지 않아, 먼저 지우면 되돌릴 수 없다. SSA의 `JWT_SECRET`은 S3부터 서명에 쓰지 않는다. 옛 토큰의 검증용으로만 남고, 새 서버에서는 비워 둔다 |

### M12. 기존 테스트 수정 승인 요청

geekchat 인증을 닫으면 아래 기존 테스트가 깨진다. develop `cab30ef2`에서 다시 셌다(2026-12-30). 지울 클래스에 표시를 달아 컴파일해서 쓰는 파일을 뽑고, 닫을 경로는 문자열로 찾았다. **오너가 이 목록을 승인했다(2026-12-31).** 목록 밖의 파일이 더 깨지면 다시 묻는다. S3 때 승인된 테스트 수정과는 다른 승인이다.

**대체 하네스(새 파일, 테스트 소스에만)**: 기존 테스트 9개 파일은 로그인 대역 `GET /auth/dev-login`으로 토큰을 얻는다. 제품 코드에서 이 경로를 지우고, 같은 주소로 SSA 형식 토큰을 돌려주는 컨트롤러를 테스트 소스에 둔다. 서명 키는 실행할 때마다 만든다(`SsaTokens`). 그러면 `RoomIntegrationTest`, `InviteLinkIntegrationTest`, `RoomHateoasTest`, `AdminGatingIntegrationTest`, `AiChatGatingTest`, `HeartbeatPongIntegrationTest`, `MessageLengthIntegrationTest`, `UnpairedSurrogateIntegrationTest`, `WebSocketErrorLogTest`는 **고치지 않는다.** 저장소 밖 임시 사본에서 재 보니 `:app:test` 314건 중 `AuthIntegrationTest`의 3건만 실패했다(그 파일은 아래 표에 있다). 대가는 테스트가 제품에 없는 주소를 부른다는 것이고, 컨트롤러 머리말에 적는다.

| # | 파일(`geekchat/app/src/test/kotlin/com/geekchat/server/`) | 바뀌는 것 | 이유 | PR |
|---|---|---|---|---|
| 1 | `application/service/AuthServiceTest.kt`(21건) | 파일 삭제 | 닫는 서비스의 테스트 | 2 |
| 2 | `application/service/AuthServiceOAuthTest.kt`(8건) | 파일 삭제 | 닫는 OAuth의 테스트 | 2 |
| 3 | `integration/AuthIntegrationTest.kt`(7건) | 5건 삭제: 대역 2건, 갱신 2건, 로그아웃 1건. `/auth/me` 2건은 그대로 | 닫는 경로 | 2 |
| 4 | `integration/WithdrawIntegrationTest.kt`(2건) | 1건 삭제: `/auth/withdraw`. 익명화한 이름의 길이 1건은 그대로 | 닫는 경로(M13) | 2 |
| 5 | `domain/model/DomainModelTest.kt`(23건) | 2건 삭제: `RefreshToken` 만료 | 지우는 모델 | 2 |
| 6 | `integration/ErrorResponseIntegrationTest.kt`(9건) | 4건의 요청 대상을 바꾼다(빈 본문, 검증 문구, 깨진 JSON, 405). 확인하는 응답 형식은 그대로 | `/auth/login`, `/auth/signup`으로 재고 있다 | 2 |
| 7 | `integration/SsaTokenIntegrationTest.kt`(13건) | 1건을 뒤집는다: "GeekChat 토큰도 된다" → "거부한다" | 계약이 바뀐다 | 2 |
| 8 | `auth/SsaTokenVerifierTest.kt`(11건) | 설정을 만드는 1줄 | `jwt` 설정이 없어진다 | 2 |
| 9 | `integration/ChatProfileIntegrationTest.kt`(13건) | 1건: 연결되지 않은 사용자를 토큰 대신 서비스 호출로 | 그런 사용자의 토큰이 없어진다 | 1 |
| 10 | `integration/ConcurrentRetryIntegrationTest.kt`(7건) | 토큰을 얻는 줄 | `JwtTokenProvider` 삭제 | 1 |
| 11 | `integration/ReadPositionIntegrationTest.kt`(11건) | 토큰을 얻는 줄 | 같음 | 1 |
| 12 | `integration/WebSocketIntegrationTest.kt`(4건) | 쓰지 않는 주입 필드와 import 삭제 | 같음 | 1 |
| 13 | `websocket` 모듈의 `ChatWebSocketHandlerConnectedTest.kt`(6건) | 만료 시각 인자 1줄 | `AuthenticatedUser.expiresAt`을 필수로 | 2 |

- 지우는 테스트는 37건이고(21 + 8 + 5 + 1 + 2) 모두 닫는 기능의 것이다. 방, 초대, 메시지, WebSocket, 관리자 게이트의 검증 내용은 바뀌지 않는다.
- 새 테스트: 닫은 경로가 404, GeekChat 형식 토큰이 REST 401과 WebSocket `INVALID_TOKEN`, 역할은 여전히 `users.role`. 나머지는 5절.

### M13. 탈퇴 수단과 보존 기간 (2026-12-31 결정)

- **사실**:
  - 지금 탈퇴는 geekchat `POST /auth/withdraw` 하나다. `users` 행을 익명화한다(`User.kt:57-68`). 그런데 자리 표시 nickname이 21자라 20자 컬럼에서 실패할 가능성이 크다(B18, 8절).
  - SSA에는 탈퇴 API가 없다. `account`에 WITHDRAWN 상태와 익명화 CHECK만 있다(V4). 통합 인증의 탈퇴는 ADR-0006 P3 범위다.
  - M11대로 S5가 `/auth/withdraw`를 닫으면 어느 쪽에도 탈퇴가 없다.
  - 보존 기간은 ADR-0006 미결 1이었다. 9절 4-3의 `retire_backup`도 같은 질문이다.
- **선택지**:
  - (a) SSA 탈퇴를 먼저 만든다(P3). `account`를 WITHDRAWN으로 바꾸고 익명화하며, geekchat은 이벤트를 받아 자기 `users` 행을 익명화한다. 대가: S5 앞이나 공개 전에 SSA 작업이 생긴다. 회원(`member`), 수강, 강의 데이터를 탈퇴 때 어떻게 할지도 같이 정해야 한다.
  - (b) S5에서 geekchat `/auth/withdraw`만 SSA 토큰으로 남긴다. 대가: 채팅만 탈퇴되고 SSA 계정은 남는 반쪽 탈퇴라 사용자에게 뜻이 헷갈린다. B18도 고쳐야 한다.
  - (c) 공개 전까지 셀프 탈퇴 없이 요청을 오너가 SQL 런북으로 처리한다. 대가: 비공개 테스트 동안만 쓸 수 있다. 계정을 만드는 앱은 앱 안에서 계정 삭제 경로를 요구받는다 [추가 확인 필요: 출시 시점 Google Play 계정 삭제 정책 문구].
- **추천**: 공개 관문은 (a)다. 그 전 비공개 테스트 기간에는 (c)로 두고 S5에서 geekchat 경로를 닫는다. 보존 기간(ADR-0006 미결 1)은 (a)를 설계할 때 함께 정하고, `retire_backup` 보관 기한도 그 결정을 따른다.
- **상태**: 정해짐(오너, 2026-12-31). S5에서 `/auth/withdraw`를 닫고, 공개 전에 SSA 탈퇴(a)를 만든다. 그때까지 탈퇴 요청은 (c)대로 오너가 SQL로 처리한다(`deploy/README.md` 7절). 원본 개인정보는 보관하지 않고 탈퇴할 때 바로 지운다(ADR-0006 결정 3). B18(자리 표시 이름의 길이)은 고쳐졌다(`User.anonymize`가 20자를 넣고 `WithdrawIntegrationTest`가 본다). 두 앱은 `/auth/withdraw`를 부르지 않는다(Android `a92556a`, Web `c7997f3`에서 검색).
- **틀리면**: 공개 뒤 탈퇴 요청을 처리할 수단이 없다. 되돌리기는 (b)처럼 geekchat 경로를 다시 여는 것이다(코드 revert).

## 3. 클라이언트 영향

근거 기준: Web `origin/main` `0fdef11`, Android `origin/main` `c4b0ad2`(2026-12-06에 읽음). 두 저장소는 따로 움직이므로 줄 번호는 이 커밋 기준이다. Web의 미병합 브랜치 `fix/chat-bridge-ssa-relogin`이 인용한 브리지 파일(`lib/chat-bridge.ts`, `lib/chat-client.ts`)을 고친다.

| | Web | Android |
|---|---|---|
| 지금 | SSA 로그인 뒤 자동 브리지로 GeekChat 토큰 쌍 | 채팅 탭에서 GeekChat 아이디로 따로 로그인 |
| 바뀜 | `lib/chat-bridge.ts` 삭제, `store/chatAuthStore.ts` 삭제 또는 흡수, `lib/chat-client.ts`와 `lib/chat-socket.ts`의 토큰 출처를 SSA 토큰으로, 갱신 흐름 삭제(M4(a)), `hooks/use-auth-mutations.ts`, `lib/session.ts`, `hooks/use-chat-rooms.ts`, 채팅 화면의 세션 게이트 정리 | `ChatAuthScreen`, `ChatAuthViewModel`, `ChatTokenAuthenticator`, `ChatSessionStore` 계열 삭제, `ChatAuthInterceptor`와 `ChatWebSocketClient`의 토큰 출처를 SSA `SessionStore`로, `NetworkModule`, `RepositoryModule`, `ChatTabScreen` 게이트, `MyViewModel` 로그아웃 정리 |
| WS | `?token=<SSA access>`. `TOKEN_EXPIRED` 프레임에 재연결은 이미 있다 | `?token=<SSA access>`. M5 재검증을 넣으면 만료 프레임에 다시 연결하는 처리가 필요 |
| 401 | 채팅 401을 SSA 전역 401 처리로 넘길지 정한다 | 같은 결정 필요 |
| 남는 데이터 | localStorage `ssa-chat-auth` 정리 | DataStore `chat_session` 파일과 백업 제외 규칙 정리 |
| 테스트 | 브리지와 채팅 토큰을 참조하는 테스트 다수(Web 세션이 목록 보유) | 채팅 인증 테스트 4개 |

- 클라이언트 변경은 각 앱 세션이 맡는다. BE는 계약(토큰 출처, WS 쿼리, 오류 프레임)을 오케스트레이터 API 계약 문서로 넘긴다.
- 그 미병합 브랜치는 브리지를 고치는 것이라 병합 뒤 쓸모가 없어질 수 있다. Web 세션이 판단한다.

## 4. 단계와 롤백

각 단계는 develop에 따로 머지한다. 운영 반영은 develop → main(오너 확인)이다.

| 단계 | 내용 | 검증 | 롤백 |
|---|---|---|---|
| S0 | 오너: §7 결정, M9 건수 SQL, 전환기 0 조건 확인 | 결과 표 | 없음 |
| S1 | (2026-12-28 구현) geekchat Flyway 도입(M10(B), 기준선은 운영 구조 조회로), `users.account_id` UNIQUE 인덱스(M8-1) | 기준선 비교, Postgres 컨테이너 마이그레이션 테스트 | 이전 이미지(Flyway가 없어 제약이 있어도 뜬다). 제약은 `DROP CONSTRAINT`(V2 머리말) |
| S2 | (2026-12-29 운영에서 실행) 오너 런북: 브리지 후보 연결 1건, GeekChat 전용 계정 은퇴 4건(M9). 미연결이 0건이라 멱등 백필 마이그레이션(M8-3)은 만들지 않았다. S3 배포 직전과 Web 브리지를 끈 직후(S4)에 미연결 건수를 다시 세고, 0이 아니면 4-2부터 다시 한다(그 사이의 가입이 미연결 행을 만든다) | 미연결 0건(연결 후보를 남겼다면 그 수만큼) | 런북에 되돌리기 SQL을 함께 둔다(CONFIRMED → PENDING, `account_id` NULL) |
| S3 | SSA(2026-12-29 구현): 새 키와 클레임으로 발급, 옛 HS512 토큰은 `JWT_SECRET`이 설정된 동안만 검증(옛 서버가 내려가 살아 있는 토큰이 없으므로 비워 둔다). geekchat(2026-12-29 구현): SSA 토큰 검증(M2, M3), JIT(M6), DB 역할(M7), WS 만료 종료(M5), 옛 GeekChat 토큰도 계속 수용. nginx 로그(M5(a)) | §5 테스트. 배포 스모크는 `/chat/health`만 보므로 SSA 토큰으로 채팅 API와 WS를 한 번씩 부르는 손검증을 더한다 | 이전 이미지. SSA는 `.env`의 `JWT_SECRET`을 먼저 채워야 기동한다. 새 키로 발급된 토큰은 무효가 되므로 재로그인 |
| S4 | Web, Android가 SSA 토큰으로 전환(2026-12-31 구현: Android `a92556a`, Web `0b03d95`가 main에 있다) | 두 앱의 채팅 스모크(방 목록, 메시지 송수신, WS 재연결) | 배포 전: 각 앱 이전 빌드. S5를 배포한 뒤: 앞으로 고친다(10.4) |
| S5 | (2026-12-31 구현) 순서와 조건은 10절. geekchat 인증 경로와 옛 토큰 수용을 닫는다(M11), 테스트 하네스 교체(M12, `SsaTokens`가 이미 있다). `AuthenticatedUser.expiresAt`을 필수로 바꾸고, 모든 잘못된 토큰이 `SsaTokenVerifier`로 가므로 거부 로그의 수준을 다시 정한다 | 옛 토큰 401, 닫은 경로 404, SSA 기동 로그가 `acceptsHs512=false` | 배포 전에는 PR 되돌리기. 배포 뒤에는 앞으로 고친다(10.4) |
| S6 | 별도 승인: `users.account_id` NOT NULL, `refresh_token`, `user_provider`와 `users.email`, `users.password_hash` 삭제(엔티티 매핑도 함께), 옛 환경변수 제거 | 고아 0, 미연결 0 | NOT NULL은 되돌릴 수 있으나 테이블 삭제는 되돌릴 수 없다. 삭제 전 백업 |
| 별도 계획 | M4(b) refresh와 15분 access, 필요하면 M5(b). **M4(a)(24시간)를 고르면 이 계획과 구현이 공개(도메인, 터널) 앞의 관문이다** | 그 계획에서 | 그 계획에서 |

- 전환기 0으로 가면 S3에서 S5까지를 한 릴리스 창에 순서대로 반영한다(M1).
- S3 전에 S2가 끝나야 한다. 브리지 후보가 남은 채로 S3가 열리면 JIT가 같은 username으로 새 행을 만들다 UNIQUE에 걸린다(M6).

## 5. 테스트 계획

| 레벨 | 케이스 |
|---|---|
| SSA 단위 (구현 `TokenServiceEd25519Test`, `AccessTokenUsernameTest`, `ProdTokenKeyTest`) | 발급 토큰에 `sub` = account id, `memberId`, `role`, `username`, `iss`가 있고 헤더에 `kid`가 있다. 로그인과 가입 세 곳이 모두 같은 형식으로 발급한다. 옛 HS512 토큰은 `JWT_SECRET`이 설정된 동안 통과하고, 비우면 거부된다 |
| geekchat 단위 | SSA 공개키로 검증 통과. `iss`가 다르거나 서명 키가 다르면 거부. 옛 GeekChat 토큰은 S5 뒤 거부. `role` 클레임과 무관하게 `users.role`로 권한이 정해진다 |
| geekchat 통합 | `account_id`로 사용자를 찾아 principal이 `users.id`. 없는 account면 JIT로 한 번만 생성(동시 첫 요청 두 개에도 행 하나). username 충돌이면 NULL로 생성 |
| WebSocket | SSA 토큰으로 연결, `exp`에 서버가 닫음, 만료 토큰 연결 거부 |
| 마이그레이션 (Postgres 컨테이너) | geekchat 기준선 위 `validate` 기동. 멱등 백필을 두 번 돌려도 결과 같음. 연결 후보는 건드리지 않음. UNIQUE 위반 데이터가 있으면 실패 |
| 회귀 | 기존 방, 초대, 메시지, AI 게이트 테스트가 헬퍼 토큰으로 통과(M12) |
| 클라이언트 | 각 앱 세션 계획에서 |

## 6. 운영 체크리스트

- 로그(S3 구현): geekchat에는 메트릭 수단(actuator, micrometer)이 없어 로그로 센다. `ssa_token_refused reason=`(서명, 모르는 키, `iss`, 클레임 누락. 만료는 남기지 않는다), `chat_user_created`, `chat_user_created_without_username`, `ws_token_expired`. 첫 요청의 사용자 생성이 실패하면 500과 스택이 남는다.
- 알람(미구현, 공개 전): 배포 직후 `ssa_token_refused`가 이어지면 두 서버의 키가 다른 것이다. 메트릭과 알람은 관측 수단을 들일 때 만든다.
- 로그: 토큰 원문과 쿼리 문자열을 남기지 않는다(M5). `sub`(account id)와 trace id만 남긴다.
- 런북: 키 배포 위치(개인키는 SSA만, 공개키는 둘 다), 키 회전 순서(`kid` 추가 → 발급 전환 → 옛 키 퇴역), S2 연결 SQL과 되돌리기 SQL.
- 공개 관문: M4(a)로 병합하면 15분 access와 refresh(M4(b))의 계획과 구현이 끝나야 공개한다. 24시간 토큰은 로그아웃, 탈퇴로 무효화되지 않기 때문이다.

## 7. 오너가 정할 것

| # | 결정 | 추천 |
|---|---|---|
| M1 | 전환기 0(한 릴리스 창) 여부. 조건 셋(실사용자 없음, 공개 주소의 Web이 운영 BE에 붙지 않음, Android 미출시) 확인 | 조건이 참이면 0 |
| M2 | 서명: 공유 HS512 / Ed25519 | Ed25519 |
| M4 | 병합 단계 토큰 수명: 24시간 유지 / 15분 + refresh 동시 | 24시간 유지, refresh는 공개 전 별도 계획 |
| M5 | WS 토큰: 쿼리 없는 nginx 로그 형식 / 티켓 / 첫 프레임 | 쿼리 없는 로그 형식(병합 단계 필수) |
| M6 | JIT nickname 출처: username 기본값 / 토큰에 이름 | username 기본값 |
| M9 | GeekChat 전용 계정: 은퇴 / SSA 가입 뒤 연결 / SSA 로그인 account 기반 전환. 브리지 후보 확정 | 건수를 본 뒤 은퇴, 후보는 본인 것만 확정 |
| M10 | geekchat 스키마: SSA Flyway 유지 / geekchat 자체 Flyway | geekchat 자체 Flyway |
| M12 | 기존 테스트 13개(삭제 2, 수정 11) 승인(대체 하네스 포함) | 승인 |
| M13 | 탈퇴 수단과 보존 기간(미결, 관문은 공개 전): SSA 탈퇴 먼저 / geekchat 탈퇴만 남김 / 공개 전까지 SQL 런북 | 공개 관문은 SSA 탈퇴(P3). 그 전에는 SQL 런북, 보존 기간은 P3 설계에서 |

### 7.1 결정 결과 (2026-12-06, 오케스트레이터 전달)

오너가 오케스트레이터 창에서 "병합 M1~M10 권고대로"라고 답했다. 설계 결정이며 머지 승인이나 테스트 수정 승인은 아니다.

| # | 결과 |
|---|---|
| M1 | 전환기 0. 조건 셋은 전환 릴리스 때 다시 확인 |
| M2 | Ed25519 |
| M3, M7, M8 | 추천대로 |
| M4 | 병합 단계는 24시간. 15분과 refresh는 공개 전 별도 계획(공개 관문) |
| M5 | (a) 쿼리 없는 nginx 로그 형식 |
| M6 | nickname은 username 기본값 |
| M9 | 건수를 본 뒤 은퇴 |
| M10 | geekchat 자체 Flyway |
| M11 | `/auth/withdraw`도 S5에서 닫는다(M13) |
| M12 | 기존 테스트 13개 파일(삭제 2, 수정 11) 승인(BE 창, 2026-12-31) |
| M13 | S5에서 geekchat 탈퇴를 닫고, 공개 전에 SSA 탈퇴를 만든다. 그동안은 SQL 런북. 원본 개인정보는 보관하지 않는다(BE 창, 2026-12-31) |

## 8. 범위 밖으로 기록한 것

- **GeekChat link 토큰이 access 토큰으로도 통과한다** [코드 읽기로 확정, 실행 확인은 안 함]: link 토큰은 access와 같은 키로 서명되고 `sub` = 기존 사용자 id를 담는다(`AuthService.kt:184-192`, `JwtTokenProvider.kt:41-52`). `validateToken`은 토큰 종류를 보지 않고 `role`이 없으면 USER로 둔다(`JwtTokenProvider.kt:62-76`). 다만 `POST /auth/link-provider`가 `confirm=true`면 비밀번호 없이 그대로 로그인시키므로(`AuthService.kt:224`, `AuthController.kt:133-145`) 새 권한을 더 주지는 않는다. 진짜 위험은 provider 이메일이 같다는 것만으로 기존 계정에 로그인되는 설계 자체다. OAuth를 닫으면(M11) 함께 사라진다. 그 전에 OAuth가 켜진 배포가 외부에서 닿게 되면 GeekChat OAuth 환경변수를 비운다.
- **account username 길이** (해소: 가입 규칙 `Username`이 3~20자만 받는다): `account.username`은 `varchar(20)`(V4)인데 `member.username`은 50(`MemberEntity.java:38`, `V1__baseline.sql:43`)이다. 20자를 넘는 SSA 가입은 account 기록에서 실패할 수 있다 [추가 확인 필요: 가입 요청 검증의 길이 상한].
- **SSA 탈퇴 부재**: 결정 항목 M13으로 옮겼다.
- **독립 GeekChat 사용자**: 이 계획은 SSA DB의 `ssa.account`와 `geekchat` 스키마의 `users`만 다룬다. geekchat-server-v2 커밋 본문이 적은 별도 GeekChat Supabase 프로젝트(v1 표는 `public`, v2 표는 `chat` 스키마)의 사용자는 범위 밖이다. 넣을지는 오너 결정으로 오케스트레이터 보드에 올라 있다.
- **geekchat 탈퇴 익명화의 nickname 길이** (해소: 지금은 id 7자를 써서 20자다) [코드로 확정, DB 동작은 가정]: `User.anonymize()`가 `deleted_user_` + id 8자 = 21자를 넣는데(`geekchat/user/.../domain/model/User.kt:58`) 컬럼은 길이 20이다(`UserJpaEntity.kt:32`). 운영 컬럼이 엔티티대로 `varchar(20)`이면 `/auth/withdraw`는 Postgres에서 길이 초과로 실패한다. 단위 테스트는 목으로 저장해 이를 잡지 못한다(`AuthServiceTest.kt:266`). 9절 런북은 16자 자리 표시를 쓴다.

## 9. Restore 뒤 오너가 한 번에 할 일

Supabase를 Restore한 뒤 한 자리에서 차례로 한다. 1과 2는 읽기만이고(3은 필요 없어졌다) 4는 데이터를 바꾼다. 결과는 파일 경로로 BE에 넘긴다(자격 증명은 오너만 쥔다). 4를 S1보다 먼저 해도 되고, S1의 UNIQUE 인덱스가 4-2의 결과를 다시 검사한다.

4의 SQL은 SQL Editor에서 블록째 실행해도 되도록 스스로 건수를 검사하고, 다르면 오류를 내 아무것도 바꾸지 않는다. 로컬 Postgres 16에 V4의 `account` DDL과 geekchat 테이블 모양을 올린 픽스처에서 확인했다.

| 경우 | 결과 |
|---|---|
| 정상 연결 1쌍, 은퇴 기대 건수 3 | 연결 1, 은퇴 3, 은퇴 계정의 refresh 삭제, `account` CHECK 통과, 백업 users 3 |
| GeekChat 출신 account에 연결 시도 | 오류로 중단, `account_link` 0행 |
| 이미 연결된 사용자를 다시 연결 | 오류로 중단, `account_link` 0행 |
| 이미 다른 사용자에 연결된 account에 또 연결 | 오류로 중단, `account_link`와 대상 사용자 그대로 |
| 은퇴 기대 건수가 틀림 | 오류로 중단. 오류 뒤 문장이 계속 실행돼도 `COMMIT`이 롤백이 되어 사용자, 백업 스키마, refresh 모두 그대로 |

1. **건수**: M9의 건수 SQL. 결과 표를 그대로 넘긴다.
2. **geekchat 운영 구조**: M10의 구조 조회 SQL 4개(컬럼, 제약, 인덱스, 시퀀스).
3. ~~S1 기준선 덤프~~: 필요 없어졌다(2026-12-28, M10의 "구현").
4. **S2 런북**(1의 결과를 보고 진행):
   - 4-1. 브리지 후보 보기. 사용자 이름과 id는 SQL Editor 화면에서만 보고 저장소나 채팅에 적지 않는다.

```sql
SELECT u.id AS chat_user_id, u.username AS chat_username, u.created_at, s.id AS account_id, s.username AS account_username
FROM geekchat.users u
JOIN ssa.account s
  ON s.external_uuid IS NULL AND s.status = 'ACTIVE'
 AND (s.username = lower(u.username) OR s.username || '_ssa' = lower(u.username))
WHERE u.account_id IS NULL
  AND NOT EXISTS (SELECT 1 FROM ssa.account_link l WHERE l.external_uuid = u.id)
ORDER BY s.id, u.created_at;
```

   - 4-2. 같은 사람으로 확정한 쌍마다 연결. `<account_id>`, `<chat_user_id>`를 4-1의 값으로 바꿔 한 쌍씩 실행한다. 한 account에는 사용자 하나만 연결한다. `users.account_id`의 UNIQUE는 S1이 넣으므로 그 전에는 블록이 직접 막는다(이미 다른 사용자에 연결된 account면 중단). 그대로 두면 S1 배포 때 Flyway가 UNIQUE 생성에서 실패한다.

```sql
DO $$
DECLARE n int;
BEGIN
  IF NOT EXISTS (SELECT 1 FROM ssa.account
                  WHERE id = <account_id> AND external_uuid IS NULL AND status = 'ACTIVE') THEN
    RAISE EXCEPTION 'link aborted: account % is not an ACTIVE SSA-origin account', <account_id>;
  END IF;
  IF EXISTS (SELECT 1 FROM geekchat.users WHERE account_id = <account_id>) THEN
    RAISE EXCEPTION 'link aborted: account % is already linked to another chat user', <account_id>;
  END IF;
  INSERT INTO ssa.account_link (account_id, external_uuid, status, created_at, confirmed_at)
  VALUES (<account_id>, '<chat_user_id>', 'CONFIRMED', now(), now());
  UPDATE geekchat.users SET account_id = <account_id>, updated_at = now()
   WHERE id = '<chat_user_id>' AND account_id IS NULL AND status = 'ACTIVE';
  GET DIAGNOSTICS n = ROW_COUNT;
  IF n <> 1 THEN
    RAISE EXCEPTION 'link aborted: % users row(s) updated, expected 1', n;
  END IF;
END $$;
```

     되돌리기(4-3 전에만 의미가 있다):

```sql
BEGIN;
UPDATE geekchat.users SET account_id = NULL, updated_at = now() WHERE id = '<chat_user_id>';
DELETE FROM ssa.account_link WHERE external_uuid = '<chat_user_id>' AND status = 'CONFIRMED';
COMMIT;
```

   - 4-3. 은퇴(M9). 대상은 ACTIVE이면서 SSA 출신 account에 연결되지 않은 GeekChat 사용자 전부다(GeekChat 출신 account에 연결된 것, 미연결, 4-2에서 확정하지 않은 후보). `<expected_count>`는 1의 결과에서 `status`가 ACTIVE이고 `kind`가 `linked_other`가 아닌 행의 `users` 합에서 4-2로 연결한 쌍 수를 뺀 값이다. 1과 4-3 사이에 가입이 생기면 건수가 달라져 멈추므로 1부터 다시 한다. 익명화는 되돌릴 수 없어서 같은 트랜잭션 안에서 `retire_backup` 스키마에 백업을 먼저 남긴다. nickname 자리 표시는 16자(`deleted_` + id 8자)라 컬럼 길이 20 안에 든다(8절의 익명화 길이 결함 참고).

```sql
BEGIN;
CREATE TEMP TABLE retire_target ON COMMIT DROP AS
SELECT u.id AS chat_user_id, u.account_id
FROM geekchat.users u
LEFT JOIN ssa.account a ON a.id = u.account_id
WHERE u.status = 'ACTIVE'
  AND (u.account_id IS NULL OR a.external_uuid = u.id);

DO $$
DECLARE n int := (SELECT count(*) FROM retire_target);
BEGIN
  IF n <> <expected_count> THEN
    RAISE EXCEPTION 'retire aborted: % target(s), expected %', n, <expected_count>;
  END IF;
END $$;

CREATE SCHEMA IF NOT EXISTS retire_backup;
CREATE TABLE retire_backup.users AS SELECT u.* FROM geekchat.users u WHERE u.id IN (SELECT chat_user_id FROM retire_target);
CREATE TABLE retire_backup.account AS SELECT a.* FROM ssa.account a WHERE a.id IN (SELECT account_id FROM retire_target);
CREATE TABLE retire_backup.user_provider AS SELECT p.* FROM geekchat.user_provider p WHERE p.user_id IN (SELECT chat_user_id FROM retire_target);

DELETE FROM geekchat.refresh_token WHERE user_id IN (SELECT chat_user_id FROM retire_target);
DELETE FROM geekchat.user_provider WHERE user_id IN (SELECT chat_user_id FROM retire_target);
UPDATE geekchat.users u
   SET status = 'WITHDRAWN', username = NULL, email = NULL, password_hash = NULL, profile_image_url = NULL,
       nickname = 'deleted_' || left(replace(u.id, '-', ''), 8), updated_at = now()
 WHERE u.id IN (SELECT chat_user_id FROM retire_target);
UPDATE ssa.account a
   SET status = 'WITHDRAWN', username = NULL, email = NULL, password_hash = NULL, withdrawn_at = now(), updated_at = now()
 WHERE a.id IN (SELECT account_id FROM retire_target)
   AND a.external_uuid IS NOT NULL;
COMMIT;
```

   - 4-4. 확인: 1의 건수 SQL을 다시 돌린다. ACTIVE 행은 SSA 출신 account에 연결된 것(`linked_other`)만 남아야 한다. 이어서 `retire_backup`이 Data API로 노출되지 않는지 본다. Supabase 대시보드의 API 설정에서 노출 스키마(Exposed schemas)에 `retire_backup`이 없어야 하고(기본은 `public`), 아래 조회의 `usage`가 모두 false여야 한다. true가 있으면 `REVOKE ALL ON SCHEMA retire_backup FROM anon, authenticated, service_role;`

```sql
SELECT r.rolname, has_schema_privilege(r.oid, n.oid, 'USAGE') AS usage
FROM pg_namespace n CROSS JOIN pg_roles r
WHERE n.nspname = 'retire_backup' AND r.rolname IN ('anon', 'authenticated', 'service_role');
```

   - 4-5. `retire_backup`은 익명화 전 원본(이메일, 비밀번호 해시 포함)을 보관하므로 사실상 보존 기간이다. 보존 기간은 "보관하지 않는다"로 정해졌다(M13). S5가 운영에서 확인되면 오너에게 묻고 `DROP SCHEMA retire_backup CASCADE;`로 지운다. 테스트 데이터라도 개인정보 사본을 오래 두지 않는다.
5. 이어서 BE가 할 일: S1은 2의 결과로 만들었다(2026-12-28). M8-3의 백필 마이그레이션으로 4-3 뒤 미연결로 남은 은퇴 행에 WITHDRAWN account를 만든다.
6. **FCM V6 사전 확인**(별건, 같은 자리에서): develop에 V6(`fcm_token` 중복 정리와 UNIQUE)가 들어가 있어 다음 develop → main 배포 때 자동으로 돈다. 그 배포 전에 `docs/plans/fcm-token-registration.md` 3절의 조회 3개로 지울 행 수를 보고, `CREATE TABLE ssa.fcm_token_backup_v6 AS SELECT * FROM ssa.fcm_token;`으로 백업한다(SQL Editor는 앱의 `currentSchema=ssa`를 모르므로 스키마를 붙인다). 되돌리기 순서는 V6 파일 머리말에 있다.

## 10. S5 실행 계획 (2026-12-30 작성, 2026-12-31 승인)

develop `cab30ef2`와 대조했다. 오너가 BE 창에서 착수, M12, M13을 추천대로 승인했다.

### 10.1 지울 것과 남길 것

| | 대상 |
|---|---|
| 지운다 | `AuthService`, `DevAuthController`, `JwtTokenProvider`, OAuth 포트와 어댑터, refresh 토큰의 모델, 포트, 어댑터, `UserProvider`의 모델과 포트, `AuthController`의 `/auth/me` 밖 경로, `PasswordEncoder` 빈, `app.jwt`와 `app.oauth` 설정, 그 코드만 쓰던 `ChatError` |
| 고친다 | `AccessTokenAuthenticator`는 SSA 토큰만 받는다. `AuthenticatedUser.expiresAt`은 필수. `SecurityConfig`에서 `/auth/withdraw` 제외 |
| 남긴다 | `/auth/me`(두 앱이 부른다), `SsaTokenVerifier`, `AccountUserService`, `User.anonymize`(SSA 탈퇴가 생기면 쓴다), JPA 엔티티의 매핑(S6까지, M11) |
| 문서와 설정 | `geekchat/docs`(API, ARCHITECTURE, WEBSOCKET, DATABASE, DEPLOYMENT, DEPLOY-RENDER), `geekchat/AGENTS.md`, `README.md`, `.env` 예시, `deploy/.env.example`, compose의 OAuth 줄, `deploy/README.md` |

- **거부 로그**: S5 뒤에는 인터넷에서 온 아무 글자나 `SsaTokenVerifier`로 간다. SSA 토큰의 모양인데 서명이 다르거나 모르는 키면 WARN(두 서버의 키가 다르다는 신호)으로 두고, 그 모양이 아닌 것은 DEBUG로 남긴다.
- **닫은 경로의 응답**: 404. `/auth/**`를 인증 없이 통과시키는 규칙은 남긴다(기존 테스트가 `/auth/` 아래 없는 경로의 404를 요구한다). 앞으로 `/auth/` 아래에 경로를 더하면 기본이 공개라는 뜻이므로 `SecurityConfig` 주석에 적는다.
- **로컬 실행**: 로컬 SSA는 키 파일이 없으면 HS512로 발급하고, S5의 채팅은 그 토큰을 거부한다. 로컬에서 채팅을 쓰려면 두 서버에 키 파일을 줘야 한다. 만드는 법을 `geekchat/README.md`에 적는다.

### 10.2 PR 둘로 나눈다

| PR | 내용 | 착수 조건 |
|---|---|---|
| 1 | 테스트 하네스를 들이고 `DevAuthController`를 지운다. 제품의 계약은 바뀌지 않는다(그 경로는 dev, local 프로필에만 있다). `AuthService.devLogin`은 그 테스트와 함께 PR 2에서 지운다 | 없음(승인됨) |
| 2 | 경로와 옛 토큰 수용을 닫고, 닫는 기능의 테스트를 지운다 | PR 1이 develop에 있음. **Web의 전환 PR이 main에 있음**(그 전에 닫으면 Web main의 채팅이 develop 서버에서 로그인하지 못한다) |

### 10.3 배포 순서와 세는 시점

- 운영에는 아직 S1의 geekchat 쪽부터 S3까지가 나가지 않았다. S5가 다음 develop → main 전에 들어가면 한 번의 배포로 나가고, **옛 토큰을 함께 받는 판은 운영에 존재하지 않게 된다.** 그때 두 앱의 S4가 함께 배포돼 있어야 한다(M1의 조건 셋도 그때 확인).
- 연결되지 않은 채팅 사용자는 그 배포 **직전**에 세고(`deploy/README.md` 5절의 7), **직후**에 한 번 더 센다. S5 뒤에는 연결 없이 사용자를 만드는 길이 없으므로 직후의 수가 마지막이다. 이 조회는 ACTIVE만 센다. S6의 NOT NULL은 탈퇴한 행도 보므로, 그 전에 상태와 상관없이 `account_id`가 NULL인 행을 따로 센다. "Web 브리지를 끈 직후"는 이 배포 직후와 같아진다.
- S5를 따로 배포하게 되면 그 배포 직전에도 센다.

### 10.4 되돌리기가 달라지는 지점

| 시점 | 되돌리는 법 |
|---|---|
| 배포 전 | PR을 되돌린다. PR 2만 되돌려도 된다 |
| 배포 뒤, 서버 | **채팅은 앞으로 고친다.** S5 전 이미지로 바꾸면 뜨기는 하지만(`GEEKCHAT_JWT_SECRET` 필요), S3 전의 이미지면 SSA 토큰을 받지 않아 두 앱의 채팅이 모두 401이다. 10.3대로 한 번에 배포하면 S3만 든 이미지는 생기지 않으므로 지금 있는 이미지는 모두 여기에 해당한다. SSA는 영향이 없다. Oracle 첫 배포에는 되돌릴 이미지도 없다 |
| 배포 뒤, 앱 | S4를 되돌린 앱은 채팅 자체 로그인을 부르므로 S5가 있는 서버에서는 채팅을 쓰지 못한다. 앱도 앞으로 고친다. 서버와 앱을 모두 옛 판으로 되돌리는 것은 채팅 자체 로그인으로 돌아가는 일이고, 그 뒤에는 연결되지 않은 사용자를 다시 센다 |
| S6 뒤 | 테이블이 없으므로 S5 전 이미지는 기동하지 않는다 |

### 10.5 함께 끝나는 것과 남는 것

- 끝난다: GeekChat OAuth(환경변수를 비워 두는 조건 포함), link 토큰이 access로 통과하는 문제(8절), refresh 토큰 평문 저장, 두 앱의 채팅 토큰 갱신에서 나온 항목.
- 남는다: 탈퇴 수단(M13). 그때까지의 SQL 절차는 `deploy/README.md` 7절에 있다(`deploy/sql/withdraw-member.sql`, `WithdrawMemberSqlTest`가 지금 스키마에서 확인한다).
- 남는다: 가입 때 예약할 로그인 아이디를 둘지(SSA 가입 규칙이라 별도의 작은 PR이 맞다), 독립 GeekChat 배포 문서(S5 뒤의 geekchat은 SSA 없이 쓸 수 없다).
- M4(b)와 부딪히는 곳: access가 15분이 되면 지금의 만료 처리(M5)가 WebSocket을 15분마다 닫는다. 그 계획에서 연결을 유지하며 토큰을 바꾸는 방법을 정해야 한다.
