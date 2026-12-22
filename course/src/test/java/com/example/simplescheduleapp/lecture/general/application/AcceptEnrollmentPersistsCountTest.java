package com.example.simplescheduleapp.lecture.general.application;

import com.example.simplescheduleapp.lecture.general.application.command.PendingAcceptCommand;
import com.example.simplescheduleapp.lecture.general.domain.Lecture;
import com.example.simplescheduleapp.lecture.general.domain.LectureEnrollment;
import com.example.simplescheduleapp.lecture.general.domain.LectureEnrollmentRepository;
import com.example.simplescheduleapp.lecture.general.domain.LectureRepository;
import com.example.simplescheduleapp.lecture.general.domain.PendingLectureEnrollment;
import com.example.simplescheduleapp.lecture.general.domain.PendingLectureEnrollmentRepository;
import com.example.simplescheduleapp.lecture.general.domain.service.PendingLectureEnrollmentService;
import com.example.simplescheduleapp.schedule.domain.service.ScheduleConflictValidator;
import com.example.simplescheduleapp.student.domain.Student;
import com.example.simplescheduleapp.student.domain.StudentRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

import java.time.LocalDateTime;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/**
 * 일반 강의 수락은 늘어난 수강 인원을 저장한다 (전체 검토 B2).
 *
 * <p>도메인 모델은 JPA 엔티티가 아니라서(ADR-0004) 값을 바꾼 뒤 리포지토리로 저장해야 DB에 남는다. 수락은
 * {@code lecture.enroll()}로 인원을 늘리고도 강의를 저장하지 않았다. 그래서 DB의 인원은 그대로였고, 정원을
 * 넘겨 수락할 수 있었으며, 확정 수강을 취소하면 인원이 0 아래로 내려간다며 실패했다(L6).
 * 취소 쪽({@code cancelLectureEnrollment})은 이미 저장한다.
 */
@DisplayName("일반 강의 수락 은(는)")
class AcceptEnrollmentPersistsCountTest {

    private static final Long TUTOR_ID = 100L;
    private static final Long LECTURE_ID = 1L;
    private static final Long STUDENT_ID = 2L;
    private static final Long PENDING_ID = 99L;

    private final LectureRepository lectureRepository = mock(LectureRepository.class);
    private final StudentRepository studentRepository = mock(StudentRepository.class);
    private final LectureEnrollmentRepository lectureEnrollmentRepository = mock(LectureEnrollmentRepository.class);
    private final PendingLectureEnrollmentRepository pendingRepository = mock(PendingLectureEnrollmentRepository.class);

    private final LectureEnrollmentService service = new LectureEnrollmentService(
            mock(PendingLectureEnrollmentService.class),
            mock(ScheduleConflictValidator.class),
            lectureRepository,
            studentRepository,
            lectureEnrollmentRepository,
            pendingRepository,
            mock(ApplicationEventPublisher.class));

    @DisplayName("인원을 1 늘린 강의를 저장한다")
    @Test
    void 늘어난_인원을_저장한다() {
        LocalDateTime start = LocalDateTime.now().plusDays(1);
        Lecture lecture = Lecture.reconstitute(LECTURE_ID, 0L, "수학", start, start.plusHours(1), "메모", TUTOR_ID, 2, 0);
        Student student = mock(Student.class);
        given(student.getId()).willReturn(STUDENT_ID);
        given(pendingRepository.getById(PENDING_ID))
                .willReturn(PendingLectureEnrollment.reconstitute(PENDING_ID, LECTURE_ID, STUDENT_ID, false));
        given(lectureRepository.getByLectureId(LECTURE_ID)).willReturn(lecture);
        given(studentRepository.getById(STUDENT_ID)).willReturn(student);
        // 저장하는 "그 순간"의 인원을 떠 둔다. 객체 참조만 잡으면 enroll() 전에 저장해도 단언 시점에는 1이라 통과한다.
        AtomicInteger countAtSave = new AtomicInteger(-1);
        willAnswer(invocation -> {
            Lecture saved = invocation.getArgument(0);
            countAtSave.set(saved.getEnrolledCount());
            return saved;
        }).given(lectureRepository).save(any(Lecture.class));
        given(lectureEnrollmentRepository.save(any(LectureEnrollment.class))).willAnswer(invocation -> invocation.getArgument(0));

        service.acceptEnrollment(new PendingAcceptCommand(TUTOR_ID, PENDING_ID));

        verify(lectureRepository).save(any(Lecture.class));
        assertThat(countAtSave).hasValue(1);
    }
}
