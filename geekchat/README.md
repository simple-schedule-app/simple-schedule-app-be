# GeekChat Server v2

Kotlin/Spring Boot 기반 실시간 채팅 서버.

기존 NestJS + MikroORM + Socket.io 서버를 Kotlin + Spring Boot + JPA + Raw WebSocket으로 마이그레이션.
Spring MVC + Virtual Threads(Java 21)로 비동기 프레임워크 없이 다수의 동시 연결을 처리한다.

> 모듈러 모놀리스 전면 마이그레이션(Boot 4.1 + Spring Modulith + Spring AI + HATEOAS) 진행 중 —
> 로드맵과 진행 상태는 [`docs/MIGRATION.md`](docs/MIGRATION.md) 참고.

## Tech Stack

| 항목 | 기술 |
|---|---|
| Language | Kotlin 2.0, Java 21 |
| Framework | Spring Boot 3.4, Spring MVC |
| Concurrency | Virtual Threads |
| Database | MySQL 8.0 (utf8mb4) + JPA/Hibernate 6 |
| WebSocket | Raw WebSocket (TextWebSocketHandler) |
| Auth | SSA가 발급한 JWT 검증 (jjwt) + Spring Security |
| Architecture | Pragmatic Hexagonal |
| Test | JUnit 5, MockK, H2 (MODE=MySQL), Testcontainers |
| Deploy | Docker Compose + Nginx (TLS) |

## Profiles

| 프로필 | DB | ddl-auto | 용도 |
|---|---|---|---|
| (default) | PostgreSQL | validate | 프로덕션. 스키마는 Flyway(`app/src/main/resources/db/migration`)가 바꾼다 |
| `local` | PostgreSQL (docker-compose.dev.yml) | update | 로컬 실행(자기완결: datasource+secret 포함) |
| `dev` | (상속) | update | JPA 개발 시맨틱. 통합 테스트와 공유 |
| `test` | H2 (MODE=PostgreSQL) | create-drop | JVM 테스트 |

## Local Development

```bash
# Prerequisites: Java 21, Docker

# 0. (최초 1회) git 훅 활성화 — push 전에 `./gradlew build`(컴파일+테스트+조립)를 자동 실행해
#    깨진 코드가 origin/CI에 올라가는 것을 차단한다. (긴급 우회: git push --no-verify)
./gradlew installGitHooks

# 1. 로컬 의존성(MySQL) 기동 — host 3310
docker compose -f docker-compose.dev.yml up -d

# 2. 앱 실행 (local 프로필: 위 MySQL에 자동 연결, env 설정 불필요)
./gradlew bootRun --args='--spring.profiles.active=local'

# 3. 헬스체크
curl http://localhost:8080/health
# {"status":"ok","db":"connected",...}

# 테스트 (H2. Flyway*Test, DbErrorLogPrivacyTest 등은 Docker 필요)
./gradlew test

# 의존성 기동 종료 (데이터 보존)
docker compose -f docker-compose.dev.yml down
```

### 로컬에서 로그인하기

채팅 서버는 토큰을 만들지 않는다. SSA로 로그인해 받은 토큰을 쓰고, 두 서버가 같은 키 쌍을 봐야 한다. 로컬 SSA는 키 파일이 없으면 HS512로
발급하고, 채팅은 그 토큰을 거부한다(401).

```bash
# 저장소 밖에 한 번만 만든다. 개인키를 커밋하지 않는다
# macOS에 들어 있는 openssl(LibreSSL)은 ed25519를 모른다. "Algorithm ed25519 not found"면 Homebrew의 openssl로 한다
mkdir -p ~/.ssa-local && cd ~/.ssa-local
openssl genpkey -algorithm ed25519 -out token-private.pem
openssl pkey -in token-private.pem -pubout -out token-public.pem
```

| 서버 | 환경변수 |
|---|---|
| SSA | `TOKEN_PRIVATEKEYPATH`(개인키 경로), `TOKEN_PUBLICKEYSPATH`(공개키 경로) |
| 채팅 | `SSA_PUBLIC_KEYS_PATH`(공개키 경로), `PORT=8081`(둘 다 기본이 8080이라 겹친다) |

채팅의 기동 로그에 `ssa_tokens_on`이 있고, 그 `keyIds`에 SSA의 `token_signing`이 남긴 `kid`가 있으면 맞다.

> 3310 포트가 점유 중이면 `docker-compose.dev.yml`의 포트 매핑과 `DB_PORT`를 함께 바꾼다.

## Docker (production image)

프로덕션 스택(app + MySQL + Nginx/TLS)은 `docker-compose.yml` + `Dockerfile`을 사용한다.
상세 배포 절차는 [`docs/DEPLOYMENT.md`](docs/DEPLOYMENT.md), 빠른 참조는 [`deploy/README.md`](deploy/README.md).

> 이 구성만으로는 아무도 로그인하지 못한다. 이 서버는 SSA가 발급한 토큰만 받는다. 운영 배포는 저장소 루트의 `deploy/README.md`를 따른다.

```bash
cp .env.docker.example .env.docker   # 시크릿 채우기
docker compose --env-file .env.docker up -d --build
```

## API 계약

정식 카탈로그는 다음 문서가 SSOT다:

- REST: [`docs/API.md`](docs/API.md)
- WebSocket: [`docs/WEBSOCKET.md`](docs/WEBSOCKET.md)
- DB 스키마: [`docs/DATABASE.md`](docs/DATABASE.md)
- 아키텍처: [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md)

WebSocket 연결: `ws[s]://host/ws?token=<JWT>`

## Architecture

```
com.geekchat.server/
├── domain/           # Pure Kotlin models, events, errors (no JPA)
├── application/      # Use cases, port interfaces
├── adapter/
│   ├── in/web/       # REST controllers
│   ├── in/websocket/ # WebSocket handler
│   └── out/persistence/ # JPA entities, repositories
└── infrastructure/   # Security, config, schedulers
```

## Environment Variables

| Variable | Required | Description |
|---|---|---|
| `SSA_PUBLIC_KEYS_PATH` | **Yes** | SSA 로그인 토큰을 검증할 공개키 PEM 파일. 비우면 뜨기는 하지만 모든 토큰을 거부한다 |
| `DB_HOST` / `DB_PORT` / `DB_NAME` / `DB_USERNAME` / `DB_PASSWORD` | prod | DB 접속 정보 |
| `FRONTEND_URL` | No | CORS origin (default: http://localhost:3000) |
| `FRONTEND_ORIGIN_PATTERNS` | No | 추가 CORS 패턴 (CSV, default: https://*.vercel.app) |
| `PORT` | No | Server port (default: 8080) |
| `SPRING_PROFILES_ACTIVE` | No | `local` / `dev` / `test` / 비움(prod) |
