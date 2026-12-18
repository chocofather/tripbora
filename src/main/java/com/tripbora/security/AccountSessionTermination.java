package com.tripbora.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.authentication.logout.CookieClearingLogoutHandler;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;

/** 계정 변경 뒤 현재 웹 세션과 세션 쿠키를 정리한다. */
public final class AccountSessionTermination {
    private AccountSessionTermination() {}

    public static void end(HttpServletRequest request, HttpServletResponse response, Authentication authentication) {
        new CookieClearingLogoutHandler("JSESSIONID").logout(request, response, authentication);
        new SecurityContextLogoutHandler().logout(request, response, authentication);
    }
}
