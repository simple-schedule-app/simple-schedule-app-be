package com.example.simplescheduleapp.lecture.general.application;

import com.example.simplescheduleapp.lecture.general.application.command.LectureEnrollmentCreateCommand;
import com.example.simplescheduleapp.lecture.general.domain.Lecture;
import com.example.simplescheduleapp.lecture.general.domain.LectureRepository;
import com.example.simplescheduleapp.lecture.general.domain.PendingLectureEnrollmentRepository;
import com.example.simplescheduleapp.student.domain.Student;
import com.example.simplescheduleapp.student.domain.StudentRepository;
import com.example.simplescheduleapp.tutor.domain.Tutor;
import com.example.simplescheduleapp.tutor.domain.TutorRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 일반 강의 수강 신청은 새로 생긴 대기 신청의 ID를 돌려준다. 강사의 수락과 거절이 이 ID를 받는다.
 *
 * <p>수락 쪽(B11, {@link AcceptEnrollmentReturnsIdTest})과 원인이 같다: 저장 전 객체에는 DB가 붙인 ID가 없다.
 */
@DisplayName("일반 강의 수강 신청 은(는)")
@Transactional
@SpringBootTest
class RequestEnrollmentReturnsIdTest {

    @Autowired
    private LectureEnrollmentService service;
    @Autowired
    private TutorRepository tutorRepository;
    @Autowired
    private StudentRepository studentRepository;
    @Autowired
    private LectureRepository lectureRepository;
    @Autowired
    private PendingLectureEnrollmentRepository pendingRepository;

    @DisplayName("저장된 대기 신청의 ID를 돌려준다")
    @Test
    void returnsTheSavedId() {
        Tutor tutor = tutorRepository.save(new Tutor("pend_tutor", "Password123!", "튜터", 30, "01011112222", 5));
        Student student = studentRepository.save(new Student("pend_student", "Password123!", "학생", 20, "01033334444", "학교"));
        LocalDateTime start = LocalDateTime.of(2030, 1, 7, 10, 0);
        Lecture lecture = lectureRepository.save(new Lecture("수학", start, start.plusHours(1), null, tutor.getId(), 2));

        Long id = service.requestEnrollment(LectureEnrollmentCreateCommand.of(student.getId(), lecture.getId()));

        assertThat(id).isNotNull().isEqualTo(
                pendingRepository.getByLectureIdAndStudentId(lecture.getId(), student.getId()).getId());
    }
}
