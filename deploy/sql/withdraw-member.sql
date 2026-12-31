-- 회원 한 명의 탈퇴 처리 (ADR-0006 결정 3). 절차는 deploy/README.md 7절을 먼저 읽는다.
--
-- 되돌릴 수 없다. 백업을 남기지 않는다.
-- 이 블록 하나만 통째로 실행한다. 조건이 하나라도 맞지 않으면 오류를 내고 아무것도 바꾸지 않는다.
-- 채운 파일을 저장하거나 커밋하지 않는다.
DO $$
DECLARE
  -- 7절 1단계의 조회가 준 회원 번호와 그 로그인 아이디. 하루 뒤 다시 돌릴 때는 아이디를 '' 로 둔다(이미 탈퇴한 계정만 받는다)
  target         CONSTANT bigint  := <member_id>;
  target_login   CONSTANT text    := lower('<login_id>');
  -- 강사에게 남은 강의가 있으면 멈춘다. 수강생에게 알린 뒤 true 로 바꾸면 남은 강의를 함께 닫는다
  close_lectures CONSTANT boolean := false;
  -- 일정 시각은 한국 시각으로 저장된다. DB의 now()는 UTC다
  now_in_korea   CONSTANT timestamp := now() AT TIME ZONE 'Asia/Seoul';
  taught    bigint[];
  attending bigint[];
  chat_user text;
  changed   int;
BEGIN
  PERFORM 1 FROM ssa.account
   WHERE id = target AND external_uuid IS NULL
     AND ((status = 'ACTIVE' AND username = target_login) OR (status = 'WITHDRAWN' AND target_login = ''))
     FOR UPDATE;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'withdraw aborted: account % is not an active SSA member with that login id', target;
  END IF;

  -- SSA 계정에 연결되지 않은 본인의 채팅 사용자. 있으면 개인정보가 남으므로 먼저 연결하거나 은퇴시킨다
  IF EXISTS (SELECT 1 FROM geekchat.users u
              WHERE u.account_id IS NULL AND u.status = 'ACTIVE'
                AND (lower(u.username) IN (target_login, target_login || '_ssa')
                     OR u.id IN (SELECT external_uuid FROM ssa.account_link WHERE account_id = target))) THEN
    RAISE EXCEPTION 'withdraw aborted: account % may have an unlinked chat user', target;
  END IF;

  -- 1. 앞으로 있을 강의
  SELECT array_agg(s.schedule_id) INTO taught
    FROM ssa.schedule s
   WHERE s.deleted_date IS NULL AND s.end_time > now_in_korea
     AND s.schedule_id IN (SELECT schedule_id FROM ssa.lecture         WHERE tutor_id = target
                     UNION SELECT schedule_id FROM ssa.special_lecture WHERE tutor_id = target
                     UNION SELECT schedule_id FROM ssa.consultation    WHERE tutor_id = target);
  IF taught IS NOT NULL THEN
    IF NOT close_lectures THEN
      RAISE EXCEPTION 'withdraw aborted: % upcoming lecture(s) taught by account %', cardinality(taught), target;
    END IF;
    UPDATE ssa.schedule SET deleted_date = now(), updated_date = now(), version = version + 1 WHERE schedule_id = ANY (taught);
    DELETE FROM ssa.pending_lecture_enrollment WHERE lecture_id = ANY (taught);
  END IF;

  -- 앱의 수강 취소(LectureEnrollmentService.cancelLectureEnrollment)와 같은 일. 버전을 올려, 겹친 수락이 옛 인원을 쓰지 못하게 한다
  SELECT array_agg(s.schedule_id) INTO attending
    FROM ssa.lecture_enrollment e JOIN ssa.schedule s ON s.schedule_id = e.lecture_id
   WHERE e.student_id = target AND s.deleted_date IS NULL AND s.end_time > now_in_korea;
  UPDATE ssa.schedule SET version = version + 1, updated_date = now() WHERE schedule_id = ANY (attending);
  DELETE FROM ssa.lecture_enrollment WHERE student_id = target AND lecture_id = ANY (attending);
  -- 1을 빼지 않고 다시 센다. 예전 판의 수락은 늘어난 인원을 저장하지 않아, 실제보다 적게 적힌 강의가 있을 수 있다
  UPDATE ssa.lecture l SET enrolled_count = (SELECT count(*) FROM ssa.lecture_enrollment e WHERE e.lecture_id = l.schedule_id)
   WHERE l.schedule_id = ANY (attending);
  DELETE FROM ssa.pending_lecture_enrollment WHERE student_id = target;
  DELETE FROM ssa.special_lecture_enrollment e USING ssa.schedule s
   WHERE s.schedule_id = e.special_lecture_id AND e.student_id = target AND s.end_time > now_in_korea;
  DELETE FROM ssa.consultation_attendee a USING ssa.schedule s
   WHERE s.schedule_id = a.consultation_id AND a.member_id = target AND s.end_time > now_in_korea;

  -- 2. 계정과 프로필. 행은 남긴다: 지난 강의와 수강 기록이 가리킨다. deleted_date도 채우지 않는다(조회에서 빠져 강의가 깨진다)
  UPDATE ssa.account
     SET status = 'WITHDRAWN', username = NULL, email = NULL, password_hash = NULL,
         withdrawn_at = coalesce(withdrawn_at, now()), updated_at = now()
   WHERE id = target;
  -- '-'가 든 아이디는 가입할 수 없고, 비밀번호 자리의 글자는 어떤 해시와도 같을 수 없다
  UPDATE ssa.member
     SET username = 'withdrawn-' || target, password = 'withdrawn', name = '탈퇴한 회원', phone_number = '', age = 0, updated_date = now()
   WHERE member_id = target;
  GET DIAGNOSTICS changed = ROW_COUNT;
  IF changed <> 1 THEN
    RAISE EXCEPTION 'withdraw aborted: % member row(s) for account %', changed, target;
  END IF;
  UPDATE ssa.student SET school = ''         WHERE member_id = target;
  UPDATE ssa.tutor   SET career_period = 0   WHERE member_id = target;
  UPDATE ssa.parent  SET children_number = 0 WHERE member_id = target;

  -- 3. 알림을 받을 기기와, 다시 보내려고 남겨 둔 알림
  DELETE FROM ssa.fcm_token WHERE member_id = target;
  DELETE FROM ssa.failed_notification WHERE target_id = target;
  IF to_regclass('ssa.fcm_token_backup_v6') IS NOT NULL THEN -- V6 적용 전에 손으로 만든 사본
    EXECUTE 'DELETE FROM ssa.fcm_token_backup_v6 WHERE member_id = $1' USING target;
  END IF;

  -- 4. 채팅 (User.anonymize와 같은 규칙). 메시지와 방은 남는다
  SELECT id INTO chat_user FROM geekchat.users WHERE account_id = target FOR UPDATE;
  IF chat_user IS NULL THEN
    -- 채팅을 쓴 적이 없어도 탈퇴한 행을 만든다. 없으면 아직 유효한 토큰의 첫 채팅 요청이 새 사용자를 만든다
    chat_user := gen_random_uuid()::text;
    INSERT INTO geekchat.users (id, account_id, nickname, role, status, created_at, updated_at)
    VALUES (chat_user, target, 'deleted_user_' || left(replace(chat_user, '-', ''), 7), 'USER', 'WITHDRAWN', now(), now());
  ELSE
    DELETE FROM geekchat.refresh_token WHERE user_id = chat_user;
    DELETE FROM geekchat.user_provider WHERE user_id = chat_user;
    UPDATE geekchat.users
       SET nickname = 'deleted_user_' || left(replace(chat_user, '-', ''), 7), username = NULL, email = NULL,
           profile_image_url = NULL, password_hash = NULL, role = 'USER', status = 'WITHDRAWN', updated_at = now()
     WHERE id = chat_user;
  END IF;

  RAISE NOTICE 'withdrawn: account %', target;
END $$;
