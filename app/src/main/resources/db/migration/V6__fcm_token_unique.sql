-- V6: FCM 기기 토큰은 토큰 하나에 행 하나 (docs/plans/fcm-token-registration.md 4.1, 4.4, 오너 결정 D1(a), D3(a))
--
-- 토큰 하나는 회원 하나, 회원 하나는 토큰 여럿이다. 등록은 토큰 기준 upsert가 되고 발송은 회원의 모든 토큰으로 간다.
-- 지우는 행은 쓸 수 없는 행(토큰이나 회원이 NULL)과 같은 토큰의 옛 행뿐이라 발송 대상 기기는 줄지 않는다.
--
-- 운영 적용 전(오너): 계획 3절의 사전 확인 쿼리로 지울 행 수를 보고, fcm_token을 백업한다.
--   CREATE TABLE fcm_token_backup_v6 AS SELECT * FROM fcm_token;
-- 되돌리기: 앱 이미지만 되돌리면 옛 코드가 같은 토큰을 매번 INSERT하다 UNIQUE에 막힌다. 이미지를 되돌리기 전에
--   ALTER TABLE fcm_token DROP CONSTRAINT uk_fcm_token_fcm_token;
-- 를 먼저 실행한다. NOT NULL, 인덱스, failed_notification.fcm_token은 옛 코드와 함께 둬도 된다.
-- 지운 행이 필요하면 백업에서 되살린다.

-- 1. 쓸 수 없는 행: 토큰이 없으면 보낼 수 없고, 회원이 없으면 주인을 정할 수 없다
DELETE FROM fcm_token WHERE fcm_token IS NULL OR member_id IS NULL;

-- 2. 같은 토큰은 가장 최근 등록(fcm_id 최대) 하나만 남긴다. 두 회원이 같은 토큰을 가졌다면 마지막 등록자가 남는다.
--    한 기기에서 계정을 바꾼 경우이며, 등록 코드의 "회원 이동"과 같은 결과다
DELETE FROM fcm_token older
 USING fcm_token newer
 WHERE older.fcm_token = newer.fcm_token
   AND older.fcm_id < newer.fcm_id;

-- 3. 제약과 발송 조회(member_id)용 인덱스
ALTER TABLE fcm_token
    ALTER COLUMN fcm_token SET NOT NULL,
    ALTER COLUMN member_id SET NOT NULL;
ALTER TABLE fcm_token ADD CONSTRAINT uk_fcm_token_fcm_token UNIQUE (fcm_token);
CREATE INDEX idx_fcm_token_member_id ON fcm_token (member_id);

-- 4. 토큰별 재시도(2단계, D3(a))를 위한 자리. 이전 행과 SSE 실패는 NULL이다. 엔티티 매핑은 2단계에서 한다
ALTER TABLE failed_notification ADD COLUMN fcm_token varchar(255);
