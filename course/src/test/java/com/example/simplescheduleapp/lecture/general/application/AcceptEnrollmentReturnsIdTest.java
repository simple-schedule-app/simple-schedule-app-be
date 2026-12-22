package com.example.simplescheduleapp.lecture.general.application;

import com.example.simplescheduleapp.lecture.general.application.command.PendingAcceptCommand;
import com.example.simplescheduleapp.lecture.general.domain.Lecture;
import com.example.simplescheduleapp.lecture.general.domain.LectureEnrollmentRepository;
import com.example.simplescheduleapp.lecture.general.domain.LectureRepository;
import com.example.simplescheduleapp.lecture.general.domain.PendingLectureEnrollment;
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
 * 일반 강의 수락은 새로 생긴 수강의 ID를 돌려준다 (전체 검토 B11).
 *
 * <p>도메인 모델은 JPA 엔티티가 아니라서(ADR-0004) DB가 붙인 ID는 {@code save}가 돌려준 객체에만 있다. 저장 전 객체의 ID를
 * 돌려주어 응답의 {@code lectureEnrollmentId}가 늘 null이었다. mock 저장소로는 이 차이가 보이지 않으므로 실제 저장소로 본다.
 */
@DisplayName("일반 강의 수락 은(는)")
@Transactional
@SpringBootTest
class AcceptEnrollmentReturnsIdTest {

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
    @Autowired
    private LectureEnrollmentRepository lectureEnrollmentRepository;

    @DisplayName("저장된 수강의 ID를 돌려준다")
    @Test
    void returnsTheSavedId() {
        Tutor tutor = tutorRepository.save(new Tutor("b11_tutor", "Password123!", "튜터", 30, "01011112222", 5));
        Student student = studentRepository.save(new Student("b11_student", "Password123!", "학생", 20, "01033334444", "학교"));
        LocalDateTime start = LocalDateTime.of(2030, 1, 7, 10, 0);
        Lecture lecture = lectureRepository.save(new Lecture("수학", start, start.plusHours(1), null, tutor.getId(), 2));
        PendingLectureEnrollment pending =
                pendingRepository.save(new PendingLectureEnrollment(lecture.getId(), student.getId()));

        Long id = service.acceptEnrollment(new PendingAcceptCommand(tutor.getId(), pending.getId()));

        assertThat(id).isNotNull().isEqualTo(
                lectureEnrollmentRepository.getByLectureIdAndStudentId(lecture.getId(), student.getId()).getId());
    }
}
