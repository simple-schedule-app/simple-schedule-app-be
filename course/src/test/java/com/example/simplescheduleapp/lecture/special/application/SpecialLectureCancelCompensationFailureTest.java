package com.example.simplescheduleapp.lecture.special.application;

import com.example.simplescheduleapp.lecture.special.application.command.SpecialLectureEnrollmentCreateCommand;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.data.redis.RedisConnectionFailureException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/**
 * 특강 취소에서 좌석 반환(Redis INCR)이 실패해도 취소는 성공으로 끝난다 (전체 검토, 특강 취소 보상).
 *
 * <p>좌석 반환은 DB 삭제가 커밋된 뒤에 일어난다. 그 시점에 Redis가 실패하면 예외가 컨트롤러까지 올라가
 * 500이 나갔다. 그러나 신청은 이미 지워졌다. 클라이언트는 실패로 알고 다시 취소하고, 두 번째 취소는
 * 지울 행이 없어 404를 받는다. 실제 상태(취소됨)와 응답이 어긋난다.
 *
 * <p>좌석 하나가 덜 팔리는 것은 안전한 방향이라(초과 판매가 아니다) 응답은 성공으로 두고, 운영자가
 * 알아챌 수 있게 ERROR로 남긴다.
 */
@DisplayName("특강 취소 뒤 좌석 반환 실패 은(는)")
@ExtendWith(OutputCaptureExtension.class)
class SpecialLectureCancelCompensationFailureTest {

    private static final Long SPECIAL_LECTURE_ID = 100L;
    private static final Long STUDENT_ID = 7L;

    private final SpecialLectureRedisClient specialLectureRedisClient = mock(SpecialLectureRedisClient.class);
    private final SpecialLectureEnrollmentService specialLectureEnrollmentService =
            mock(SpecialLectureEnrollmentService.class);

    private final RedisSpecialLectureEnrollmentService sut = new RedisSpecialLectureEnrollmentService(
            specialLectureRedisClient, specialLectureEnrollmentService, null, null);

    @DisplayName("취소를 성공으로 끝내고, 특강 ID와 함께 ERROR를 남긴다")
    @Test
    void 취소는_성공하고_ERROR를_남긴다(CapturedOutput output) {
        given(specialLectureEnrollmentService.cancelSpecialLectureEnrollment(SPECIAL_LECTURE_ID, STUDENT_ID))
                .willReturn(1);
        willThrow(new RedisConnectionFailureException("redis down"))
                .given(specialLectureRedisClient).compensateSpecialLectureEnrollment(SPECIAL_LECTURE_ID);

        assertThatCode(() -> sut.cancelSpecialLectureEnrollment(
                SpecialLectureEnrollmentCreateCommand.of(STUDENT_ID, SPECIAL_LECTURE_ID)))
                .doesNotThrowAnyException();

        verify(specialLectureRedisClient).compensateSpecialLectureEnrollment(SPECIAL_LECTURE_ID);
        // 레벨과 내용이 같은 줄에 있어야 한다. 다른 줄의 ERROR로 통과하지 않게 한다
        assertThat(output.getAll().lines())
                .anyMatch(line -> line.contains("ERROR")
                        && line.contains("좌석 반환 실패")
                        && line.contains("specialLectureId: " + SPECIAL_LECTURE_ID));
    }
}
