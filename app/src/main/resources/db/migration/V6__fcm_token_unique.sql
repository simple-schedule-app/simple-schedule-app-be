-- V6: FCM 기기 토큰은 토큰 하나에 행 하나 (docs/plans/fcm-token-registration.md 4.1, 4.4, 오너 결정 D1(a), D3(a))
--
-- 토큰 하나는 회원 하나, 회원 하나는 토큰 여럿이다. 등록은 토큰 기준 upsert가 되고 발송은 회원의 모든 토큰으로 간다.
-- 지우는 행은 쓸 수 없는 행(토큰이 NULL이거나 비었거나, 회원이 NULL)과 같은 토큰의 옛 행뿐이라 발송 대상 기기는 줄지 않는다.
--
-- 운영 적용 전(오너): 계획 3절의 사전 확인 쿼리로 지울 행 수를 보고, fcm_token을 백업한다.
--   CREATE TABLE ssa.fcm_token_backup_v6 AS SELECT * FROM ssa.fcm_token;
-- 되돌리기: 앱 이미지만 되돌리면 옛 코드가 같은 토큰을 매번 INSERT하다 UNIQUE에 막힌다. 이미지를 되돌리기 전에
--   ALTER TABLE ssa.fcm_token DROP CONSTRAINT uk_fcm_token_fcm_token;
-- 를 먼저 실행한다. NOT NULL, 인덱스, failed_notification.fcm_token은 옛 코드와 함께 둬도 된다.
-- 지운 행이 필요하면 백업에서 되살린다.
-- 되돌린 뒤 이 코드를 다시 배포하기 전: Flyway는 V6를 이미 적용된 것으로 보고 다시 돌리지 않는다. 되돌린 동안 옛 코드가
--   같은 토큰을 또 넣었고 백업에서 되살린 행도 중복일 수 있으니, 아래 1, 2단계와 3단계의 ADD CONSTRAINT 줄을 손으로 다시 실행한다.
--   빠뜨리면 기동 검사(ddl-auto validate)는 UNIQUE를 보지 않아 그대로 뜨고, 경합 방어가 꺼지며, 행이 둘인 토큰의 등록은 조회에서 실패한다.
-- 손으로 돌릴 때의 스키마: 앱은 JDBC URL의 currentSchema=ssa로 ssa를 보지만 SQL Editor 같은 앱 밖 세션은 그렇지 않다.
--   그래서 위 백업과 되돌리기 문장은 ssa.를 붙였고, 스키마를 붙이지 않은 아래 본문은 같은 실행의 맨 앞에 SET search_path TO ssa; 를 두고 돌린다.

-- 1. 쓸 수 없는 행: 토큰이 없거나 비었으면 보낼 수 없고, 회원이 없으면 주인을 정할 수 없다.
--    빈 토큰을 남기면 UNIQUE 하나를 여러 회원이 나눠 가진다. 등록 코드도 빈 토큰을 받지 않는다(isBlank).
--    btrim은 공백(0x20)만 자르므로 탭과 개행까지 보려면 정규식 [[:space:]]를 쓴다
DELETE FROM fcm_token WHERE fcm_token IS NULL OR fcm_token ~ '^[[:space:]]*$' OR member_id IS NULL;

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
