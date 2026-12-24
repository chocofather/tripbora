package com.tripbora.service.user;

import com.tripbora.model.AccountPurgeJob;
import com.tripbora.model.AccountPurgeJobStatus;
import com.tripbora.model.AccountPurgeTask;
import com.tripbora.model.SocialAccount;
import com.tripbora.model.SocialProvider;
import com.tripbora.model.User;
import com.tripbora.model.UserRole;
import com.tripbora.model.UserStatus;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.reflection.ParamNameResolver;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 최종 파기가 실행하는 SQL의 순서와 전체 롤백을 DB 연결 없이 확인한다.
 *
 * <p>파기 서비스가 실제로 필요로 하는 구현을 생성자에서 찾아 Spring 트랜잭션 프록시로 조립하고,
 * Mapper 호출은 Mapper XML의 실제 SQL로 바꿔 기록한다. 어느 서비스나 Mapper가 SQL을 소유하는지는
 * 기대값에 넣지 않으므로, 소유권을 옮겨도 이 테스트의 기대값은 바뀌지 않아야 한다.
 */
class AccountPurgeTransactionSequenceTest {
    private static final Long USER_ID = 7L;
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 9, 11, 3, 0);
    private static final Configuration MYBATIS = mybatis();
    private static final Pattern STATEMENT =
            Pattern.compile("^(SELECT|INSERT|UPDATE|DELETE)\\b(?:.*?\\b(?:FROM|INTO)\\b|)\\s+(\\w+)");

    /** 모든 후처리가 있는 회원의 파기 순서. 카운터 감소와 경로 기록은 관련 행을 지우기 전에 끝난다. */
    private static final List<String> FULL_PURGE = List.of(
            "SELECT users",
            "UPDATE destination_comment_images",
            "SELECT account_purge_jobs",
            "INSERT account_purge_jobs",
            "SELECT diaries",
            "SELECT diary_cover_design_elements",
            "INSERT account_purge_tasks",
            "INSERT account_purge_tasks",
            "INSERT account_purge_tasks",
            "SELECT social_accounts",
            "INSERT account_purge_tasks",
            "UPDATE destination_comments",
            "DELETE comment_likes",
            "DELETE post_comment_likes",
            "DELETE course_comment_likes",
            "DELETE bookmarks",
            "DELETE diaries",
            "DELETE diary_cover_designs",
            "DELETE account_recovery_tokens",
            "DELETE google_translation_daily_usage",
            "DELETE social_accounts",
            "UPDATE users",
            "UPDATE account_purge_jobs");

    private final RecordingTransactionManager transactions = new RecordingTransactionManager();
    private final List<String> statements = new ArrayList<>();
    private final List<String> recordedTargets = new ArrayList<>();
    private User target = target();
    private int finalizedRows = 1;
    private int failAt = -1;

    @Test
    void theWholePurgeRunsInOneTransactionInTheExistingOrder() {
        try (var context = context()) {
            var outcome = purge(context);

            assertThat(outcome.jobStatus()).isEqualTo(AccountPurgeJobStatus.DB_DONE);
            assertThat(outcome.taskCount()).isEqualTo(4);
        }
        assertThat(statements).containsExactlyElementsOf(FULL_PURGE);
        assertThat(recordedTargets).containsExactly("/uploads/profiles/p.jpg",
                "/uploads/diary-pages/e.jpg", "/uploads/diary-cover-designs/d.jpg", "kakao-1");
        assertThat(transactions.events).containsExactly("begin", "commit");
    }

    static IntStream everyStatement() {
        return IntStream.range(0, FULL_PURGE.size());
    }

    /** 어느 단계에서 실패해도 다음 SQL로 넘어가지 않고 전체를 되돌리며, 다음 시도는 처음부터 다시 실행한다. */
    @ParameterizedTest(name = "{0}번째 SQL 실패")
    @MethodSource("everyStatement")
    void aFailureAtAnyStatementRollsBackEverythingAndTheNextAttemptStartsOver(int index) {
        try (var context = context()) {
            failAt = index;
            assertThatThrownBy(() -> purge(context))
                    .isInstanceOf(DataAccessResourceFailureException.class)
                    .hasMessage("statement " + index);

            assertThat(statements).containsExactlyElementsOf(FULL_PURGE.subList(0, index + 1));
            assertThat(transactions.events).containsExactly("begin", "rollback");

            failAt = -1;
            statements.clear();
            transactions.events.clear();
            assertThat(purge(context).purged()).isTrue();
            assertThat(statements).containsExactlyElementsOf(FULL_PURGE);
            assertThat(transactions.events).containsExactly("begin", "commit");
        }
    }

    /** 마지막 조건부 갱신이 0행이면 앞에서 지운 내용까지 모두 되돌린다. */
    @Test
    void aRejectedFinalUpdateRollsBackEverything() {
        finalizedRows = 0;
        try (var context = context()) {
            assertThatThrownBy(() -> purge(context)).isInstanceOf(IllegalStateException.class);
        }
        assertThat(statements).containsExactlyElementsOf(
                FULL_PURGE.subList(0, FULL_PURGE.indexOf("UPDATE users") + 1));
        assertThat(transactions.events).containsExactly("begin", "rollback");
    }

    /** 복구가 먼저 끝나 잠금 조회가 비면 다른 SQL을 한 건도 실행하지 않는다. */
    @Test
    void anAccountThatIsNoLongerEligibleIsNotTouched() {
        target = null;
        try (var context = context()) {
            assertThat(purge(context).purged()).isFalse();
        }
        assertThat(statements).containsExactly("SELECT users");
        assertThat(transactions.events).containsExactly("begin", "commit");
    }

    private AccountPurgeTransactionService.PurgeOutcome purge(AnnotationConfigApplicationContext context) {
        var service = context.getBean(AccountPurgeTransactionService.class);
        assertThat(AopUtils.isAopProxy(service)).isTrue();
        return service.purgeOne(USER_ID, NOW);
    }

    private AnnotationConfigApplicationContext context() {
        var context = new AnnotationConfigApplicationContext();
        context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("purge-test", Map.of(
                "translation.monthly-character-limit", "1",
                "translation.daily-character-limit.authenticated", "1",
                "translation.daily-character-limit.anonymous", "1")));
        context.getBeanFactory().setConversionService(
                org.springframework.boot.convert.ApplicationConversionService.getSharedInstance());
        context.register(TransactionConfiguration.class);
        context.registerBean("transactionManager", RecordingTransactionManager.class, () -> transactions);
        register(context, AccountPurgeTransactionService.class, new HashSet<>());
        context.refresh();
        return context;
    }

    /** 파기 서비스의 생성자를 따라가며 실제 구현은 그대로, Mapper만 기록용으로 등록한다. */
    private void register(AnnotationConfigApplicationContext context, Class<?> type, Set<Class<?>> seen) {
        if (!seen.add(type)) return;
        if (type.isAnnotationPresent(Mapper.class)) {
            registerMapper(context, type);
            return;
        }
        assertThat(type.isInterface()).as("구현을 정할 수 없는 의존: %s", type).isFalse();
        context.register(type);
        Constructor<?>[] constructors = type.getDeclaredConstructors();
        Constructor<?> constructor = constructors.length == 1 ? constructors[0]
                : Arrays.stream(constructors).filter(item -> item.isAnnotationPresent(Autowired.class))
                .findFirst().orElseThrow();
        for (Class<?> dependency : constructor.getParameterTypes()) {
            if (dependency.getName().startsWith("com.tripbora.")) register(context, dependency, seen);
        }
    }

    private <T> void registerMapper(AnnotationConfigApplicationContext context, Class<T> type) {
        String resource = "mapper/" + type.getSimpleName() + ".xml";
        if (!MYBATIS.hasMapper(type)) {
            try (InputStream input = getClass().getClassLoader().getResourceAsStream(resource)) {
                new XMLMapperBuilder(input, MYBATIS, resource, MYBATIS.getSqlFragments()).parse();
            } catch (IOException exception) {
                throw new IllegalStateException(resource, exception);
            }
        }
        BiFunction<Method, Object[], Object> call = (method, arguments) -> {
            Object parameters = new ParamNameResolver(MYBATIS, method).getNamedParams(arguments);
            String sql = MYBATIS.getMappedStatement(type.getName() + "." + method.getName())
                    .getBoundSql(parameters).getSql();
            return execute(sql, arguments);
        };
        Object proxy = Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                (self, method, arguments) -> method.getDeclaringClass() == Object.class
                        ? objectMethod(self, type, method, arguments) : call.apply(method, arguments));
        context.registerBean(type, () -> type.cast(proxy));
    }

    private Object objectMethod(Object self, Class<?> type, Method method, Object[] arguments) {
        return switch (method.getName()) {
            case "equals" -> self == arguments[0];
            case "hashCode" -> System.identityHashCode(self);
            default -> "recording " + type.getSimpleName();
        };
    }

    private Object execute(String sql, Object[] arguments) {
        // 모든 SQL은 파기가 시작한 하나의 트랜잭션 안에서 실행된다.
        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
        assertThat(transactions.events).containsExactly("begin");

        Matcher matcher = STATEMENT.matcher(sql.replaceAll("\\s+", " ").strip());
        assertThat(matcher.find()).as(sql).isTrue();
        String statement = matcher.group(1) + " " + matcher.group(2);
        statements.add(statement);
        if (statements.size() - 1 == failAt) {
            throw new DataAccessResourceFailureException("statement " + failAt);
        }
        return switch (statement) {
            case "SELECT users" -> target;
            case "SELECT account_purge_jobs" -> null;
            case "SELECT diaries" -> List.of("/uploads/diary-pages/e.jpg");
            case "SELECT diary_cover_design_elements" -> List.of("/uploads/diary-cover-designs/d.jpg");
            case "SELECT social_accounts" -> List.of(kakaoAccount());
            case "INSERT account_purge_jobs" -> {
                ((AccountPurgeJob) arguments[0]).setId(100L);
                yield 1;
            }
            case "INSERT account_purge_tasks" -> {
                recordedTargets.add(((AccountPurgeTask) arguments[0]).getTargetValue());
                yield 1;
            }
            case "UPDATE users" -> finalizedRows;
            default -> 1;
        };
    }

    private static Configuration mybatis() {
        var configuration = new Configuration();
        configuration.getTypeAliasRegistry().registerAliases("com.tripbora.model");
        return configuration;
    }

    private static User target() {
        var user = new User();
        user.setId(USER_ID);
        user.setUserRole(UserRole.USER);
        user.setStatus(UserStatus.WITHDRAWAL_PENDING);
        user.setProfileImage("/uploads/profiles/p.jpg");
        return user;
    }

    private static SocialAccount kakaoAccount() {
        var account = new SocialAccount();
        account.setUserId(USER_ID);
        account.setProvider(SocialProvider.KAKAO);
        account.setProviderUserId("kakao-1");
        return account;
    }

    @org.springframework.context.annotation.Configuration(proxyBeanMethods = false)
    @EnableTransactionManagement(proxyTargetClass = true) // Spring Boot의 기본 프록시 방식
    static class TransactionConfiguration {
    }

    /** 이미 시작한 트랜잭션에는 참여만 허용해, 위임한 명령이 별도로 커밋하지 못하게 한다. */
    private static class RecordingTransactionManager extends AbstractPlatformTransactionManager {
        private final List<String> events = new ArrayList<>();
        private boolean active;

        @Override protected Object doGetTransaction() { return new Object(); }

        @Override protected boolean isExistingTransaction(Object transaction) { return active; }

        @Override protected void doBegin(Object transaction, TransactionDefinition definition) {
            assertThat(definition.getPropagationBehavior()).isEqualTo(TransactionDefinition.PROPAGATION_REQUIRED);
            active = true;
            events.add("begin");
        }

        @Override protected void doCommit(DefaultTransactionStatus status) { events.add("commit"); }

        @Override protected void doRollback(DefaultTransactionStatus status) { events.add("rollback"); }

        @Override protected void doSetRollbackOnly(DefaultTransactionStatus status) {
            // 바깥 트랜잭션이 같은 예외로 되돌리므로 별도 상태가 필요 없다.
        }

        @Override protected void doCleanupAfterCompletion(Object transaction) { active = false; }
    }
}
