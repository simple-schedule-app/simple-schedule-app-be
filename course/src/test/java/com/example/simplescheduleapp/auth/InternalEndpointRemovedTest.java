package com.example.simplescheduleapp.auth;

import com.example.simplescheduleapp.common.auth.Role;
import com.example.simplescheduleapp.common.auth.TokenService;
import com.example.simplescheduleapp.support.ApplicationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 예전 서버 간 API {@code /internal/lectures/{id}/student-ids}는 지워졌다.
 *
 * <p>단일 JVM이 된 뒤 호출처가 0건이었고, 이 경로는 회원 인증에서 빠진 채 키가 비면 통과하는 공유 키 필터만
 * 받고 있었다. 실제 애플리케이션 컨텍스트(전체 컨트롤러)로 확인한다. 슬라이스 테스트는 그 컨트롤러를 아예
 * 띄우지 않아 "지워졌다"를 증명하지 못한다.
 *
 * <p>지우기 전에는 컨트롤러가 강의를 찾다 강의 오류 코드({@code L0})를 돌려줬다. 이제는 처리할 핸들러가 없어
 * 경로 없음({@code ISE4})이다. 인증 제외를 걷은 것은 {@link InternalPathAuthenticationTest}가 따로 증명한다.
 */
@DisplayName("예전 내부 API 경로 은(는)")
class InternalEndpointRemovedTest extends ApplicationTest {

    private static final String FORMER_INTERNAL_PATH = "/internal/lectures/1/student-ids";

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private TokenService tokenService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).build();
    }

    @DisplayName("토큰 없이 불러도 경로 없음(404, ISE4)이다")
    @Test
    void 토큰_없이도_경로가_없다() throws Exception {
        mockMvc.perform(get(FORMER_INTERNAL_PATH))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ISE4"));
    }

    @DisplayName("유효한 토큰으로 불러도 경로 없음(404, ISE4)이다")
    @Test
    void 토큰이_있어도_경로가_없다() throws Exception {
        String accessToken = tokenService.createToken(1L, Role.STUDENT, "jungsehui").accessToken();

        mockMvc.perform(get(FORMER_INTERNAL_PATH)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ISE4"));
    }
}
