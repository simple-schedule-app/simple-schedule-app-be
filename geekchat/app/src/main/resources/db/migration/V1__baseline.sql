-- V1 baseline: 운영 `geekchat` 스키마 DDL (계정 병합 계획 S1, ADR-0006 개정 1)
--
-- 출처: 2026-12-25 운영 DB 조회(information_schema.columns, pg_constraint, pg_indexes).
-- 운영 스키마는 Hibernate ddl-auto:update가 엔티티에서 만들었고 users.account_id만 SSA Flyway V5가 더했다.
-- 제약 이름(fk..., uk...)도 운영과 같게 둔다.
--
-- 실행 여부:
--   운영: 테이블이 이미 있고 이력이 없어 Flyway가 V1을 BASELINE으로 기록만 하고 이 파일은 실행하지 않는다
--     (baseline-on-migrate=true, baseline-version=1).
--   새 환경(빈 스키마): 이 파일이 실행되어 운영과 같은 스키마를 만든다.
--
-- 이 파일은 고치지 않는다. 새 DDL은 다음 번호로 추가한다. geekchat 스키마의 DDL만 두고, ssa 스키마에 행을 만드는
-- 백필은 SSA Flyway가 맡는다.

-- 사용자. account_id는 SSA V5가 더한 컬럼이다(통합 계정 ssa.account.id. 스키마를 넘는 FK는 두지 않는다)
CREATE TABLE users (
    id                varchar(36)                 NOT NULL,
    created_at        timestamp(6) with time zone NOT NULL,
    updated_at        timestamp(6) with time zone NOT NULL,
    deleted_at        timestamp(6) with time zone,
    email             varchar(255),
    nickname          varchar(20)                 NOT NULL,
    password_hash     varchar(255),
    profile_image_url varchar(1024),
    role              varchar(20)                 NOT NULL,
    status            varchar(20)                 NOT NULL,
    username          varchar(20),
    account_id        bigint,
    CONSTRAINT users_pkey PRIMARY KEY (id),
    CONSTRAINT ukr43af9ap4edm43mmtq01oddj6 UNIQUE (username),
    CONSTRAINT users_role_check CHECK (role IN ('USER', 'ADMIN')),
    CONSTRAINT users_status_check CHECK (status IN ('ACTIVE', 'WITHDRAWN'))
);

-- OAuth 연동
CREATE TABLE user_provider (
    id          varchar(36)                 NOT NULL,
    created_at  timestamp(6) with time zone NOT NULL,
    updated_at  timestamp(6) with time zone NOT NULL,
    email       varchar(255),
    provider    varchar(255)                NOT NULL,
    provider_id varchar(255)                NOT NULL,
    user_id     varchar(36)                 NOT NULL,
    CONSTRAINT user_provider_pkey PRIMARY KEY (id),
    CONSTRAINT ukt5hvdfdh35helup4vlpvnl1kb UNIQUE (provider, provider_id),
    CONSTRAINT user_provider_provider_check CHECK (provider IN ('GOOGLE', 'NAVER')),
    CONSTRAINT fkrpvinfp4bhhrk5b3euic5ngu4 FOREIGN KEY (user_id) REFERENCES users(id)
);

-- 리프레시 토큰
CREATE TABLE refresh_token (
    id         varchar(36)                 NOT NULL,
    created_at timestamp(6) with time zone NOT NULL,
    updated_at timestamp(6) with time zone NOT NULL,
    expires_at timestamp(6) with time zone NOT NULL,
    token      varchar(64)                 NOT NULL,
    user_id    varchar(36)                 NOT NULL,
    CONSTRAINT refresh_token_pkey PRIMARY KEY (id),
    CONSTRAINT ukr4k4edos30bx9neoq81mdvwph UNIQUE (token),
    CONSTRAINT fkjtx87i0jvq2svedphegvdwcuy FOREIGN KEY (user_id) REFERENCES users(id)
);

-- 방 (소프트 삭제)
CREATE TABLE chat_room (
    id              varchar(36)                 NOT NULL,
    created_at      timestamp(6) with time zone NOT NULL,
    updated_at      timestamp(6) with time zone NOT NULL,
    deleted_at      timestamp(6) with time zone,
    expires_at      timestamp(6) with time zone,
    last_message_at timestamp(6) with time zone,
    name            varchar(255),
    type            varchar(255)                NOT NULL,
    CONSTRAINT chat_room_pkey PRIMARY KEY (id),
    CONSTRAINT chat_room_type_check CHECK (type IN ('DIRECT', 'GROUP'))
);

-- 방 멤버
CREATE TABLE chat_room_member (
    id           varchar(36)                 NOT NULL,
    created_at   timestamp(6) with time zone NOT NULL,
    updated_at   timestamp(6) with time zone NOT NULL,
    joined_at    timestamp(6) with time zone NOT NULL,
    last_read_at timestamp(6) with time zone,
    muted        boolean                     NOT NULL,
    chat_room_id varchar(36)                 NOT NULL,
    user_id      varchar(36)                 NOT NULL,
    CONSTRAINT chat_room_member_pkey PRIMARY KEY (id),
    CONSTRAINT uk5w48j1kpcas1d6bo377vd6vuk UNIQUE (user_id, chat_room_id),
    CONSTRAINT fkcid1ck7111rvw7w8x2hupdkna FOREIGN KEY (user_id) REFERENCES users(id),
    CONSTRAINT fko6a9v51aal2574fjb1ldlw4di FOREIGN KEY (chat_room_id) REFERENCES chat_room(id)
);

-- 초대 링크
CREATE TABLE invite_link (
    id           varchar(36)                 NOT NULL,
    created_at   timestamp(6) with time zone NOT NULL,
    updated_at   timestamp(6) with time zone NOT NULL,
    code         varchar(8)                  NOT NULL,
    current_uses integer                     NOT NULL,
    expires_at   timestamp(6) with time zone NOT NULL,
    max_uses     integer,
    room_id      varchar(36)                 NOT NULL,
    creator_id   varchar(36)                 NOT NULL,
    CONSTRAINT invite_link_pkey PRIMARY KEY (id),
    CONSTRAINT uk95gk2hvoyqvfyt01wdmji5bmf UNIQUE (code),
    CONSTRAINT fk9l0ludp86pw1n10kyd2cvq7li FOREIGN KEY (room_id) REFERENCES chat_room(id),
    CONSTRAINT fkjbdiuqx7kae0u6bgmohdirn0c FOREIGN KEY (creator_id) REFERENCES users(id)
);

-- 메시지 (소프트 삭제, 만료와 버닝은 하드 삭제)
CREATE TABLE message (
    id                  varchar(36)                 NOT NULL,
    created_at          timestamp(6) with time zone NOT NULL,
    updated_at          timestamp(6) with time zone NOT NULL,
    deleted_at          timestamp(6) with time zone,
    burn_after_read     boolean                     NOT NULL,
    client_message_id   varchar(255)                NOT NULL,
    content             text                        NOT NULL,
    expires_at          timestamp(6) with time zone,
    reply_to_message_id varchar(255),
    type                varchar(255)                NOT NULL,
    chat_room_id        varchar(36)                 NOT NULL,
    sender_id           varchar(36)                 NOT NULL,
    CONSTRAINT message_pkey PRIMARY KEY (id),
    CONSTRAINT ukmtsv5ia6mh72tuwjqad4uc4j4 UNIQUE (client_message_id),
    CONSTRAINT message_type_check CHECK (type IN ('TEXT', 'SYSTEM')),
    CONSTRAINT fk5i8ac68n051032d9ga7gg6i85 FOREIGN KEY (chat_room_id) REFERENCES chat_room(id),
    CONSTRAINT fkbi5avhe69aol2mb1lnm6r4o2p FOREIGN KEY (sender_id) REFERENCES users(id)
);

-- 조회용 인덱스 (PK와 UNIQUE가 만드는 것은 위 제약이 만든다)
CREATE INDEX idx_invite_link_code ON invite_link (code);
CREATE INDEX idx_message_expires_at ON message (expires_at);
CREATE INDEX idx_message_reply_to ON message (reply_to_message_id);
CREATE INDEX idx_message_room_created ON message (chat_room_id, created_at DESC);
CREATE INDEX idx_user_username ON users (username);
