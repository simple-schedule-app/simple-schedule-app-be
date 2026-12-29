package com.example.simplescheduleapp.member.presentation;

import com.example.simplescheduleapp.common.auth.Role;
import com.example.simplescheduleapp.common.auth.Token;
import com.example.simplescheduleapp.common.auth.TokenService;
import com.example.simplescheduleapp.lecture.general.application.LectureEnrollmentService;
import com.example.simplescheduleapp.member.application.LoginResult;
import com.example.simplescheduleapp.member.application.MemberService;
import com.example.simplescheduleapp.parent.application.ParentService;
import com.example.simplescheduleapp.parent.presentation.ParentController;
import com.example.simplescheduleapp.student.application.StudentService;
import com.example.simplescheduleapp.student.presentation.StudentController;
import com.example.simplescheduleapp.tutor.application.TutorService;
import com.example.simplescheduleapp.tutor.presentation.TutorController;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 토큰을 발급하는 네 곳이 모두 <b>account의 username</b>(소문자)을 싣는다.
 *
 * <p>채팅 서버는 처음 온 회원의 사용자를 이 값으로 만든다. 친 그대로({@code JungSehui}) 실으면 채팅의 username
 * 규칙(소문자)에 걸려 그 회원이 아이디로 검색되지 않는다.
 */
@DisplayName("발급하는 토큰의 username 은(는) 소문자로 정규화한 값이다:")
class AccessTokenUsernameTest {

    private static final String SIGN_UP = """
            { "username": "JungSehui", "password": "Password1!", "name": "정세희", "age": 20,
              "phoneNumber": "01012341234", "school": "학교", "careerPeriod": 1, "childrenNumber": 1 }
            """;

    private final TokenService tokenService = mock(TokenService.class);

    private void postTo(Object controller, String path, Role role) throws Exception {
        given(tokenService.createToken(any(), any(), anyString())).willReturn(new Token("token"));

        MockMvcBuilders.standaloneSetup(controller).build()
                .perform(post(path).contentType(MediaType.APPLICATION_JSON).content(SIGN_UP))
                .andExpect(status().isOk());

        verify(tokenService).createToken(1L, role, "jungsehui");
    }

    @DisplayName("로그인")
    @Test
    void login() throws Exception {
        MemberService memberService = mock(MemberService.class);
        given(memberService.login("JungSehui", "Password1!")).willReturn(new LoginResult(1L, Role.TUTOR));

        postTo(new MemberController(memberService, tokenService), "/login", Role.TUTOR);
    }

    @DisplayName("학생 가입")
    @Test
    void studentSignUp() throws Exception {
        StudentService studentService = mock(StudentService.class);
        given(studentService.signUpStudent(any())).willReturn(1L);

        postTo(new StudentController(studentService, tokenService, mock(LectureEnrollmentService.class)),
                "/students", Role.STUDENT);
    }

    @DisplayName("강사 가입")
    @Test
    void tutorSignUp() throws Exception {
        TutorService tutorService = mock(TutorService.class);
        given(tutorService.signUpTutor(any())).willReturn(1L);

        postTo(new TutorController(tutorService, tokenService, mock(LectureEnrollmentService.class)),
                "/tutors", Role.TUTOR);
    }

    @DisplayName("학부모 가입")
    @Test
    void parentSignUp() throws Exception {
        ParentService parentService = mock(ParentService.class);
        given(parentService.signUpParent(any())).willReturn(1L);

        postTo(new ParentController(parentService, tokenService), "/parents", Role.PARENT);
    }
}
