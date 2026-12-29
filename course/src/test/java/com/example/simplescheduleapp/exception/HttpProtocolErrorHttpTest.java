package com.example.simplescheduleapp.exception;

import com.example.simplescheduleapp.common.auth.BearerTokenExtractor;
import com.example.simplescheduleapp.common.auth.Role;
import com.example.simplescheduleapp.common.auth.Token;
import com.example.simplescheduleapp.common.auth.TokenService;
import com.example.simplescheduleapp.member.application.LoginResult;
import com.example.simplescheduleapp.member.application.MemberService;
import com.example.simplescheduleapp.member.presentation.MemberController;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * HTTP 프로토콜 수준의 클라이언트 오류(405, 415, 406)는 그 상태 그대로, 우리 계약({code, message})으로 응답한다.
 *
 * <p>전용 핸들러가 없으면 {@code CommonExceptionHandler}의 포괄 {@code handleException}이 삼켜
 * <b>500 + ERROR 스택</b>이 나갔다. 잘못된 메서드나 미디어 타입은 클라이언트 귀책이고, 500은
 * 알람을 울려야 하는 신호라 이런 요청 한 줄로 울리면 안 된다.
 *
 * <p>{@code /login}을 쓰는 이유는 {@code @PublicEndpoint}라 인증 게이트에 가려지지 않기 때문이다.
 */
@DisplayName("HTTP 프로토콜 오류(405, 415, 406) 은(는)")
@WebMvcTest(MemberController.class)
class HttpProtocolErrorHttpTest {

    private static final String LOGIN_BODY = "{ \"username\" : \"jungsehui\", \"password\" : \"Password1!\" }";

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private MemberService memberService;

    @MockitoBean
    private TokenService tokenService;

    @MockitoBean
    private BearerTokenExtractor bearerTokenExtractor;

    @DisplayName("지원하지 않는 메서드면 405와 Allow 헤더, 계약 본문으로 응답한다")
    @Test
    void 지원하지_않는_메서드는_405다() throws Exception {
        mockMvc.perform(MockMvcRequestBuilders.get("/login"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(header().string(HttpHeaders.ALLOW, containsString("POST")))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.code").value("ISE5"))
                .andExpect(jsonPath("$.message").exists());

        verifyNoInteractions(memberService);
    }

    @DisplayName("지원하지 않는 Content-Type이면 415와 Accept 헤더, 계약 본문으로 응답한다")
    @Test
    void 지원하지_않는_본문_형식은_415다() throws Exception {
        mockMvc.perform(MockMvcRequestBuilders.post("/login")
                        .contentType(MediaType.TEXT_PLAIN)
                        .content("username=jungsehui"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(header().exists(HttpHeaders.ACCEPT))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.code").value("ISE6"))
                .andExpect(jsonPath("$.message").exists());

        verifyNoInteractions(memberService);
    }

    @DisplayName("응답 형식을 맞출 수 없는 Accept면 406이고, 본문은 여전히 계약(JSON)이다")
    @Test
    void 맞출_수_없는_Accept는_406이다() throws Exception {
        // 406은 컨트롤러가 성공 응답을 돌려준 뒤, 그 응답을 쓸 형식을 고를 때 난다. 그래서 로그인이 성공해야 한다.
        given(memberService.login("jungsehui", "Password1!")).willReturn(new LoginResult(1L, Role.STUDENT));
        given(tokenService.createToken(1L, Role.STUDENT, "jungsehui")).willReturn(new Token("access-token"));

        // 로그인 응답을 이미지로는 만들 수 없다(그런 컨버터가 생길 일이 없는 타입을 고른다).
        // 오류 본문은 Accept와 무관하게 계약(JSON)을 지킨다.
        mockMvc.perform(MockMvcRequestBuilders.post("/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .accept(MediaType.IMAGE_PNG)
                        .content(LOGIN_BODY))
                .andExpect(status().isNotAcceptable())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.code").value("ISE7"))
                .andExpect(jsonPath("$.message").exists());
    }
}
