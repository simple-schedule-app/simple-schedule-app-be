package com.example.simplescheduleapp;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 오너가 손으로 돌리는 탈퇴 SQL({@code deploy/sql/withdraw-member.sql})이 지금 스키마에서 맞게 도는지 본다.
 *
 * <p>되돌릴 수 없고 운영 개인정보를 고치는 문장이라, SSA와 GeekChat의 마이그레이션을 모두 적용한 PostgreSQL에서
 * 파일을 그대로 실행한다. 스키마를 바꿔 이 테스트가 깨지면 SQL도 함께 고친다. Docker가 필요하다.
 */
@Testcontainers
class WithdrawMemberSqlTest {

    private static final Path SQL = Path.of("..", "deploy", "sql", "withdraw-member.sql");
    private static final Path PEOPLE_SQL = Path.of("..", "deploy", "sql", "withdraw-member-people.sql");
    private static final String GEEKCHAT_MIGRATIONS = "filesystem:../geekchat/app/src/main/resources/db/migration";

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    private static JdbcTemplate jdbc;
    private static long nextId = 100;

    @BeforeAll
    static void 운영과_같은_두_스키마() {
        var dataSource = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        Flyway.configure().dataSource(dataSource).locations(GEEKCHAT_MIGRATIONS).schemas("geekchat").load().migrate();
        Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").schemas("ssa").load().migrate();
        jdbc = new JdbcTemplate(dataSource);
    }

    @Test
    @DisplayName("계정, 프로필, 알림, 채팅에서 개인정보를 지우고 행과 다른 회원은 그대로 둔다")
    void 개인정보를_지운다() {
        long member = student("leaving");
        long other = student("staying");
        String chatUser = chatUser(member, "leaving");
        chatUser(other, "staying");
        Map<String, Object> otherBefore = everythingAbout(other);
        // 아래의 "없다"가 뜻을 가지려면 처음에는 있어야 한다
        assertThat(everythingAbout(member).toString()).contains(personal("leaving"));

        withdraw(member, "Leaving"); // 로그인 아이디는 대소문자를 가리지 않는다

        assertThat(everythingAbout(member).toString()).doesNotContain(personal("leaving"));
        assertThat(jdbc.queryForMap("SELECT status, username FROM ssa.account WHERE id = ?", member))
                .containsEntry("status", "WITHDRAWN").containsEntry("username", null);
        assertThat(jdbc.queryForMap("SELECT id, status, nickname, role FROM geekchat.users WHERE account_id = ?", member))
                .containsEntry("id", chatUser).containsEntry("status", "WITHDRAWN").containsEntry("role", "USER")
                .containsEntry("nickname", "deleted_user_" + chatUser.replace("-", "").substring(0, 7));
        assertThat(everythingAbout(member)).containsEntry("provider", List.of()).containsEntry("refresh", List.of())
                .containsEntry("fcm", List.of()).containsEntry("failed", List.of());
        // 행은 남는다. deleted_date를 채우면 지난 강의의 조회에서 빠진다
        assertThat(jdbc.queryForObject("SELECT age FROM ssa.member WHERE member_id = ? AND deleted_date IS NULL", Integer.class, member)).isZero();
        assertThat(everythingAbout(other)).isEqualTo(otherBefore);
    }

    @Test
    @DisplayName("채팅을 쓴 적이 없으면 탈퇴한 채팅 사용자를 만들어, 남은 토큰으로 새로 만들어지지 않게 한다")
    void 채팅을_쓴_적이_없는_회원() {
        long member = student("nochat");

        withdraw(member, "nochat");

        assertThat(jdbc.queryForList("SELECT status FROM geekchat.users WHERE account_id = ?", String.class, member))
                .containsExactly("WITHDRAWN");
    }

    @Test
    @DisplayName("대상이 맞지 않으면 아무것도 바꾸지 않고 멈춘다")
    void 대상이_맞지_않으면_멈춘다() {
        long member = student("careful");
        Map<String, Object> before = everythingAbout(member);

        assertThatThrownBy(() -> withdraw(member, "someoneelse")).hasMessageContaining("not an active SSA member");
        assertThatThrownBy(() -> withdraw(member, "")).hasMessageContaining("not an active SSA member"); // 다시 돌릴 때의 모양
        assertThat(everythingAbout(member)).isEqualTo(before);

        long chatOnly = nextId++;
        jdbc.update("INSERT INTO ssa.account (id, external_uuid, username, status, created_at, updated_at) "
                + "VALUES (?, 'chat-only', 'chatonly', 'ACTIVE', now(), now())", chatOnly);
        assertThatThrownBy(() -> withdraw(chatOnly, "chatonly")).hasMessageContaining("not an active SSA member");

        long withoutProfile = nextId++;
        jdbc.update("INSERT INTO ssa.account (id, username, status, created_at, updated_at) VALUES (?, 'noprofile', 'ACTIVE', now(), now())", withoutProfile);
        assertThatThrownBy(() -> withdraw(withoutProfile, "noprofile")).hasMessageContaining("0 member row(s)");
        assertThat(jdbc.queryForObject("SELECT status FROM ssa.account WHERE id = ?", String.class, withoutProfile)).isEqualTo("ACTIVE");
    }

    @Test
    @DisplayName("연결되지 않은 본인의 채팅 사용자가 있으면 멈춘다")
    void 연결되지_않은_채팅_사용자() {
        long sameName = student("bridged");
        chatUser(null, "bridged_ssa");
        assertThatThrownBy(() -> withdraw(sameName, "bridged")).hasMessageContaining("unlinked chat user");

        long pending = student("pending");
        jdbc.update("INSERT INTO ssa.account_link (account_id, external_uuid, status, created_at) VALUES (?, ?, 'PENDING', now())",
                pending, chatUser(null, "another_name"));
        assertThatThrownBy(() -> withdraw(pending, "pending")).hasMessageContaining("unlinked chat user");
    }

    @Test
    @DisplayName("학생의 남은 수강과 신청을 취소해 정원을 돌려주고, 지난 수강은 남긴다")
    void 학생의_수강() {
        long member = student("studying");
        long friend = student("friend");
        long past = lecture(tutor("teacher1"), PAST);
        long upcoming = lecture(tutor("teacher2"), UPCOMING);
        long special = special(tutor("teacher3"), UPCOMING);
        long pastSpecial = special(tutor("teacher4"), PAST);
        for (long lecture : List.of(past, upcoming)) {
            enroll(lecture, member);
            enroll(lecture, friend);
        }
        for (long lecture : List.of(special, pastSpecial)) {
            jdbc.update("INSERT INTO ssa.special_lecture_enrollment (special_lecture_id, student_id) VALUES (?, ?)", lecture, member);
        }
        long requested = lecture(tutor("teacher5"), UPCOMING);
        jdbc.update("INSERT INTO ssa.pending_lecture_enrollment (lecture_id, student_id, permitted) VALUES (?, ?, false)", requested, member);

        withdraw(member, "studying");

        assertThat(jdbc.queryForList("SELECT lecture_id FROM ssa.lecture_enrollment WHERE student_id = ?", Long.class, member)).containsExactly(past);
        assertThat(jdbc.queryForList("SELECT special_lecture_id FROM ssa.special_lecture_enrollment WHERE student_id = ?", Long.class, member))
                .containsExactly(pastSpecial);
        assertThat(count("SELECT count(*) FROM ssa.pending_lecture_enrollment WHERE student_id = ?", member)).isZero();
        assertThat(count("SELECT enrolled_count FROM ssa.lecture WHERE schedule_id = ?", upcoming)).isOne();
        assertThat(count("SELECT version FROM ssa.schedule WHERE schedule_id = ?", upcoming)).isOne();
        assertThat(count("SELECT enrolled_count FROM ssa.lecture WHERE schedule_id = ?", past)).isEqualTo(2);
        assertThat(count("SELECT count(*) FROM ssa.lecture_enrollment WHERE student_id = ?", friend)).isEqualTo(2);
    }

    @Test
    @DisplayName("인원이 실제보다 적게 적힌 강의도 음수가 되지 않고 남은 수강생 수로 맞춰진다")
    void 어긋난_인원() {
        long member = student("miscounted");
        long lecture = lecture(tutor("teacher9"), UPCOMING);
        enroll(lecture, member);
        enroll(lecture, student("classmate"));
        jdbc.update("UPDATE ssa.lecture SET enrolled_count = 0 WHERE schedule_id = ?", lecture);

        withdraw(member, "miscounted");

        assertThat(count("SELECT enrolled_count FROM ssa.lecture WHERE schedule_id = ?", lecture)).isOne();
    }

    @Test
    @DisplayName("알려야 할 사람: 학생이면 남은 수업의 강사, 강사이면 남은 수업의 수강생")
    void 알려야_할_사람() {
        long teacher = tutor("teacher10");
        long pupil = student("pupil");
        long applicant = student("applicant");
        jdbc.update("UPDATE ssa.member SET name = 'teacher' WHERE member_id = ?", teacher);
        jdbc.update("UPDATE ssa.member SET name = 'pupil' WHERE member_id = ?", pupil);
        jdbc.update("UPDATE ssa.member SET name = 'applicant' WHERE member_id = ?", applicant);
        long upcoming = lecture(teacher, UPCOMING);
        enroll(upcoming, pupil);
        enroll(lecture(teacher, PAST), student("graduate"));
        jdbc.update("INSERT INTO ssa.pending_lecture_enrollment (lecture_id, student_id, permitted) VALUES (?, ?, false)", upcoming, applicant);
        jdbc.update("INSERT INTO ssa.special_lecture_enrollment (special_lecture_id, student_id) VALUES (?, ?)", special(teacher, UPCOMING), pupil);

        assertThat(peopleToTell(pupil)).containsExactly("teacher", "teacher");
        assertThat(peopleToTell(teacher)).containsExactlyInAnyOrder("pupil", "applicant", "pupil");
    }

    @Test
    @DisplayName("강사에게 남은 강의가 있으면 멈추고, 닫겠다고 하면 남은 강의만 닫는다")
    void 강사의_강의() {
        for (String table : List.of("lecture", "special_lecture", "consultation")) {
            long member = tutor("t_" + table);
            long past = schedule(table, member, PAST);
            long closed = schedule(table, member, UPCOMING);
            jdbc.update("UPDATE ssa.schedule SET deleted_date = now() WHERE schedule_id = ?", closed);
            long upcoming = schedule(table, member, UPCOMING);
            jdbc.update("INSERT INTO ssa.pending_lecture_enrollment (lecture_id, student_id, permitted) VALUES (?, ?, false)",
                    upcoming, student("s_" + table));
            Map<String, Object> before = everythingAbout(member);

            assertThatThrownBy(() -> withdraw(member, "t_" + table)).as(table).hasMessageContaining("1 upcoming lecture(s)");
            assertThat(everythingAbout(member)).isEqualTo(before);

            jdbc.execute(script(member, "t_" + table).replace("boolean := false", "boolean := true"));
            assertThat(jdbc.queryForList("SELECT schedule_id FROM ssa.schedule WHERE deleted_date IS NULL AND schedule_id IN (?, ?)",
                    Long.class, past, upcoming)).as(table).containsExactly(past);
            assertThat(count("SELECT version FROM ssa.schedule WHERE schedule_id = ?", upcoming)).isOne();
            assertThat(count("SELECT count(*) FROM ssa.pending_lecture_enrollment WHERE lecture_id = ?", upcoming)).isZero();
            assertThat(count("SELECT career_period FROM ssa.tutor WHERE member_id = ?", member)).isZero();
        }
    }

    @Test
    @DisplayName("학부모의 남은 상담 참석을 지우고 자녀 수를 비운다")
    void 학부모() {
        long member = member("PARENT", "parent1");
        jdbc.update("INSERT INTO ssa.parent (member_id, children_number) VALUES (?, 2)", member);
        long past = schedule("consultation", tutor("teacher6"), PAST);
        for (long consultation : List.of(past, schedule("consultation", tutor("teacher7"), UPCOMING))) {
            jdbc.update("INSERT INTO ssa.consultation_attendee (consultation_id, member_id) VALUES (?, ?)", consultation, member);
        }

        withdraw(member, "parent1");

        assertThat(jdbc.queryForList("SELECT consultation_id FROM ssa.consultation_attendee WHERE member_id = ?", Long.class, member)).containsExactly(past);
        assertThat(count("SELECT children_number FROM ssa.parent WHERE member_id = ?", member)).isZero();
    }

    @Test
    @DisplayName("하루 뒤 다시 돌리면 그 사이 되살아난 것을 지우고, 탈퇴 시각은 바꾸지 않는다")
    void 다시_돌린다() {
        long member = student("again");
        withdraw(member, "again");
        Object withdrawnAt = jdbc.queryForMap("SELECT withdrawn_at FROM ssa.account WHERE id = ?", member).get("withdrawn_at");
        jdbc.update("UPDATE ssa.member SET name = '홍길동', phone_number = '01012345678', username = 'again' WHERE member_id = ?", member);
        jdbc.update("INSERT INTO ssa.fcm_token (fcm_token, member_id) VALUES ('device-again', ?)", member);
        enroll(lecture(tutor("teacher8"), UPCOMING), member);

        withdraw(member, "");

        assertThat(everythingAbout(member).toString()).doesNotContain("홍길동", "01012345678", "device-again", "\"again\"");
        assertThat(count("SELECT count(*) FROM ssa.lecture_enrollment WHERE student_id = ?", member)).isZero();
        assertThat(jdbc.queryForMap("SELECT withdrawn_at FROM ssa.account WHERE id = ?", member)).containsEntry("withdrawn_at", withdrawnAt);
    }

    @Test
    @DisplayName("V6 전에 만든 알림 기기 사본이 있으면 그 회원의 행도 지운다")
    void 알림_기기_사본() {
        jdbc.execute("CREATE TABLE ssa.fcm_token_backup_v6 AS SELECT * FROM ssa.fcm_token WHERE false");
        long member = student("copied");
        jdbc.update("INSERT INTO ssa.fcm_token_backup_v6 (fcm_id, fcm_token, member_id) VALUES (1, 'a', ?), (2, 'b', ?)", member, member + 1000);

        withdraw(member, "copied");

        assertThat(jdbc.queryForList("SELECT fcm_token FROM ssa.fcm_token_backup_v6", String.class)).containsExactly("b");
    }

    private static void withdraw(long member, String loginId) {
        jdbc.execute(script(member, loginId));
    }

    private static List<String> peopleToTell(long member) {
        return jdbc.query(read(PEOPLE_SQL).replace("<member_id>", Long.toString(member)), (row, n) -> row.getString("name"));
    }

    private static String script(long member, String loginId) {
        return read(SQL).replace("<member_id>", Long.toString(member)).replace("<login_id>", loginId);
    }

    private static String read(Path sql) {
        try {
            return Files.readString(sql);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String[] personal(String loginId) {
        return new String[]{"\"" + loginId + "\"", loginId + "@example.com", "홍길동", "01012345678", "한빛고", "secret-hash", "device-", "photo.png"};
    }

    private static long member(String role, String loginId) {
        long id = nextId++;
        jdbc.update("INSERT INTO ssa.member (role, member_id, created_date, updated_date, age, name, password, phone_number, username) "
                + "VALUES (?, ?, now(), now(), 17, '홍길동', 'secret-hash', '01012345678', ?)", role, id, loginId);
        jdbc.update("INSERT INTO ssa.account (id, username, status, created_at, updated_at) VALUES (?, ?, 'ACTIVE', now(), now())", id, loginId);
        jdbc.update("INSERT INTO ssa.fcm_token (fcm_token, member_id) VALUES (?, ?)", "device-" + id, id);
        jdbc.update("INSERT INTO ssa.failed_notification (retry_count, target_id, title, body, type, fcm_token) "
                + "VALUES (0, ?, '홍길동님', 'b', 'FCM', ?)", id, "device-" + id);
        return id;
    }

    private static long student(String loginId) {
        long id = member("STUDENT", loginId);
        jdbc.update("INSERT INTO ssa.student (member_id, school) VALUES (?, '한빛고')", id);
        return id;
    }

    private static long tutor(String loginId) {
        long id = member("TUTOR", loginId);
        jdbc.update("INSERT INTO ssa.tutor (member_id, career_period) VALUES (?, 5)", id);
        return id;
    }

    private static String chatUser(Long accountId, String loginId) {
        String id = java.util.UUID.randomUUID().toString();
        jdbc.update("INSERT INTO geekchat.users (id, account_id, nickname, username, email, password_hash, profile_image_url, role, status, created_at, updated_at) "
                        + "VALUES (?, ?, '홍길동', ?, ?, 'secret-hash', 'https://example.com/photo.png', 'ADMIN', 'ACTIVE', now(), now())",
                id, accountId, loginId, loginId + "@example.com");
        jdbc.update("INSERT INTO geekchat.user_provider (id, user_id, provider, provider_id, email, created_at, updated_at) "
                + "VALUES (?, ?, 'GOOGLE', ?, ?, now(), now())", id, id, loginId, loginId + "@example.com");
        jdbc.update("INSERT INTO geekchat.refresh_token (id, user_id, token, expires_at, created_at, updated_at) "
                + "VALUES (?, ?, ?, now(), now(), now())", id, id, id);
        return id;
    }

    private static final String PAST = "now() AT TIME ZONE 'Asia/Seoul' - interval '1 hour'";
    private static final String UPCOMING = "now() AT TIME ZONE 'Asia/Seoul' + interval '1 hour'";

    private static long lecture(long tutor, String endTime) {
        return schedule("lecture", tutor, endTime);
    }

    private static long special(long tutor, String endTime) {
        return schedule("special_lecture", tutor, endTime);
    }

    private static long schedule(String table, long tutor, String endTime) {
        Long id = jdbc.queryForObject("INSERT INTO ssa.schedule (type, start_time, end_time, title, version) "
                + "VALUES ('X', now(), " + endTime + ", 't', 0) RETURNING schedule_id", Long.class);
        jdbc.update("INSERT INTO ssa." + table + " (schedule_id, tutor_id" + (table.equals("consultation") ? "" : ", capacity")
                + (table.equals("lecture") ? ", enrolled_count" : "") + ") VALUES (?, ?" + (table.equals("consultation") ? "" : ", 5")
                + (table.equals("lecture") ? ", 0" : "") + ")", id, tutor);
        return id;
    }

    private static void enroll(long lecture, long student) {
        jdbc.update("INSERT INTO ssa.lecture_enrollment (lecture_id, student_id) VALUES (?, ?)", lecture, student);
        jdbc.update("UPDATE ssa.lecture SET enrolled_count = enrolled_count + 1 WHERE schedule_id = ?", lecture);
    }

    private static int count(String sql, long id) {
        return jdbc.queryForObject(sql, Integer.class, id);
    }

    /** 이 회원에 관해 남은 모든 값. 테이블마다 행을 JSON으로 읽는다. */
    private static Map<String, Object> everythingAbout(long id) {
        return Map.of(
                "account", rows("SELECT to_json(t)::text FROM ssa.account t WHERE id = ?", id),
                "member", rows("SELECT to_json(t)::text FROM ssa.member t WHERE member_id = ?", id),
                "student", rows("SELECT to_json(t)::text FROM ssa.student t WHERE member_id = ?", id),
                "fcm", rows("SELECT to_json(t)::text FROM ssa.fcm_token t WHERE member_id = ?", id),
                "failed", rows("SELECT to_json(t)::text FROM ssa.failed_notification t WHERE target_id = ?", id),
                "chat", rows("SELECT to_json(t)::text FROM geekchat.users t WHERE account_id = ?", id),
                "provider", rows("SELECT to_json(t)::text FROM geekchat.user_provider t JOIN geekchat.users u ON u.id = t.user_id WHERE u.account_id = ?", id),
                "refresh", rows("SELECT to_json(t)::text FROM geekchat.refresh_token t JOIN geekchat.users u ON u.id = t.user_id WHERE u.account_id = ?", id));
    }

    private static List<String> rows(String sql, long id) {
        return jdbc.queryForList(sql, String.class, id);
    }
}
