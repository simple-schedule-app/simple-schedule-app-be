# GeekChat Server v2 — AI Context Hub

이 파일이 GeekChat 에이전트 지침의 정본이다. 1부(아래 1~12절)는 프로젝트 맥락, 2부는 에이전트 호출 가이드와 코드 규칙이다. `CLAUDE.md`는 `@AGENTS.md`로 이 파일을 가져오기만 한다.

이 파일은 모든 Claude 세션이 코드베이스를 재탐색하지 않고 즉시 작업할 수 있도록 작성되었다.

## 1. 프로젝트 개요

**GeekChat Server v2**는 실시간 채팅 서버이다. 1:1 대화, 그룹 채팅, 임시 방, 자동 삭제 메시지, 초대 링크 같은 X(트위터) 스타일 프라이버시 기능을 제공한다.
v1(NestJS)을 Kotlin/Spring Boot + JPA + Raw WebSocket으로 마이그레이션했다(현재 Boot 4.1.0).

- **백엔드**: 이 저장소 (Kotlin/Spring Boot)
- **프론트엔드**: `~/Work/geek-chat/geek-chat-web-v2/` (Next.js 15, 별도 저장소, Vercel 배포)
- **v1 NestJS 서버**: `~/Work/geek-chat/geek-chat-server/` (참조 전용, 절대 수정 금지 — OAuth 코드 포팅의 원본)
- **v1 Expo Web 프론트**: `~/Work/geek-chat/geek-chat-web/` (참조 전용)

## 2. 기술 스택

| 영역 | 기술 |
|---|---|
| 언어/런타임 | Kotlin 2.3.21, Java 21 (Virtual Threads) |
| 프레임워크 | Spring Boot 4.1.0, Spring MVC, Spring Security |
| 영속 | JPA / Hibernate 7, PostgreSQL (운영: Supabase 관리형, `geekchat` 스키마 / 로컬: postgres:16) |
| WebSocket | Spring WebSocket (Raw, no STOMP) |
| 인증 | JWT (jjwt 0.13.0), BCrypt (Spring Security) |
| 빌드 | Gradle 8.12 (Kotlin DSL) |
| 테스트 | JUnit 5, MockK 1.13.12, H2(MODE=PostgreSQL), Testcontainers(PostgreSQL 16, Docker 필요) |
| 배포 | Docker Compose, Nginx (TLS termination), Let's Encrypt |
| 프로필 | `default`(prod, validate, PostgreSQL) / `local`(update, 로컬 PostgreSQL) / `dev`(show-sql만) / `test`(create-drop, H2) |

## 3. 디렉토리 맵

```
geek-chat-server-v2/
├── AGENTS.md                ← 이 파일 (에이전트 지침 정본: 프로젝트 맥락 + 호출/코드 규칙)
├── CLAUDE.md                ← `@AGENTS.md` 가져오기만 함
├── README.md                ← 사용자용 개요
├── docs/
│   ├── ARCHITECTURE.md      ← 헥사고날 레이어 + 의존도
│   ├── API.md               ← REST 엔드포인트 카탈로그
│   ├── WEBSOCKET.md         ← WS 이벤트 카탈로그
│   ├── DEPLOYMENT.md        ← 친구 서버 배포 런북
│   └── DATABASE.md          ← 스키마 문서 (MySQL 기준으로 작성된 옛 문서, 현재 DB는 PostgreSQL)
├── deploy/                  ← 배포 자산 (nginx.conf 등)
├── build.gradle.kts
├── Dockerfile               ← 멀티 스테이지 (jdk-builder + jre-runtime)
├── docker-compose.yml       ← app + mysql + nginx (옛 자체 호스팅 구성, 현재 앱 설정과 맞지 않음. 운영 배포는 루트 `deploy/docker-compose.prod.yml`)
├── .env.docker.example
└── src/
    ├── main/
    │   ├── kotlin/com/geekchat/server/
    │   │   ├── domain/                ← 순수 Kotlin (JPA 의존 절대 금지)
    │   │   │   ├── model/             ← User, ChatRoom, Message, ChatRoomMember, InviteLink, RefreshToken, UserProvider
    │   │   │   ├── event/             ← ChatEvent sealed class
    │   │   │   └── error/             ← ChatError sealed + Either<L, R>
    │   │   ├── application/
    │   │   │   ├── port/out/          ← Repository / WebSocketBroadcaster / OAuthClient 인터페이스
    │   │   │   └── service/           ← AuthService, UserService, ChatRoomService, MessageService, InviteLinkService
    │   │   ├── adapter/
    │   │   │   ├── in/web/            ← REST 컨트롤러 + DTO + ChatErrorMapping
    │   │   │   ├── in/websocket/      ← ChatWebSocketHandler, SessionManager, BroadcasterAdapter, EventListener
    │   │   │   └── out/persistence/   ← JPA 엔티티 + Spring Data + 어댑터
    │   │   └── infrastructure/
    │   │       ├── config/            ← AppProperties, SecurityConfig, WebSocketConfig
    │   │       ├── security/          ← JwtTokenProvider, JwtAuthenticationFilter
    │   │       └── scheduler/         ← Room/Message Expiration
    │   └── resources/
    │       └── application*.yml       ← default / local / dev / test
    └── test/kotlin/com/geekchat/server/
        ├── domain/                    ← 순수 단위 테스트
        ├── application/service/       ← MockK 기반
        └── integration/               ← @SpringBootTest + H2(MODE=PostgreSQL)
```

## 4. 헥사고날 레이어 규칙 (절대 규칙)

| 레이어 | 의존 가능 | 의존 금지 | 비고 |
|---|---|---|---|
| `domain/` | (없음) | Spring, JPA, Jackson, 외부 라이브러리 | 순수 Kotlin data class만 |
| `application/port/` | `domain/` | adapter, infrastructure | 인터페이스만 |
| `application/service/` | `domain/`, `application/port/`, Spring `@Service`/`@Transactional` | adapter, infrastructure | 비즈니스 로직 |
| `adapter/in/*` | `application/`, `domain/` | 다른 adapter | controller/handler |
| `adapter/out/*` | `application/port/`, `domain/` | 다른 adapter | port 구현 |
| `infrastructure/` | 자유 | (제한 없음) | config/security/scheduler |

**위반 시 import 정렬 단계에서 발견되어야 함.** 위반 발견 시 즉시 수정하고 ArchUnit 테스트 추가 검토.

## 5. 도메인 용어집

| 용어 | 정의 | 코드 위치 |
|---|---|---|
| **User** | 채팅 사용자. `accountId`가 있으면 SSA 계정의 사용자다(계정 하나에 최대 한 명, `AccountUserService`가 첫 요청에서 만든다). 없으면 `passwordHash`(로컬) 또는 `UserProvider`(OAuth)를 가진 GeekChat 자체 가입자. `status: ACTIVE/WITHDRAWN`. | `domain/model/User.kt` |
| **UserProvider** | OAuth 연동 정보. (provider, providerId) UNIQUE. 한 User에 여러 provider 가능. | `domain/model/UserProvider.kt` |
| **ChatRoom** | 대화방. `type: DIRECT(1:1, 최대 2명) / GROUP(최대 100명)`. `expiresAt?` 있으면 임시 방. `lastMessageAt`은 `ChatRoomRepository.recordMessageAt`(필요한 컬럼만 UPDATE)으로만 옮긴다. | `domain/model/ChatRoom.kt` |
| **ChatRoomMember** | (user, room) 멤버십. `lastReadAt`로 읽음 표시 추적. 이 값은 `ChatRoomMemberRepository.advanceLastReadAt`(조건부 UPDATE)으로만 옮긴다. | `domain/model/ChatRoomMember.kt` |
| **Message** | 메시지. `clientMessageId` UUID 멱등성 키. `expiresAt?` 있으면 자동 삭제. | `domain/model/Message.kt` |
| **InviteLink** | 8자 코드 초대 링크. TTL + 사용 횟수 제한. | `domain/model/InviteLink.kt` |
| **RefreshToken** | 14일 opaque UUID. rotation 방식 (사용 즉시 삭제 → 재발급). | `domain/model/RefreshToken.kt` |
| **ChatEvent** | 도메인 이벤트 sealed class. ApplicationEventPublisher로 발행 → ChatEventListener에서 WS 브로드캐스트. | `domain/event/ChatEvent.kt` |
| **ChatError** | 모든 에러 타입 sealed class. 서비스 메서드는 `Either<ChatError, T>` 반환. | `domain/error/ChatError.kt` |
| **Either** | 자체 구현 ROP 모나드 (Arrow 미사용). | `domain/error/Either.kt` |

## 6. 핵심 컨벤션 (꼭 지킬 것)

1. **서비스는 예외 던지지 않는다.** `Either<ChatError, T>` 반환만. 컨트롤러에서 `fold`로 ResponseEntity 변환. `Left`를 돌려줘도 트랜잭션은 커밋되므로, 이미 쓴 것을 되돌려야 하면 `setRollbackOnly()`를 부른다(`MessageService.sendMessage`).
2. **도메인 → JPA 매핑**: JPA 엔티티에 `toDomain()` 인스턴스 메서드 + `fromDomain()` companion. 도메인은 JPA를 모른다. 예외: `Message`는 `fromDomain()` 없이 `SpringDataMessageRepository.insertUnlessSent`가, SSA 계정의 첫 `User`는 `SpringDataUserRepository.insertUnlessTaken`이 컬럼을 직접 적어 저장한다. `users.account_id`는 INSERT 때만 쓴다(`updatable = false`).
3. **JPA 엔티티는 `class` + `var`**. 도메인 모델은 `data class` + `val`. `with*` 메서드로 불변 업데이트.
4. **Soft delete**: 메시지/방은 `@SQLRestriction("deleted_at IS NULL")`. **유저는 `status` enum 사용** (조인 깨짐 방지).
5. **WebSocket 브로드캐스트**: `ApplicationEventPublisher.publishEvent(ChatEvent.X)` → `ChatEventListener` (`@TransactionalEventListener(AFTER_COMMIT)` + `@Async`)에서 처리. 트랜잭션 커밋 전 발송 방지. `RoomMemberJoined`(세션을 방에 등록)는 참여 응답 전에 끝나야 하므로 `@Async`를 붙이지 않는다. 이벤트는 트랜잭션 안에서 발행한다(밖에서 발행하면 조용히 버려진다).
6. **principal = `users.id`**. 토큰은 두 종류이고 `AccessTokenAuthenticator` 하나가 REST와 WebSocket 모두에서 확인한다. SSA 토큰(Ed25519)은 `sub`가 SSA 계정 id라 `users.account_id`로 사용자를 찾고, 역할은 토큰이 아니라 `users.role`에서 읽는다. GeekChat 토큰(HMAC)은 `sub`가 `users.id`이고 계정 병합 S5에서 없앤다. JwtAuthenticationFilter가 userId(String)를 principal로 세팅. 컨트롤러에서 `@AuthenticationPrincipal userId: String`로 받음.
7. **`@field:NotBlank`/`@field:Pattern`**으로 request DTO 검증. Bean Validation 사용.
8. **멱등성**: 메시지 전송은 `clientMessageId` UNIQUE 제약 + 사전 조회 + 저장(`INSERT ... ON CONFLICT DO NOTHING`) 3중 방어. 첫 전송이 끝나기 전에 온 재시도는 저장에서 걸러 첫 메시지를 돌려준다. 저장이 중복 오류로 실패하게 두면 PostgreSQL에서는 트랜잭션 전체가 중단되어 다시 조회할 수 없다.
9. **테스트 작성 시**: 단위는 MockK, 통합은 `@SpringBootTest @ActiveProfiles("test", "dev")` + H2(MODE=PostgreSQL). 로그인이 필요하면 `GET /auth/dev-login?name=X`로 토큰을 얻는다. 테스트 소스에만 있는 대역이다(`support/TestLogin.kt`). H2가 운영과 다르게 답하는 것(오류 문구, 거부하는 글자)은 `DbErrorLogPrivacyTest`처럼 프로필 없이 Testcontainers PostgreSQL에 붙인다.
10. **로그에 메시지 content 포함 시**: `// TODO: Remove content from log before production` 주석 필수.

## 7. 빌드/실행/테스트 명령

```bash
# 의존성/빌드
./gradlew build                      # 빌드 + 모든 테스트
./gradlew bootJar                    # 프로덕션 JAR 생성

# 테스트
./gradlew test                       # 전체 테스트 (현재 91개)
./gradlew test --tests "*AuthServiceTest*"

# 로컬 실행 (local 프로필 — 자기완결: datasource+secret 포함, env 불필요)
docker compose -f docker-compose.dev.yml up -d          # PostgreSQL 16 (host 5433)
./gradlew bootRun --args='--spring.profiles.active=local'
# 주: dev 프로필은 통합 테스트(@ActiveProfiles "test","dev")와 공유하는 JPA 시맨틱 전용 —
#     로컬 실행엔 local 사용. 5433 점유 시 docker-compose.dev.yml 포트 + DB_PORT 동시 변경.

# Docker
docker compose --env-file .env.docker up -d --build
docker compose logs -f app
docker compose down
```

## 8. 프로필 의미

| 프로필 | DB | ddl-auto | 용도 |
|---|---|---|---|
| (default) | PostgreSQL (Supabase, `currentSchema=geekchat`, SSL require) | **validate** | 프로덕션. 스키마는 Flyway가 바꾼다 |
| `local` | PostgreSQL 16 (`docker-compose.dev.yml`, host 5433) | **update** | 로컬 실행. 자기완결(datasource 포함) + show-sql |
| `dev` | (지정 안 함) | (지정 안 함) | show-sql만. 통합 테스트(`test`,`dev`)와 공유 |
| `test` | H2 in-memory (MODE=PostgreSQL) | **create-drop** | JVM 테스트. 빠른 부팅 |

**스키마 변경은 마이그레이션으로만 한다.** 엔티티를 바꾸면 `app/src/main/resources/db/migration`에 다음 번호 파일을 더한다. 빠뜨리면 `FlywayNewDatabaseTest`가 실패한다(엔티티가 만들 스키마와 마이그레이션이 만든 스키마를 비교한다). 여기에는 `geekchat` 스키마의 DDL만 둔다. `ssa` 스키마에 행을 만드는 백필은 SSA Flyway가 맡고, 스키마를 넘는 FK는 두지 않는다. Flyway는 `local`과 `test`에서 꺼져 있다.

실제 PostgreSQL에 붙는 테스트(`Flyway*Test`, `DbErrorLogPrivacyTest`)는 운영의 접속 설정을 그대로 쓴다. `UsersAccountIdUniqueMigrationTest`는 V2만 Flyway API로 따로 본다. 방언 검증 테스트는 아직 없다. 필요하면 SSA의 `ScheduleOverlapQuery*Test` 패턴을 참고한다.

## 9. 주요 환경 변수

| 변수 | 기본값 | 설명 |
|---|---|---|
| `SPRING_PROFILES_ACTIVE` | (없음) | local / dev / test / 비움(prod) |
| `DB_HOST` / `DB_PORT` / `DB_NAME` / `DB_USERNAME` / `DB_PASSWORD` | localhost/5432/postgres/(없음)/(없음) | 앱이 읽는 DB 자격증명 (local 프로필은 5433/geekchat/geekchat/geekchat) |
| `DB_SCHEMA` / `DB_SSLMODE` | geekchat / require | 접속 스키마와 SSL 모드 |
| `DB_ROOT_PASSWORD` | (없음) | 옛 `docker-compose.yml`의 mysql 서비스만 사용 |
| `JWT_SECRET` | dev fallback | ≥32자. GeekChat 자체 토큰용 |
| `SSA_PUBLIC_KEYS_PATH` | (없음) | SSA 토큰을 검증할 공개키 PEM 파일 경로. 비우면 SSA 토큰을 거부하고, 파일을 읽지 못하면 기동하지 않는다 |
| `SSA_DB_SCHEMA` | (없음) | 같은 DB에 있는 SSA의 스키마 이름. 채팅 아이디를 바꿀 때 다른 회원의 로그인 아이디(`account.username`)인지 본다. 비우면 보지 않고, 읽지 못하면 기동하지 않는다 |
| `FRONTEND_URL` | http://localhost:3000 | CORS origin (단일) |
| `FRONTEND_ORIGIN_PATTERNS` | https://*.vercel.app | 추가 origin 패턴 (CSV) |
| `OAUTH_CALLBACK_URL` | http://localhost:8080/auth/callback | 양 provider 공통 콜백 |
| `GOOGLE_CLIENT_ID` / `GOOGLE_CLIENT_SECRET` | — | Google Cloud Console 발급 |
| `NAVER_CLIENT_ID` / `NAVER_CLIENT_SECRET` | — | Naver Developers 발급 |

## 10. v1과의 관계

- v1(`~/Work/geek-chat/geek-chat-server/`)은 NestJS + MikroORM + Socket.io. **수정 금지**.
- v1 OAuth 흐름은 v2 트랙 B에서 포팅 중. v1의 `auth.controller.ts:259-317`이 token-exchange 로직, `auth.service.ts:56-135`가 3-tier 매칭 로직의 기준 코드.
- DB 스키마는 호환되도록 설계되었으나 v1↔v2 간 데이터 마이그레이션은 필요 없음 (별도 인프라).

## 11. 자주 보는 파일 (북마크)

- 인증: `infrastructure/security/AccessTokenAuthenticator.kt`(토큰 확인), `SsaTokenVerifier.kt`, `JwtTokenProvider.kt`, `application/service/AuthService.kt`, `infrastructure/config/SecurityConfig.kt`
- 채팅: `application/service/ChatRoomService.kt`, `MessageService.kt`
- WebSocket: `adapter/in/websocket/ChatWebSocketHandler.kt`, `ChatEventListener.kt`
- 영속: `adapter/out/persistence/entity/*.kt`, `adapter/out/persistence/adapter/*.kt`
- 설정: `src/main/resources/application.yml`, `build.gradle.kts`
- 배포: `Dockerfile`, `docker-compose.yml`, `deploy/nginx.conf`

## 12. 작업 시 체크리스트

작업 종료 전 반드시:
- [ ] `./gradlew test` 모두 통과
- [ ] 새 도메인 모델/JPA 필드는 `toDomain`/`fromDomain` 양쪽 매핑. `Message`의 필드는 `toDomain`과 `insertUnlessSent`. `User`의 필드는 첫 요청에서 만들 때도 필요하면 `insertUnlessTaken`에도
- [ ] 새 ChatError는 `ChatErrorMapping.toResponseEntity()` 매핑 (sealed when으로 컴파일러가 강제)
- [ ] 새 엔드포인트는 `docs/API.md`에 추가
- [ ] 새 WS 이벤트는 `docs/WEBSOCKET.md`에 추가
- [ ] 엔티티 변경 시 `db/migration`의 다음 번호 파일, 도메인 변경 시 `docs/DATABASE.md` 동기화

---

# 2부. 에이전트 호출 가이드와 코드 규칙

이 파일은 Claude/Codex/Gemini 등 에이전트 도구들이 GeekChat v2에서 작업할 때 따라야 할 라우팅과 규칙을 정의한다.

## 1. 에이전트 라우팅 (요청 유형별)

| 요청 유형 | 권장 에이전트 / 스킬 |
|---|---|
| 코드베이스 탐색 ("X 함수 어디 있어?") | `Explore` 서브에이전트 |
| 새 기능 설계 ("임시 방 기능 추가") | `Plan` 서브에이전트 → 검토 → 메인 에이전트 |
| 버그 수정 (재현 가능) | `work-runbooks` 의 bug-fix 런북, `diagnosing-bugs` 또는 `tdd` 스킬 |
| 리팩토링 (구조만 변경, 기능 동일) | `work-runbooks` 의 refactoring 런북 |
| 보안 이슈 검토 | 내장 `/security-review` |
| 테스트 추가 | `tdd` 스킬 |
| 문서 업데이트 | 메인 에이전트 |
| 배포/인프라 변경 | 본 메인 에이전트 |
| Spring Boot/JPA 사용법 모르겠음 | 메인 에이전트가 공식 문서를 확인 (`fact-check-first`) |

## 2. 작업 흐름 (3개 이상 파일 수정 시)

1. **분석**: `Explore` 에이전트로 영향 범위 파악
2. **계획 제시**: 변경 계획을 사용자에게 보여주고 승인 받음 (`ExitPlanMode`)
3. **구현**: 도메인 → 포트 → 어댑터 → 서비스 → 컨트롤러 → 테스트 순서
4. **검증**: `./gradlew test` (단위 + 통합) 모두 통과
5. **커밋**: 작업 단위가 명확하면 atomic commit (작은 단위 권장)

## 3. 코드 작성 절대 규칙

### 3.1 도메인 레이어
- `domain/` 어디에도 `import jakarta.persistence.*`, `import org.springframework.*` 절대 금지
- `data class` + `val` 만 사용. 변경은 `copy()` 또는 `with*()` 메서드
- `Instant`로 시간 다루기 (LocalDateTime 금지)
- 검증 실패 시 `IllegalArgumentException`이 아니라 서비스 레이어에서 `Either.Left(ChatError.X)`로 변환

### 3.2 서비스 레이어
- 모든 public 메서드는 `Either<ChatError, T>` 반환 (Unit 반환은 `Either<ChatError, Unit>`)
- `@Transactional`은 명시적으로 (메서드 단위)
- DB 변경 후 도메인 이벤트 발행: `eventPublisher.publishEvent(ChatEvent.X(...))`
- 순환 의존성 금지: 서비스 ↔ 어댑터 직접 참조 안 됨, 항상 포트를 거침

### 3.3 어댑터 레이어
- `adapter/out/persistence/entity/`: JPA 엔티티는 `class` + `var` (Hibernate proxy 호환)
- `toDomain()` / `fromDomain()` companion 매핑은 모든 필드 round-trip 보장 (RoundTripMappingTest로 검증)
- `adapter/in/web/dto/`: 요청/응답 DTO는 도메인 모델 직접 노출 금지. `from(domain)` factory 사용
- 어댑터는 다른 어댑터를 import 하지 않는다. 공통 로직은 `application/`로 빼거나 `infrastructure/`로 분리

### 3.4 테스트
- **테스트 파일은 스펙이다**. 실패 시 프로덕션 코드를 고치지, 테스트를 고치지 않는다 (단, 새 기능 추가로 테스트가 새로 필요한 경우 제외)
- 단위 테스트: MockK `mockk<>()`, `every {}`, `slot<>()`, `verify {}` 패턴
- 통합 테스트: `@SpringBootTest @AutoConfigureMockMvc @ActiveProfiles("test", "dev")`
- `application.yml` 변경 시 `test` 프로필도 함께 검토

## 4. 커밋 메시지 스타일

```
<type>: <subject>

<body — 왜 변경했는지>

Co-Authored-By: Claude <noreply@anthropic.com>
```

타입: `feat`, `fix`, `chore`, `docs`, `test`, `refactor`. 기존 커밋(`df7d227`) 스타일 따르기.

## 5. 절대 하지 말 것

- 테스트 없이 새 기능 머지 (단위 + 통합 모두 추가)
- `Either` 우회해서 예외로 에러 처리
- 도메인에 JPA/Spring 의존성 추가
- `application.yml`에 시크릿 하드코딩 (env var로만)
- `git push --force` (단, `git-master` 에이전트가 명시적으로 안전 확인한 경우 제외)
- v1 NestJS 코드 수정 (`~/Work/geek-chat/geek-chat-server/`은 read-only)

## 6. 문서 업데이트 의무

다음 변경 시 반드시 해당 문서 동기화:

| 변경 | 업데이트할 문서 |
|---|---|
| 새 REST 엔드포인트 | `docs/API.md` |
| 새 WebSocket 이벤트 | `docs/WEBSOCKET.md` |
| 새 도메인 모델/필드 | `db/migration`의 다음 번호 파일 + `docs/DATABASE.md` + 1부 5절 도메인 용어집 |
| 헥사고날 레이어 규칙 변경 | `docs/ARCHITECTURE.md` + 1부 4절 |
| 배포 절차 변경 | `docs/DEPLOYMENT.md` |
| 환경 변수 추가 | 1부 9절 + `.env.docker.example` |

## 7. 위임 시 프롬프트 작성 규칙

서브에이전트 호출 시:
- 컨텍스트(목적, 범위) 명확히
- 읽어야 할 파일 절대 경로 명시
- 결과 형식 지정 (테이블, 다이어그램 등)
- 응답 길이 제한 ("under 300 words")
- 단일 책임: 한 에이전트에 여러 일 시키지 말고 분할

## 8. 모델 선택 기준

모델 이름은 적지 않는다. 새 모델이 나올 때마다 문서가 낡기 때문이다. 작업 성격으로 나눈다.

| 작업 성격 | 권장 설정 |
|---|---|
| 단순 조회, 짧은 답변 | 가볍고 빠른 모델, 추론 강도 낮게 |
| 일반 구현/리팩토링 | 기본 모델 |
| 아키텍처 설계, 복잡한 디버깅 | 가장 성능이 높은 모델, 추론 강도 높게 |
