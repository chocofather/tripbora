package com.tripbora.security;

import com.tripbora.model.UserStatus;
import com.tripbora.service.user.CustomUserDetailsService;
import com.tripbora.service.user.UserSanctionService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;

/**
 * 이용제한(RESTRICTED) 회원의 접근을 제한 안내 화면으로 모은다.
 * 세션에 담긴 상태를 믿지 않고 요청마다 users.status 를 다시 확인하므로
 * 로그인 중인 회원이 정지되어도 다음 요청부터 바로 반영된다.
 */
public class RestrictedAccountFilter extends OncePerRequestFilter {

    public static final String RESTRICTED_PATH = "/account/restricted";

    /** 제한 회원도 반드시 접근할 수 있어야 하는 경로. */
    private static final List<String> ALLOWED_PREFIXES = List.of(
            RESTRICTED_PATH,
            "/logout",
            "/login",
            "/appeals",      // 추후 이의제기 화면 연결 지점
            "/css/",
            "/js/",
            "/images/",
            "/fonts/",
            "/uploads/",
            "/favicon.ico",
            "/error"
    );

    private final CustomUserDetailsService accounts;
    private final UserSanctionService userSanctionService;

    public RestrictedAccountFilter(CustomUserDetailsService accounts,
                                   UserSanctionService userSanctionService) {
        this.accounts = accounts;
        this.userSanctionService = userSanctionService;
    }

    /** 허용 경로는 아예 검사하지 않아 리다이렉트 루프가 생기지 않는다. */
    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        return ALLOWED_PREFIXES.stream().anyMatch(
                allowed -> path.equals(allowed) || path.startsWith(allowed + "/")
                        || (allowed.endsWith("/") && path.startsWith(allowed)));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain)
            throws ServletException, IOException {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof CustomUserDetails member) || member.getId() == null) {
            filterChain.doFilter(request, response);
            return;
        }
        boolean admin = authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority).anyMatch("ROLE_ADMIN"::equals);
        boolean accountApi = AccountApiSecurity.ROUTES.matches(request);
        if (admin && !accountApi) {
            filterChain.doFilter(request, response);
            return;
        }

        Long userId = member.getId();
        UserStatus status = readStatus(request, userId);
        if (accountApi && (status == null || status == UserStatus.INACTIVE
                || status == UserStatus.SUSPENDED || status == UserStatus.DEACTIVATED)) {
            CourseMemberApiSecurity.respond(response, CourseMemberApiSecurity.Rejection.FORBIDDEN);
            return;
        }
        if (status != UserStatus.RESTRICTED || admin) {
            filterChain.doFilter(request, response);
            return;
        }
        // 기간이 끝난 제재는 이 시점에 해제하고 요청을 그대로 진행한다.
        if (userSanctionService.releaseIfExpired(userId)) {
            // status 가 방금 바뀌었다. 읽어 둔 값을 지워 뒤쪽 판정이 낡은 값을 보지 않게 한다.
            AccountStatusRequestScope.clear(request);
            filterChain.doFilter(request, response);
            return;
        }
        blockRequest(request, response);
    }

    /**
     * 상태를 한 번 읽고 이 요청에 한해 남겨 둔다.
     * 뒤따르는 탈퇴 유예 판정이 같은 값을 다시 읽지 않아도 되게 하기 위한 것이고,
     * 요청이 끝나면 함께 사라진다({@link AccountStatusRequestScope}).
     */
    private UserStatus readStatus(HttpServletRequest request, Long userId) {
        UserStatus status = accounts.findCurrentAccountStatus(userId);
        AccountStatusRequestScope.remember(request, userId, status);
        return status;
    }

    private void blockRequest(HttpServletRequest request, HttpServletResponse response)
            throws IOException {
        if (CourseMemberApiSecurity.respondIfMatched(request, response,
                CourseMemberApiSecurity.Rejection.ACCOUNT_RESTRICTED)) {
            return;
        }
        String accept = request.getHeader("Accept");
        if (accept != null && accept.contains("application/json")) {
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
            response.setContentType("application/json;charset=UTF-8");
            response.getWriter().write("{\"error\": \"Restricted\"}");
            return;
        }
        response.sendRedirect(RESTRICTED_PATH);
    }
}
