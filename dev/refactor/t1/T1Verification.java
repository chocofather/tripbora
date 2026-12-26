import ch.qos.logback.classic.Level;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.tripbora.model.User;
import com.tripbora.model.UserRole;
import com.tripbora.security.CustomUserDetails;
import com.tripbora.service.course.CourseServiceImpl;
import com.tripbora.service.travelplan.TravelPlanCompletedListener;
import com.tripbora.service.travelplan.TravelPlanConflictException;
import com.tripbora.service.travelplan.TravelPlanFinalizeService;
import com.tripbora.service.travelplan.TravelPlanInvitationService;
import com.tripbora.service.travelplan.TravelPlanMemberService;
import com.tripbora.service.travelplan.TravelPlanMembershipChangedEvent;
import com.tripbora.service.travelplan.TravelPlanMembershipChangedListener;
import com.tripbora.service.travelplan.TravelPlanPollChangedListener;
import com.tripbora.service.travelplan.TravelPlanPresenceService;
import com.tripbora.service.travelplan.TravelPlanRoomSessionRegistry;
import com.tripbora.service.travelplan.TravelPlanScheduleChangedListener;
import com.tripbora.service.travelplan.TravelPlanService;
import com.tripbora.service.travelplan.TravelPlanValidationException;
import com.zaxxer.hikari.HikariDataSource;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.apache.ibatis.annotations.Mapper;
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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.dao.DataAccessException;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.messaging.Message;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionSynchronizationUtils;
import org.springframework.web.method.annotation.ExceptionHandlerMethodResolver;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.socket.WebSocketSession;

import java.io.ByteArrayInputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 합성 MySQL에서 코스 가져오기의 저장·롤백·토큰 재사용과 여행계획의 권한·동시 편집·커밋 후 메시지를 확인한다.
 *
 * <p>실제 Controller·서비스·Mapper·커밋 후 리스너를 조립하고, 메시지를 내보내는 채널만 기록용으로 바꾼다. 두 번들은
 * Controller와 토큰 클래스의 패키지, 코스 조회 의존성만 다르다. 나머지는 SQL까지 모두 같아야 한다.
 *
 * <p>{@code T1_OBSERVED}는 Phase 09로 넘긴 기존 동작이다. 옳고 그름을 판정하지 않고 두 번들이 같은지만 비교한다.
 */
public class T1Verification {
    private static final int TIMEOUT = 25;
    private static final String CONSTRAINTS = "fk=38 check=22 unique=23 triggers=8";
    private static final String SESSION_ATTRIBUTE = "com.tripbora.controller.travelplan.TravelPlanController.courseSubmissions";
    /** 비교하는 표. 모두 id가 기본 키이고, course_countries만 복합 키다. */
    private static final List<String> TABLES = List.of("users", "country_categories", "country_category_translations", "destinations",
            "destination_translations", "destination_images", "courses", "course_destinations", "course_days", "course_items",
            "course_countries", "travel_plans", "travel_plan_members", "travel_plan_days", "travel_plan_items",
            "travel_plan_item_alternatives", "travel_plan_invitations", "travel_plan_polls", "travel_plan_poll_options",
            "travel_plan_poll_votes", "travel_plan_poll_vote_selections", "travel_plan_final_snapshots", "travel_plan_final_members",
            "travel_plan_final_days", "travel_plan_final_items", "travel_plan_final_item_alternatives");
    private static final long OWNER = 2L;
    private static final long MEMBER = 3L;
    private static final long OTHER_MEMBER = 4L;
    private static final long STRANGER = 5L;
    private static final long PALACE = 1L;
    /** 관리자가 비공개로 돌린 여행지. */
    private static final long HIDDEN = 2L;
    private static final LocalDate START = LocalDate.of(2027, 3, 1);
    private static final int COMMITTED = TransactionSynchronization.STATUS_COMMITTED;
    private static final int ROLLED_BACK = TransactionSynchronization.STATUS_ROLLED_BACK;
    private static final String PLAN_LOCK = "lock:travel_plans";
    private static final ThreadLocal<Trace> TRACE = new ThreadLocal<>();

    private final JdbcTemplate jdbc;
    private final App app;
    private final ObjectMapper json = new ObjectMapper().findAndRegisterModules()
            .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true);
    private final ExecutorService workers = Executors.newFixedThreadPool(2);
    /** 요청의 트랜잭션 밖에서 실행해야 하는 확인과 변경에 쓴다. */
    private final ExecutorService outside = Executors.newSingleThreadExecutor();
    private final List<Trace> traces = new ArrayList<>();
    /** 메시지가 나가는 순간 그 요청의 트랜잭션이 MySQL에서 끝났는지 확인한다. 조립 검사만 DB 없이 대신한다. */
    private Predicate<Trace> settled = trace -> transactions(trace).isEmpty();
    private int sequence;

    private T1Verification(String stage, String password) throws Exception {
        boolean candidate = stage.equals("candidate");
        String controllers = "com.tripbora.controller.";
        require(candidate == exists("com.tripbora.course.contract.CoursePlanTemplates")
                && candidate != exists(controllers + "course.api.CourseTravelPlanController")
                && candidate != exists("com.tripbora.web.CoursePlanSubmission"), "Bundle does not match " + stage);
        Class<?> controller = Class.forName(controllers + (candidate ? "travelplan" : "course") + ".api.CourseTravelPlanController");
        Class<?> submission = Class.forName(candidate ? controllers + "travelplan.CoursePlanSubmission" : "com.tripbora.web.CoursePlanSubmission");
        var dependencies = Arrays.stream(TravelPlanService.class.getConstructors()[0].getParameterTypes()).map(Class::getSimpleName).toList();
        require(candidate == dependencies.contains("CoursePlanTemplates") && candidate != dependencies.contains("CourseService"),
                "TravelPlanService depends on " + dependencies);
        String url = "jdbc:mysql://t1-mysql:3306/tripbora_t1_fixture?sslMode=DISABLED&allowPublicKeyRetrieval=true"
                + "&connectTimeout=5000&socketTimeout=35000&sessionVariables=innodb_lock_wait_timeout=20";
        // 검사용 조회와 사이에 끼어드는 변경은 요청과 다른 연결 하나를 쓴다.
        jdbc = new JdbcTemplate(new SingleConnectionDataSource(url, "tripbora_t1_runner", password, true));
        app = new App(url, password, controller, submission);
    }

    private static boolean exists(String type) {
        try {
            Class.forName(type);
            return true;
        } catch (ClassNotFoundException absent) {
            return false;
        }
    }

    private final class App implements AutoCloseable {
        private final HikariDataSource source = new HikariDataSource();
        private final SqlSessionTemplate session;
        private final AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
        private final TravelPlanService plans;
        private final TravelPlanInvitationService invitations;
        private final TravelPlanMemberService members;
        private final TravelPlanFinalizeService finalize;
        private final TravelPlanRoomSessionRegistry sessions;
        private final TravelPlanPresenceService presence;
        private final Object controller;
        private final Method create;
        private final ExceptionHandlerMethodResolver errors;
        private final Method issueToken;
        private final Method submit;

        private App(String url, String password, Class<?> controllerType, Class<?> submission) throws Exception {
            source.setJdbcUrl(url);
            source.setUsername("tripbora_t1_runner");
            source.setPassword(password);
            source.setMaximumPoolSize(4);
            var config = new Configuration();
            config.setMapUnderscoreToCamelCase(true);
            var factory = new SqlSessionFactoryBean();
            factory.setDataSource(source);
            factory.setConfiguration(config);
            factory.setTypeAliasesPackage("com.tripbora.model");
            factory.setMapperLocations(new PathMatchingResourcePatternResolver().getResources("classpath:mapper/*.xml"));
            factory.setPlugins(new SqlTrace());
            session = new SqlSessionTemplate(factory.getObject());

            byte[] key = new byte[32];
            new SecureRandom().nextBytes(key);
            context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("t1",
                    Map.of("custom.upload-path", System.getProperty("java.io.tmpdir"),
                            "custom.invite-token-encryption-key", Base64.getEncoder().encodeToString(key))));
            context.register(Transactions.class);
            context.registerBean("transactionManager", PlatformTransactionManager.class, () -> new JdbcTransactionManager(source));
            context.registerBean(SimpMessagingTemplate.class, () -> new SimpMessagingTemplate((message, timeout) -> deliver(message)));
            var seen = new HashSet<Class<?>>();
            for (Class<?> root : List.of(TravelPlanService.class, TravelPlanInvitationService.class, TravelPlanMemberService.class,
                    TravelPlanFinalizeService.class, TravelPlanScheduleChangedListener.class, TravelPlanMembershipChangedListener.class,
                    TravelPlanCompletedListener.class, TravelPlanPollChangedListener.class)) register(root, seen);
            context.refresh();
            plans = context.getBean(TravelPlanService.class);
            invitations = context.getBean(TravelPlanInvitationService.class);
            members = context.getBean(TravelPlanMemberService.class);
            finalize = context.getBean(TravelPlanFinalizeService.class);
            sessions = context.getBean(TravelPlanRoomSessionRegistry.class);
            presence = context.getBean(TravelPlanPresenceService.class);
            controller = controllerType.getConstructor(TravelPlanService.class, ObjectMapper.class).newInstance(plans, new ObjectMapper());
            create = controllerType.getDeclaredMethod("create", String.class, HttpServletRequest.class, CustomUserDetails.class);
            create.setAccessible(true);
            errors = new ExceptionHandlerMethodResolver(controllerType);
            issueToken = submission.getMethod("issue", HttpSession.class, Long.class, Long.class);
            submit = submission.getMethod("create", HttpSession.class, Long.class, Long.class, String.class, Supplier.class);
        }

        private void register(Class<?> type, Set<Class<?>> seen) {
            if (!type.getName().startsWith("com.tripbora.") || !seen.add(type)) return;
            if (type.isAnnotationPresent(Mapper.class)) {
                registerMapper(type);
                return;
            }
            if (type.isInterface()) {
                // 기준본은 CourseService, 적용본은 CoursePlanTemplates를 받는다. 구현은 같다.
                require(type.isAssignableFrom(CourseServiceImpl.class), "Unexpected contract " + type.getName());
                register(CourseServiceImpl.class, seen);
                return;
            }
            context.register(type);
            Constructor<?>[] constructors = type.getDeclaredConstructors();
            Constructor<?> constructor = constructors.length == 1 ? constructors[0] : Arrays.stream(constructors)
                    .filter(item -> item.isAnnotationPresent(Autowired.class) || item.getParameterCount() == 0)
                    .findFirst().orElseThrow();
            for (Class<?> dependency : constructor.getParameterTypes()) register(dependency, seen);
        }

        private <T> void registerMapper(Class<T> type) {
            require(session.getConfiguration().hasMapper(type), "Mapper XML is missing: " + type.getSimpleName());
            context.registerBean(type, () -> session.getMapper(type));
        }

        private String issue(HttpSession session, long user, long course) throws Exception {
            return (String) issueToken.invoke(null, session, user, course);
        }

        /** DispatcherServlet처럼 호출하고, 예외는 Controller가 선언한 처리기로 응답을 만든다. */
        private ResponseEntity<?> post(HttpSession session, long user, long course, Map<String, Object> body) throws Exception {
            var request = request(session, json.writeValueAsBytes(body));
            try {
                return (ResponseEntity<?>) create.invoke(controller, String.valueOf(course), request, user(user));
            } catch (InvocationTargetException failure) {
                if (!(failure.getCause() instanceof Exception error)) throw failure;
                Method handler = errors.resolveMethod(error);
                require(handler != null, "No handler for " + error);
                handler.setAccessible(true);
                return (ResponseEntity<?>) handler.invoke(controller, error);
            }
        }

        /** 기존 화면의 폼 전송이 쓰는 경로. 같은 세션의 토큰을 JSON API와 공유한다. */
        private Long form(HttpSession session, long user, long course, String token) throws Exception {
            Supplier<Long> save = () -> plans.createPlan(user, "폼 여행", START, START.plusDays(1), "방장", course);
            try {
                return (Long) submit.invoke(null, session, user, course, token, save);
            } catch (InvocationTargetException failure) {
                throw failure.getCause() instanceof Exception error ? error : failure;
            }
        }

        @Override
        public void close() {
            context.close();
            source.close();
        }
    }

    public static void main(String[] args) {
        try {
            start(args);
        } catch (Throwable failure) {
            failure.printStackTrace();
            System.exit(1);
        }
    }

    private static void start(String[] args) throws Exception {
        ((ch.qos.logback.classic.Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME)).setLevel(Level.OFF);
        require(args.length >= 1 && List.of("baseline", "candidate").contains(args[0]), "Expected baseline or candidate");
        if (args.length == 2 && args[1].equals("--check-bundle")) {
            checkBundle(args[0]);
            return;
        }
        String password = System.getenv("T1_TEST_PASSWORD");
        require(args.length == 1 && password != null && !password.isBlank(), "Missing isolated runner credential");
        Path tmp = Path.of("/tmp");
        require(Files.getFileStore(tmp).type().equals("tmpfs") && !Files.isSymbolicLink(tmp), "Expected tmpfs");
        var runner = new T1Verification(args[0], password);
        try {
            runner.run();
        } finally {
            runner.close();
        }
    }

    private void close() {
        app.close();
        workers.shutdownNow();
        outside.shutdownNow();
    }

    /** DB 없이 조립과 토큰·오류 응답을 확인하고, 비교기와 맞춰 볼 시나리오 목록을 출력한다. */
    private static void checkBundle(String stage) throws Exception {
        var runner = new T1Verification(stage, null);
        try {
            HttpSession session = session();
            String token = runner.app.issue(session, OWNER, 9);
            require(session.getAttribute(SESSION_ATTRIBUTE) instanceof Map<?, ?> tokens && tokens.containsKey(token), "Session attribute differs");
            runner.create(session, MEMBER, 9, token).answered("400");
            runner.create(null, OWNER, 9, token).answered("400");
            runner.checkMessages();
            for (Scenario scenario : runner.scenarios())
                System.out.printf("T1_SCENARIO %s requests=%d %s%n", scenario.name, scenario.requests, scenario.result);
            System.out.println("T1_BUNDLE_OK " + stage + " " + CONSTRAINTS);
        } finally {
            runner.close();
        }
    }

    /** 실제 리스너가 커밋 뒤에만 움직이고, 연결을 끊고, 정해진 주소로 보내는지 가짜 트랜잭션으로 확인한다. */
    private void checkMessages() throws Exception {
        settled = trace -> true;
        for (boolean commit : List.of(false, true)) {
            app.sessions.register(socket("ws-check"));
            app.sessions.watching(1L, 7L, "ws-check");
            app.presence.join(1L, 7L, "ws-check");
            Trace trace = trace(null);
            TransactionSynchronizationManager.initSynchronization();
            TransactionSynchronizationManager.setActualTransactionActive(true);
            TRACE.set(trace);
            try {
                app.context.publishEvent(TravelPlanMembershipChangedEvent.revoked(1L, 7L));
                require(trace.messages.isEmpty(), "A message left before the commit");
                if (commit) TransactionSynchronizationUtils.triggerAfterCommit();
                TransactionSynchronizationUtils.triggerAfterCompletion(commit ? COMMITTED : ROLLED_BACK);
            } finally {
                TRACE.remove();
                TransactionSynchronizationManager.clear();
            }
            var addresses = trace.messages.stream().map(message -> message.startsWith("/") ? message.split(" ")[0] : message).toList();
            require(addresses.equals(commit ? List.of("/user/ws-check/queue/travel-plan-access", "close ws-check",
                    "/topic/travel-plans/1/presence", "/topic/travel-plans/1/members") : List.of()), "Unexpected messages: " + trace.messages);
        }
    }

    private List<Scenario> scenarios() {
        return List.of(
                new Scenario("import-success", 3, "days=mapped order=kept text=copied source=unchanged messages=none", this::importSuccess),
                new Scenario("import-refused", 6, "draft=hidden=deleted=missing=short rows=unchanged retry=ok", this::importRefused),
                new Scenario("token", 6, "repeat=same-plan form=shared other-user=other-course=refused", this::tokenReuse),
                new Scenario("double-submit", 2, "second=waited plans=1", this::doubleSubmit),
                new Scenario("rollback", 7, "steps=6 rows=unchanged retry=same-token", this::rollback),
                new Scenario("consistent-read", 2, "edited-meanwhile=old-version next=new-version", this::consistentRead),
                new Scenario("same-version", 2, "first=saved second=conflict waits=1", this::sameVersion),
                new Scenario("access", 15, "stranger=left=removed=refused owner=moved session=closed", this::access),
                new Scenario("after-commit", 6, "message=after-commit rollback=silent completed=read-only", this::afterCommit),
                new Scenario("known-risks", 10, "observed=5", this::knownRisks));
    }

    private void run() throws Exception {
        require("tripbora_t1_fixture".equals(jdbc.queryForObject("SELECT DATABASE()", String.class)), "Wrong schema");
        require(number("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND engine = 'InnoDB'")
                == TABLES.size() + 1 && number("SELECT COUNT(*) FROM t1_fixture_fault") == 1, "Unexpected fixture tables");
        require("서울".equals(jdbc.queryForObject("SELECT region_name FROM country_categories WHERE id = 2", String.class)),
                "Korean fixture text is damaged");
        String engine = jdbc.queryForObject("SELECT CONCAT(VERSION(),' ',@@transaction_isolation)", String.class);
        require(engine != null && engine.matches("9\\.2\\.0\\S* REPEATABLE-READ"), "Unexpected MySQL engine settings");
        System.out.println("T1_DB " + engine);
        requireConstraints();
        System.out.println("T1_CONSTRAINTS " + CONSTRAINTS);
        List<Scenario> scenarios = scenarios();
        for (Scenario scenario : scenarios) execute(scenario);
        System.out.println("T1_RUN COMPLETE " + scenarios.size());
    }

    /** 레퍼런스와 migration의 FK·CHECK·유일 키가 모두 만들어졌고 실제로 강제되는지 확인한다. */
    private void requireConstraints() {
        String counts = jdbc.queryForObject("""
                SELECT CONCAT('fk=', SUM(constraint_type = 'FOREIGN KEY'),
                    ' check=', SUM(constraint_type = 'CHECK' AND enforced = 'YES'),
                    ' unique=', SUM(constraint_type = 'UNIQUE'),
                    ' triggers=', (SELECT COUNT(*) FROM information_schema.triggers WHERE trigger_schema = DATABASE()))
                FROM information_schema.table_constraints WHERE table_schema = DATABASE()
                """, String.class);
        require(CONSTRAINTS.equals(counts) && number("SELECT @@foreign_key_checks") == 1, "Fixture constraints differ: " + counts);
        try {
            jdbc.update("INSERT INTO travel_plans (created_by_user_id, title, start_date, end_date) VALUES (1, 'x', '2027-03-02', '2027-03-01')");
        } catch (DataAccessException refused) {
            require(sqlCode(refused) == 3819, "CHECK probe failed for another reason: " + sqlCode(refused));
            return;
        }
        throw new AssertionError("CHECK is not enforced");
    }

    /** 여러 날 코스, Day 정보가 없던 예전 코스, 코스 없는 방. 원본 코스와 조회수는 그대로다. */
    private void importSuccess() throws Exception {
        long structured = course();
        long legacy = insert("INSERT INTO courses (user_id, title) VALUES (1, '예전 코스')");
        // 등록 순서가 아니라 방문 순서를 따라야 한다.
        jdbc.update("INSERT INTO course_destinations (course_id, destination_id, visit_order) VALUES (?, ?, 2)", legacy, PALACE);
        jdbc.update("INSERT INTO course_destinations (course_id, destination_id, visit_order) VALUES (?, ?, 1)", legacy, HIDDEN);
        State before = state();
        long plan = created(imported(structured, 3));
        long old = created(imported(legacy, 1));
        Trace plain = request(() -> app.plans.createPlan(OWNER, "코스 없는 여행", START, START, "방장")).answered("OK", COMMITTED);

        require(days(plan).equals(List.of("1 2027-03-01 궁궐 둘러보기 1", "2 2027-03-02 - 0", "3 2027-03-03 - 0")), "Days differ: " + days(plan));
        requireSchedule(plan, ORIGINAL);
        requireSchedule(old, List.of("1/1/-/숨긴 전망대|숨긴 소개", "1/2/-/경복궁|조선의 법궁"));
        requireSchedule(Long.parseLong(plain.reply), List.of());
        require(number("SELECT COUNT(*) FROM travel_plan_items i JOIN travel_plan_members m ON m.id = i.created_by_member_id"
                + " JOIN travel_plan_days d ON d.id = i.travel_plan_day_id AND d.travel_plan_id = m.travel_plan_id"
                + " WHERE m.role = 'OWNER' AND i.tag = 'SCHEDULE' AND i.version = 0 AND i.detail_json IS NULL") == 6, "Imported cards differ");
        requireRows(before, "+travel_plans*3", "+travel_plan_members*3", "+travel_plan_days*5", "+travel_plan_items*6", "+travel_plan_invitations*3");
        requireSilent();
        // 코스는 방을 쓰기 전에, 같은 트랜잭션과 연결에서 읽는다.
        List<Step> steps = traces.get(0).steps;
        List<Step> writes = steps.stream().dropWhile(step -> !step.name.equals("insert:travel_plans")).toList();
        require(steps.get(0).name.equals("select:courses") && !writes.isEmpty() && steps.stream().allMatch(step -> step.scope.equals("rr"))
                && writes.stream().noneMatch(step -> step.name.contains(":course")), "The course was read differently: " + traces.get(0).summary());
        System.out.println("T1_OBSERVED hidden-destination copied=name,short-description");
    }

    /** 가져올 수 없는 코스와 짧은 기간은 아무것도 쓰지 않는다. 토큰은 원인이 풀리면 그대로 쓸 수 있다. */
    private void importRefused() throws Exception {
        long draft = course();
        long hidden = course();
        long deleted = course();
        long published = course();
        jdbc.update("UPDATE courses SET status = 'DRAFT' WHERE id = ?", draft);
        jdbc.update("UPDATE courses SET status = 'HIDDEN' WHERE id = ?", hidden);
        jdbc.update("UPDATE courses SET deleted = 1, deleted_at = CURRENT_TIMESTAMP WHERE id = ?", deleted);
        HttpSession session = session();
        String token = app.issue(session, OWNER, draft);
        State before = state();
        create(session, OWNER, draft, token).refused("sourceCourseId");
        for (long course : List.of(hidden, deleted, 999_999L)) imported(course, 2).refused("sourceCourseId");
        imported(published, 1).refused("endDate");
        requireRows(before);
        jdbc.update("UPDATE courses SET status = 'PUBLISHED' WHERE id = ?", draft);
        requireSchedule(created(create(session, OWNER, draft, token)), ORIGINAL);
    }

    private void tokenReuse() throws Exception {
        long course = course();
        long other = course();
        HttpSession session = session();
        String token = app.issue(session, OWNER, course);
        long plan = created(create(session, OWNER, course, token));
        State before = state();
        Trace repeated = create(session, OWNER, course, token).answered("201");
        require(repeated.reply.equals(traces.get(0).reply), "The repeated answer differs");
        create(session, MEMBER, course, token).answered("400");
        create(session, OWNER, other, token).answered("400");
        Trace form = request(() -> app.form(session, OWNER, course, token)).answered("OK");
        require(form.reply.equals(String.valueOf(plan)), "The form did not reuse the plan");
        create(null, OWNER, course, token).answered("400");
        require(traces.subList(1, 6).stream().allMatch(trace -> trace.steps.isEmpty()), "A reused or refused token used the database");
        requireRows(before);
    }

    /** 같은 토큰을 동시에 두 번 보내면 뒤 요청은 세션에서 기다렸다가 앞 요청이 만든 방을 받는다. */
    private void doubleSubmit() throws Exception {
        long course = course();
        HttpSession session = session();
        String token = app.issue(session, OWNER, course);
        State before = state();
        var held = new Held();
        Trace first = trace(held);
        Trace second = trace(null);
        Future<?> lead = workers.submit(() -> execute(first, () -> post(session, OWNER, course, token, 2)));
        Future<?> tail;
        try {
            await(held.ready, "first request at commit");
            tail = workers.submit(() -> execute(second, () -> post(session, OWNER, course, token, 2)));
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (second.thread == null || second.thread.getState() != Thread.State.BLOCKED) {
                require(System.nanoTime() < deadline && !tail.isDone(), "The second request did not wait");
                Thread.sleep(20);
            }
        } finally {
            held.allow.countDown();
        }
        lead.get(TIMEOUT, TimeUnit.SECONDS);
        tail.get(TIMEOUT, TimeUnit.SECONDS);
        created(first);
        second.answered("201");
        require(second.steps.isEmpty() && second.reply.equals(first.reply), "The second request made its own plan");
        requireRows(before, "+travel_plans", "+travel_plan_members", "+travel_plan_days*2", "+travel_plan_items*4", "+travel_plan_invitations");
    }

    /** 방·참여자·날짜·제목·일정·초대 중 어디서 실패해도 전부 되돌아가고 같은 토큰으로 다시 만들 수 있다. */
    private void rollback() throws Exception {
        long course = course();
        HttpSession session = session();
        String token = app.issue(session, OWNER, course);
        State before = state();
        for (String step : List.of("PLAN", "MEMBER", "DAYS", "TITLE", "ITEM", "INVITE")) {
            fault(step);
            create(session, OWNER, course, token).answered("500", ROLLED_BACK);
            requireRows(before);
        }
        fault(null);
        requireSchedule(created(create(session, OWNER, course, token)), ORIGINAL);
        requireSilent();
    }

    /** 가져오는 중에 코스가 바뀌어도 처음 읽은 시점의 한 가지 판만 복사한다. */
    private void consistentRead() throws Exception {
        long course = course();
        State before = state();
        Trace first = trace(null);
        first.after("select:courses", () -> outside(() -> {
            jdbc.update("UPDATE course_items i JOIN course_days d ON d.id = i.course_day_id SET i.place_name = '바뀐 식당'"
                    + " WHERE d.course_id = ? AND i.display_order = 5", course);
            jdbc.update("DELETE i FROM course_items i JOIN course_days d ON d.id = i.course_day_id WHERE d.course_id = ? AND i.destination_id = ?",
                    course, HIDDEN);
            jdbc.update("UPDATE course_days SET title = '바뀐 제목' WHERE course_id = ? AND day_number = 2", course);
            return null;
        }));
        HttpSession session = session();
        String token = app.issue(session, OWNER, course);
        execute(first, () -> post(session, OWNER, course, token, 2));
        long old = created(first);
        requireSchedule(old, ORIGINAL);
        require(days(old).equals(List.of("1 2027-03-01 궁궐 둘러보기 1", "2 2027-03-02 - 0")), "The old days changed: " + days(old));
        long next = created(imported(course, 2));
        requireSchedule(next, List.of(ORIGINAL.get(0), "1/2/-/바뀐 식당", ORIGINAL.get(3)));
        require(days(next).get(1).equals("2 2027-03-02 바뀐 제목 1"), "The new title is missing: " + days(next));
        requireRows(before, "~course_items", "-course_items", "~course_days", "+travel_plans*2", "+travel_plan_members*2",
                "+travel_plan_days*4", "+travel_plan_items*7", "+travel_plan_invitations*2");
    }

    /** 같은 화면을 보고 고친 두 저장. 뒤 저장은 방 잠금을 기다렸다가 충돌로 끝난다. */
    private void sameVersion() throws Exception {
        Room room = room(MEMBER);
        long item = room.item(1, 1);
        State before = state();
        var held = new Held();
        Trace first = trace(held);
        Trace second = trace(null);
        Future<?> lead = workers.submit(() -> execute(first, () -> update(OWNER, room, item, "방장이 고침")));
        Future<?> tail;
        String lock;
        try {
            await(held.ready, "first edit at commit");
            tail = workers.submit(() -> execute(second, () -> update(MEMBER, room, item, "참여자가 고침")));
            await(second.entered, "second edit started");
            lock = awaitedLock(first, second, tail);
        } finally {
            held.allow.countDown();
        }
        lead.get(TIMEOUT, TimeUnit.SECONDS);
        tail.get(TIMEOUT, TimeUnit.SECONDS);
        require("travel_plans.PRIMARY".equals(lock), "Unexpected wait of the second edit: " + lock);
        first.answered("OK", COMMITTED).sent(1);
        second.answered("CONFLICT", ROLLED_BACK).sent(0);
        requireRows(before, "~travel_plan_items");
        require("방장이 고침 1".equals(jdbc.queryForObject("SELECT CONCAT(content, ' ', version) FROM travel_plan_items WHERE id = ?",
                String.class, item)), "The second edit replaced the first");
    }

    private void access() throws Exception {
        Room room = room(MEMBER, OTHER_MEMBER);
        Room elsewhere = room();
        app.sessions.register(socket("ws-3"));
        app.sessions.watching(room.plan, room.member(MEMBER), "ws-3");
        app.presence.join(room.plan, room.member(MEMBER), "ws-3");
        State before = state();
        add(STRANGER, room, "외부인").answered("404", ROLLED_BACK).sent(0);
        request(() -> app.plans.getActivePlanDetail(STRANGER, room.plan)).answered("404", ROLLED_BACK);
        add(MEMBER, room, "참여자 일정").answered("OK", COMMITTED).sent(1);
        request(() -> done(() -> app.plans.addTypedItem(MEMBER, room.plan, elsewhere.day(1), "다른 방의 날", null, null)))
                .answered("404", ROLLED_BACK).sent(0);

        Trace left = request(() -> done(() -> app.members.leave(MEMBER, room.plan))).answered("OK", COMMITTED).sent(3);
        require(left.messages.contains("close ws-3") && app.sessions.sessionsOf(room.plan, room.member(MEMBER)).isEmpty()
                && app.presence.onlineMemberIds(room.plan).isEmpty(), "The connection stayed open: " + left.messages);
        add(MEMBER, room, "나간 뒤").answered("404", ROLLED_BACK).sent(0);
        join(MEMBER, room.token, "참여자3").answered("OK", COMMITTED).sent(1);

        request(() -> done(() -> app.members.removeMember(OWNER, room.plan, room.member(OTHER_MEMBER)))).answered("OK", COMMITTED).sent(1);
        request(() -> done(() -> update(OTHER_MEMBER, room, room.item(1, 1), "내보낸 뒤"))).answered("404", ROLLED_BACK).sent(0);
        join(OTHER_MEMBER, room.token, "참여자4").answered("INVALID:membership", ROLLED_BACK).sent(0);

        transfer(MEMBER, room, OWNER).answered("404", ROLLED_BACK).sent(0);
        transfer(OWNER, room, MEMBER).answered("OK", COMMITTED).sent(1);
        request(() -> done(() -> app.members.removeMember(OWNER, room.plan, room.member(MEMBER)))).answered("404", ROLLED_BACK).sent(0);
        request(() -> done(() -> app.invitations.regenerateInvitation(MEMBER, room.plan))).answered("OK", COMMITTED).sent(0);
        join(STRANGER, room.token, "외부인").answered("INVALID:invitation", ROLLED_BACK).sent(0);
        requireRows(before, "+travel_plan_items", "~travel_plan_members*3", "~travel_plan_invitations", "+travel_plan_invitations");
    }

    /** 메시지는 커밋이 끝난 뒤 한 번만 나가고, 되돌아간 변경은 아무것도 내보내지 않는다. 완료된 방은 고칠 수 없다. */
    private void afterCommit() throws Exception {
        Room room = room(MEMBER);
        State before = state();
        Trace added = trace(null);
        added.atCommit = () -> require(added.messages.isEmpty(), "A message left before the commit");
        execute(added, () -> done(() -> app.plans.addTypedItem(OWNER, room.plan, room.day(1), "새 일정", null, "14:00")));
        added.answered("OK", COMMITTED).sent(1);
        State saved = state();
        fault("ACTIVITY");
        add(OWNER, room, "되돌릴 일정").answered("SQL1644", ROLLED_BACK).sent(0);
        fault("ROLE");
        transfer(OWNER, room, MEMBER).answered("SQL1644", ROLLED_BACK).sent(0);
        fault("ACTIVITY");
        finish(OWNER, room).answered("SQL1644", ROLLED_BACK).sent(0);
        fault(null);
        requireRows(saved);
        finish(OWNER, room).answered("OK", COMMITTED).sent(1);
        add(OWNER, room, "완료된 뒤").answered("404", ROLLED_BACK).sent(0);
        requireRows(before, "+travel_plan_items", "~travel_plans", "+travel_plan_final_snapshots", "+travel_plan_final_members*2",
                "+travel_plan_final_days*2", "+travel_plan_final_items*5");
    }

    /**
     * Phase 09로 넘긴 기존 위험. 앞 요청이 참여 자격을 읽고 방을 잠그기 직전에 다른 요청을 커밋시켜 순서를 고정한다.
     * 결과의 옳고 그름은 판정하지 않는다.
     */
    private void knownRisks() throws Exception {
        Room finalized = room(MEMBER);
        long item = finalized.item(1, 1);
        Trace[] pair = overtaken(() -> done(() -> app.finalize.finalizePlan(principal(OWNER), finalized.plan, true)),
                () -> update(MEMBER, finalized, item, "마지막 수정"));
        long kept = number("SELECT COUNT(*) FROM travel_plan_final_items WHERE content = '마지막 수정'");
        observed("finalize-edit", pair, "edit-in-final=" + kept);

        Room full = room(3, 4, 5, 6, 7, 8);
        pair = overtaken(() -> app.invitations.join(9L, full.token, "참여자9"), () -> app.invitations.join(10L, full.token, "참여자10"));
        observed("join-capacity", pair, "active=" + full.active());

        Room disabled = room();
        pair = overtaken(() -> app.invitations.join(MEMBER, disabled.token, "참여자3"),
                () -> done(() -> app.invitations.disableInvitation(OWNER, disabled.plan)));
        observed("join-disabled", pair, "active=" + disabled.active());

        Room removed = room(MEMBER);
        long target = removed.member(MEMBER);
        pair = overtaken(() -> done(() -> app.plans.addTypedItem(MEMBER, removed.plan, removed.day(1), "내보낸 사람의 일정", null, null)),
                () -> done(() -> app.members.removeMember(OWNER, removed.plan, target)));
        observed("removed-write", pair, "items=" + removed.schedule().size());

        Room ordered = room(MEMBER);
        pair = overtaken(() -> done(() -> app.plans.addTypedItem(OWNER, ordered.plan, ordered.day(1), "방장 일정", null, null)),
                () -> done(() -> app.plans.addTypedItem(MEMBER, ordered.plan, ordered.day(1), "참여자 일정", null, null)));
        observed("add-order", pair, "duplicate-orders=" + number("SELECT COUNT(*) - COUNT(DISTINCT display_order) FROM travel_plan_items"
                + " WHERE travel_plan_day_id = ?", ordered.day(1)));
    }

    /** 앞 요청이 방을 잠그기 직전에 뒤 요청을 끝까지 실행한다. */
    private Trace[] overtaken(Action<?> late, Action<?> early) {
        Trace first = trace(null);
        Trace second = trace(null);
        first.before(PLAN_LOCK, () -> workers.submit(() -> execute(second, early)).get(TIMEOUT, TimeUnit.SECONDS));
        execute(first, late);
        second.answered("OK", COMMITTED);
        return new Trace[]{first, second};
    }

    private static void observed(String name, Trace[] pair, String outcome) {
        System.out.printf("T1_OBSERVED %s late=%s early=%s %s%n", name, pair[0].answer, pair[1].answer, outcome);
    }

    /** 기본 코스에서 복사돼야 하는 일정. 날/순서/시작 시각/본문(줄바꿈은 |). */
    private static final List<String> ORIGINAL = List.of("1/1/09:00/경복궁|서울 종로구|조선의 법궁|입장권 예약|종료 시각: 10:30",
            "1/2/-/숨긴 전망대|숨긴 소개", "1/3/-/직접 입력한 식당", "2/1/-/둘째 날 장소");

    /** 이틀짜리 코스. 항목은 방문 순서의 반대로 넣고 순서 번호에 빈칸을 둔다. */
    private long course() {
        long course = insert("INSERT INTO courses (user_id, title, country_id) VALUES (1, '원본 코스', 1)");
        jdbc.update("INSERT INTO course_countries (course_id, country_id, display_order) VALUES (?, 1, 1)", course);
        long second = insert("INSERT INTO course_days (course_id, day_number) VALUES (?, 2)", course);
        long first = insert("INSERT INTO course_days (course_id, day_number, title) VALUES (?, 1, '궁궐 둘러보기')", course);
        jdbc.update("INSERT INTO course_items (course_day_id, display_order, place_name) VALUES (?, 1, '둘째 날 장소')", second);
        jdbc.update("INSERT INTO course_items (course_day_id, display_order, item_type, place_name) VALUES (?, 5, 'FOOD', '직접 입력한 식당')", first);
        jdbc.update("INSERT INTO course_items (course_day_id, display_order, destination_id, place_name) VALUES (?, 2, ?, '옛 이름')", first, HIDDEN);
        jdbc.update("INSERT INTO course_items (course_day_id, display_order, destination_id, country_id, address, start_time, end_time, memo)"
                + " VALUES (?, 1, ?, 1, '서울 종로구', '09:00', '10:30', '입장권 예약')", first, PALACE);
        return course;
    }

    /** 코스로 만든 방과 초대 링크로 들어온 참여자들. 준비 과정은 기록하지 않는다. */
    private Room room(long... members) throws Exception {
        long course = course();
        long plan = app.plans.createPlan(OWNER, "준비한 여행", START, START.plusDays(1), "방장", course);
        String token = app.invitations.findActiveInviteToken(OWNER, plan).orElseThrow();
        for (long member : members) app.invitations.join(member, token, "참여자" + member);
        return new Room(plan, token);
    }

    private final class Room {
        private final long plan;
        private final String token;

        private Room(long plan, String token) {
            this.plan = plan;
            this.token = token;
        }

        private long day(int number) {
            return number("SELECT id FROM travel_plan_days WHERE travel_plan_id = ? AND day_number = ?", plan, number);
        }

        private long item(int day, int order) {
            return number("SELECT id FROM travel_plan_items WHERE travel_plan_day_id = ? AND display_order = ?", day(day), order);
        }

        private long member(long user) {
            return number("SELECT id FROM travel_plan_members WHERE travel_plan_id = ? AND user_id = ?", plan, user);
        }

        private long active() {
            return number("SELECT COUNT(*) FROM travel_plan_members WHERE travel_plan_id = ? AND status = 'ACTIVE'", plan);
        }

        private List<String> schedule() {
            return T1Verification.this.schedule(plan);
        }
    }

    private List<String> schedule(long plan) {
        return jdbc.queryForList("""
                SELECT CONCAT(d.day_number, '/', i.display_order, '/', COALESCE(TIME_FORMAT(i.start_time, '%H:%i'), '-'), '/',
                              REPLACE(i.content, '\\n', '|'))
                FROM travel_plan_items i JOIN travel_plan_days d ON d.id = i.travel_plan_day_id
                WHERE d.travel_plan_id = ? ORDER BY d.day_number, i.display_order, i.id
                """, String.class, plan);
    }

    private void requireSchedule(long plan, List<String> expected) {
        require(schedule(plan).equals(expected), "Schedule differs: " + schedule(plan));
    }

    private List<String> days(long plan) {
        return jdbc.queryForList("SELECT CONCAT(day_number, ' ', plan_date, ' ', COALESCE(title, '-'), ' ', title_version)"
                + " FROM travel_plan_days WHERE travel_plan_id = ? ORDER BY day_number", String.class, plan);
    }

    private void fault(String step) {
        jdbc.update("UPDATE t1_fixture_fault SET fault = ? WHERE id = 1", step);
    }

    private long insert(String sql, Object... args) {
        jdbc.update(sql, args);
        return number("SELECT LAST_INSERT_ID()");
    }

    /** 새 세션과 토큰으로 코스를 가져온다. */
    private Trace imported(long course, int days) throws Exception {
        HttpSession session = session();
        String token = app.issue(session, OWNER, course);
        return request(() -> post(session, OWNER, course, token, days));
    }

    private Trace create(HttpSession session, long user, long course, String token) {
        return request(() -> post(session, user, course, token, 2));
    }

    private ResponseEntity<?> post(HttpSession session, long user, long course, String token, int days) throws Exception {
        return app.post(session, user, course, Map.of("creationToken", token, "title", "가져온 여행", "startDate", START.toString(),
                "endDate", START.plusDays(days - 1).toString(), "displayName", "방장"));
    }

    /** 생성 응답의 형식을 확인하고 방 번호를 돌려준다. */
    private long created(Trace trace) throws Exception {
        trace.answered("201", COMMITTED);
        long plan = number("SELECT MAX(id) FROM travel_plans");
        require(trace.reply.startsWith("{\"id\":\"" + plan + "\"}") && trace.reply.contains("Location=/travel-plans/" + plan + " "),
                "Unexpected answer " + trace.reply);
        return plan;
    }

    private Trace add(long user, Room room, String content) {
        long day = room.day(1);
        return request(() -> done(() -> app.plans.addTypedItem(user, room.plan, day, content, null, null)));
    }

    private Object update(long user, Room room, long item, String content) throws Exception {
        long day = outside(() -> room.day(1));
        return done(() -> app.plans.updateItem(user, room.plan, day, item, content, 0));
    }

    private Trace join(long user, String token, String name) {
        return request(() -> app.invitations.join(user, token, name));
    }

    private Trace transfer(long user, Room room, long target) {
        long member = room.member(target);
        return request(() -> done(() -> app.members.transferOwnership(user, room.plan, member)));
    }

    private Trace finish(long user, Room room) {
        return request(() -> done(() -> app.finalize.finalizePlan(principal(user), room.plan, true)));
    }

    private static CustomUserDetails user(long id) {
        var user = new User();
        user.setId(id);
        user.setUserRole(UserRole.USER);
        return new CustomUserDetails(user);
    }

    private static java.security.Principal principal(long id) {
        CustomUserDetails user = user(id);
        return new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities());
    }

    /** 토큰 저장에 쓰는 속성 읽기·쓰기만 지원하는 세션. */
    private static HttpSession session() {
        var attributes = new ConcurrentHashMap<String, Object>();
        return proxy(HttpSession.class, (method, arguments) -> switch (method) {
            case "getAttribute" -> attributes.get((String) arguments[0]);
            case "setAttribute" -> {
                attributes.put((String) arguments[0], arguments[1]);
                yield null;
            }
            default -> throw new AssertionError("Unexpected session call " + method);
        });
    }

    private static HttpServletRequest request(HttpSession session, byte[] body) {
        return proxy(HttpServletRequest.class, (method, arguments) -> switch (method) {
            case "getQueryString" -> null;
            case "getContentType" -> "application/json";
            case "getInputStream" -> new Body(body);
            case "getSession" -> {
                require(arguments != null && Boolean.FALSE.equals(arguments[0]), "The request created a session");
                yield session;
            }
            default -> throw new AssertionError("Unexpected request call " + method);
        });
    }

    /** 끊긴 사실을 그 요청의 메시지와 같은 순서로 남기는 연결. */
    private static WebSocketSession socket(String id) {
        return proxy(WebSocketSession.class, (method, arguments) -> switch (method) {
            case "getId" -> id;
            case "isOpen" -> true;
            case "close" -> {
                TRACE.get().messages.add("close " + id);
                yield null;
            }
            default -> throw new AssertionError("Unexpected socket call " + method);
        });
    }

    private static <T> T proxy(Class<T> type, Calls calls) {
        return type.cast(Proxy.newProxyInstance(T1Verification.class.getClassLoader(), new Class<?>[]{type}, (self, method, arguments) ->
                switch (method.getName()) {
                    case "hashCode" -> System.identityHashCode(self);
                    case "equals" -> self == arguments[0];
                    case "toString" -> type.getSimpleName();
                    default -> calls.answer(method.getName(), arguments);
                }));
    }

    /** 리스너가 내보낸 메시지. 그때 요청의 트랜잭션이 MySQL에서 이미 끝났는지도 다른 연결로 확인한다. */
    private boolean deliver(Message<?> message) {
        Trace trace = TRACE.get();
        if (trace == null) return true;
        try {
            boolean finished = outside(() -> settled.test(trace));
            require(finished, "A message left while the transaction was open");
            trace.messages.add(SimpMessageHeaderAccessor.getDestination(message.getHeaders()) + " " + json.writeValueAsString(message.getPayload()));
        } catch (Exception failure) {
            throw new IllegalStateException(failure);
        }
        return true;
    }

    private void requireSilent() {
        require(traces.stream().allMatch(trace -> trace.messages.isEmpty()), "Creating a plan sent a message");
    }

    /**
     * 뒤 요청이 앞 요청의 트랜잭션을 기다리면 그 잠금의 이름을, 기다리지 않고 끝나면 null을 돌려준다.
     *
     * <p>스레드 번호로는 판정하지 않는다. 암묵적 잠금은 부딪힌 요청의 스레드가 대신 명시적 잠금으로 만들기 때문이다.
     */
    private String awaitedLock(Trace holder, Trace waiter, Future<?> waiting) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            List<Long> owner = transactions(holder);
            require(owner.size() == 1, "Expected one open transaction of the first request: " + owner);
            for (Long requester : transactions(waiter)) {
                var locks = jdbc.queryForList("""
                        SELECT CONCAT(l.OBJECT_NAME, '.', l.INDEX_NAME) FROM performance_schema.data_lock_waits w
                        JOIN performance_schema.data_locks l ON l.ENGINE_LOCK_ID = w.REQUESTING_ENGINE_LOCK_ID
                        WHERE w.REQUESTING_ENGINE_TRANSACTION_ID = ? AND w.BLOCKING_ENGINE_TRANSACTION_ID = ?
                        """, String.class, requester, owner.get(0));
                if (locks.isEmpty()) continue;
                System.out.println("T1_LOCK_WAIT " + locks.get(0) + " owner=first");
                return locks.get(0);
            }
            if (waiting.isDone()) return null;
            Thread.sleep(30);
        }
        // 다시 실행하지 않고도 원인을 가릴 수 있게 잠금 상태를 남긴다.
        System.out.printf("T1_LOCK_TIMEOUT first=connection:%d,transactions:%s second=connection:%d,transactions:%s%n",
                holder.connectionId, transactions(holder), waiter.connectionId, transactions(waiter));
        jdbc.queryForList("""
                SELECT t.PROCESSLIST_ID AS connection, l.ENGINE_TRANSACTION_ID AS trx, l.OBJECT_NAME AS table_name,
                       l.INDEX_NAME AS index_name, l.LOCK_MODE AS lock_mode, l.LOCK_STATUS AS lock_status
                FROM performance_schema.data_locks l LEFT JOIN performance_schema.threads t ON t.THREAD_ID = l.THREAD_ID
                WHERE l.LOCK_STATUS = 'WAITING' OR l.LOCK_TYPE = 'TABLE'
                """).forEach(lock -> System.out.println("T1_LOCK_TIMEOUT lock " + lock));
        throw new AssertionError("Second request neither finished nor waited for the first");
    }

    /** 연결이 연 트랜잭션. 테이블 잠금은 항상 그 트랜잭션의 스레드가 직접 만들므로 연결과 트랜잭션을 잇는 근거로 쓴다. */
    private List<Long> transactions(Trace trace) {
        return jdbc.queryForList("""
                SELECT DISTINCT l.ENGINE_TRANSACTION_ID FROM performance_schema.data_locks l
                JOIN performance_schema.threads t ON t.THREAD_ID = l.THREAD_ID
                WHERE l.LOCK_TYPE = 'TABLE' AND t.PROCESSLIST_ID = ?
                """, Long.class, trace.connectionId);
    }

    private Trace trace(Held held) {
        Trace trace = new Trace();
        trace.atCommit = held;
        traces.add(trace);
        return trace;
    }

    private Trace request(Action<?> action) {
        Trace trace = trace(null);
        execute(trace, action);
        return trace;
    }

    private void execute(Trace trace, Action<?> action) {
        TRACE.set(trace);
        trace.thread = Thread.currentThread();
        try {
            Object result = action.run();
            if (result instanceof ResponseEntity<?> response) {
                trace.answer = String.valueOf(response.getStatusCode().value());
                trace.reply = json.writeValueAsString(response.getBody()) + " Location=" + response.getHeaders().getLocation()
                        + " " + response.getHeaders().getCacheControl() + " " + response.getHeaders().getContentType();
            } else {
                trace.answer = "OK";
                trace.reply = String.valueOf(result);
            }
        } catch (Exception | AssertionError failure) {
            trace.answer = failure instanceof TravelPlanValidationException invalid ? "INVALID:" + invalid.getField()
                    : failure instanceof TravelPlanConflictException ? "CONFLICT"
                    : failure instanceof ResponseStatusException status ? String.valueOf(status.getStatusCode().value())
                    : sqlCode(failure) != 0 ? "SQL" + sqlCode(failure) : failure.getClass().getSimpleName();
            // DB 오류 문구에는 드라이버가 붙인 내용이 섞이므로 번호만 남긴다.
            trace.reply = sqlCode(failure) != 0 ? trace.answer : String.valueOf(failure.getMessage());
        } finally {
            TRACE.remove();
        }
    }

    private <T> T outside(Action<T> action) throws Exception {
        return outside.submit(action::run).get(TIMEOUT, TimeUnit.SECONDS);
    }

    private static Object done(Check action) throws Exception {
        action.run();
        return null;
    }

    private static int sqlCode(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause())
            if (cause instanceof SQLException sql) return sql.getErrorCode();
        return 0;
    }

    /** 모든 표의 전체 컬럼. 실행마다 달라지는 시각과 초대 토큰은 값이 있는지만 남긴다. */
    private State state() {
        var rows = new LinkedHashMap<String, Map<String, Object>>();
        for (String table : TABLES) {
            for (var row : jdbc.queryForList("SELECT * FROM " + table + " ORDER BY 1, 2")) {
                var copy = new LinkedHashMap<>(row);
                copy.replaceAll((column, value) -> value != null && (column.endsWith("_at") || column.startsWith("token_")) ? "set" : value);
                rows.put(table + "#" + (row.containsKey("id") ? row.get("id") : row.get("course_id") + "," + row.get("country_id")), copy);
            }
        }
        return new State(rows);
    }

    /** 추가(+)·삭제(-)·변경(~)된 행의 수가 표마다 기대와 정확히 같아야 한다. 두 행 이상이면 뒤에 *수를 붙인다. */
    private void requireRows(State before, String... expected) {
        var counts = new TreeMap<String, Integer>();
        for (String change : expected) {
            String[] parts = change.split("\\*");
            counts.put(parts[0], parts.length == 1 ? 1 : Integer.parseInt(parts[1]));
        }
        State after = state();
        var changes = new TreeMap<String, Integer>();
        var keys = new TreeSet<>(before.rows.keySet());
        keys.addAll(after.rows.keySet());
        for (String key : keys) {
            var old = before.rows.get(key);
            var current = after.rows.get(key);
            if (Objects.equals(old, current)) continue;
            changes.merge((old == null ? "+" : current == null ? "-" : "~") + key.substring(0, key.indexOf('#')), 1, Integer::sum);
        }
        require(changes.equals(counts), "Changed rows differ: " + changes);
    }

    private long number(String sql, Object... args) {
        return jdbc.queryForObject(sql, Long.class, args);
    }

    private void execute(Scenario scenario) throws Exception {
        traces.clear();
        System.out.println("T1_START " + scenario.name + " " + ++sequence);
        try {
            scenario.action.run();
            require(number("""
                    SELECT COUNT(*) FROM travel_plans p
                    WHERE (SELECT COUNT(*) FROM travel_plan_members m WHERE m.travel_plan_id = p.id AND m.role = 'OWNER' AND m.status = 'ACTIVE') <> 1
                       OR (SELECT COUNT(*) FROM travel_plan_days d WHERE d.travel_plan_id = p.id
                             AND d.plan_date = DATE_ADD(p.start_date, INTERVAL d.day_number - 1 DAY)) <> DATEDIFF(p.end_date, p.start_date) + 1
                       OR NOT EXISTS (SELECT 1 FROM travel_plan_invitations i WHERE i.travel_plan_id = p.id)
                    """) == 0, "A plan lost its owner, days or invitation");
            require(number("SELECT COUNT(*) FROM t1_fixture_fault WHERE fault IS NOT NULL") == 0, "A fault is still set");
            require(traces.size() == scenario.requests, "Unexpected request count: " + traces.size());
        } catch (Exception | AssertionError failure) {
            // 실패한 요청의 결과를 함께 남겨 다시 실행하지 않고도 원인을 좁힐 수 있게 한다.
            Trace last = traces.isEmpty() ? null : traces.get(traces.size() - 1);
            System.out.printf("T1_FAILED %s requests=%d last=%s reply=%s%n", scenario.name, traces.size(),
                    last == null ? "-" : last.summary() + "=" + last.answer, last == null ? "-" : last.reply.lines().findFirst().orElse(""));
            throw failure;
        }
        System.out.printf("T1_RESULT %s integrity=OK %s answer=%s tx=%s messages=%s order=%s data=%s sql=%s reply=%s sent=%s%n",
                scenario.name, scenario.result, joined(trace -> trace.answer), joined(Trace::transactions),
                joined(trace -> String.valueOf(trace.sent())), joined(Trace::summary), sha256(state().toString()),
                sha256(traces.stream().flatMap(trace -> trace.steps.stream()).map(step -> step.label() + step.sql).collect(Collectors.joining("\n"))),
                sha256(traces.stream().map(trace -> trace.reply).collect(Collectors.joining("\n"))),
                sha256(traces.stream().map(trace -> String.join("\n", trace.messages)).collect(Collectors.joining("\n--\n"))));
    }

    private String joined(java.util.function.Function<Trace, String> part) {
        return traces.stream().map(part).collect(Collectors.joining("|"));
    }

    /** Mapper 이름 대신 SQL의 종류와 대상 표로 부른다. 문장을 부르는 서비스가 바뀌어도 이름이 같다. */
    private static String label(String sql) {
        String line = sql.strip().replaceAll("\\s+", " ");
        var statement = Pattern.compile("^(?:(UPDATE) (\\w+)|(INSERT)(?: IGNORE)? INTO (\\w+)|(SELECT|DELETE)\\b.*?\\bFROM (\\w+))").matcher(line);
        if (!statement.find()) return "other";
        int group = statement.group(1) != null ? 1 : statement.group(3) != null ? 3 : 5;
        String verb = statement.group(group).toLowerCase(Locale.ROOT);
        return (verb.equals("select") && line.endsWith("FOR UPDATE") ? "lock" : verb) + ":" + statement.group(group + 1);
    }

    private static String sha256(String content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static void await(CountDownLatch latch, String event) {
        try {
            require(latch.await(TIMEOUT, TimeUnit.SECONDS), "Timed out: " + event);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        }
    }

    private static void require(boolean condition, String reason) {
        if (!condition) throw new AssertionError(reason);
    }

    @org.springframework.context.annotation.Configuration(proxyBeanMethods = false)
    @EnableTransactionManagement(proxyTargetClass = true) // Spring Boot의 기본 프록시 방식
    static class Transactions {
    }

    private interface Action<T> {
        T run() throws Exception;
    }

    private interface Check {
        void run() throws Exception;
    }

    private interface Calls {
        Object answer(String method, Object[] arguments) throws Exception;
    }

    private record Scenario(String name, int requests, String result, Check action) {}

    private record State(Map<String, Map<String, Object>> rows) {}

    private record Step(String name, String scope, String rows, String sql) {
        private String label() {
            return name + "@" + scope + (rows == null ? "" : "#" + rows);
        }
    }

    /** 커밋을 보내기 직전에 멈추고 알린다. */
    private static final class Held implements Check {
        private final CountDownLatch ready = new CountDownLatch(1);
        private final CountDownLatch allow = new CountDownLatch(1);

        @Override
        public void run() {
            ready.countDown();
            await(allow, "allow commit");
        }
    }

    private static final class Body extends ServletInputStream {
        private final ByteArrayInputStream content;

        private Body(byte[] content) {
            this.content = new ByteArrayInputStream(content);
        }

        @Override
        public int read() {
            return content.read();
        }

        @Override
        public boolean isFinished() {
            return content.available() == 0;
        }

        @Override
        public boolean isReady() {
            return true;
        }

        @Override
        public void setReadListener(ReadListener listener) {
            throw new UnsupportedOperationException();
        }
    }

    private static final class Trace implements TransactionSynchronization {
        private final CountDownLatch entered = new CountDownLatch(1);
        private final List<Step> steps = new ArrayList<>();
        private final List<Integer> completions = new ArrayList<>();
        private final List<String> messages = new ArrayList<>();
        private Check atCommit;
        private String hookedStep;
        private boolean hookFirst;
        private Check hook;
        private Connection connection;
        private volatile Thread thread;
        private volatile long connectionId;
        private String answer = "none";
        private String reply = "";

        /** 그 SQL이 처음 실행되기 직전에 한 번 끼어든다. */
        private void before(String step, Check action) {
            hookedStep = step;
            hookFirst = true;
            hook = action;
        }

        /** 그 SQL이 처음 실행된 직후에 한 번 끼어든다. */
        private void after(String step, Check action) {
            before(step, action);
            hookFirst = false;
        }

        private void interrupt(String step, boolean first) throws Exception {
            if (hook == null || hookFirst != first || !step.equals(hookedStep)) return;
            Check action = hook;
            hook = null;
            action.run();
        }

        /** 한 트랜잭션의 모든 SQL이 같은 연결을 쓰는지 확인하고 실제 격리 수준을 돌려준다. */
        private String scope(Connection current) throws SQLException {
            if (!TransactionSynchronizationManager.isActualTransactionActive()) return "auto";
            if (connection == null) {
                connection = current;
                try (var query = current.createStatement(); var rows = query.executeQuery("SELECT CONNECTION_ID()")) {
                    require(rows.next(), "Unable to read the MySQL session");
                    connectionId = rows.getLong(1);
                }
                TransactionSynchronizationManager.registerSynchronization(this);
                entered.countDown();
            }
            require(connection == current, "One transaction used two connections");
            return current.getTransactionIsolation() == Connection.TRANSACTION_REPEATABLE_READ ? "rr" : "other";
        }

        @Override
        public void beforeCommit(boolean readOnly) {
            if (atCommit == null) return;
            try {
                atCommit.run();
            } catch (RuntimeException failure) {
                throw failure;
            } catch (Exception failure) {
                throw new IllegalArgumentException(failure);
            }
        }

        @Override
        public void afterCompletion(int status) {
            completions.add(status);
            connection = null;
        }

        /** 실행한 SQL. 연달아 나온 같은 문장은 묶는다. */
        private String summary() {
            var labels = new ArrayList<String>();
            for (int index = 0; index < steps.size(); ) {
                String label = steps.get(index).label();
                int next = index;
                while (next < steps.size() && steps.get(next).label().equals(label)) next++;
                labels.add(next - index == 1 ? label : label + "*" + (next - index));
                index = next;
            }
            return labels.isEmpty() ? "-" : String.join(",", labels);
        }

        /** 커밋(C)과 롤백(R). 트랜잭션을 열지 않았으면 "-". */
        private String transactions() {
            return completions.isEmpty() ? "-" : completions.stream()
                    .map(status -> status == COMMITTED ? "C" : status == ROLLED_BACK ? "R" : "?").collect(Collectors.joining(","));
        }

        /** 내보낸 메시지 수. 연결을 끊은 기록은 세지 않는다. */
        private long sent() {
            return messages.stream().filter(message -> message.startsWith("/")).count();
        }

        private Trace answered(String expected, Integer... statuses) {
            require(answer.equals(expected) && completions.equals(List.of(statuses)),
                    "Expected " + expected + " but was " + answer + " " + transactions() + " " + reply + " " + summary());
            return this;
        }

        /** 입력 오류로 거절된 가져오기. */
        private void refused(String field) {
            answered("400", ROLLED_BACK);
            require(reply.contains("\"field\":\"" + field + "\""), "Refused for another reason: " + reply);
        }

        private Trace sent(int count) {
            require(sent() == count, "Expected " + count + " messages but sent " + messages);
            return this;
        }
    }

    @Intercepts({
        @Signature(type = Executor.class, method = "update", args = {MappedStatement.class, Object.class}),
        @Signature(type = Executor.class, method = "query", args = {
            MappedStatement.class, Object.class, RowBounds.class, ResultHandler.class
        })
    })
    public static final class SqlTrace implements Interceptor {
        @Override
        public Object intercept(Invocation invocation) throws Throwable {
            Trace trace = TRACE.get();
            if (trace == null) return invocation.proceed();
            var statement = (MappedStatement) invocation.getArgs()[0];
            var bound = statement.getBoundSql(invocation.getArgs()[1]);
            String name = label(bound.getSql());
            String sql = bound.getSql().strip().replaceAll("\\s+", " ")
                    + bound.getParameterMappings().stream().map(mapping -> mapping.getProperty()).toList();
            String scope = trace.scope(((Executor) invocation.getTarget()).getTransaction().getConnection());
            trace.interrupt(name, true);
            Object result;
            try {
                result = invocation.proceed();
            } catch (Throwable failure) {
                trace.steps.add(new Step(name, scope, "error", sql));
                throw failure;
            }
            trace.steps.add(new Step(name, scope, invocation.getMethod().getName().equals("update") ? String.valueOf(result) : null, sql));
            trace.interrupt(name, false);
            return result;
        }
    }
}
