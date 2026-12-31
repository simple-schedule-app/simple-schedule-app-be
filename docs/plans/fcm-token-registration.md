# FCM 기기 토큰 등록과 발송 바로잡기 (전체 검토 B1)

> 상태: 1단계 구현(2026-12-06, V6), 2단계 구현(2026-12-22). 3단계는 계획. 오너 결정은 D1(a), D2(a), D3(a), D4(b).
> 기준 코드: develop `39ad440` (2026-12-06). 1단계 구현 기준은 develop `60c235a`.

## 1. 문제

**증상:** 어떤 회원은 FCM 푸시를 전혀 받지 못하고, 서버에는 실패 기록도 재시도도 남지 않는다.

**진짜 문제:** 한 회원이 기기 토큰 행을 둘 이상 가지면 그 회원의 FCM 발송이 매번 예외로 끝나고, 그 예외는 삼켜진다. 행이 둘이 되는 일은 정상 사용(앱을 포그라운드로 올리기, 기기 둘, 재설치)만으로 생긴다.

**비어 있는 결정:** "토큰 하나는 누구의 것인가, 회원 하나는 기기를 몇 개 가질 수 있는가"가 정해진 적이 없다. 그래서 스키마에 제약이 없고, 조회는 회원당 하나를 가정한다.

## 2. 확인한 사실

| # | 사실 | 근거 |
|---|---|---|
| F1 | 등록은 매번 새 행을 INSERT한다. 같은 토큰이 다시 와도 그렇다 | `notification/.../fcm/application/FcmService.java:33-35` |
| F2 | `fcm_token` 테이블에 UNIQUE가 없고 두 컬럼 모두 NULL을 허용한다 | `app/src/main/resources/db/migration/V1__baseline.sql:141-146` |
| F3 | 조회는 회원당 하나를 돌려주는 `Optional<FcmTokenEntity> findByMemberId`다. 행이 둘 이상이면 Spring Data가 `IncorrectResultSizeDataAccessException`을 던진다 | `.../fcm/infrastructure/persistence/FcmTokenJpaRepository.java:9` |
| F4 | 토큰이 없으면 `getByMemberId`가 `FCM_TOKEN_NOT_FOUND`를 던진다. 그래서 `FcmService`의 null 분기(실패 기록)는 닿지 않는 코드다 | `.../fcm/domain/FcmTokenRepository.java:18-20`, `FcmService.java:39-43` |
| F5 | 단건 알림 경로는 모든 예외를 잡아 ERROR 로그만 남긴다. F3, F4의 예외는 여기서 사라지고, `failed_notification`에 남지 않으므로 FCM 재시도 스케줄러도 다시 보내지 않는다 | `.../notification/application/NotificationFacade.java:46-47` |
| F6 | 재시도 경로는 토큰이 없으면 예외를 받아 재시도 횟수만 올린다. 토큰이 생길 때까지 의미 없는 시도를 반복한다 | `FcmService.java:66-70`, `NotificationRetryService.java:68-70` |
| F7 | B10(PR #104)의 SSE 대체 경로도 `sendFcmNotification`을 부른다. 토큰이 없으면 Redis 리스너 경계에서 ERROR 한 줄로 끝난다 | `.../notification/infrastructure/SseDeliveryFallbackAdapter.java:24` |
| F8 | 등록 API는 `GET /fcm/token` + `FCM-TOKEN` 헤더다(상태를 바꾸는 GET). 회원은 인증 토큰에서만 정한다 | `.../fcm/presentation/FcmController.java:23-27` |
| F9 | Android는 로그인 상태에서 앱이 STARTED가 될 때마다 등록한다(`repeatOnLifecycle` 안의 `distinctUntilChanged`가 매번 새로 시작). 토큰 갱신 때도 등록한다 | Android `MainActivity.kt:66-77`, `fcm/SsaFirebaseMessagingService.kt:32-35` |
| F10 | 로그아웃 때 토큰을 지우는 API가 없다. 로그아웃한 기기는 다른 회원이 그 기기에서 등록할 때까지 이전 회원의 푸시를 계속 받는다 | `FcmController.java`(엔드포인트 하나뿐) |
| F11 | Android 기록: firebase-messaging 25.1.0부터 토큰 API가 deprecated이고 후속 API는 FID를 넘긴다. "서버도 FID로 보내야 한다"고 적혀 있다. 이 서버 쪽 주장은 BE에서 아직 확인하지 않았다 | Android `HANDOFF.md:401-408` |
| F12 | Flyway는 운영(PostgreSQL)에서만 돈다. 로컬(MySQL)과 테스트(H2)는 엔티티로 스키마를 만든다 | `app/src/main/resources/application.yml:42-44`, `application-prod.yml:31-35` |

## 3. 운영 데이터 사전 확인 (오너, Supabase Restore 뒤)

마이그레이션이 지울 행과 지금 푸시가 끊긴 회원 수를 먼저 센다.

```sql
-- 같은 토큰이 여러 행인 경우(정리 대상)
SELECT fcm_token, COUNT(*) AS rows, COUNT(DISTINCT member_id) AS members
FROM ssa.fcm_token GROUP BY fcm_token HAVING COUNT(*) > 1;

-- 행이 둘 이상이라 지금 FCM 발송이 예외로 끝나는 회원
SELECT member_id, COUNT(*) AS rows, COUNT(DISTINCT fcm_token) AS tokens
FROM ssa.fcm_token GROUP BY member_id HAVING COUNT(*) > 1;

-- 쓸 수 없는 행(V6 1단계가 지운다)
SELECT COUNT(*) FROM ssa.fcm_token WHERE fcm_token IS NULL OR fcm_token ~ '^[[:space:]]*$' OR member_id IS NULL;
```

## 4. 설계

### 4.1 소유 모델: 토큰 하나는 회원 하나, 회원 하나는 토큰 여럿

- `fcm_token.fcm_token`에 UNIQUE를 건다. 회원은 기기 수만큼 행을 가진다.
- 같은 토큰이 다른 회원으로 등록되면 그 행의 `member_id`를 새 회원으로 옮긴다. 한 기기에서 계정을 바꾼 경우다. `(member_id, fcm_token)` UNIQUE로 두면 한 기기가 두 회원의 푸시를 함께 받는다(개인정보 노출).

### 4.2 등록: 토큰 기준 upsert

- 토큰으로 찾아서 없으면 INSERT, 있으면 `member_id`만 갱신하고, 같으면 아무것도 하지 않는다. 포그라운드마다 오는 등록(F9)은 쓰기 없이 끝난다.
- 동시에 같은 토큰이 두 번 오면 하나가 UNIQUE 위반을 낸다. PostgreSQL은 위반이 난 트랜잭션을 abort하므로 **재시도는 새 트랜잭션에서** 한 번 한다(서비스 메서드 바깥에서 잡거나 `REQUIRES_NEW`). `IDENTITY` 키라 INSERT는 `save` 시점에 바로 나가므로 위반을 그 자리에서 잡을 수 있다.
- 구현(1단계): 등록 서비스는 트랜잭션을 열지 않아 저장소 호출마다 자기 트랜잭션을 쓴다. 저장소 포트의 `save`가 UNIQUE 위반을 `DuplicateFcmTokenException`으로 알리면 서비스가 한 번 다시 읽어 소유자를 맞춘다. JPA 경로에서 Spring은 이 위반을 `DuplicateKeyException`이 아니라 일반 `DataIntegrityViolationException`으로 바꾸므로(PostgreSQL 실측), 어댑터는 Hibernate가 판정한 제약 종류(UNIQUE)로 가린다.
- 입력 검증(1단계, 리뷰 반영): 비었거나 공백뿐인 토큰과 열 길이(255자)를 넘는 토큰은 저장소에 닿기 전에 400(`FT1`, `FCM_TOKEN_INVALID`)으로 거절한다. 빈 토큰을 받으면 UNIQUE 하나를 모든 요청이 나눠 가져 회원 사이를 오가고, 긴 토큰은 저장에서 500이 된다.
- 방식은 "결정할 것" D2에서 고른다.

### 4.3 발송: 회원의 모든 토큰으로

- 포트를 `List<FcmToken> findAllByMemberId(Long memberId)`로 바꾼다. 없으면 빈 목록이다. `Optional`과 `getByMemberId`는 지운다.
- 토큰마다 보낸다(지금처럼 토큰별 비동기, 또는 `sendEachForMulticastAsync` 묶음 전송. 둘 다 firebase-admin 9.11.0에 있다). 결과는 토큰별로 처리한다(`MessagingErrorCode`).
  - `UNREGISTERED`: 그 토큰 행을 지운다. 다시 보내도 성공하지 않는다. 등록이 같은 행을 다른 회원으로 옮기는 중이었으면 등록이 다시 읽어 새 행으로 넣는다.
  - `SENDER_ID_MISMATCH`: 지우지 않고 다른 실패처럼 다룬다(오너 결정 2026-12-22. 처음 계획은 지우기였다). 서버의 Firebase 키를 잘못 배포하면 모든 토큰에서 나오므로, 지우면 보내는 족족 멀쩡한 토큰이 사라진다. 진짜로 다른 프로젝트의 토큰이면 재시도 상한까지 실패하고 끝난다.
  - `INVALID_ARGUMENT`: 지우지 않는다. 메시지 내용이 잘못돼도 나오는데, firebase-admin 9.11.0의 예외에는 토큰이 원인인지 가리는 값이 없고 오류 문구로 가리는 것은 문구가 바뀌면 깨진다.
  - 그 밖의 실패: 실패 기록을 남기되 **어느 토큰이 실패했는지** 함께 남긴다(D3). 그래야 재시도가 성공한 기기에 중복으로 보내지 않는다.
  - 재시도는 기록된 기기가 아직 그 회원의 것일 때만 보낸다. 그사이 다른 회원이 그 기기에서 로그인했으면 보내지 않고 기록을 정리한다. 토큰을 남기기 전의 기록(NULL)은 전처럼 모든 기기로 보낸다.
  - **받아들인 유실(오너 결정 2026-12-22):** 재설치나 토큰 교체로 토큰이 바뀌면, 바뀌기 직전에 옛 토큰으로 나간 알림은 새 토큰으로 다시 가지 않는다. 1단계는 모든 기기로 재시도해 받을 수도 있었지만, 이미 받은 기기에 중복이 갔다.
  - 재시도가 끝난 기록은 토큰을 비운다. 재시도 상한에 닿은 기록에는 토큰이 남으며, 보존 기간은 정하지 않았다.
- **토큰이 없으면 실패가 아니다.** INFO 로그를 남기고 그냥 끝낸다. 예외를 던지지 않고 실패 기록도 남기지 않는다(F4, F5, F7의 ERROR가 사라진다). 재시도 대상 회원에게 토큰이 없으면 그 실패 기록은 지운다(F6).

### 4.4 스키마 (V6, 운영 PostgreSQL)

1. NULL 행과 비었거나 공백뿐인 토큰 행을 지운다.
2. 같은 토큰의 행 중 가장 최근(`fcm_id` 최대) 하나만 남긴다. 같은 토큰을 두 회원이 가졌다면 마지막 등록자가 남는다. 이는 4.1의 "옮기기"와 같은 결과다.
3. 두 컬럼을 `NOT NULL`로 바꾸고, `UNIQUE (fcm_token)`과 `member_id` 인덱스를 만든다.
4. D3에서 토큰별 재시도를 고르면 `failed_notification`에 `fcm_token varchar(255) NULL`을 더한다(SSE 실패와 이전 행은 NULL).
- 엔티티에도 같은 UNIQUE를 선언해 테스트(H2) 스키마가 운영과 같은 제약을 갖게 한다(F12). 로컬(MySQL, `ddl-auto: update`)은 기존 열의 NULL 허용을 바꾸지 않고, 중복 행이 있으면 UNIQUE 추가가 조용히 실패한다(Hibernate 기본 `DROP_RECREATE_QUIETLY`). 로컬의 기존 `fcm_token`은 비우거나 지운 뒤 다시 띄운다.
- 지우는 행은 같은 토큰의 중복이거나 보낼 수 없는 행이라 발송 대상이 줄지 않는다. 되돌리려면 V6 전 백업에서 복원한다.
- 되돌린 뒤 다시 배포하기 전: Flyway는 V6를 적용된 것으로 보아 다시 돌리지 않는다. 되돌린 동안 옛 코드가 넣은 중복과 백업에서 되살린 행이 남으므로 V6의 1, 2단계와 `ADD CONSTRAINT` 줄을 손으로 다시 실행한다. 빠뜨리면 `ddl-auto: validate`는 UNIQUE를 보지 않아 앱이 그대로 뜨고, 경합 방어가 꺼지며, 행이 둘인 토큰은 단건 조회(`findByFcmToken`)가 결과 둘로 실패한다.
- 손으로 돌리는 SQL의 스키마: 앱은 JDBC URL의 `currentSchema=ssa`로 `ssa`를 보지만 SQL Editor 같은 앱 밖 세션은 그렇지 않다. 백업과 `DROP CONSTRAINT`는 `ssa.`를 붙여 적었고, 스키마를 붙이지 않은 V6 본문을 다시 돌릴 때는 같은 실행의 맨 앞에 `SET search_path TO ssa;`를 둔다.

### 4.5 API

- 1단계에서는 `GET /fcm/token` 계약을 그대로 둔다. 동작만 멱등 upsert가 되므로 Android를 바꾸지 않아도 된다.
- 3단계(D4): `PUT /fcm/token`(등록, 멱등)과 `DELETE /fcm/token`(로그아웃 때 이 기기 토큰 해제)을 더하고, Android가 옮긴 뒤 `GET`을 지운다. F10의 개인정보 문제는 `DELETE`가 있어야 닫힌다.
- Web에도 `GET /fcm/token`을 부르는 함수 `registerFcmToken`이 있지만 호출하는 곳이 없다(Web `lib/api/notification.ts:22`, 같은 파일의 테스트 `lib/api/notification.test.ts`만 참조. Web `origin/main` `0fdef11`, 2026-12-06 확인). `GET`을 지울 때 Web 세션이 이 함수와 테스트를 같이 정리한다.

### 4.6 FID 전환 대비 (토큰 API 모양이 바뀔 수 있음)

- F11이 맞다면 등록값이 토큰에서 FID로 바뀌고, 서버의 발송 방식도 바뀐다. 이 계획은 FID를 구현하지 않는다(서버 쪽 사실을 아직 확인하지 않았다).
- 대신 바꾸기 쉽게 둔다. 등록과 발송은 "기기 등록값" 하나를 키로 다루고, FID가 필요해지면 `registration_type`(TOKEN, FID) 컬럼을 더해 UNIQUE를 `(registration_type, 값)`으로 넓힌다. 그 전환은 Android HANDOFF의 순서(BE가 둘 다 지원 → Android 전환 → 토큰 소멸 뒤 토큰 경로 제거)를 따른다.
- 먼저 확인할 것: FCM HTTP v1이 FID를 발송 대상으로 받는지, 받는다면 어떤 필드인지(공식 문서와 firebase-admin 9.11.0 API).

## 5. 결정할 것 (오너)

| # | 질문 | 선택지와 대가 | 추천 |
|---|---|---|---|
| D1 | 소유 모델 | (a) 토큰 UNIQUE, 회원당 여러 기기(4.1) / (b) 회원당 토큰 하나, 마지막 등록만 남김: 기기 둘이면 한쪽만 받는다 | (a) |
| D2 | upsert 구현 | (a) JPA로 찾고 저장, UNIQUE 위반 때 새 트랜잭션에서 한 번 더: PostgreSQL, MySQL, H2 모두 같은 코드 / (b) 네이티브 `INSERT ... ON CONFLICT DO UPDATE`: 한 문장이라 경합이 없지만 PostgreSQL 전용이라 H2로 검증할 수 없고 로컬 MySQL과 갈린다 | (a). 경합은 Testcontainers PostgreSQL 동시성 테스트로 확인 |
| D3 | 실패 재시도 단위 | (a) `failed_notification`에 실패한 토큰을 남겨 그 토큰에만 재시도(컬럼 하나 추가) / (b) 회원 단위로 재시도: 성공한 기기에도 다시 간다 | (a), V6에 함께 |
| D4 | 로그아웃 해제와 API 정리 | (a) 이번에 `PUT`/`DELETE` 추가와 Android 변경까지 / (b) 1단계만 하고 2단계는 Android 일정에 맞춤 | (b). 단 F10은 출시 전에 닫을지 따로 정한다 |

## 6. 단계와 PR

| 단계 | 내용 | 검증 | 되돌리기 |
|---|---|---|---|
| 1 (BE, 마이그레이션) | V6(4.4 1~4), 엔티티 UNIQUE, 토큰 기준 upsert, `findAllByMemberId`로 모든 토큰에 발송, 토큰 없음은 조용히 끝냄. 재시도도 모든 토큰으로 가고, 토큰이 없으면 실패 기록을 지운다 | 아래 테스트 + 운영 사전 확인 쿼리 재실행(중복 0) | 이미지를 되돌리기 **전에** `ALTER TABLE ssa.fcm_token DROP CONSTRAINT uk_fcm_token_fcm_token;`. 옛 코드는 같은 토큰을 매번 INSERT하므로 UNIQUE가 남아 있으면 등록이 실패한다. 지운 행은 V6 전 백업에서. 다시 배포하기 전에 V6의 1, 2단계와 `ADD CONSTRAINT`를 손으로 다시 실행(4.4) |
| 2 (BE) | 토큰별 실패 처리, 무효 토큰 삭제, 토큰별 재시도 | 오류 코드별 단위 테스트 | 1단계가 먼저 배포돼 있으면 revert(스키마는 1단계에서 이미 반영). 1단계와 같은 배포로 나갔으면 이미지를 되돌리는 것이 V6 이전 코드로 가는 것이므로 1단계의 되돌리기 순서(`DROP CONSTRAINT` 먼저)를 따른다 |
| 3 (BE + Android, Web 정리) | `PUT`/`DELETE /fcm/token`, Android 로그아웃 해제와 등록 시점 정리, 이후 `GET` 제거. `GET` 제거 때 Web의 쓰이지 않는 `registerFcmToken`과 그 테스트도 정리(4.5) | Android 에뮬레이터 수신 확인 | 엔드포인트 추가만이라 `GET`을 지우기 전까지는 revert로 충분 |

## 7. 테스트

- **2단계(구현):** 기기별 기록, 등록이 풀린 토큰 삭제, 지정 기기 재시도, 주인이 바뀐 기기에 보내지 않기는 `FcmServicePerDeviceFailureTest`가, 오류 코드 가르기는 `FcmMessageSenderTest`가 본다. 발송 실패부터 저장, 재시도까지 토큰이 빠지지 않고 이어지는지는 `FcmPerDeviceRetryIntegrationTest`(H2)가 본다. 매퍼, 재시도 서비스, 어댑터에서 토큰을 빠뜨린 변이를 각각 잡는 것을 확인했다. 기존 테스트는 고치지 않았다.
- **단위(서비스):** 같은 토큰 재등록은 쓰기 0회, 다른 회원의 같은 토큰은 회원만 바뀜, 토큰 없음은 예외와 실패 기록 없이 끝남, 토큰 둘이면 두 번 발송, 무효 토큰 오류면 그 행 삭제.
- **JPA(H2):** 엔티티 UNIQUE가 걸려 같은 토큰 두 번째 INSERT가 실패한다. 어댑터는 그 위반만 `DuplicateFcmTokenException`으로 바꾸고 NOT NULL 위반은 그대로 던진다(`FcmTokenRepositoryAdapterTest`, 판정을 뒤집은 변이 둘을 각각 잡는 것 확인).
- **로그:** 경합 테스트가 위반 로그에 제약 이름은 남고 토큰 값은 없는지 본다. 운영 설정에 같은 드라이버 속성(`logServerErrorDetail: false`)이 있는지는 `ProdDataSourceErrorDetailTest`가 고정한다.
- **PostgreSQL(Testcontainers):** V6를 중복 데이터 위에 돌려 행 수와 남는 행을 확인한다. 같은 토큰 동시 등록 두 건이 행 하나로 끝난다. 네이티브 SQL이나 마이그레이션은 H2만으로 검증하지 않는다(AGENTS.md).
- **회귀:** FCM 재시도(`NotificationRetryTimeoutTest`, `NotificationRetrySchedulerFailureTest`)는 재시도 반환형을 그대로 둬서 수정 없이 통과한다. B10 대체 경로(`SseFallbackRedisIntegrationTest`)와 `NotificationIntegrationTest`, `FcmServiceSuccessTest`, `FcmServiceFailureTest`는 옛 포트(`getByMemberId`)를 stub하므로 그대로는 통과하지 못한다. 처음 이 절에 "그대로 통과"라고 적은 것은 틀렸다. 1단계에서 승인을 받아 stub 이름만 바꿨고, `FcmServiceFailureTest`의 "토큰이 없으면 실패를 저장한다" 두 건은 4.3대로 스펙을 뒤집었다. V6 때문에 `SchemaBaselineValidationTest`의 버전 목록에 6을 더했다. `AccountMigrationTest`의 V5 무작업 케이스는 끝까지 migrate한 뒤 버전 1~5를 정확히 비교해 V6에서 깨졌고, 승인을 받아 `target("5")`로 고정했다(V7 이상에서도 다시 깨지지 않는다).
- **1단계에서 남긴 것(2단계에서 해소):** 1단계의 실패 기록에는 토큰이 없어, 기기 N개가 모두 실패하면 재시도 한 바퀴에 N×N건이 나갔다. 2단계는 기기마다 자기 토큰으로 기록하므로 N건이다.

## 8. 운영 체크리스트

- 로그(1단계 구현): 등록 결과 중 신규와 회원 이동은 INFO, 변화 없음은 DEBUG(포그라운드마다 와서 INFO면 소음이다). 등록 로그는 토큰을 남기지 않고 memberId와 fcmId만 남긴다. 발송 실패 로그는 끝 6자만(`FcmApiFutureCallback`). DB 제약 위반의 Detail에는 값이 그대로 들어가므로 운영 드라이버 속성 `logServerErrorDetail: false`로 뺀다.
- 지표(아직 없음, 후속 후보. `UNREGISTERED`는 토큰 삭제 INFO 로그로만 보인다): 등록 결과별 건수, 회원당 토큰 수 분포, 발송 결과를 FCM 오류 코드별로, 무효 토큰 삭제 건수.
- 알람: FCM 발송 실패율이 기준을 넘을 때(오류 코드별로 나눠, `UNREGISTERED` 급증은 앱 배포 문제의 신호). 토큰 없음은 알람 대상이 아니다.

## 9. 이 계획 밖

- SSE와 FCM 중 하나만 보내는 정책(B4)은 바꾸지 않는다.
- FID 발송 구현(4.6)은 서버 쪽 사실을 확인한 뒤 별도 계획으로 한다.
