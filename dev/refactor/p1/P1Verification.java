import com.tripbora.config.i18n.SupportedLanguage;
import com.tripbora.dto.RegistrationForm;
import com.tripbora.repository.policy.PolicyMapper;
import com.tripbora.repository.policy.UserPolicyConsentMapper;
import com.tripbora.repository.user.UserMapper;
import com.tripbora.security.InMemoryAccountAbuseGuard;
import com.tripbora.service.email.EmailDispatchService;
import com.tripbora.service.policy.PolicyConsentRecorder;
import com.tripbora.service.policy.PolicyConsentRetentionBatchService;
import com.tripbora.service.policy.PolicyConsentRetentionTransactionService;
import com.tripbora.service.policy.SignupPolicyService;
import com.tripbora.service.user.EmailVerificationService;
import com.tripbora.service.user.RegistrationTransactionService;
import com.tripbora.service.user.RegistrationValidationException;
import com.tripbora.service.user.UserService;
import org.apache.ibatis.executor.Executor;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.plugin.Intercepts;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.plugin.Signature;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.ResultHandler;
import org.apache.ibatis.session.RowBounds;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** 합성 MySQL에서 실제 서비스와 Mapper를 사용하고 메일 발송 호출만 로컬에서 관찰한다. */
public class P1Verification {
    private static final String MEMBER = "fixture-member@gmail.com";
    private static final String ROLLBACK_MEMBER = "fixture-rollback@gmail.com";

    private final JdbcTemplate jdbc;
    private final DataSourceTransactionManager transactions;
    private final SqlTrace trace = new SqlTrace();
    private final UserService users;
    private final EmailVerificationService verification;
    private final PolicyConsentRetentionBatchService retention;
    private final MailProbe mail;

    private P1Verification(String password, boolean checkBundle) throws Exception {
        var source = checkBundle
                ? new DriverManagerDataSource("jdbc:tripbora-offline:")
                : new DriverManagerDataSource(
                        "jdbc:mysql://p1-mysql:3306/tripbora_p1_fixture?sslMode=DISABLED"
                                + "&allowPublicKeyRetrieval=true&connectTimeout=5000&socketTimeout=15000",
                        "tripbora_p1_runner", password);
        jdbc = new JdbcTemplate(source);
        transactions = new DataSourceTransactionManager(source);
        var config = new Configuration();
        config.setMapUnderscoreToCamelCase(true);
        var factory = new SqlSessionFactoryBean();
        factory.setDataSource(source);
        factory.setConfiguration(config);
        factory.setMapperLocations(List.of("User", "Policy", "UserPolicyConsent").stream()
                .map(name -> new ClassPathResource("mapper/" + name + "Mapper.xml"))
                .toArray(Resource[]::new));
        factory.setPlugins(trace);
        var session = new SqlSessionTemplate(factory.getObject());
        var userMapper = session.getMapper(UserMapper.class);
        var proofMapper = session.getMapper(UserPolicyConsentMapper.class);
        var signup = new SignupPolicyService(session.getMapper(PolicyMapper.class));
        var registration = proxy(new RegistrationTransactionService(userMapper, new PolicyConsentRecorder(proofMapper)));
        retention = new PolicyConsentRetentionBatchService(
                proofMapper, proxy(new PolicyConsentRetentionTransactionService(proofMapper)));
        mail = new MailProbe();
        verification = new EmailVerificationService(userMapper, mail);
        users = new UserService(userMapper, new BCryptPasswordEncoder(), mail, verification, signup, registration,
                new InMemoryAccountAbuseGuard());
    }

    @SuppressWarnings("unchecked")
    private <T> T proxy(T service) {
        var factory = new ProxyFactory(service);
        factory.setProxyTargetClass(true);
        factory.addAdvice(new TransactionInterceptor(transactions, new AnnotationTransactionAttributeSource()));
        return (T) factory.getProxy();
    }

    public static void main(String[] args) throws Exception {
        require(args.length == 1, "Expected baseline, candidate or --check-bundle");
        if (args[0].equals("--check-bundle")) {
            new P1Verification(null, true);
            System.out.println("P1_BUNDLE OK");
            return;
        }
        require(List.of("baseline", "candidate").contains(args[0]), "Unexpected stage");
        String password = System.getenv("P1_TEST_PASSWORD");
        require(password != null && !password.isBlank(), "Missing isolated runner credential");
        LocaleContextHolder.setLocale(Locale.ENGLISH);
        try {
            new P1Verification(password, false).run();
        } finally {
            LocaleContextHolder.resetLocaleContext();
        }
    }

    private void run() throws Exception {
        String engine = jdbc.queryForObject("SELECT CONCAT(VERSION(),' ',@@transaction_isolation)", String.class);
        require(engine != null && engine.matches("9\\.2\\.0\\S* REPEATABLE-READ"), "Unexpected MySQL engine settings");
        System.out.println("P1_DB " + engine);
        scenario("signup-commit", "proofs=3 mail=after-commit", this::signupCommit);
        scenario("signup-rollback", "users=0 proofs=0 mail=0", this::signupRollback);
        scenario("retention", "expired=purged not-due=preserved", this::retention);
        scenario("resend-activate", "cooldown=kept activation=once", this::resendActivate);
        scenario("expired-token", "activation=denied", this::expiredToken);
        scenario("ineligible", "status=hidden mail=0", this::ineligible);
        System.out.println("P1_RUN COMPLETE 6");
    }

    private void signupCommit() {
        var result = users.registerUser(form(MEMBER, "FixtureMember"));
        require(result.verificationEmailRequested() && mail.calls == 1 && mail.userId != null,
                "Signup did not request the first verification mail");
        require(jdbc.queryForList("""
                SELECT CONCAT(policy_version_id, ':', agreed + 0, ':', decision_action, ':', locale, ':', consent_source)
                FROM user_policy_consents WHERE user_id = ? ORDER BY id
                """, String.class, mail.userId).equals(
                    List.of("1:1:AGREE:en:SIGNUP", "2:1:AGREE:en:SIGNUP", "3:0:DECLINE:en:SIGNUP")),
                "Stored agreement or decline evidence differs");
    }

    private void signupRollback() {
        int previousMails = mail.calls;
        long previousProofs = count("SELECT COUNT(*) FROM user_policy_consents");
        try {
            users.registerUser(form(ROLLBACK_MEMBER, "FixtureRollback"));
            throw new AssertionError("Third consent insert should violate the fixture FK");
        } catch (RegistrationValidationException expected) {
            require("registration".equals(expected.getField())
                    && "signup.error.duplicate".equals(expected.getMessageCode()), "Signup error contract changed");
        }
        require(trace.steps.stream().filter(step -> step.startsWith("insertConsent@tx:")).count() == 3,
                "Failure must occur after the first two consent inserts");
        require(count("SELECT COUNT(*) FROM users WHERE user_email = ?", ROLLBACK_MEMBER) == 0
                && count("SELECT COUNT(*) FROM user_policy_consents") == previousProofs
                && mail.calls == previousMails, "Signup rollback left a user, proof, or mail");
    }

    private void retention() {
        var cutoffTime = LocalDateTime.of(2027, 1, 1, 0, 0);
        require(retention.purgeExpiredConsents(cutoffTime) == 1, "Unexpected retention result");
        require(count("SELECT COUNT(*) FROM users WHERE id = 10") == 1
                && count("SELECT COUNT(*) FROM user_policy_consents WHERE user_id = 10") == 0
                && count("SELECT COUNT(*) FROM user_policy_consents WHERE user_id IN (11, 12)") == 2
                && count("SELECT COUNT(*) FROM user_policy_consents WHERE user_id = ?", mail.userId) == 3,
                "Retention affected an ineligible user or left expired evidence");
    }

    private void resendActivate() {
        require(verification.checkProgress(MEMBER) == EmailVerificationService.VerificationProgress.PENDING
                && verification.getWaitingState(MEMBER).available(), "Pending state was not visible");
        jdbc.update("UPDATE users SET verification_requested_at = CURRENT_TIMESTAMP WHERE user_email = ?", MEMBER);
        require(verification.resend(MEMBER).status() == EmailVerificationService.ResendStatus.COOLDOWN
                && mail.calls == 1, "Cooldown must leave mail unchanged");
        String initial = mail.token;
        jdbc.update("UPDATE users SET verification_requested_at = '2024-01-01' WHERE user_email = ?", MEMBER);
        require(verification.resend("  FIXTURE-MEMBER@GMAIL.COM  ").status()
                        == EmailVerificationService.ResendStatus.SENT
                && mail.calls == 2 && !initial.equals(mail.token), "Resend did not replace the token");
        require(verification.verify(initial).status() == EmailVerificationService.VerificationStatus.INVALID
                && verification.verify(mail.token).status() == EmailVerificationService.VerificationStatus.SUCCESS
                && verification.verify(mail.token).status() == EmailVerificationService.VerificationStatus.INVALID,
                "Verification did not consume the current token once");
        require(verification.checkProgress(MEMBER) == EmailVerificationService.VerificationProgress.VERIFIED
                && count("""
                        SELECT COUNT(*) FROM users WHERE user_email = ? AND status = 'ACTIVE'
                        AND verification_token IS NULL AND verification_token_exp IS NULL
                        AND email_verification_purpose IS NULL
                        """, MEMBER) == 1
                && count("SELECT COUNT(*) FROM user_policy_consents WHERE user_id = ?", mail.userId) == 3,
                "Activation state or stored proof changed");
    }

    private void expiredToken() {
        String expired = UUID.randomUUID().toString();
        jdbc.update("""
                INSERT INTO users (nickname,user_email,user_role,status,verification_token,verification_token_exp)
                VALUES ('ExpiredLink','fixture-expired-link@gmail.com','USER','INACTIVE',?,'2024-01-01')
                """, expired);
        require(verification.verify(expired).status() == EmailVerificationService.VerificationStatus.EXPIRED
                && count("SELECT COUNT(*) FROM users WHERE verification_token = ? AND status = 'INACTIVE'", expired) == 1,
                "Expired verification modified the pending user");
    }

    private void ineligible() {
        int previousMails = mail.calls;
        for (String email : List.of("fixture-deleted@gmail.com", "fixture-restricted@gmail.com")) {
            require(verification.resend(email).status() == EmailVerificationService.ResendStatus.NOT_ELIGIBLE
                    && verification.checkProgress(email) == EmailVerificationService.VerificationProgress.UNKNOWN
                    && !verification.getWaitingState(email).available(), "Ineligible account exposed state");
        }
        require(mail.calls == previousMails, "Ineligible account requested mail");
    }

    private static RegistrationForm form(String email, String nickname) {
        var form = new RegistrationForm();
        form.setBirthDate("2000-01-01");
        form.setUserEmail(email);
        form.setNickname(nickname);
        String password = UUID.randomUUID().toString().replace("-", "") + "!";
        form.setUserPassword(password);
        form.setPasswordConfirm(password);
        form.setShownPolicyVersionIds(List.of(1L, 2L, 3L));
        form.setAgreedPolicyVersionIds(List.of(1L, 2L));
        return form;
    }

    private long count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Long.class, args);
    }

    private void scenario(String name, String result, Runnable action) throws Exception {
        trace.steps.clear();
        action.run();
        List<String> order = trace.steps.stream().map(step -> step.substring(0, step.indexOf(':'))).toList();
        var digest = MessageDigest.getInstance("SHA-256")
                .digest(String.join("\n", trace.steps).getBytes(StandardCharsets.UTF_8));
        require(!order.isEmpty(), "No SQL was recorded");
        System.out.printf("P1_RESULT %s integrity=OK %s order=%s sql=%s%n",
                name, result, String.join(",", order), HexFormat.of().formatHex(digest));
    }

    private static void require(boolean condition, String reason) {
        if (!condition) throw new AssertionError(reason);
    }

    private final class MailProbe extends EmailDispatchService {
        private int calls;
        private Long userId;
        private String token;

        MailProbe() {
            super(null);
        }

        @Override
        public void dispatchVerificationEmail(Long id, String recipient, String issuedToken, SupportedLanguage language) {
            require(!TransactionSynchronizationManager.isActualTransactionActive() && language == SupportedLanguage.ENGLISH,
                    "Mail was submitted inside a transaction or with a different locale");
            require(count("SELECT COUNT(*) FROM users WHERE id = ? AND user_email = ? AND verification_token = ?",
                    id, recipient, issuedToken) == 1, "Mail was submitted before the token was committed");
            calls++;
            userId = id;
            token = issuedToken;
        }
    }

    @Intercepts({
        @Signature(type = Executor.class, method = "update", args = {MappedStatement.class, Object.class}),
        @Signature(type = Executor.class, method = "query", args = {
            MappedStatement.class, Object.class, RowBounds.class, ResultHandler.class
        })
    })
    public static final class SqlTrace implements Interceptor {
        private final List<String> steps = new ArrayList<>();

        @Override
        public Object intercept(Invocation invocation) throws Throwable {
            var statement = (MappedStatement) invocation.getArgs()[0];
            var bound = statement.getBoundSql(invocation.getArgs()[1]);
            String method = statement.getId().substring(statement.getId().lastIndexOf('.') + 1);
            String tx = TransactionSynchronizationManager.isActualTransactionActive() ? "tx" : "auto";
            var parameters = bound.getParameterMappings().stream().map(mapping -> mapping.getProperty()).toList();
            steps.add(method + "@" + tx + ":" + bound.getSql().strip().replaceAll("\\s+", " ") + parameters);
            return invocation.proceed();
        }
    }
}
