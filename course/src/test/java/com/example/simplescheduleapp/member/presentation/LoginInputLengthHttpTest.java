package com.example.simplescheduleapp.member.presentation;

import com.example.simplescheduleapp.common.auth.BearerTokenExtractor;
import com.example.simplescheduleapp.common.auth.Role;
import com.example.simplescheduleapp.common.auth.Token;
import com.example.simplescheduleapp.common.auth.TokenService;
import com.example.simplescheduleapp.member.application.LoginResult;
import com.example.simplescheduleapp.member.application.MemberService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 로그인 입력에는 길이 상한이 있다. 아이디 64자, 비밀번호 72자.
 *
 * <p>상한이 없으면 72바이트를 넘는 비밀번호가 bcrypt 검증까지 내려가 {@code IllegalArgumentException}이
 * 났다. 그 검증은 계정이 있을 때만 돌아서, "있는 아이디는 500, 없는 아이디는 401"로 계정 존재 여부가 새었다.
 * 상한은 요청 경계에서 400으로 끊고, 계정 조회 전에 끊으므로 두 경우의 응답이 같다.
 *
 * <p>경계 안쪽(정확히 상한 길이)은 서비스까지 도달해야 한다. 상한을 실수로 줄여 기존 사용자를 잠그는 회귀를
 * 그 테스트가 잡는다.
 */
@DisplayName("로그인 입력 길이 은(는)")
@WebMvcTest(MemberController.class)
class LoginInputLengthHttpTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private MemberService memberService;

    @MockitoBean
    private TokenService tokenService;

    @MockitoBean
    private BearerTokenExtractor bearerTokenExtractor;

    private static String body(String username, String password) {
        return "{ \"username\" : \"" + username + "\", \"password\" : \"" + password + "\" }";
    }

    @DisplayName("비밀번호가 72자를 넘으면 계정을 조회하지 않고 400이며, 원인은 password 필드다")
    @Test
    void 비밀번호가_너무_길면_400이다() throws Exception {
        mockMvc.perform(MockMvcRequestBuilders.post("/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("jungsehui", "a".repeat(73))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ISE3"))
                .andExpect(jsonPath("$.validationErrors.password").exists());

        verifyNoInteractions(memberService);
    }

    @DisplayName("아이디가 64자를 넘으면 계정을 조회하지 않고 400이며, 원인은 username 필드다")
    @Test
    void 아이디가_너무_길면_400이다() throws Exception {
        mockMvc.perform(MockMvcRequestBuilders.post("/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("a".repeat(65), "Password1!")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ISE3"))
                .andExpect(jsonPath("$.validationErrors.username").exists());

        verifyNoInteractions(memberService);
    }

    @DisplayName("정확히 상한 길이(아이디 64자, 비밀번호 72자)는 서비스까지 도달한다")
    @Test
    void 상한_길이는_통과한다() throws Exception {
        String username = "a".repeat(64);
        String password = "b".repeat(72);
        given(memberService.login(username, password)).willReturn(new LoginResult(1L, Role.STUDENT));
        given(tokenService.createToken(1L, Role.STUDENT, username)).willReturn(new Token("access-token"));

        mockMvc.perform(MockMvcRequestBuilders.post("/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(username, password)))
                .andExpect(status().isOk());

        verify(memberService).login(username, password);
    }
}
