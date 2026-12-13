package com.tripbora.security;

import com.tripbora.model.UserStatus;
import com.tripbora.service.user.WithdrawalGraceService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;

/**
 * 탈퇴 유예(WITHDRAWAL_PENDING) 회원의 접근을 탈퇴 안내 화면으로 모은다.
 *
 * <p>이 상태의 인증은 "안내 화면과 복구 절차까지만" 허용한다는 뜻이지 서비스 이용 권한이 아니다.
 * 세션에 담긴 상태를 믿지 않고 요청마다 users.status 와 purge_scheduled_at 을 다시 확인하므로
 * 복구가 끝나면 다음 요청부터 바로 격리가 풀리고, 로그인 중에 탈퇴가 접수되면 바로 격리된다.
 * 안내 화면을 열어 둔 채 유예가 끝나 버린 세션도 다음 요청에서 정리된다.
 *
 * <p>이용제한(RESTRICTED) 격리와는 허용 경로도 이동 화면도 다르므로 필터를 따로 둔다.
 */
public class WithdrawalPendingAccountFilter extends OncePerRequestFilter {

    public static final String WITHDRAWAL_PENDING_PATH = "/account/withdrawal-pending";

    /** 탈퇴 유예 회원도 반드시 접근할 수 있어야 하는 최소 경로. */
    private static final List<String> ALLOWED_PREFIXES = List.of(
            WITHDRAWAL_PENDING_PATH,
            "/logout",
            "/login",
            "/locale",                          // 안내 화면의 언어 전환
            "/users/recover-account/confirm",   // 메일 복구 링크 확인/확정
            "/css/",
            "/js/",
            "/images/",
            "/fonts/",
            "/uploads/",
            "/favicon.ico",
            "/error"
    );

    private final WithdrawalGraceService withdrawalGraceService;

    public WithdrawalPendingAccountFilter(WithdrawalGraceService withdrawalGraceService) {
        this.withdrawalGraceService = withdrawalGraceService;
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
        Long userId = authenticatedUserId();
        if (userId == null) {
            filterChain.doFilter(request, response);
            return;
        }

        /*
          앞선 제한 격리 필터가 이미 이 요청에서 users.status 를 읽었다면 그 값을 쓴다.
          유예 대상이 아닌 것이 그 값만으로 확실하면 판정을 부르지 않는다 —
          resolveAccess 도 첫 줄에서 똑같이 status 를 보고 NOT_PENDING 을 돌려주므로 결과는 같다.
          읽어 둔 값이 없거나(관리자 요청 등) 유예 상태라면 예전 그대로 판정을 부른다.
          그 안에서 purge_scheduled_at 까지 확인해야 하기 때문이다.
        */
        UserStatus knownStatus = AccountStatusRequestScope.find(request, userId);
        if (knownStatus != null && knownStatus != UserStatus.WITHDRAWAL_PENDING) {
            filterChain.doFilter(request, response);
            return;
        }

        switch (withdrawalGraceService.resolveAccess(userId, null)) {
            case NOT_PENDING -> filterChain.doFilter(request, response);
            case IN_GRACE -> blockRequest(request, response);
            // 유예가 끝난 계정은 안내 화면에도 머물 수 없다. 기존 세션을 끊고 새 가입으로 보낸다.
            case GRACE_ENDED -> endExpiredSession(request, response);
        }
    }

    /** 비로그인 요청은 검사 대상이 아니다. */
    private Long authenticatedUserId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()) {
            return null;
        }
        if (!(authentication.getPrincipal() instanceof CustomUserDetails details)) {
            return null;
        }
        return details.getId();
    }

    private void blockRequest(HttpServletRequest request, HttpServletResponse response)
            throws IOException {
        if (CourseMemberApiSecurity.respondIfMatched(request, response,
                CourseMemberApiSecurity.Rejection.WITHDRAWAL_PENDING)) {
            return;
        }
        if (wantsJson(request)) {
            respondForbidden(response, "WithdrawalPending");
            return;
        }
        response.sendRedirect(WITHDRAWAL_PENDING_PATH);
    }

    /** 최종 파기까지 끝난 뒤라 되돌아갈 화면이 없다. 세션을 정리하고 회원가입으로 안내한다. */
    private void endExpiredSession(HttpServletRequest request, HttpServletResponse response)
            throws IOException {
        boolean json = wantsJson(request);
        ExpiredWithdrawalResponse.endSession(request, response);
        if (CourseMemberApiSecurity.respondIfMatched(request, response,
                CourseMemberApiSecurity.Rejection.WITHDRAWAL_EXPIRED)) {
            return;
        }
        if (json) {
            respondForbidden(response, "WithdrawalExpired");
            return;
        }
        response.sendRedirect(ExpiredWithdrawalResponse.REGISTER_PATH);
    }

    private boolean wantsJson(HttpServletRequest request) {
        String accept = request.getHeader("Accept");
        return accept != null && accept.contains("application/json");
    }

    private void respondForbidden(HttpServletResponse response, String error) throws IOException {
        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write("{\"error\": \"" + error + "\"}");
    }
}
