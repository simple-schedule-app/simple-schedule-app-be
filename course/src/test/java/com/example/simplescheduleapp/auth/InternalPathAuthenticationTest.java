package com.example.simplescheduleapp.auth;

import com.example.simplescheduleapp.common.auth.BearerTokenExtractor;
import com.example.simplescheduleapp.common.auth.TokenService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * {@code /internal/**}은 인증 게이트의 예외가 아니다.
 *
 * <p>예전 {@code AuthConfig}는 이 경로 전체를 인증과 역할 인터셉터에서 뺐다. 엔드포인트를 지운 뒤에도
 * 제외가 남아 있으면, 누가 같은 접두사로 컨트롤러를 다시 만들 때 그 컨트롤러는 토큰 없이 열린다.
 * 그래서 이 접두사에 시험용 컨트롤러를 두고, 토큰 없는 호출이 다른 보호 경로처럼 401인지 본다.
 */
@DisplayName("/internal 경로의 인증 은(는)")
@WebMvcTest(InternalPathAuthenticationTest.InternalProbeController.class)
@Import(InternalPathAuthenticationTest.InternalProbeController.class)
class InternalPathAuthenticationTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private TokenService tokenService;

    @MockitoBean
    private BearerTokenExtractor bearerTokenExtractor;

    @DisplayName("이 접두사의 컨트롤러도 토큰 없이 부르면 401이다")
    @Test
    void 토큰_없이는_401이다() throws Exception {
        mockMvc.perform(get("/internal/probe"))
                .andExpect(status().isUnauthorized());
    }

    /** 시험 전용. {@code /internal} 접두사에 컨트롤러가 다시 생긴 상황을 흉내 낸다. */
    @RestController
    static class InternalProbeController {

        @GetMapping("/internal/probe")
        String probe() {
            return "reachable";
        }
    }
}
