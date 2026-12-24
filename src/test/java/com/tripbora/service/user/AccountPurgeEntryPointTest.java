package com.tripbora.service.user;

import com.tripbora.config.CustomLoginSuccessHandler;
import com.tripbora.controller.user.WithdrawalPendingController;
import com.tripbora.model.AccountPurgeJob;
import com.tripbora.model.AccountPurgeTask;
import com.tripbora.model.SocialAccount;
import com.tripbora.model.SocialProvider;
import com.tripbora.model.User;
import com.tripbora.model.UserRole;
import com.tripbora.model.UserStatus;
import com.tripbora.security.CustomUserDetails;
import com.tripbora.security.LoginThrottle;
import com.tripbora.security.WithdrawalPendingAccountFilter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.ui.ExtendedModelMap;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 배치, 로그인, 접근 필터, 유예 안내 화면에서 시작한 파기가 실제 트랜잭션까지 이어지는지 확인한다.
 *
 * <p>각 진입점의 단위 테스트는 유예 판정이나 파기를 Mock으로 바꾸므로 연결 자체는 보지 못한다.
 * 여기서는 {@link PurgeSqlRecorder}로 실제 구현을 조립하며 파기 서비스의 이름은 쓰지 않는다.
 * 파기 서비스를 다른 모듈로 옮겨도 이 파일은 바뀌지 않아야 한다.
 */
class AccountPurgeEntryPointTest {
    /** 후처리로 카카오 연결 해제 한 건만 남는 회원의 파기. 트랜잭션 시작과 끝을 함께 적는다. */
    private static final List<String> PURGE = List.of(
            "begin", "SELECT users", "UPDATE destination_comment_images", "SELECT account_purge_jobs",
            "INSERT account_purge_jobs", "SELECT diaries", "SELECT diary_cover_design_elements",
            "SELECT social_accounts", "INSERT account_purge_tasks", "UPDATE destination_comments",
            "DELETE comment_likes", "DELETE post_comment_likes", "DELETE course_comment_likes", "DELETE bookmarks",
            "DELETE diaries", "DELETE diary_cover_designs", "DELETE account_recovery_tokens",
            "DELETE google_translation_daily_usage", "DELETE social_accounts", "UPDATE users",
            "UPDATE account_purge_jobs", "commit");
    /** 유예 판정이 트랜잭션 밖에서 읽는 상태와 파기 예정 시각. */
    private static final List<String> GRACE_CHECK = List.of("SELECT users", "SELECT users");
    private static final String REGISTER = "/users/register?withdrawalExpired=true";
    private static final Long MEMBER = 7L;

    /** 진입점의 조회, 파기 SQL, 트랜잭션 경계를 실행한 순서대로 모두 담는다. */
    private final List<String> log = new ArrayList<>();
    private final List<String> unlinkTargets = new ArrayList<>();
    private final List<Integer> batchLimits = new ArrayList<>();
    private List<Long> due = List.of();
    private UserStatus status = UserStatus.WITHDRAWAL_PENDING;
    private LocalDateTime purgeScheduledAt = LocalDateTime.now().minusMinutes(1);
    private Long failingMember;
    private boolean failingDueLookup;

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    /** 대상 조회는 트랜잭션 밖에서 한 번, 파기는 회원마다 별도 트랜잭션이며 한 명의 실패가 다음 회원을 막지 않는다. */
    @Test
    void theBatchPurgesEachMemberInItsOwnTransactionAndContinuesAfterAFailure() {
        due = List.of(7L, 8L, 9L);
        failingMember = 8L;
        try (var context = context(AccountPurgeBatchService.class)) {
            assertThat(context.getBean(AccountPurgeBatchService.class).purgeDueAccounts(LocalDateTime.now()))
                    .isEqualTo(2);
        }
        assertThat(log).containsExactlyElementsOf(
                join(List.of("SELECT users"), PURGE, purgeFailingAt("DELETE diaries"), PURGE));
        assertThat(batchLimits).containsExactly(100);
        // 배치는 재인증한 제공자가 없으므로 카카오 연결 해제를 남긴다. 실패한 회원의 기록은 롤백된다.
        assertThat(unlinkTargets).containsExactly("kakao-7", "kakao-8", "kakao-9");
    }

    @Test
    void theHourlySchedulerRunsTheBatchAndSwallowsItsFailure() {
        due = List.of(MEMBER);
        try (var context = context(AccountPurgeScheduler.class)) {
            var scheduler = context.getBean(AccountPurgeScheduler.class);
            scheduler.purgeDueAccounts();
            assertThat(log).containsExactlyElementsOf(join(List.of("SELECT users"), PURGE));

            log.clear();
            failingDueLookup = true;
            scheduler.purgeDueAccounts();
            assertThat(log).containsExactly("SELECT users");
        }
    }

    /** 파기는 정각, 파일 삭제는 10분, 카카오 연결 해제는 20분에 실행해 서로 겹치지 않는다. */
    @Test
    void theSchedulesAreUnchanged() throws Exception {
        assertThat(cron(AccountPurgeScheduler.class, "purgeDueAccounts")).isEqualTo("0 0 * * * *");
        assertThat(cron(AccountPurgeTaskScheduler.class, "processFileDeleteTasks")).isEqualTo("0 10 * * * *");
        assertThat(cron(AccountPurgeTaskScheduler.class, "processSocialUnlinkTasks")).isEqualTo("0 20 * * * *");
    }

    @Test
    void aLoginAfterTheGracePeriodPurgesTheAccountAndEndsTheSession() throws Exception {
        try (var context = context(WithdrawalGraceService.class)) {
            var request = login();
            var session = (MockHttpSession) request.getSession();
            var response = new MockHttpServletResponse();
            loginHandler(context).onAuthenticationSuccess(request, response, authentication());

            assertThat(response.getRedirectedUrl()).isEqualTo(REGISTER);
            assertThat(session.isInvalid()).isTrue();
        }
        assertThat(log).containsExactlyElementsOf(join(GRACE_CHECK, PURGE));
        assertThat(unlinkTargets).containsExactly("kakao-7");
    }

    /** 파기가 실패해도 유예가 끝났다는 판정과 이동할 화면은 같고, 다음 배치가 처음부터 다시 처리한다. */
    @Test
    void aFailedPurgeAtLoginRollsBackButStillLeavesTheExpiredAccount() throws Exception {
        failingMember = MEMBER;
        try (var context = context(WithdrawalGraceService.class, AccountPurgeBatchService.class)) {
            var response = new MockHttpServletResponse();
            loginHandler(context).onAuthenticationSuccess(login(), response, authentication());
            assertThat(response.getRedirectedUrl()).isEqualTo(REGISTER);
            assertThat(log).containsExactlyElementsOf(join(GRACE_CHECK, purgeFailingAt("DELETE diaries")));

            failingMember = null;
            due = List.of(MEMBER);
            log.clear();
            assertThat(context.getBean(AccountPurgeBatchService.class).purgeDueAccounts(LocalDateTime.now()))
                    .isEqualTo(1);
            assertThat(log).containsExactlyElementsOf(join(List.of("SELECT users"), PURGE));
        }
    }

    @Test
    void aRequestAfterTheGracePeriodIsPurgedByTheFilter() throws Exception {
        try (var context = context(WithdrawalGraceService.class)) {
            var response = filter(context);

            assertThat(response.getRedirectedUrl()).isEqualTo(REGISTER);
            assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        }
        assertThat(log).containsExactlyElementsOf(join(GRACE_CHECK, PURGE));
    }

    /** 유예 중이거나 유예 회원이 아니면 어느 진입점도 트랜잭션을 열지 않는다. */
    @Test
    void theFilterDoesNotStartAPurgeBeforeTheGracePeriodEnds() throws Exception {
        try (var context = context(WithdrawalGraceService.class)) {
            purgeScheduledAt = LocalDateTime.now().plusDays(1);
            assertThat(filter(context).getRedirectedUrl()).isEqualTo("/account/withdrawal-pending");
            assertThat(log).containsExactlyElementsOf(GRACE_CHECK);

            log.clear();
            status = UserStatus.ACTIVE;
            assertThat(filter(context).getRedirectedUrl()).isNull();
            assertThat(log).containsExactly("SELECT users");
        }
    }

    @Test
    void theNoticeScreenPurgesAnAccountWhoseGracePeriodEndedWhileItWasOpen() {
        try (var context = context(WithdrawalGraceService.class)) {
            var controller = new WithdrawalPendingController(
                    mock(AccountRecoveryService.class), context.getBean(WithdrawalGraceService.class));
            String view = controller.withdrawalPending(member(), new MockHttpServletRequest(),
                    new MockHttpServletResponse(), Locale.KOREAN, new ExtendedModelMap());

            assertThat(view).isEqualTo("redirect:" + REGISTER);
        }
        assertThat(log).containsExactlyElementsOf(join(GRACE_CHECK, PURGE));
    }

    /** 방금 다시 인증한 카카오만 연결 해제 작업을 남기지 않는다. 나머지 정리는 모두 같다. */
    @ParameterizedTest
    @EnumSource(SocialProvider.class)
    void aSocialLoginAfterTheGracePeriodKeepsOnlyTheProviderJustUsed(SocialProvider provider) {
        boolean kakao = provider == SocialProvider.KAKAO;
        try (var context = context(WithdrawalGraceService.class)) {
            assertThat(context.getBean(WithdrawalGraceService.class).resolveAccess(MEMBER, provider))
                    .isEqualTo(WithdrawalGraceService.Outcome.GRACE_ENDED);
        }
        assertThat(log).containsExactlyElementsOf(join(GRACE_CHECK, kakao
                ? PURGE.stream().filter(step -> !step.equals("INSERT account_purge_tasks")).toList() : PURGE));
        assertThat(unlinkTargets).isEqualTo(kakao ? List.of() : List.of("kakao-7"));
    }

    private AnnotationConfigApplicationContext context(Class<?>... services) {
        return new PurgeSqlRecorder(log, this::execute).context(services);
    }

    private Object execute(String mapperMethod, String statement, Object[] arguments) {
        log.add(statement);
        if (failingDueLookup && mapperMethod.equals("findDueWithdrawalUserIds")
                || statement.equals("DELETE diaries") && arguments[0].equals(failingMember)) {
            throw new DataAccessResourceFailureException(statement);
        }
        return switch (mapperMethod) {
            case "findDueWithdrawalUserIds" -> {
                batchLimits.add((Integer) arguments[1]);
                yield due;
            }
            case "findStatusById" -> status;
            case "findWithdrawalPendingById", "findPurgeTargetByIdForUpdate" -> account((Long) arguments[0]);
            case "findJobByUserIdForUpdate" -> null;
            case "insertJob" -> {
                ((AccountPurgeJob) arguments[0]).setId(100L);
                yield 1;
            }
            case "insertTask" -> {
                unlinkTargets.add(((AccountPurgeTask) arguments[0]).getTargetValue());
                yield 1;
            }
            case "findAllByUserId" -> List.of(kakao((Long) arguments[0]));
            default -> statement.startsWith("SELECT") ? List.of() : 1;
        };
    }

    /** 지정한 SQL에서 실패해 그 회원의 트랜잭션만 되돌린 기록. */
    private static List<String> purgeFailingAt(String statement) {
        return join(PURGE.subList(0, PURGE.indexOf(statement) + 1), List.of("rollback"));
    }

    @SafeVarargs
    private static List<String> join(List<String>... parts) {
        var joined = new ArrayList<String>();
        for (List<String> part : parts) joined.addAll(part);
        return joined;
    }

    private static String cron(Class<?> scheduler, String method) throws NoSuchMethodException {
        return scheduler.getMethod(method).getAnnotation(Scheduled.class).cron();
    }

    private static CustomLoginSuccessHandler loginHandler(AnnotationConfigApplicationContext context) {
        var accounts = mock(CustomUserDetailsService.class);
        when(accounts.findCurrentAccountStatus(MEMBER)).thenReturn(UserStatus.WITHDRAWAL_PENDING);
        return new CustomLoginSuccessHandler(accounts, new LoginThrottle(),
                context.getBean(WithdrawalGraceService.class), mock(SocialLoginLinkService.class),
                mock(MissingEmailRegistrationService.class));
    }

    private static MockHttpServletRequest login() {
        var request = new MockHttpServletRequest("POST", "/login");
        request.addParameter("redirect", "/mypage");
        return request;
    }

    private static MockHttpServletResponse filter(AnnotationConfigApplicationContext context) throws Exception {
        SecurityContextHolder.getContext().setAuthentication(authentication());
        var response = new MockHttpServletResponse();
        new WithdrawalPendingAccountFilter(context.getBean(WithdrawalGraceService.class))
                .doFilter(new MockHttpServletRequest("GET", "/mypage"), response, new MockFilterChain());
        return response;
    }

    private static Authentication authentication() {
        var details = member();
        return new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities());
    }

    private static CustomUserDetails member() {
        var user = new User();
        user.setId(MEMBER);
        user.setUserPassword("encoded");
        user.setUserRole(UserRole.USER);
        return new CustomUserDetails(user);
    }

    private User account(Long id) {
        var user = new User();
        user.setId(id);
        user.setUserRole(UserRole.USER);
        user.setStatus(status);
        user.setPurgeScheduledAt(purgeScheduledAt);
        return user;
    }

    private static SocialAccount kakao(Long userId) {
        var account = new SocialAccount();
        account.setUserId(userId);
        account.setProvider(SocialProvider.KAKAO);
        account.setProviderUserId("kakao-" + userId);
        return account;
    }
}
