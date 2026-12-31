package com.example.simplescheduleapp.lecture.special.application;

import com.example.simplescheduleapp.common.exception.ApplicationException;
import com.example.simplescheduleapp.lecture.special.application.command.SpecialLectureEnrollmentCreateCommand;
import com.example.simplescheduleapp.lecture.special.exception.SpecialLectureEnrollmentExceptionCode;
import com.example.simplescheduleapp.lecture.special.config.DefenseProperties;
import com.example.simplescheduleapp.support.MockTestSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataIntegrityViolationException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;

/**
 * 신청이 실패한 뒤 좌석 반환(Redis 보상)까지 실패해도, 사용자는 신청이 왜 실패했는지를 받는다 (전체 검토 B12).
 *
 * <p>이전에는 보상 예외가 원래 예외를 덮어, 중복 신청처럼 이유가 분명한 실패도 500으로 나갔다.
 */
@DisplayName("특강 신청 실패 뒤 좌석 반환도 실패하면")
@ExtendWith(OutputCaptureExtension.class)
class RedisSpecialLectureEnrollmentCompensationFailureTest extends MockTestSupport {

    private static final Long LECTURE_ID = 100L;
    private static final Long STUDENT_ID = 1L;

    @Mock
    private SpecialLectureRedisClient specialLectureRedisClient;
    @Mock
    private SpecialLectureEnrollmentService specialLectureEnrollmentService;
    @Mock
    private LockedSpecialLectureEnroller lockedSpecialLectureEnroller;

    private RedisSpecialLectureEnrollmentService service;
    private final SpecialLectureEnrollmentCreateCommand command =
            SpecialLectureEnrollmentCreateCommand.of(STUDENT_ID, LECTURE_ID);

    @BeforeEach
    void setUp() {
        service = new RedisSpecialLectureEnrollmentService(specialLectureRedisClient, specialLectureEnrollmentService,
                lockedSpecialLectureEnroller, new DefenseProperties(true, true));
        willThrow(new IllegalStateException("redis down"))
                .given(specialLectureRedisClient).compensateSpecialLectureEnrollment(LECTURE_ID);
    }

    @DisplayName("중복 신청은 그대로 ALREADY_ENROLLED 로 나가고, 반환하지 못한 좌석을 ERROR 로 남긴다")
    @Test
    void keepsTheOriginalReason(CapturedOutput output) {
        given(lockedSpecialLectureEnroller.enrollWithLock(LECTURE_ID, STUDENT_ID))
                .willThrow(new DataIntegrityViolationException("duplicate"));

        assertThatThrownBy(() -> service.enrollSpecialLectureEnrollment(command))
                .isInstanceOfSatisfying(ApplicationException.class, e -> assertThat(e.getCode())
                        .isEqualTo(SpecialLectureEnrollmentExceptionCode.ALREADY_ENROLLED));
        assertThat(output.getAll()).containsPattern("ERROR.*좌석 반환 실패.*specialLectureId: 100").contains("redis down");
    }

    @DisplayName("이유를 모르는 실패는 SPECIAL_LECTURE_ENROLLMENT_FAILED 로 나간다")
    @Test
    void mapsUnknownFailure() {
        given(lockedSpecialLectureEnroller.enrollWithLock(LECTURE_ID, STUDENT_ID))
                .willThrow(new IllegalStateException("db down"));

        assertThatThrownBy(() -> service.enrollSpecialLectureEnrollment(command))
                .isInstanceOfSatisfying(ApplicationException.class, e -> assertThat(e.getCode())
                        .isEqualTo(SpecialLectureEnrollmentExceptionCode.SPECIAL_LECTURE_ENROLLMENT_FAILED));
    }
}
