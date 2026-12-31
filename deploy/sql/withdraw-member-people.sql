-- 탈퇴 처리 전에 알려야 할 사람 (읽기만). <member_id>를 채운다. 절차는 deploy/README.md 7절.
-- 대상이 학생이면 남은 수업의 강사가, 강사이면 남은 수업의 수강생이 나온다. 처리한 뒤에는 알 수 없으므로 먼저 본다.
SELECT s.start_time, s.title, m.name, m.phone_number
  FROM (SELECT e.lecture_id AS schedule_id, l.tutor_id AS member_id, e.student_id AS other_id
          FROM ssa.lecture_enrollment e JOIN ssa.lecture l ON l.schedule_id = e.lecture_id
        UNION SELECT e.lecture_id, l.tutor_id, e.student_id
          FROM ssa.pending_lecture_enrollment e JOIN ssa.lecture l ON l.schedule_id = e.lecture_id
        UNION SELECT e.special_lecture_id, l.tutor_id, e.student_id
          FROM ssa.special_lecture_enrollment e JOIN ssa.special_lecture l ON l.schedule_id = e.special_lecture_id
        UNION SELECT a.consultation_id, c.tutor_id, a.member_id
          FROM ssa.consultation_attendee a JOIN ssa.consultation c ON c.schedule_id = a.consultation_id) r
  JOIN ssa.schedule s ON s.schedule_id = r.schedule_id
  JOIN ssa.member m ON m.member_id = CASE WHEN r.member_id = <member_id> THEN r.other_id ELSE r.member_id END
 WHERE <member_id> IN (r.member_id, r.other_id)
   AND s.deleted_date IS NULL AND s.end_time > now() AT TIME ZONE 'Asia/Seoul'
 ORDER BY s.start_time, m.name;
