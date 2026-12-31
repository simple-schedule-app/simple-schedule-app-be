# API Reference

이 문서는 모든 REST 엔드포인트의 요청/응답 계약을 정의한다. WebSocket은 `WEBSOCKET.md` 참조.

## Conventions

- **Base URL**: `https://api.<domain>` (production), `http://localhost:8080` (local)
- **Auth**: `Authorization: Bearer <accessToken>`. SSA의 `POST /login`이나 가입 응답의 `accessToken`을 그대로 쓴다.
  - 채팅에 따로 가입하거나 로그인하지 않는다. 채팅 서버는 토큰을 발급하거나 갱신하지 않는다.
  - 처음 온 회원이면 첫 요청이 채팅 사용자를 만든다. 닉네임과 username의 초기값은 SSA 로그인 아이디이고, 다른 채팅 사용자가
    그 username을 이미 쓰거나 채팅의 username 규칙에 맞지 않으면 username만 `null`로 만든다.
  - 채팅에서 탈퇴한 사용자는 401이고, 응답만으로는 만료와 구분되지 않는다. 다시 로그인해도 풀리지 않는다.
- **Content-Type**: `application/json`
- **Error 응답**:
  ```json
  { "statusCode": 401, "message": "...", "error": "Unauthorized" }
  ```
  - 요청 형식 오류도 같은 형식이다: 필드 검증 실패, JSON 파싱 실패, 필수 파라미터 누락은 400, 없는 경로는 404,
    허용하지 않는 메서드는 405. 필드 검증 실패의 `message`는 `<필드>: <제약 메시지>`를 필드 이름 순으로 쉼표로
    이은 것이고 입력값은 넣지 않는다. 문구는 고정 계약이 아니니 파싱하지 말고 상태 코드로 분기한다.
  - 이 형식이 아닌 응답: 보호된 경로에 토큰이 없거나 유효하지 않으면 **본문 없는 401**, 처리하지 못한 서버 오류(500)와
    관리자 전용 경로의 권한 거부(403)는 Spring Boot 기본 본문(`timestamp`, `status`, `error`, `path`)이다.
- **타임스탬프**: ISO-8601 (`2026-04-15T00:00:00Z`)

## 1. Auth

채팅 자체의 가입, 로그인, 토큰 갱신, 로그아웃, 탈퇴, OAuth(`/auth/signup`, `/auth/login`, `/auth/refresh`, `/auth/logout`, `/auth/withdraw`,
`/auth/google`, `/auth/naver`, `/auth/callback`, `/auth/link-provider`, `/auth/oauth/complete-signup`)는 계정 병합 S5에서 없앴다. 부르면 404다.

### 1.1 [USER] GET /auth/me
- **Auth**: 필요
- **Response 200**:
  ```json
  { "id": "uuid", "nickname": "Alice", "username": "alice", "profileImageUrl": null }
  ```
  - `id`는 채팅 사용자 id다. SSA의 `memberId`와 다르다. 메시지의 `senderId`와 비교할 때 이 값을 쓴다.
- **Errors**: 401

## 2. Users

### 2.1 [USER] GET /api/users/search?q=X
- **Auth**: 필요
- **Query**: `q` (1자 이상)
  - `@username` 형식: 정확 매칭
  - 그 외: 닉네임 ILIKE 부분 매칭
- **Response 200**:
  ```json
  [{ "id": "uuid", "nickname": "...", "username": "...", "profileImageUrl": null }, ...]
  ```
  최대 10개. 본인 제외.

### 2.2 [USER] PATCH /api/users/me/username
- **Auth**: 필요
- **Request**: `{ "username": "new_username" }`
- **Response 200**: `{ "username": "new_username" }`
  - `^[a-z0-9_]{3,20}$`. 공백을 지우거나 소문자로 바꿔 주지 않는다.
- **Errors**: 400 (InvalidUsername), 403 (AccountWithdrawn, 저장하는 사이에 탈퇴함), 409 (UsernameAlreadyTaken)
  - 409는 다른 채팅 사용자가 쓰는 값이거나 다른 회원의 SSA 로그인 아이디다. 두 경우를 응답으로 구분하지 않는다.
  - 내 SSA 로그인 아이디로 되돌리는 것은, 이미 쓰는 채팅 사용자가 없으면 된다. SSA 로그인 아이디 자체는 바뀌지 않는다.

### 2.3 [USER] PATCH /api/users/me/nickname
- **Auth**: 필요
- **Request**: `{ "nickname": "정다은" }`
  - 앞뒤 공백을 지운 뒤 1-20자(UTF-16 길이). 다른 사람과 겹쳐도 된다.
  - 거절: 보이는 글자가 하나도 없는 이름, 줄바꿈과 제어 문자, 반으로 잘린 이모지, `deleted_user_`로 시작하는 이름(탈퇴한 사용자의 이름 형식).
- **Response 200**: `{ "nickname": "정다은" }`. 저장한 값이라 보낸 값과 다를 수 있다.
- **Errors**: 400 (InvalidNickname), 403 (AccountWithdrawn, 저장하는 사이에 탈퇴함)
- 실시간 이벤트는 없다. 다른 사람은 방 목록, 메시지, 검색을 다음에 조회할 때 새 이름을 본다(지난 메시지의 `senderNickname`도 바뀐다).

## 3. Rooms

### 3.1 [ROOM] GET /api/rooms
- **Auth**: 필요
- **Response 200**:
  ```json
  [
    {
      "id": "uuid",
      "type": "DIRECT",
      "name": null,
      "lastMessageAt": "2026-04-15T...",
      "lastReadAt": "2026-04-15T...",
      "expiresAt": null,
      "members": [
        {"userId": "uuid", "nickname": "...", "profileImageUrl": null}
      ]
    }
  ]
  ```
  `lastMessageAt` DESC 정렬.
  - `lastReadAt`: **요청한 사용자**가 이 방을 읽은 위치(읽은 메시지의 `createdAt`). 한 번도 읽지 않았으면 `null`. `mark_read`와 메시지 전송이 앞으로만 옮긴다. 마지막 메시지가 내가 보낸 것이면 `lastMessageAt`과 같다(이 동작이 배포된 뒤에 보낸 메시지부터). 다른 멤버의 읽은 위치는 싣지 않는다. 방 생성(3.2)과 초대 참여(4.2) 응답에는 없다
  - 한계: 마지막 메시지가 만료나 burn-after-read로 지워져도 `lastMessageAt`은 그대로다. 읽기 전에 지워졌으면 남은 메시지를 모두 읽어도 다음 메시지가 올 때까지 `lastReadAt`이 `lastMessageAt`보다 이르다
  > HATEOAS(Phase 7): 목록은 plain 최상위 배열 유지 — `_embedded`/per-element `_links` 없음(프론트 배열 계약 보존).

### 3.2 [ROOM] POST /api/rooms
- **Auth**: 필요
- **Request**:
  ```json
  { "memberIds": ["uuid"], "name": "Optional Group Name", "ttlHours": 24 }
  ```
  - `memberIds.size==1 && name==null` → DIRECT (기존 있으면 반환)
  - 그 외 → GROUP
  - `ttlHours`: null(영구) / 24 / 168 / 720 (GROUP만 적용)
- **Response 200**:
  ```json
  {
    "id": "uuid", "type": "GROUP", "name": "Project Team",
    "expiresAt": "2026-04-16T...",
    "members": [{"userId": "uuid", "nickname": "..."}]
  }
  ```
  > HATEOAS(Phase 7, additive): 위 필드에 더해 `_links`가 추가된다 — `self`(`/api/rooms/{id}`), `mute`, `invite-link`. 기존 필드는 그대로. `POST /api/invite/{code}/join`(4.2) 응답도 동일하게 래핑.
- **Errors**: 404 (UserNotFound), 400 (RoomFull)

### 3.3 [MESSAGE] GET /api/rooms/{id}/messages?cursor=X&limit=50&direction=backward
- **Auth**: 필요 (방 멤버만)
- **Query**:
  - `cursor`: ISO-8601 (생략 시 최신부터)
  - `limit`: 1-100, 기본 50
  - `direction`: `forward` | `backward` (기본)
- **Response 200**:
  ```json
  [
    {
      "id": "uuid", "senderId": "uuid", "senderNickname": "Alice",
      "content": "Hello!", "type": "TEXT",
      "createdAt": "2026-04-15T...",
      "expiresAt": null,
      "replyToMessageId": null,
      "burnAfterRead": false
    }
  ]
  ```
- **Errors**: 403 (NotRoomMember), 404 (RoomNotFound), 400 (Invalid cursor)

### 3.4 [ROOM] PATCH /api/rooms/{id}/mute
방 알림 끄기/켜기 (M2 P0).
- **Auth**: 필요 (방 멤버만)
- **Request**: `{ "muted": true }`
- **Response 200**: `{ "muted": true }`
- **Errors**: 403 (NotRoomMember)
- 효과: 사용자별 `ChatRoomMember.muted` 토글. 푸시 알림 라우팅 시 사용 (M2 P1).

## 4. Invite Links

### 4.1 [INVITE] POST /api/rooms/{roomId}/invite-link
- **Auth**: 필요 (방 멤버만)
- **Request**: `{ "ttlHours": 24, "maxUses": null }`
- **Response 200**:
  ```json
  { "code": "AbC12dEf", "roomId": "uuid", "expiresAt": "...", "maxUses": null, "currentUses": 0 }
  ```
- **Errors**: 404 (RoomNotFound), 403 (NotRoomMember), 400 (InviteNotAllowedForDirectRoom: 1:1 방은 초대 링크를 만들 수 없다. 멤버 확인 뒤에 검사한다)

### 4.2 [INVITE] POST /api/invite/{code}/join
- **Auth**: 필요
- **Response 200**: 방 객체 (POST /api/rooms 응답과 동일)
- **Errors**: 404 (InviteLinkNotFound), 410 (InviteLinkExpired, InviteLinkMaxUsesReached), 409 (AlreadyRoomMember), 400 (RoomFull, InviteNotAllowedForDirectRoom: 1:1 방을 가리키는 링크)

## 5. AI (관리자 전용)

### 5.1 [ADMIN] POST /api/ai/chat
- **Auth**: 필요 + **ADMIN role** (`@PreAuthorize("hasRole('ADMIN')")`). 일반 사용자 403, 익명 401
- **Request**: `{ "message": "이 방 요약해줘" }`
- **Response 200**: `{ "reply": "..." }`
- provider는 서버 config `spring.ai.model.chat`(`AI_CHAT_PROVIDER`, 기본 `anthropic`)로 선택 — `anthropic` | `openai` | `ollama`. 코드 변경 없이 교체
- AI provider 키 미설정 시: `reply`에 "AI chat is not configured..." 안내 반환 (앱은 정상 동작, 사람:사람 채팅 무영향)

## 6. Health

### 6.1 GET /health
- **Auth**: 없음
- **Response 200**:
  ```json
  { "status": "ok", "db": "connected", "uptime": 123.45, "timestamp": "..." }
  ```
  DB 끊긴 경우 `status: "degraded"`, `db: "disconnected"`.

## 7. HTTP Status 매핑 (ChatError → HTTP)

| ChatError | HTTP |
|---|---|
| TokenNotProvided / TokenExpired / InvalidToken / NotAuthenticated | 401 |
| AccountWithdrawn / NotRoomMember | 403 |
| UserNotFound / RoomNotFound / MessageNotFound / InviteLinkNotFound | 404 |
| InviteLinkExpired / InviteLinkMaxUsesReached | 410 |
| UsernameAlreadyTaken / DirectRoomAlreadyExists / AlreadyRoomMember | 409 |
| InvalidUsername / InvalidNickname / MessageTooLong / EmptyMessage / RoomFull / InviteNotAllowedForDirectRoom / RateLimited / MaxConnectionsExceeded | 400 |
| Internal | 500 |

## 8. curl 예제

```bash
# TOKEN은 SSA의 POST /login이 준 accessToken이다
TOKEN="eyJ..."
curl -H "Authorization: Bearer $TOKEN" :8080/auth/me

# Create DIRECT room
curl -X POST :8080/api/rooms -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d '{"memberIds":["other-user-uuid"]}'
```
