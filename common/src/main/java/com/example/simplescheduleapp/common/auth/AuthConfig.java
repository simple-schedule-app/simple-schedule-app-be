package com.example.simplescheduleapp.common.auth;

import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.List;

@RequiredArgsConstructor
@Configuration
public class AuthConfig implements WebMvcConfigurer {

    private final AuthArgumentResolver authArgumentResolver;
    private final AuthenticationInterceptor authenticationInterceptor;
    private final RoleInterceptor roleInterceptor;

    @Override
    public void addArgumentResolvers(List<HandlerMethodArgumentResolver> resolvers) {
        resolvers.add(authArgumentResolver);
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        // 순서가 계약이다: 인증(누구인가)이 통과한 뒤에만 인가(무엇을 할 수 있는가)를 따진다.
        // 그래야 RoleInterceptor가 "토큰은 이미 유효하다"를 전제로 역할만 판단할 수 있다. (ADR-0005)
        // 제외 경로는 없다. 예전에는 /internal/**을 공유 키 필터에 맡기고 여기서 뺐지만, 그 필터는 키가
        // 비면 통과시켜 인증이 없는 경로가 됐다. 호출처가 없어 엔드포인트와 함께 제외를 걷었다(A5).
        registry.addInterceptor(authenticationInterceptor);
        registry.addInterceptor(roleInterceptor);
    }
}
