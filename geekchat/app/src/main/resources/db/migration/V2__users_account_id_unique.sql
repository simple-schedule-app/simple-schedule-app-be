-- V2: 통합 계정(ssa.account) 하나에는 채팅 사용자 하나만 연결된다 (계정 병합 계획 M8-1)
--
-- SSA 토큰의 계정으로 채팅 사용자를 찾는 조회(M3)와, 첫 요청 둘이 같은 사용자를 함께 만드는 경합의 방어(M6)가 이 제약에 기댄다.
-- 아직 연결하지 않은 사용자(NULL)는 몇 명이든 된다.
--
-- 겹치는 행이 있으면 실패하고 아무것도 바꾸지 않는다. 이때는 아래로 찾아 어느 쪽을 남길지 정한 뒤 다시 기동한다.
--   SELECT account_id, count(*) FROM geekchat.users WHERE account_id IS NOT NULL GROUP BY account_id HAVING count(*) > 1;
-- 되돌리기: 이전 이미지는 Flyway를 모르므로 이 제약이 있어도 그대로 뜬다. 제약만 풀려면
--   ALTER TABLE geekchat.users DROP CONSTRAINT uk_users_account_id;
--   DELETE FROM geekchat.flyway_schema_history WHERE version = '2';
-- 새 이미지를 다시 띄우면 V2가 다시 적용된다.

-- 운영에는 SSA V5가 이미 더했다. SSA와 DB를 함께 쓰지 않는 곳처럼 V5가 닿지 않은 기존 DB를 위한 줄이다.
ALTER TABLE users ADD COLUMN IF NOT EXISTS account_id bigint;
ALTER TABLE users ADD CONSTRAINT uk_users_account_id UNIQUE (account_id);
