package com.tripbora.identity.contract;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;

import java.io.IOException;

/**
 * 인증을 마친 회원의 공통 로그인 마무리.
 *
 * <p>실패 횟수 정리, 계정 상태에 따른 격리, 이동할 화면은 웹 보안 계층이 정한다. 소셜 가입처럼
 * 회원 도메인이 직접 인증을 만드는 경로도 같은 처리를 지나게 하려고 계약으로 둔다.
 */
public interface LoginCompletion extends AuthenticationSuccessHandler {

    @Override
    void onAuthenticationSuccess(HttpServletRequest request,
                                 HttpServletResponse response,
                                 Authentication authentication) throws IOException;
}
