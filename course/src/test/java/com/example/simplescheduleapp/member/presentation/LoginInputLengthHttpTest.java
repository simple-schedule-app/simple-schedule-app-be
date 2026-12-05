package com.example.simplescheduleapp.member.presentation;

import com.example.simplescheduleapp.common.auth.BearerTokenExtractor;
import com.example.simplescheduleapp.common.auth.TokenService;
import com.example.simplescheduleapp.member.application.MemberService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 로그인 입력에는 길이 상한이 있다.
 *
 * <p>상한이 없으면 72바이트를 넘는 비밀번호가 bcrypt 검증까지 내려가 {@code IllegalArgumentException}이
 * 났다. 그 검증은 계정이 있을 때만 돌아서, "있는 아이디는 500, 없는 아이디는 401"로 계정 존재 여부가 새었다.
 * 상한은 요청 경계에서 400으로 끊고, 계정 조회 전에 끊으므로 두 경우의 응답이 같다.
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

    @DisplayName("비밀번호가 64자를 넘으면 계정을 조회하지 않고 400이다")
    @Test
    void 비밀번호가_너무_길면_400이다() throws Exception {
        String body = "{ \"username\" : \"jungsehui\", \"password\" : \"" + "a".repeat(65) + "\" }";

        mockMvc.perform(MockMvcRequestBuilders.post("/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ISE3"));

        verifyNoInteractions(memberService);
    }

    @DisplayName("아이디가 64자를 넘어도 계정을 조회하지 않고 400이다")
    @Test
    void 아이디가_너무_길면_400이다() throws Exception {
        String body = "{ \"username\" : \"" + "a".repeat(65) + "\", \"password\" : \"Password1!\" }";

        mockMvc.perform(MockMvcRequestBuilders.post("/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ISE3"));

        verifyNoInteractions(memberService);
    }
}
