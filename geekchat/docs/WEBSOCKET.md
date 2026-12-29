# WebSocket Events

GeekChat v2는 STOMP를 사용하지 않고 **Raw WebSocket + JSON envelope** 방식이다.

## 1. 연결

```
Client: new WebSocket(`wss://api.<domain>/ws?token=<JWT_ACCESS_TOKEN>`)
```

- **URL**: `/ws`
- **인증**: query string `?token=<accessToken>`. SSA 로그인 토큰과 GeekChat 토큰을 모두 받는다(`API.md` Conventions)
- **Subprotocol**: 없음

연결 시 서버가:
1. JWT 검증 (실패 → `error` 메시지 발송 후 `POLICY_VIOLATION`으로 close)
2. Rate limit (재연결 2초 미만 → `RATE_LIMITED`로 거부)
3. Max 3 connections per user 검증
4. 사용자의 모든 방에 자동 join
5. `connected` 프레임 발송(4.10). 4번까지 끝났다는 신호다

소켓이 열린 것(`onopen`)은 1번보다 앞이다. 열린 뒤에도 거절될 수 있고, 4번이 끝나기 전의 이벤트는 오지 않을 수 있다.

연결된 동안 서버는 25초마다 WebSocket ping 프레임을 보낸다. 브라우저와 OkHttp는 pong으로 자동 응답하므로 클라이언트 코드는 필요 없다.
60초 넘게 pong이 없으면 다음 ping 차례에 서버가 `4500`(SESSION_NOT_RELIABLE)으로 닫는다(5절. 마지막 pong부터 길어야 약 85초). 네트워크가 끊긴 연결이 열린 것처럼 남지 않게 하려는 것이고,
클라이언트는 이 종료를 일반 끊김처럼 재연결하면 된다. 클라이언트가 보낸 메시지는 생존 신호로 세지 않는다.

**토큰 만료.** SSA 토큰으로 연 연결은 그 토큰이 만료되면(길어야 10초 뒤) 서버가 `TOKEN_EXPIRED` 오류 프레임을 보내고 `1008`로 닫는다.
만료된 토큰으로 연결했을 때와 같은 모양이다. SSA 토큰은 갱신 수단이 없으므로 클라이언트는 다시 로그인하게 한다. 같은 토큰으로 재연결하지 않는다.
GeekChat 토큰으로 연 연결은 만료되어도 닫지 않는다(지금까지와 같다).

## 2. 메시지 envelope 형식

모든 메시지는 다음 JSON 형식:
```json
{ "type": "<event-name>", "data": { ... } }
```

## 3. Inbound 이벤트 (Client → Server)

### 3.1 send_message
```json
{
  "type": "send_message",
  "data": {
    "roomId": "uuid",
    "content": "Hello!",
    "clientMessageId": "uuid",
    "ttlSeconds": 0,
    "replyToMessageId": null,
    "burnAfterRead": false
  }
}
```
- `clientMessageId`: 클라이언트 생성 UUID (멱등성 키, 전역 UNIQUE 제약). 같은 발신자가 같은 방에 같은 값으로 다시 보내면 저장된 메시지로 `message_ack`가 온다. 첫 전송이 아직 처리 중이어도 같다(그 전송이 끝난 뒤에 온다). 다른 발신자나 다른 방의 메시지가 이미 그 값을 쓰고 있으면 `error`(`SEND_FAILED`, "Message not found: {clientMessageId}")가 온다. 이때는 새 UUID로 다시 보낸다
- `content`: 비었거나 공백뿐이면 거절한다. 길이 상한은 4,000(`Message.MAX_CONTENT_LENGTH`)이고, 받은 그대로(앞뒤 공백 포함)의 UTF-16 길이로 센다(JS와 Kotlin의 `.length`. 이모지는 보통 2). 넘으면 저장하지 않고 `error`(`SEND_FAILED`, "Message too long (max 4000)")로 답하며 연결은 그대로다. 클라이언트가 글을 자를 때는 이모지 가운데를 자르지 않아야 한다. 짝을 잃은 서로게이트는 `?`로 바뀌어 전달된다
- `ttlSeconds`: 0(영구) / 30 / 300 / 3600 / 86400. 메시지가 자동 삭제되는 시간(초)

응답:
- 성공 시 `message_ack` (발신자에게만)
- 실패 시 `error`. 요청에 `clientMessageId`가 있었으면 오류에도 같은 값이 실린다(4.9 참고)
- 전송을 처리하는 사이에 방이 먼저 만료됐으면 저장하지 않고 `error`(`SEND_FAILED`, "Not a member of this chat room")로 답한다. 만료된 뒤에 보낸 것과 같은 답이다
- 모든 멤버에게 `new_message` 브로드캐스트 (트랜잭션 커밋 후 비동기)
- 보낸 사람은 그 방을 이 메시지까지 읽은 것이 된다. 읽은 위치(`lastReadAt`)가 메시지의 `createdAt`으로 앞으로만 움직이고, 이때는 `read_update`를 보내지 않는다. 클라이언트는 `senderId`가 자신인 `new_message`를 받으면 그 방을 `createdAt`까지 읽은 것으로 다룬다. 같은 `clientMessageId`로 다시 보낸 요청은 읽은 위치를 움직이지 않는다

### 3.2 typing_start
```json
{ "type": "typing_start", "data": { "roomId": "uuid" } }
```
DB 저장 없음. 보낸 사람이 그 방의 멤버일 때만(멤버십 조회 1회) 같은 방의 다른 멤버에게 `typing_indicator` 즉시 브로드캐스트. 멤버가 아니면 응답 없이 버린다.

### 3.3 mark_read
```json
{ "type": "mark_read", "data": { "roomId": "uuid", "lastReadMessageId": "uuid" } }
```
`ChatRoomMember.lastReadAt`을 그 메시지의 `createdAt`으로 옮긴다. 앞으로만 움직이고, 여러 요청이 겹쳐도 가장 늦은 시각이 남는다.
실제로 움직였을 때만 모든 멤버에게 `read_update`를 브로드캐스트한다. 이미 그 뒤까지 읽었으면 보내지 않는다. burn-after-read 삭제는 읽은 위치가 움직였는지와 관계없이 일어난다.
`lastReadMessageId`가 `roomId`의 메시지일 때만 읽음 표시와 burn-after-read 삭제가 일어난다. 다른 방의 메시지면 아무것도 바뀌지 않는다(응답 없음).

## 4. Outbound 이벤트 (Server → Client)

### 4.1 message_ack
```json
{
  "type": "message_ack",
  "data": { "clientMessageId": "uuid", "serverId": "uuid" }
}
```
발신자에게만. `serverId`는 서버가 부여한 메시지 ID.

### 4.2 new_message
```json
{
  "type": "new_message",
  "data": {
    "id": "uuid", "roomId": "uuid", "senderId": "uuid",
    "content": "Hello!", "type": "TEXT",
    "createdAt": "2026-04-15T...",
    "expiresAt": null,
    "replyToMessageId": null,
    "burnAfterRead": false
  }
}
```
방 모든 멤버에게 (발신자 포함). 트랜잭션 AFTER_COMMIT 후 비동기.
- `replyToMessageId` (M2 P0): null이 아니면 해당 메시지에 대한 답장. 클라이언트는 인용 UI 표시.
- `burnAfterRead` (M2 spike): true면 발신자 외의 누군가가 mark_read하는 순간 hard delete + `message_burned` 브로드캐스트.

### 4.3 typing_indicator
```json
{ "type": "typing_indicator", "data": { "roomId": "uuid", "userId": "uuid" } }
```
방의 다른 멤버에게 (발신자 제외).

### 4.4 read_update
```json
{ "type": "read_update", "data": { "roomId": "uuid", "userId": "uuid", "lastReadAt": "..." } }
```
방 모든 멤버에게. `mark_read`로 읽은 위치가 움직였을 때만 보낸다(3.3). 메시지를 보내서 움직인 것은 보내지 않는다(3.1). 다른 멤버의 읽음을 표시하는 클라이언트는 그 멤버가 보낸 `new_message`도 그 `createdAt`까지 읽은 것으로 다룬다. 끊겨 있던 동안의 내 읽은 위치는 `GET /api/rooms`의 `lastReadAt`으로 받는다.

### 4.5 room_expiring
```json
{ "type": "room_expiring", "data": { "roomId": "uuid", "roomName": "...", "expiresAt": "..." } }
```
만료 10분 전 1회 발송. (RoomExpirationScheduler가 발행, 중복 방지)

### 4.6 room_expired
```json
{ "type": "room_expired", "data": { "roomId": "uuid", "roomName": "..." } }
```
방 정리 트랜잭션이 커밋된 뒤(AFTER_COMMIT, 비동기). 클라이언트는 방 목록에서 제거 처리. 정리가 롤백되면 보내지 않는다.

### 4.7 message_expired
```json
{ "type": "message_expired", "data": { "roomId": "uuid", "messageIds": ["uuid", ...] } }
```
1분마다 hard delete된 메시지 ID 배치. 삭제 트랜잭션이 커밋된 뒤에 보내므로(AFTER_COMMIT, 비동기), 이 이벤트를 받고 REST로 다시 읽어도 지운 메시지는 나오지 않는다. 클라이언트는 해당 메시지 UI 제거.

### 4.8 message_burned (M2 spike — Burn-on-Read)
```json
{ "type": "message_burned", "data": { "roomId": "uuid", "messageId": "uuid" } }
```
`burnAfterRead=true` 메시지를 발신자가 아닌 멤버가 read한 직후 발행. 해당 메시지는 DB에서 hard delete됨.
클라이언트는 받자마자 UI에서 메시지 제거. 송신자에게도 동일하게 브로드캐스트되어 양쪽 모두에서 사라진다.

### 4.9 error
```json
{ "type": "error", "data": { "code": "TOKEN_EXPIRED", "message": "Token expired" } }
```

`send_message`에서 난 오류에는 선택 필드 `clientMessageId`가 붙는다. 클라이언트는 이 값으로 실패한 대기 메시지를 찾는다.
```json
{ "type": "error", "data": { "code": "SEND_FAILED", "message": "Not a member of this chat room", "clientMessageId": "uuid" } }
```
- `SEND_FAILED`: 항상 붙는다
- `INVALID_DATA`: 요청에 `clientMessageId`가 있었을 때만 붙는다(`clientMessageId is required` 오류에는 없음)
- 그 밖의 오류에는 붙지 않는다
- 처리 중 서버 예외(DB 장애 등)는 `error` 프레임 없이 `1011`로 연결이 닫힌다(5절)

에러 코드:
| code | 의미 |
|---|---|
| `NO_TOKEN` | 토큰 없이 연결 시도 |
| `TOKEN_EXPIRED` | 만료된 토큰으로 연결했거나, 연결한 SSA 토큰이 만료됨 |
| `INVALID_TOKEN` | JWT 변조/잘못됨, 탈퇴한 채팅 사용자의 SSA 토큰 |
| `RATE_LIMITED` | 재연결 너무 빠름 (2초 미만) |
| `MAX_CONNECTIONS` | 동시 연결 4개 시도 (3 초과) |
| `AUTH_ERROR` | 기타 인증 실패 |
| `NOT_AUTHENTICATED` | 메시지 처리 시 인증 컨텍스트 없음 |
| `INVALID_FORMAT` | JSON 파싱 실패 |
| `UNKNOWN_EVENT` | 모르는 type 값 |
| `INVALID_DATA` | 필수 필드 누락 |
| `SEND_FAILED` | sendMessage 비즈니스 로직 실패 |

### 4.10 connected
```json
{ "type": "connected", "data": {} }
```
연결마다 한 번, 그 연결에만. 토큰과 연결 수 검사를 통과하고 사용자의 모든 방에 들어간 뒤에 보낸다. 거절된 연결에는 `error`만 가고, 방을 읽다가 서버 오류가 나면 `error`도 없이 `1011`로 닫힌다. 두 경우 모두 이 프레임은 가지 않는다.
- 이 프레임을 받은 뒤에 REST로 다시 조회하면 그 사이의 메시지를 놓치지 않는다. 받은 뒤에 저장된 메시지는 이벤트로 오고, 그 전에 저장된 메시지는 조회에 나온다. 첫 연결과 재연결 모두 같다. 조회 방법은 6절을 따른다
- 같은 메시지가 이벤트와 조회 양쪽으로 올 수 있으니 `id`로 합친다. 조회 응답을 기다리는 사이에 온 `message_burned`와 `message_expired`도 응답에 적용해야 지운 메시지가 되살아나지 않는다
- 항상 첫 프레임인 것은 아니다. 방에 들어가는 중에 온 다른 이벤트가 먼저 올 수 있으므로, 이 프레임 전에 온 이벤트도 버리지 않는다
- 이 프레임을 보내지 않는 이전 서버도 있다. 클라이언트는 기다리는 시간에 상한을 두고, 넘으면 연결된 것으로 보고 조회한다. 그 뒤에 이 프레임이 늦게 오면 한 번 더 조회한다

## 5. 연결 종료 코드

| Close Code | 사유 |
|---|---|
| `1000` (NORMAL) | 클라이언트 정상 종료 |
| `1008` (POLICY_VIOLATION) | 인증 실패, SSA 토큰 만료, Rate Limit, Max Connections. 직전의 `error` 프레임 `code`로 구분한다 |
| `1003` (NOT_ACCEPTABLE) | 바이너리 메시지. 지원하지 않는다(8,192바이트를 넘으면 `1009`) |
| `1009` (TOO_BIG) | 텍스트 메시지 하나(JSON 전체, 여러 프레임으로 나뉘면 합친 길이)가 32,768자를 넘음(`application.yml`의 `textBufferSize`). `error` 프레임 없이 닫힌다. 본문 상한을 지키면 이스케이프로 늘어나도 여기에 닿지 않는다 |
| `1011` (SERVER_ERROR) | 서버 내부 오류 |
| `4500` (SESSION_NOT_RELIABLE) | 60초 넘게 ping에 답이 없음. 재연결 대상 |

## 6. 클라이언트 재연결 전략 (권장)

```javascript
class ChatWebSocketClient {
  connect() {
    this.ws = new WebSocket(this.urlWithToken())
    // connected를 보내지 않는 서버를 위한 상한. 늦게 온 connected도 ready()를 다시 부른다
    this.ws.onopen = () => { this.readyTimer = setTimeout(() => this.ready(), 3000) }
    this.ws.onclose = (e) => {
      clearTimeout(this.readyTimer)
      if (e.code === 1008) {
        // POLICY_VIOLATION: 같은 토큰으로 바로 다시 연결해도 같은 결과다. 직전 error 프레임의 code를 본다
        if (this.lastErrorCode === 'RATE_LIMITED') { setTimeout(() => this.connect(), 3000); return }
        this.onTokenRejected() // SSA 토큰이면 다시 로그인, GeekChat 토큰이면 refresh 후 재연결
        return
      }
      // 지수 백오프, max 30s
      this.backoff = Math.min((this.backoff || 1000) * 2, 30000)
      setTimeout(() => this.connect(), this.backoff)
    }
    this.ws.onmessage = (e) => {
      const frame = JSON.parse(e.data)
      if (frame.type === 'connected') { clearTimeout(this.readyTimer); this.ready() }
      this.handle(frame)
    }
  }
  // onopen에서 바로 부르지 않는다. 열린 뒤에 거절되는 연결도 있다
  ready() { this.backoff = 0; this.refetch() }
}
```

- 토큰 만료 시: GeekChat 토큰은 REST `/auth/refresh` → 새 token으로 재연결. SSA 토큰은 다시 로그인
- POLICY_VIOLATION 즉시 재시도 금지 (rate limit 더 악화됨)
- `connected`를 받은 직후 방 목록(`GET /api/rooms`)과 보고 있는 방의 최신 메시지(`GET /api/rooms/:id/messages`)를 커서 없이 다시 조회하고 `id`로 합친다
- 끊긴 동안의 메시지를 `direction=forward&cursor=`로 이어 받으려면 커서를 **끊기기 전** 값으로 고정한다. 새 연결의 이벤트로 커서를 옮기면 그 앞의 메시지를 건너뛴다. 시각이 겹친 메시지를 위해 커서를 몇 초 앞으로 당기고, 결과가 `limit`보다 적을 때까지 반복한다

## 7. 구현 위치

- 핸들러: `adapter/in/websocket/ChatWebSocketHandler.kt`
- 세션 관리: `adapter/in/websocket/WebSocketSessionManager.kt`
- 하트비트(ping, 무응답 세션 종료): `websocket/` 모듈의 `infrastructure/WebSocketHeartbeat.kt`
- 토큰이 만료된 세션 종료: `websocket/` 모듈의 `presentation/ExpiredSessionCloser.kt`
- 핸들러 예외 처리(토큰을 뺀 로그, 1011 종료): `websocket/` 모듈의 `infrastructure/TokenFreeErrorLogDecorator.kt`
- 브로드캐스트 어댑터: `adapter/in/websocket/WebSocketBroadcasterAdapter.kt`
- 도메인 이벤트 → WS 변환: `adapter/in/websocket/ChatEventListener.kt`
- 설정: `infrastructure/config/WebSocketConfig.kt` (path `/ws` 등록 + CORS)
