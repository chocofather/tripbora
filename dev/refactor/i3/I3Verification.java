import ch.qos.logback.classic.Level;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.tripbora.controller.admin.AdminExternalImportController;
import com.tripbora.controller.admin.AdminFestivalController;
import com.tripbora.controller.admin.AdminTravelInfoApiController;
import com.tripbora.dto.FestivalCreateForm;
import com.tripbora.dto.kto.KtoFestivalBulkJob;
import com.tripbora.dto.kto.KtoFestivalBulkPreviewRequest;
import com.tripbora.dto.kto.KtoFestivalBulkStartRequest;
import com.tripbora.model.TravelInfoScope;
import com.tripbora.model.User;
import com.tripbora.model.UserRole;
import com.tripbora.security.CustomUserDetails;
import com.tripbora.service.category.InfoCategoryService;
import com.tripbora.service.kto.KtoFestivalBulkJobService;
import com.tripbora.service.kto.KtoFestivalBulkPreparationService;
import com.tripbora.service.kto.KtoFestivalImageDownloadService;
import com.tripbora.service.kto.KtoFestivalService;
import com.tripbora.service.kto.KtoForeignTourService;
import com.tripbora.service.kto.LocalPhotoDownloads;
import com.tripbora.service.travelinfo.FestivalAdminService;
import com.tripbora.service.travelinfo.FestivalDetailService;
import com.tripbora.service.travelinfo.FestivalValidationException;
import com.zaxxer.hikari.HikariDataSource;
import jakarta.servlet.http.HttpServletRequest;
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
import org.springframework.boot.convert.ApplicationConversionService;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.core.type.filter.AssignableTypeFilter;
import org.springframework.dao.DataAccessException;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.ui.ExtendedModelMap;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.web.client.RestClient;
import org.springframework.web.servlet.mvc.support.RedirectAttributesModelMap;
import org.springframework.web.util.UriComponentsBuilder;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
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
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * 합성 MySQL과 임시 폴더에서 축제 등록(직접 입력·관광공사 화면·REST·일괄)의 원자성, 파일 정리, 동시 등록과
 * 다운로드 중의 커넥션 점유를 확인한다.
 *
 * <p>실제 Controller·서비스·Mapper와 HikariCP를 조립하고 관광공사 응답만 이 프로세스 안의 로컬 HTTP 서버로 대신한다.
 * 사진을 준비하는 서비스가 I3-2에서 새로 생겼으므로 바뀌지 않은 바깥 진입점으로만 부른다. 두 번들이 같은 러너를 쓴다.
 *
 * <p>의도한 차이는 두 가지다. 관광공사 축제의 분류·중복 조회가 저장 트랜잭션 밖으로 나가고, 다운로드 중에는 커넥션을
 * 잡지 않는다. 이 차이는 숨기지 않고 {@code order}와 {@code tx}에 그대로 출력하며 비교기가 기대값과 대조한다.
 */
public class I3Verification {
    private static final int TIMEOUT = 25;
    private static final String CONSTRAINTS = "fk=9 check=5 unique=9 triggers=7";
    /** 비교하는 표와 행을 구분하는 키. */
    private static final Map<String, String> TABLES = tables();
    /** 같은 축제의 같은 연도 등록이 부딪혀야 하는 유일 키. */
    private static final String OCCURRENCE_KEY = "festival_info.uq_festival_info_source_content_year";
    private static final long ADMIN = 1L;
    private static final long FESTIVAL = 2L;
    private static final int YEAR = 2026;
    private static final String HOST = "https://tong.visitkorea.or.kr";
    private static final int COMMITTED = TransactionSynchronization.STATUS_COMMITTED;
    private static final int ROLLED_BACK = TransactionSynchronization.STATUS_ROLLED_BACK;
    private static final ThreadLocal<Trace> TRACE = new ThreadLocal<>();

    private final boolean candidate;
    private final String url;
    private final String password;
    private final JdbcTemplate jdbc;
    private final App app;
    private final ObjectMapper json = Jackson2ObjectMapperBuilder.json().build();
    private final Path root;
    private final HttpServer server;
    private final ExecutorService serverThreads = Executors.newCachedThreadPool();
    private final ExecutorService workers = Executors.newFixedThreadPool(2);
    /** 로컬 공급자 서버가 받은 요청. 동시 등록의 순서는 정해지지 않으므로 정렬해서 비교한다. */
    private final List<String> requests = Collections.synchronizedList(new ArrayList<>());
    private final List<Trace> traces = new ArrayList<>();
    /** 정상이 아닌 응답을 돌려줄 contentId. */
    private final Map<String, Provider> providers = new ConcurrentHashMap<>();
    /** 다음 사진 다운로드 때 한 번 실행한다. 다운로드하는 동안 일어난 일을 흉내 낸다. */
    private final AtomicReference<Runnable> onDownload = new AtomicReference<>();
    private final byte[] mainPhoto;
    private final byte[] extraPhoto;
    private int sequence;

    private I3Verification(String stage, String password, Path root) throws Exception {
        this.root = root;
        this.password = password;
        candidate = stage.equals("candidate");
        require(candidate == exists("com.tripbora.service.kto.KtoFestivalRegistrationService"), "Bundle does not match " + stage);
        mainPhoto = jpeg(8, 5);
        extraPhoto = jpeg(6, 4);
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(serverThreads);
        server.createContext("/", this::answer);
        server.start();
        url = password == null ? "jdbc:tripbora-offline:"
                : "jdbc:mysql://i3-mysql:3306/tripbora_i3_fixture?sslMode=DISABLED&allowPublicKeyRetrieval=true"
                        + "&connectTimeout=5000&socketTimeout=35000&sessionVariables=innodb_lock_wait_timeout=20";
        // 검사용 조회는 서비스의 커넥션 풀과 섞이지 않게 별도 연결 하나를 쓴다.
        jdbc = new JdbcTemplate(new SingleConnectionDataSource(url, "tripbora_i3_runner", password, true));
        app = new App(4, 20_000);
    }

    private static Map<String, String> tables() {
        var tables = new LinkedHashMap<String, String>();
        for (String name : List.of("users", "bookmarks", "info_categories", "info_category_translations", "travel_info",
                "travel_info_translations", "info_periods", "info_images", "festival_info_translations")) tables.put(name, "id");
        tables.put("festival_info", "info_id");
        return tables;
    }

    private static boolean exists(String type) {
        try {
            Class.forName(type);
            return true;
        } catch (ClassNotFoundException absent) {
            return false;
        }
    }

    /** 커넥션 수를 정한 풀 하나와 그 위에 조립한 애플리케이션. */
    private final class App implements AutoCloseable {
        /** 첫 연결은 실제로 필요할 때 만든다. 번들 점검은 DB 없이 조립까지만 한다. */
        private final HikariDataSource pool = new HikariDataSource();
        private final SqlSessionTemplate session;
        private final AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
        private final AdminFestivalController form;
        private final AdminExternalImportController rest;
        private final AdminTravelInfoApiController direct;
        private final KtoFestivalBulkJobService jobs;

        private App(int connections, long timeout) throws Exception {
            pool.setJdbcUrl(url);
            pool.setUsername("tripbora_i3_runner");
            pool.setPassword(password);
            pool.setMaximumPoolSize(connections);
            pool.setConnectionTimeout(timeout);
            var config = new Configuration();
            config.setMapUnderscoreToCamelCase(true);
            var factory = new SqlSessionFactoryBean();
            factory.setDataSource(pool);
            factory.setConfiguration(config);
            factory.setTypeAliasesPackage("com.tripbora.model");
            factory.setMapperLocations(new PathMatchingResourcePatternResolver().getResources("classpath:mapper/*.xml"));
            factory.setPlugins(new SqlTrace());
            session = new SqlSessionTemplate(factory.getObject());

            String local = "http://127.0.0.1:" + server.getAddress().getPort();
            context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("i3", Map.of(
                    "custom.upload-path", uploads().toString(), "translation.monthly-character-limit", "1",
                    "translation.daily-character-limit.authenticated", "1", "translation.daily-character-limit.anonymous", "1")));
            context.getBeanFactory().setConversionService(ApplicationConversionService.getSharedInstance());
            context.register(Transactions.class);
            context.registerBean("transactionManager", PlatformTransactionManager.class, () -> new DataSourceTransactionManager(pool));
            context.registerBean(ObjectMapper.class, () -> json);
            context.registerBean(KtoFestivalService.class,
                    () -> new KtoFestivalService(RestClient.builder(), json, "sample-key", local + "/KorService2"));
            context.registerBean(KtoForeignTourService.class, () -> new KtoForeignTourService(RestClient.builder(), json,
                    "sample-key", local + "/foreign", local + "/foreign", local + "/foreign", local + "/foreign"));
            context.registerBean(KtoFestivalImageDownloadService.class, () -> LocalPhotoDownloads.festivals(uploads(), local, uri -> { }));
            var seen = new HashSet<Class<?>>(List.of(KtoFestivalService.class, KtoForeignTourService.class,
                    KtoFestivalImageDownloadService.class));
            for (Class<?> type : List.of(AdminFestivalController.class, AdminTravelInfoApiController.class,
                    KtoFestivalBulkPreparationService.class, FestivalDetailService.class)) register(type, seen);
            context.refresh();

            form = context.getBean(AdminFestivalController.class);
            direct = context.getBean(AdminTravelInfoApiController.class);
            // 여행지 가져오기에 쓰는 의존성은 연결하지 않는다.
            rest = (AdminExternalImportController) create(AdminExternalImportController.class.getConstructors()[0]);
            // 같은 스레드에서 실행해 항목별 SQL과 트랜잭션을 요청 하나로 기록한다.
            jobs = (KtoFestivalBulkJobService) create(Arrays.stream(KtoFestivalBulkJobService.class.getDeclaredConstructors())
                    .filter(constructor -> constructor.getParameterCount() == 3).findFirst().orElseThrow());
        }

        private Object create(Constructor<?> constructor) throws ReflectiveOperationException {
            constructor.setAccessible(true);
            return constructor.newInstance(Arrays.stream(constructor.getParameterTypes()).map(type ->
                    type == java.util.concurrent.Executor.class ? (java.util.concurrent.Executor) Runnable::run
                            : context.getBeanProvider(type).getIfAvailable()).toArray());
        }

        private void register(Class<?> type, Set<Class<?>> seen) {
            if (!type.getName().startsWith("com.tripbora.")) return;
            if (type.isInterface() && !type.isAnnotationPresent(Mapper.class)) type = onlyImplementation(type);
            if (!seen.add(type)) return;
            if (type.isAnnotationPresent(Mapper.class)) {
                registerMapper(type);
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

        @Override
        public void close() {
            context.close();
            pool.close();
        }
    }

    /** 운영 컴포넌트 스캔과 같은 범위에서 계약의 구현을 찾는다. 적용본에만 있는 계약도 이름을 적지 않고 연결한다. */
    private static Class<?> onlyImplementation(Class<?> contract) {
        var scanner = new ClassPathScanningCandidateComponentProvider(true);
        scanner.addExcludeFilter((reader, factory) -> !new AssignableTypeFilter(contract).match(reader, factory));
        var found = scanner.findCandidateComponents("com.tripbora");
        require(found.size() == 1, "Expected one implementation of " + contract.getName() + ": " + found.size());
        try {
            return Class.forName(found.iterator().next().getBeanClassName());
        } catch (ClassNotFoundException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    /** 조립 도중 실패하면 로컬 서버 스레드가 남으므로 실패한 실행은 명시적으로 끝낸다. */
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
        String password = System.getenv("I3_TEST_PASSWORD");
        require(args.length == 1 && password != null && !password.isBlank(), "Missing isolated runner credential");
        Path tmp = Path.of("/tmp");
        require(Files.getFileStore(tmp).type().equals("tmpfs") && !Files.isSymbolicLink(tmp), "Expected tmpfs");
        var runner = new I3Verification(args[0], password, Files.createTempDirectory(tmp, "i3-files-"));
        try {
            runner.run();
        } finally {
            runner.close();
        }
    }

    private void close() {
        app.close();
        workers.shutdownNow();
        server.stop(0);
        serverThreads.shutdownNow();
    }

    /** DB 없이 조립, 로컬 공급자 응답, 다운로드와 파일 정리를 확인하고 비교기와 맞춰 볼 시나리오 목록을 출력한다. */
    private static void checkBundle(String stage) throws Exception {
        Path root = Files.createTempDirectory("i3-bundle-");
        var runner = new I3Verification(stage, null, root);
        try {
            var kto = runner.app.context.getBean(KtoFestivalService.class);
            var detail = kto.getImageDetail("900001");
            var extras = kto.getAdditionalImages("900001");
            require(detail.contentId().equals("900001") && detail.copyrightDivisionCode().equals("Type1") && extras.size() == 1
                    && kto.getDetail("900001").eventStartDate().equals(LocalDate.of(YEAR, 10, 1))
                    && kto.getCoordinates("900001").isEmpty() && kto.getThumbnailCandidates("900001").size() == 2,
                    "Provider responses are not readable");
            var files = runner.app.context.getBean(KtoFestivalImageDownloadService.class);
            var main = files.download(detail.firstImage());
            var extra = files.download(extras.get(0).originalImageUrl());
            require(runner.files().equals(Map.of(main.localImageUrl(), sha256(runner.mainPhoto),
                    extra.localImageUrl(), sha256(runner.extraPhoto))), "Photos were not stored as they were sent");
            // 저장 전 정리와 축제 삭제가 쓰는 두 삭제 메서드를 하나씩 확인한다.
            require(files.deleteDownloadedFestivalImage(main) && files.deleteDownloadedFestivalImage(extra.localImageUrl())
                    && runner.files().isEmpty(), "Files were not cleaned up");
            // 커넥션을 하나만 허용하는 두 번째 조립도 같은 방식으로 만들어지는지 확인한다.
            try (App limited = runner.new App(1, 1_500)) {
                require(limited.pool.getMaximumPoolSize() == 1 && limited.jobs != null, "The limited pool was not assembled");
            }

            for (Scenario scenario : runner.scenarios())
                System.out.printf("I3_SCENARIO %s requests=%d %s%n", scenario.name, scenario.requests, scenario.result);
            // 실행 이미지의 JRE에도 있는 기본 모듈인지 확인한다.
            require(HttpServer.class.getClassLoader() == ClassLoader.getPlatformClassLoader(), "HTTP server is not a platform module");
            System.out.println("I3_BUNDLE_OK " + stage + " " + CONSTRAINTS);
        } finally {
            runner.close();
            try (Stream<Path> walk = Files.walk(root)) {
                for (Path path : walk.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }

    private List<Scenario> scenarios() {
        return List.of(
                new Scenario("manual-register", 2, "form=saved rest=201 images=0", this::manualRegister),
                new Scenario("provider-register", 3, "form=saved rest=201 bulk=saved images=licensed", this::providerRegister),
                new Scenario("photo-warning", 2, "unusable=skipped warning=kept", this::photoWarning),
                new Scenario("reject", 6, "rows=unchanged files=unchanged", this::reject),
                new Scenario("provider-rollback", 8, "steps=7 rows=unchanged files=cleaned retry=ok", this::providerRollback),
                new Scenario("bulk-partial", 2, "failed=rolled-back others=kept retry=missing-only", this::bulkPartial),
                new Scenario("manual-rollback", 3, "steps=2 rows=unchanged retry=ok", this::manualRollback),
                new Scenario("changed-meanwhile", 2, "occurrence=unique-key category=foreign-key files=cleaned", this::changedMeanwhile),
                new Scenario("same-year-race", 4, "first=saved second=refused files=cleaned waits=2", this::sameYearRace),
                new Scenario("other-year-race", 2, "both=saved waits=0", this::otherYearRace),
                new Scenario("edit-delete", 5, "edit=saved detail=read failed-delete=kept delete=files-after-commit", this::editDelete),
                new Scenario("single-connection", 2, candidate ? "download=connection-free other=served"
                        : "download=connection-held other=waited", this::singleConnection),
                new Scenario("start-refused", 2, candidate ? "connection=taken first=refused files=cleaned retry=saved"
                        : "connection=busy first=saved retry=duplicate", this::startRefused));
    }

    private void run() throws Exception {
        require("tripbora_i3_fixture".equals(jdbc.queryForObject("SELECT DATABASE()", String.class)), "Wrong schema");
        require(number("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND engine = 'InnoDB'")
                == TABLES.size() + 1 && number("SELECT COUNT(*) FROM i3_fixture_fault") == 1, "Unexpected fixture tables");
        // 초기화 클라이언트의 문자 집합이 어긋나면 일괄등록의 분류 대조가 엉뚱한 이유로 실패한다.
        require("축제".equals(jdbc.queryForObject("SELECT name FROM info_categories WHERE id = ?", String.class, FESTIVAL)),
                "Korean fixture text is damaged");
        String engine = jdbc.queryForObject("SELECT CONCAT(VERSION(),' ',@@transaction_isolation)", String.class);
        require(engine != null && engine.matches("9\\.2\\.0\\S* REPEATABLE-READ"), "Unexpected MySQL engine settings");
        System.out.println("I3_DB " + engine);
        requireConstraints();
        System.out.println("I3_CONSTRAINTS " + CONSTRAINTS);
        List<Scenario> scenarios = scenarios();
        for (Scenario scenario : scenarios) execute(scenario);
        System.out.println("I3_RUN COMPLETE " + scenarios.size());
    }

    /** 레퍼런스의 FK·CHECK·유일 키가 모두 만들어졌고 실제로 강제되는지 확인한다. */
    private void requireConstraints() {
        String counts = jdbc.queryForObject("""
                SELECT CONCAT('fk=', SUM(constraint_type = 'FOREIGN KEY'),
                    ' check=', SUM(constraint_type = 'CHECK' AND enforced = 'YES'),
                    ' unique=', SUM(constraint_type = 'UNIQUE'),
                    ' triggers=', (SELECT COUNT(*) FROM information_schema.triggers WHERE trigger_schema = DATABASE()))
                FROM information_schema.table_constraints WHERE table_schema = DATABASE()
                """, String.class);
        require(CONSTRAINTS.equals(counts) && number("SELECT @@foreign_key_checks") == 1,
                "Fixture constraints differ: " + counts);
        try {
            jdbc.update("INSERT INTO travel_info (title, content, category_id, user_id, home_featured_order) VALUES ('probe', '', ?, ?, 0)",
                    FESTIVAL, ADMIN);
        } catch (DataAccessException refused) {
            require(sqlCode(refused) == 3819, "CHECK probe failed for another reason: " + sqlCode(refused));
            return;
        }
        throw new AssertionError("CHECK constraint is not enforced");
    }

    private void manualRegister() throws Exception {
        String form = name();
        saved(() -> form(form, null, null), form, "ADMIN|null|2026", rows(1, 2, 0));
        String rest = name();
        saved(() -> direct(rest), rest, "ADMIN|null|2026", rows(1, 2, 0));
    }

    private void providerRegister() throws Exception {
        String first = contentId();
        String form = name();
        saved(() -> form(form, first, "MAIN"), form, "KTO_TOURAPI|" + first + "|2026", rows(1, 2, 2),
                image(first, "원본 " + first, "KOGL_TYPE_1", 1, 1, 1), image(first, "야간 공연", "KOGL_TYPE_3", 0, 0, 2));
        String second = contentId();
        String rest = name();
        saved(() -> rest(app, rest, second, "DETAIL:s1", YEAR), rest, "KTO_TOURAPI|" + second + "|2026", rows(1, 2, 2),
                image(second, "원본 " + second, "KOGL_TYPE_1", 1, 0, 1), image(second, "야간 공연", "KOGL_TYPE_3", 0, 1, 2));
        String third = contentId();
        String token = preview(third, "DETAIL:s1");
        State before = state();
        Trace bulk = request(() -> bulk(token));
        bulk.committed("SUCCESS");
        requireRows(before, rows(1, 1, 2));
        requireFiles(before, 2);
        requireStored("원본 " + third, "KTO_TOURAPI|" + third + "|2026",
                image(third, "원본 " + third, "KOGL_TYPE_1", 1, 0, 1), image(third, "야간 공연", "KOGL_TYPE_3", 0, 1, 2));
    }

    /** 이용 조건을 모르는 대표와 받지 못한 포스터는 건너뛰고 경고와 함께 나머지로 등록한다. */
    private void photoWarning() throws Exception {
        for (boolean screen : List.of(true, false)) {
            String contentId = contentId();
            providers.put(contentId, Provider.UNUSABLE);
            String name = name();
            saved(() -> screen ? form(name, contentId, "DETAIL:s1") : rest(app, name, contentId, "DETAIL:s1", YEAR), name,
                    "KTO_TOURAPI|" + contentId + "|2026", rows(1, 2, 1), image(contentId, "원본 " + contentId, "KOGL_TYPE_3", 0, 0, 2));
            require(Pattern.compile("저작권 유형.*일부 TourAPI 추가이미지.*목록 썸네일").matcher(last().message).find(),
                    "Photo warnings differ: " + last().message);
        }
    }

    /** 축제, 언어별 번역, 사진으로 늘어나는 행. */
    private static TreeMap<String, Integer> rows(int festivals, int languages, int images) {
        var rows = new TreeMap<String, Integer>(Map.of("+travel_info", festivals, "+travel_info_translations", festivals * languages,
                "+info_periods", festivals, "+festival_info", festivals, "+festival_info_translations", festivals * languages,
                "+info_images", festivals * images));
        rows.values().removeIf(count -> count == 0);
        return rows;
    }

    private static String image(String contentId, String title, String license, int main, int thumbnail, int order) {
        return String.join("|", "KTO_TOURAPI", "한국관광공사", contentId, title, license, "" + main, "" + thumbnail, "" + order);
    }

    /** 등록 한 번이 한 트랜잭션으로 커밋되고, 늘어난 행·파일과 출처가 기대와 정확히 같은지 확인한다. */
    private void saved(Action action, String name, String origin, TreeMap<String, Integer> rows, String... images) throws Exception {
        State before = state();
        request(action).committed("ok");
        requireRows(before, rows);
        requireFiles(before, images.length);
        requireStored(name, origin, images);
    }

    private void requireStored(String name, String origin, String... images) {
        long id = registeredId(name);
        require(origin.equals(jdbc.queryForObject(
                "SELECT CONCAT(source_type, '|', COALESCE(external_content_id, 'null'), '|', event_year) FROM festival_info WHERE info_id = ?",
                String.class, id)), "Festival origin differs");
        var stored = jdbc.queryForList("""
                SELECT CONCAT_WS('|', source_type, source_name, external_content_id, source_title, license_type,
                    is_main + 0, is_thumbnail + 0, order_index)
                FROM info_images WHERE info_id = ? AND license_checked_at IS NOT NULL ORDER BY order_index
                """, String.class, id);
        require(stored.equals(List.of(images)), "Stored photos differ: " + stored);
    }

    private long registeredId(String name) {
        return number("SELECT id FROM travel_info WHERE title = ?", name);
    }

    /** 저장 전에 거절한 요청은 행도 파일도 남기지 않는다. 기준본은 트랜잭션을 열었다가 되돌리고 적용본은 열지 않는다. */
    private void reject() throws Exception {
        String known = contentId();
        String listed = contentId();
        String token = preview(listed, "MAIN");
        occurrence(known);
        occurrence(listed);
        String down = contentId();
        providers.put(down, Provider.DOWN);
        String unusable = contentId();
        providers.put(unusable, Provider.NO_POSTER);
        String poster = preview(unusable, "DETAIL:s1");
        State before = state();
        rejected(before, "refused-DUPLICATE", List.of(), () -> rest(app, name(), known, "MAIN", YEAR));
        // 화면은 거절한 뒤 분류 목록을 별도의 조회 트랜잭션으로 다시 읽는다.
        rejected(before, "errors-ktoFestivalContentId", List.of(COMMITTED), () -> form(name(), known, "MAIN"));
        rejected(before, "refused-INPUT", List.of(), () -> rest(app, name(), contentId(), "DETAIL:other", YEAR));
        rejected(before, "refused-UPSTREAM", List.of(), () -> rest(app, name(), down, null, YEAR));
        rejected(before, "FAILED", List.of(), () -> bulk(poster));
        // 등록 직전의 확인에서 걸러진 일괄등록 항목은 전후 모두 트랜잭션을 열지 않는다.
        Trace skipped = request(() -> bulk(token));
        require(skipped.outcome.equals("DUPLICATE") && skipped.completions.isEmpty() && state().equals(before),
                "A registered item was not skipped: " + skipped.summary());
    }

    private void rejected(State before, String outcome, List<Integer> later, Action action) throws IOException {
        Trace trace = request(action);
        var expected = new ArrayList<Integer>();
        if (!candidate) expected.add(ROLLED_BACK);
        expected.addAll(later);
        require(trace.outcome.equals(outcome) && trace.completions.equals(expected) && state().equals(before),
                "Request was not refused cleanly: " + trace.summary() + " " + trace.completions);
    }

    /** 어느 단계에서 실패해도 축제까지 모두 되돌아가고, 같은 요청을 다시 보내면 저장된다. */
    private void providerRollback() throws Exception {
        String name = name();
        String contentId = contentId();
        rollback(name, List.of("ARTICLE", "TRANSLATION", "PERIOD", "FESTIVAL", "DETAIL", "IMAGE"),
                () -> rest(app, name, contentId, "MAIN", YEAR), 2);
    }

    private void manualRollback() throws Exception {
        String name = name();
        rollback(name, List.of("DETAIL"), () -> direct(name), 0);
    }

    private void rollback(String name, List<String> faults, Action action, int images) throws Exception {
        State before = state();
        for (String fault : faults) {
            Trace trace = failing(fault, name, action);
            require(trace.outcome.equals("sql-1644") && trace.finished(ROLLED_BACK), "Injected failure differs: " + trace.summary());
            require(state().equals(before), "Rolled back registration left rows or files: " + fault);
        }
        // 모두 저장한 뒤 커밋만 실패하는 경우. 커밋 직전에는 새 파일이 모두 있어야 한다.
        Trace refused = request(action, () -> {
            requireFiles(before, images);
            throw new IllegalStateException("commit refused");
        });
        require(refused.outcome.equals("IllegalStateException") && refused.finished(ROLLED_BACK) && state().equals(before),
                "Failure at commit left rows or files: " + refused.summary());

        request(action).committed("ok");
        requireRows(before, rows(1, 2, images));
        requireFiles(before, images);
    }

    private Trace failing(String fault, String target, Action action) {
        jdbc.update("UPDATE i3_fixture_fault SET fault = ?, target = ? WHERE id = 1", fault, target);
        try {
            return request(action);
        } finally {
            jdbc.update("UPDATE i3_fixture_fault SET fault = NULL, target = NULL WHERE id = 1");
        }
    }

    /** 가운데 항목만 실패하면 그 항목의 행과 파일만 사라지고, 같은 선택을 다시 보내면 빠진 항목만 저장된다. */
    private void bulkPartial() throws Exception {
        String[] ids = {contentId(), contentId(), contentId()};
        String[] tokens = new String[ids.length];
        for (int index = 0; index < ids.length; index++) tokens[index] = preview(ids[index], "MAIN");
        State before = state();
        Trace first = failing("IMAGE", "원본 " + ids[1], () -> bulk(tokens));
        require(first.outcome.equals("SUCCESS,FAILED,SUCCESS") && first.finished(COMMITTED, ROLLED_BACK, COMMITTED),
                "Partial failure differs: " + first.summary());
        requireRows(before, rows(2, 1, 2));
        requireFiles(before, 4);

        Trace again = request(() -> bulk(tokens));
        require(again.outcome.equals("DUPLICATE,SUCCESS,DUPLICATE") && again.finished(COMMITTED), "Retry differs: " + again.summary());
        requireRows(before, rows(3, 1, 2));
        requireFiles(before, 6);
    }

    /** 확인을 마친 뒤 사진을 받는 동안 상황이 바뀌어도 유일 키와 외래 키가 저장을 막는다. */
    private void changedMeanwhile() throws Exception {
        String contentId = contentId();
        State before = state();
        onDownload.set(() -> occurrence(contentId));
        Trace saved = request(() -> rest(app, name(), contentId, "MAIN", YEAR));
        require(onDownload.get() == null && saved.outcome.equals("refused-DUPLICATE") && saved.finished(ROLLED_BACK),
                "The unique key did not refuse the registration: " + saved.summary());
        requireRows(before, new TreeMap<>(Map.of("+travel_info", 1, "+festival_info", 1)));
        requireFiles(before, 0);

        jdbc.update("INSERT INTO info_categories (name, content_type) VALUES ('사라질 분류', 'FESTIVAL')");
        long category = number("SELECT LAST_INSERT_ID()");
        State next = state();
        onDownload.set(() -> jdbc.update("DELETE FROM info_categories WHERE id = ?", category));
        Trace removed = request(() -> rest(app, name(), contentId(), "MAIN", YEAR, category));
        require(onDownload.get() == null && removed.outcome.equals("sql-1452") && removed.finished(ROLLED_BACK),
                "The foreign key did not refuse the registration: " + removed.summary());
        requireRows(next, new TreeMap<>(Map.of("-info_categories", 1)));
        requireFiles(next, 0);
    }

    /** 두 요청이 모두 중복 확인을 통과해도 유일 키에서 뒤 요청이 막히고, 그 요청의 파일만 지워진다. */
    private void sameYearRace() throws Exception {
        String single = contentId();
        State before = state();
        List<Trace> rest = race(() -> rest(app, name(), single, "MAIN", YEAR), () -> rest(app, name(), single, "DETAIL:s1", YEAR),
                OCCURRENCE_KEY);
        rest.get(0).committed("ok");
        require(rest.get(1).outcome.equals("refused-DUPLICATE") && rest.get(1).finished(ROLLED_BACK),
                "The same occurrence was saved twice: " + rest.get(1).summary());
        requireRows(before, rows(1, 2, 2));
        requireFiles(before, 2);

        String item = contentId();
        String token = preview(item, "MAIN");
        State next = state();
        List<Trace> bulk = race(() -> rest(app, name(), item, "MAIN", YEAR), () -> bulk(token), OCCURRENCE_KEY);
        bulk.get(0).committed("ok");
        require(bulk.get(1).outcome.equals("DUPLICATE") && bulk.get(1).finished(ROLLED_BACK),
                "The same occurrence was saved twice by a bulk job: " + bulk.get(1).summary());
        requireRows(next, rows(1, 2, 2));
        requireFiles(next, 2);
    }

    private void otherYearRace() throws Exception {
        String contentId = contentId();
        State before = state();
        for (Trace trace : race(() -> rest(app, name(), contentId, "MAIN", YEAR), () -> rest(app, name(), contentId, "MAIN", YEAR + 1),
                null)) trace.committed("ok");
        requireRows(before, rows(2, 2, 2));
        requireFiles(before, 4);
    }

    /** 사진 파일의 삭제 계약을 바꿨으므로 수정·상세·삭제의 결과와 SQL이 그대로인지 확인한다. */
    private void editDelete() throws Exception {
        State empty = state();
        String name = name();
        String contentId = contentId();
        rest(app, name, contentId, "MAIN", YEAR);
        long id = registeredId(name);
        State stored = state();
        requireFiles(empty, 2);

        var admin = app.context.getBean(FestivalAdminService.class);
        request(() -> {
            var data = admin.getEditData(id);
            message(json.writeValueAsString(data.form()) + " " + data.images().size() + " " + data.ktoContentId());
            return "ok";
        }).committed("ok");
        require(state().equals(stored), "Reading a festival changed it");

        var form = admin.getEditData(id).form();
        long poster = number("SELECT id FROM info_images WHERE info_id = ? AND order_index = 2", id);
        form.setThumbnailImageId(poster);
        form.setStartDate(LocalDate.of(YEAR, 11, 1));
        form.setEndDate(LocalDate.of(YEAR, 11, 2));
        request(() -> {
            admin.update(id, form);
            return "ok";
        }).committed("ok");
        require(number("SELECT id FROM info_images WHERE info_id = ? AND is_thumbnail = 1", id) == poster, "The thumbnail did not change");
        requireFiles(empty, 2);

        request(() -> {
            var info = app.context.getBean(FestivalDetailService.class).getPublicDetail(id).getTravelInfo();
            message(info.getId() + " " + info.getTitle());
            return "ok";
        }).committed("ok");

        State edited = state();
        Trace refused = failing("DELETE", name, () -> delete(admin, id));
        require(refused.outcome.equals("sql-1644") && refused.finished(ROLLED_BACK) && state().equals(edited),
                "A failed delete changed rows or files: " + refused.summary());
        // 커밋 직전까지는 파일이 남아 있어야 한다.
        request(() -> delete(admin, id), () -> requireFiles(empty, 2)).committed("ok");
        require(state().equals(empty), "The deleted festival left rows or files");
    }

    private static Object delete(FestivalAdminService admin, long id) {
        admin.delete(id);
        return "ok";
    }

    /**
     * 커넥션이 하나뿐일 때 사진을 받는 도중 다른 DB 요청이 처리되는지 본다.
     * 기준본은 등록 트랜잭션이 커넥션을 쥐고 있어 기다리고, 적용본은 다운로드가 끝나기 전에 응답한다.
     */
    private void singleConnection() throws Exception {
        String contentId = contentId();
        String name = name();
        State before = state();
        var downloading = new CountDownLatch(1);
        var allow = new CountDownLatch(1);
        try (App limited = new App(1, 20_000)) {
            onDownload.set(() -> {
                downloading.countDown();
                await(allow, "allow download");
            });
            Trace registration = new Trace(null);
            Trace other = new Trace(null);
            traces.add(registration);
            traces.add(other);
            Future<?> lead = workers.submit(() -> execute(registration, () -> rest(limited, name, contentId, "MAIN", YEAR)));
            Future<?> tail;
            boolean waited;
            try {
                await(downloading, "download started");
                tail = workers.submit(() -> execute(other, () -> {
                    limited.context.getBean(InfoCategoryService.class).getAll();
                    return "ok";
                }));
                waited = waitsForConnection(limited.pool, tail);
            } finally {
                allow.countDown();
            }
            lead.get(TIMEOUT, TimeUnit.SECONDS);
            tail.get(TIMEOUT, TimeUnit.SECONDS);
            System.out.println("I3_OBSERVED single-connection other=" + (waited ? "waited" : "served"));
            registration.committed("ok");
            other.committed("ok");
            require(waited != candidate, "Unexpected connection use while downloading: waited=" + waited);
        }
        requireRows(before, rows(1, 2, 2));
        requireFiles(before, 2);
    }

    /** 커넥션을 얻으려면 잠깐은 대기자로 잡히므로, 하나뿐인 커넥션이 쓰이는 채로 1초 넘게 기다릴 때만 대기로 본다. */
    private static boolean waitsForConnection(HikariDataSource pool, Future<?> request) throws InterruptedException {
        int waiting = 0;
        for (int attempt = 0; attempt < 200; attempt++) {
            if (request.isDone()) return false;
            var state = pool.getHikariPoolMXBean();
            waiting = state.getThreadsAwaitingConnection() == 1 && state.getActiveConnections() == 1 ? waiting + 1 : 0;
            if (waiting > 25) return true;
            Thread.sleep(40);
        }
        throw new AssertionError("The other request neither finished nor waited for the connection");
    }

    /**
     * 사진을 받는 동안 다른 곳에서 하나뿐인 커넥션을 가져가 돌려주지 않는다.
     * 적용본은 트랜잭션을 시작하지 못하므로 되돌릴 트랜잭션 없이도 받은 파일을 지워야 한다. 기준본에서는 이미
     * 등록 트랜잭션이 커넥션을 쥐고 있어 이 상황이 생기지 않는다.
     */
    private void startRefused() throws Exception {
        String contentId = contentId();
        String name = name();
        State before = state();
        var taken = new AtomicReference<Connection>();
        try (App limited = new App(1, 1_500)) {
            onDownload.set(() -> {
                try {
                    taken.set(limited.pool.getConnection());
                } catch (SQLException busy) {
                    // 기준본에서 기대하는 결과다. 아래에서 단계별로 확인한다.
                }
            });
            Trace first = request(() -> rest(limited, name, contentId, "MAIN", YEAR));
            require((taken.get() != null) == candidate, "Unexpected connection use while downloading");
            if (candidate) {
                taken.get().close();
                require(first.outcome.equals("CannotCreateTransactionException") && first.completions.isEmpty()
                        && state().equals(before), "Files or rows remained after the refused start: " + first.summary());
                request(() -> rest(limited, name, contentId, "MAIN", YEAR)).committed("ok");
            } else {
                first.committed("ok");
                Trace again = request(() -> rest(limited, name, contentId, "MAIN", YEAR));
                require(again.outcome.equals("refused-DUPLICATE") && again.finished(ROLLED_BACK), "Retry differs: " + again.summary());
            }
        }
        requireRows(before, rows(1, 2, 2));
        requireFiles(before, 2);
    }

    /** 관리자 화면의 등록. 성공하면 경고를, 거절하면 오류가 붙은 칸을 남긴다. */
    private Object form(String name, String contentId, String thumbnail) {
        var form = new FestivalCreateForm();
        form.setTitle(name);
        form.setContent("<p>소개</p>");
        form.setScope(TravelInfoScope.DOMESTIC);
        form.setCategoryId(FESTIVAL);
        form.setStartDate(LocalDate.of(YEAR, 10, 1));
        form.setEndDate(LocalDate.of(YEAR, 10, 3));
        form.setEventPlace("행사장");
        form.setKtoFestivalContentId(contentId);
        form.setKtoThumbnailImageSelection(thumbnail);
        form.getTranslations().stream().filter(slot -> "en".equals(slot.getLanguageCode())).findFirst().orElseThrow().setTitle("Festival");
        form.getFestivalInfoTranslations().stream().filter(slot -> "en".equals(slot.getLanguageCode())).findFirst().orElseThrow()
                .setEventPlace("Plaza");
        var errors = new BeanPropertyBindingResult(form, "festivalForm");
        var redirect = new RedirectAttributesModelMap();
        String view = app.form.create(form, errors, admin(), new ExtendedModelMap(), redirect);
        message(redirect.getFlashAttributes() + " " + errors.getFieldErrors().stream().map(error -> error.getDefaultMessage()).toList());
        if (!errors.hasErrors()) return view.equals("redirect:/admin/festivals") ? registered(name, null) : view;
        return "errors-" + errors.getFieldErrors().stream().map(error -> error.getField()).collect(Collectors.joining(","));
    }

    private Object rest(App target, String name, String contentId, String thumbnail, int year) throws Exception {
        return rest(target, name, contentId, thumbnail, year, FESTIVAL);
    }

    /** 관리자 REST 가져오기. 돌려준 주소의 번호와 경고를 확인한다. */
    private Object rest(App target, String name, String contentId, String thumbnail, int year, long category) throws Exception {
        var body = json.readTree(input(name, year, category));
        ((com.fasterxml.jackson.databind.node.ObjectNode) body).put("ktoFestivalContentId", contentId)
                .put("ktoThumbnailImageSelection", thumbnail);
        return created(name, call(target.rest, "importFestival", json.writeValueAsBytes(body), servletRequest(), admin()));
    }

    /** 관광공사와 관계없는 직접 입력의 REST 등록. */
    private Object direct(String name) throws Exception {
        return created(name, call(app.direct, "createFestival",
                input(name, YEAR, FESTIVAL).getBytes(StandardCharsets.UTF_8), admin()));
    }

    private static String input(String name, int year, long category) {
        return """
                {"title":"%1$s","content":"<p>소개</p>","scope":"DOMESTIC","categoryId":"%3$d","startDate":"%2$d-10-01",
                 "endDate":"%2$d-10-03","eventPlace":"행사장","address":"서울 종로구",
                 "translations":[{"languageCode":"en","title":"Festival","content":"<p>Intro</p>"}],
                 "festivalInfoTranslations":[{"languageCode":"en","eventPlace":"Plaza"}]}""".formatted(name, year, category);
    }

    private Object created(String name, Object result) {
        var response = (ResponseEntity<?>) result;
        String location = String.valueOf(response.getHeaders().getLocation());
        require(response.getStatusCode().value() == 201 && location.startsWith("/admin/api/v1/festivals/"), "Unexpected REST response");
        message(String.valueOf(response.getBody()));
        return registered(name, Long.valueOf(location.substring(location.lastIndexOf('/') + 1)));
    }

    /** 돌려준 번호가 실제로 저장된 축제인지 확인한다. 검사용 연결에서 보이므로 이미 커밋된 뒤다. */
    private Object registered(String name, Long id) {
        synchronized (jdbc) {
            long stored = registeredId(name);
            require(id == null || id == stored, "Returned id differs from the stored festival");
        }
        return "ok";
    }

    /** 일괄등록의 준비. 등록과 섞이지 않게 기록하지 않는다. */
    private String preview(String contentId, String poster) {
        var response = app.context.getBean(KtoFestivalBulkPreparationService.class)
                .preview(new KtoFestivalBulkPreviewRequest(contentId, YEAR, poster), ADMIN);
        require("READY".equals(response.status()), "Preview is not ready: " + response.errors());
        return response.token();
    }

    /** 항목별 상태를 결과로 돌려주고, 번호·이름·문구·경고는 지문에 넣어 비교한다. */
    private Object bulk(String... tokens) {
        KtoFestivalBulkJob job = app.jobs.start(new KtoFestivalBulkStartRequest(UUID.randomUUID(), List.of(tokens)), ADMIN);
        require(job.status().equals("COMPLETE") && job.processed() == tokens.length, "The bulk job did not finish");
        message(job.items().toString());
        return job.items().stream().map(KtoFestivalBulkJob.Item::status).collect(Collectors.joining(","));
    }

    private static void message(String text) {
        Trace trace = TRACE.get();
        if (trace != null) trace.message = text;
    }

    private static CustomUserDetails admin() {
        var user = new User();
        user.setId(ADMIN);
        user.setUserRole(UserRole.ADMIN);
        return new CustomUserDetails(user);
    }

    /** 가져오기 Controller는 쿼리 문자열이 없는지만 확인한다. */
    private static HttpServletRequest servletRequest() {
        return (HttpServletRequest) Proxy.newProxyInstance(I3Verification.class.getClassLoader(),
                new Class<?>[]{HttpServletRequest.class}, (self, method, arguments) -> {
                    require(method.getName().equals("getQueryString"), "Unexpected servlet call " + method.getName());
                    return null;
                });
    }

    private synchronized String name() {
        return "축제 " + (1000 + ++sequence);
    }

    private synchronized String contentId() {
        return String.valueOf(900000 + ++sequence);
    }

    /** 다른 요청이 먼저 저장한 같은 해의 개최분. */
    private void occurrence(String contentId) {
        jdbc.update("INSERT INTO travel_info (title, content, scope, content_type, category_id, user_id) VALUES (?, '', 'DOMESTIC', 'FESTIVAL', ?, ?)",
                "먼저 저장한 축제 " + contentId, FESTIVAL, ADMIN);
        jdbc.update("INSERT INTO festival_info (info_id, source_type, external_content_id, event_year) VALUES (LAST_INSERT_ID(), 'KTO_TOURAPI', ?, ?)",
                contentId, YEAR);
    }

    private static Object call(Object target, String name, Object... arguments) throws Exception {
        var method = Arrays.stream(target.getClass().getMethods())
                .filter(item -> item.getName().equals(name) && item.getParameterCount() == arguments.length)
                .findFirst().orElseThrow();
        try {
            return method.invoke(target, arguments);
        } catch (InvocationTargetException failure) {
            if (failure.getCause() instanceof Exception cause) throw cause;
            throw failure;
        }
    }

    /**
     * 앞 요청을 커밋 직전에 멈추고 뒤 요청을 시작한다.
     *
     * @param expectedLock 뒤 요청이 기다려야 하는 "테이블.인덱스". null이면 기다리지 않고 끝나야 한다.
     */
    private List<Trace> race(Action first, Action second, String expectedLock) throws Exception {
        var ready = new CountDownLatch(1);
        var allow = new CountDownLatch(1);
        Trace holder = new Trace(() -> {
            ready.countDown();
            await(allow, "allow commit");
        });
        Trace waiter = new Trace(null);
        traces.add(holder);
        traces.add(waiter);
        Future<?> lead = workers.submit(() -> execute(holder, first));
        Future<?> tail;
        try {
            await(ready, "first request at commit");
            tail = workers.submit(() -> execute(waiter, second));
            await(waiter.entered, "second request started");
            String lock = awaitedLock(holder, waiter, tail);
            require(Objects.equals(lock, expectedLock),
                    "Unexpected wait of the second request: " + lock + " instead of " + expectedLock);
        } finally {
            allow.countDown();
        }
        lead.get(TIMEOUT, TimeUnit.SECONDS);
        tail.get(TIMEOUT, TimeUnit.SECONDS);
        return List.of(holder, waiter);
    }

    /**
     * 뒤 요청이 앞 요청의 트랜잭션을 기다리면 그 잠금의 "테이블.인덱스"를, 기다리지 않고 끝나면 null을 돌려준다.
     *
     * <p>스레드 번호로는 판정하지 않는다. 앞 요청이 방금 넣은 행의 암묵적 잠금은 부딪힌 뒤 요청의 스레드가 대신
     * 명시적 잠금으로 만들어, BLOCKING_THREAD_ID가 소유자가 아닌 뒤 요청을 가리킬 수 있다.
     */
    private String awaitedLock(Trace holder, Trace waiter, Future<?> waiting) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            synchronized (jdbc) {
                List<Long> owner = transactions(holder);
                require(owner.size() == 1, "Expected one open transaction of the first request: " + owner);
                for (Long requester : transactions(waiter)) {
                    var locks = jdbc.queryForList("""
                            SELECT CONCAT(l.OBJECT_NAME, '.', l.INDEX_NAME) AS lock_name, t.PROCESSLIST_ID AS created_by
                            FROM performance_schema.data_lock_waits w
                            JOIN performance_schema.data_locks l ON l.ENGINE_LOCK_ID = w.REQUESTING_ENGINE_LOCK_ID
                            LEFT JOIN performance_schema.threads t ON t.THREAD_ID = w.BLOCKING_THREAD_ID
                            WHERE w.REQUESTING_ENGINE_TRANSACTION_ID = ? AND w.BLOCKING_ENGINE_TRANSACTION_ID = ?
                            """, requester, owner.get(0));
                    if (locks.isEmpty()) continue;
                    String name = String.valueOf(locks.get(0).get("lock_name"));
                    var creator = (Number) locks.get(0).get("created_by");
                    System.out.printf("I3_LOCK_WAIT %s owner=first created-by=%s%n", name, creator == null ? "unknown"
                            : creator.longValue() == waiter.connectionId ? "second"
                            : creator.longValue() == holder.connectionId ? "first" : "other");
                    return name;
                }
            }
            if (waiting.isDone()) return null;
            Thread.sleep(30);
        }
        synchronized (jdbc) {
            reportLocks(holder, waiter);
        }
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

    /** 대기를 확인하지 못한 채 시간이 지났을 때 다시 실행하지 않고도 원인을 가릴 수 있게 잠금 상태를 남긴다. */
    private void reportLocks(Trace holder, Trace waiter) {
        System.out.printf("I3_LOCK_TIMEOUT first=connection:%d,transactions:%s second=connection:%d,transactions:%s%n",
                holder.connectionId, transactions(holder), waiter.connectionId, transactions(waiter));
        var waits = jdbc.queryForList("""
                SELECT w.REQUESTING_ENGINE_TRANSACTION_ID AS requesting_trx, r.PROCESSLIST_ID AS requesting_connection,
                       w.BLOCKING_ENGINE_TRANSACTION_ID AS blocking_trx, b.PROCESSLIST_ID AS blocking_connection,
                       l.OBJECT_NAME AS table_name, l.INDEX_NAME AS index_name, l.LOCK_TYPE AS lock_type,
                       l.LOCK_MODE AS lock_mode, l.LOCK_STATUS AS lock_status
                FROM performance_schema.data_lock_waits w
                LEFT JOIN performance_schema.data_locks l ON l.ENGINE_LOCK_ID = w.REQUESTING_ENGINE_LOCK_ID
                LEFT JOIN performance_schema.threads r ON r.THREAD_ID = w.REQUESTING_THREAD_ID
                LEFT JOIN performance_schema.threads b ON b.THREAD_ID = w.BLOCKING_THREAD_ID
                """);
        System.out.println("I3_LOCK_TIMEOUT waits=" + waits.size());
        waits.forEach(wait -> System.out.println("I3_LOCK_TIMEOUT wait " + wait));
        jdbc.queryForList("""
                SELECT PROCESSLIST_ID AS connection, PROCESSLIST_COMMAND AS command, PROCESSLIST_TIME AS seconds,
                       PROCESSLIST_STATE AS state
                FROM performance_schema.threads WHERE PROCESSLIST_ID IN (?, ?)
                """, holder.connectionId, waiter.connectionId)
                .forEach(session -> System.out.println("I3_LOCK_TIMEOUT session " + session));
    }

    private Trace request(Action action) {
        return request(action, null);
    }

    private Trace request(Action action, Check atCommit) {
        Trace trace = new Trace(atCommit);
        traces.add(trace);
        execute(trace, action);
        return trace;
    }

    private Trace last() {
        return traces.get(traces.size() - 1);
    }

    private static void execute(Trace trace, Action action) {
        TRACE.set(trace);
        try {
            trace.outcome = String.valueOf(action.run());
        } catch (Exception failure) {
            int code = sqlCode(failure);
            // 커넥션을 얻지 못한 오류에는 실행마다 다른 대기 시간이 들어가므로 문구 대신 종류만 남긴다.
            trace.message = failure instanceof org.springframework.transaction.TransactionException ? "" : String.valueOf(failure.getMessage());
            trace.outcome = failure instanceof FestivalValidationException refused ? "refused-" + refused.reason()
                    : code != 0 ? "sql-" + code : failure.getClass().getSimpleName();
        } catch (AssertionError failure) {
            trace.outcome = "assertion: " + failure.getMessage();
        } finally {
            TRACE.remove();
        }
    }

    private static int sqlCode(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause())
            if (cause instanceof SQLException sql) return sql.getErrorCode();
        return 0;
    }

    private Path uploads() {
        return root.resolve("public");
    }

    /** 모든 표의 전체 컬럼과 저장소의 파일 내용. */
    private State state() throws IOException {
        var rows = new LinkedHashMap<String, Map<String, Object>>();
        TABLES.forEach((table, key) -> {
            for (var row : jdbc.queryForList("SELECT * FROM " + table + " ORDER BY " + key))
                rows.put(table + "#" + row.get(key), new LinkedHashMap<>(row));
        });
        return new State(rows, files());
    }

    private TreeMap<String, String> files() throws IOException {
        var found = new TreeMap<String, String>();
        if (Files.notExists(uploads())) return found;
        try (Stream<Path> walk = Files.walk(uploads())) {
            for (Path file : walk.filter(Files::isRegularFile).toList())
                found.put("/uploads/" + uploads().relativize(file).toString().replace('\\', '/'), sha256(Files.readAllBytes(file)));
        }
        return found;
    }

    /** 추가(+)·삭제(-)·변경(~)된 행의 수가 표마다 기대와 정확히 같아야 한다. */
    private void requireRows(State before, TreeMap<String, Integer> expected) throws IOException {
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
        require(changes.equals(expected), "Changed rows differ: " + changes);
    }

    /** 기존 파일은 모두 그대로이고 원본과 같은 바이트의 새 파일만 정해진 수만큼 늘어야 한다. */
    private void requireFiles(State before, int added) throws IOException {
        var current = files();
        require(current.entrySet().containsAll(before.files.entrySet()), "An existing file changed");
        current.keySet().removeAll(before.files.keySet());
        var originals = Set.of(sha256(mainPhoto), sha256(extraPhoto));
        require(current.size() == added && originals.containsAll(current.values()), "New files differ: " + current.size());
    }

    private long number(String sql, Object... args) {
        return jdbc.queryForObject(sql, Long.class, args);
    }

    private void execute(Scenario scenario) throws Exception {
        traces.clear();
        requests.clear();
        try {
            scenario.action.run();
            State state = state();
            // 모든 사진 행에 파일이 있고, 행이 없는 파일은 남지 않아야 한다.
            require(state.rows.entrySet().stream().filter(row -> row.getKey().startsWith("info_images#"))
                    .map(row -> (String) row.getValue().get("image_url")).collect(Collectors.toCollection(TreeSet::new))
                    .equals(state.files.keySet()), "Rows and files do not match");
            require(number("SELECT COUNT(*) FROM (SELECT info_id FROM info_images GROUP BY info_id"
                    + " HAVING SUM(is_main) > 1 OR SUM(is_thumbnail) > 1) repeated") == 0, "A festival has two main photos or thumbnails");
        } catch (Exception | AssertionError failure) {
            // 실패한 요청의 결과를 함께 남겨 다시 실행하지 않고도 원인을 좁힐 수 있게 한다.
            System.out.printf("I3_FAILED %s requests=%d last=%s message=%s%n", scenario.name, traces.size(),
                    traces.isEmpty() ? "-" : last().summary(), traces.isEmpty() ? "-" : last().message.lines().findFirst().orElse(""));
            throw failure;
        }
        require(traces.size() == scenario.requests, "Unexpected request count: " + traces.size());
        String order = traces.stream().map(Trace::summary).collect(Collectors.joining("|"));
        String tx = traces.stream().map(Trace::transactions).collect(Collectors.joining("|"));
        // 응답과 오류 문구, SQL 본문과 바인딩 순서, 공급자 요청은 지문으로만 비교한다. 트랜잭션 안팎은 order와 tx로 따로 비교한다.
        String detail = traces.stream().map(trace -> trace.outcome + trace.message
                + trace.steps.stream().map(step -> step.name + step.rows + step.sql).collect(Collectors.joining("\n")))
                .collect(Collectors.joining("\n")) + new ArrayList<>(requests).stream().sorted().toList();
        System.out.printf("I3_RESULT %s integrity=OK %s order=%s tx=%s data=%s sql=%s%n", scenario.name, scenario.result, order, tx,
                sha256(state().normalized().getBytes(StandardCharsets.UTF_8)), sha256(detail.getBytes(StandardCharsets.UTF_8)));
    }

    private void answer(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        requests.add(exchange.getRequestURI().toString());
        try (exchange) {
            if (path.startsWith("/KorService2/")) {
                String contentId = UriComponentsBuilder.fromUri(exchange.getRequestURI()).build().getQueryParams().getFirst("contentId");
                Provider provider = providers.getOrDefault(contentId, Provider.NORMAL);
                if (provider == Provider.DOWN) exchange.sendResponseHeaders(500, -1);
                else respond(exchange, "application/json;charset=UTF-8",
                        tourApi(path.substring("/KorService2/".length()), contentId, provider).getBytes(StandardCharsets.UTF_8));
            } else if (!path.startsWith("/cms/") || path.endsWith("/missing.jpg")) {
                exchange.sendResponseHeaders(404, -1);
            } else {
                Runnable meanwhile = onDownload.getAndSet(null);
                if (meanwhile != null) meanwhile.run();
                respond(exchange, "image/jpeg", path.endsWith("/main.jpg") ? mainPhoto : extraPhoto);
            }
        }
    }

    private static String tourApi(String operation, String contentId, Provider provider) {
        String items = switch (operation) {
            case "detailCommon2" -> """
                    {"contentid":"%1$s","contenttypeid":"15","title":"원본 %1$s","addr1":"서울 종로구","overview":"소개",
                     "firstimage":"%2$s/cms/resource/%1$s/main.jpg","cpyrhtDivCd":"%3$s",
                     "lclsSystm1":"EV","lclsSystm2":"EV01","lclsSystm3":"EV010100"}"""
                    .formatted(contentId, HOST, provider == Provider.UNUSABLE ? "Type2" : "Type1");
            case "detailIntro2" -> """
                    {"contentid":"%s","contenttypeid":"15","eventstartdate":"%2$d1001","eventenddate":"%2$d1003","eventplace":"행사장"}"""
                    .formatted(contentId, YEAR);
            default -> switch (provider) {
                case NO_POSTER -> extra(contentId, "missing", "s1", "포스터", "Type1");
                case UNUSABLE -> extra(contentId, "missing", "s1", "포스터", "Type1") + "," + extra(contentId, "extra", "s2", "", "Type3");
                default -> extra(contentId, "extra", "s1", "야간 공연", "Type3");
            };
        };
        return "{\"response\":{\"header\":{\"resultCode\":\"0000\",\"resultMsg\":\"OK\"},\"body\":{\"items\":{\"item\":[" + items + "]}}}}";
    }

    private static String extra(String contentId, String file, String serial, String name, String license) {
        return """
                {"contentid":"%1$s","imgname":"%4$s","originimgurl":"%5$s/cms/resource/%1$s/%2$s.jpg","serialnum":"%3$s","cpyrhtDivCd":"%6$s"}"""
                .formatted(contentId, file, serial, name, HOST, license);
    }

    private static void respond(HttpExchange exchange, String type, byte[] body) throws IOException {
        exchange.getResponseHeaders().add("Content-Type", type);
        exchange.sendResponseHeaders(200, body.length);
        exchange.getResponseBody().write(body);
    }

    private static byte[] jpeg(int width, int height) throws IOException {
        var bytes = new ByteArrayOutputStream();
        require(ImageIO.write(new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB), "jpg", bytes), "Unable to create a photo");
        return bytes.toByteArray();
    }

    /** Mapper 이름 대신 SQL의 종류와 대상 표로 부른다. 문장을 부르는 서비스가 바뀌어도 이름이 같다. */
    private static String label(String sql) {
        String line = sql.strip().replaceAll("\\s+", " ");
        var statement = Pattern.compile("^(?:(UPDATE) (\\w+)|(INSERT)(?: IGNORE)? INTO (\\w+)|(SELECT|DELETE)\\b.*?\\bFROM (\\w+))")
                .matcher(line);
        if (!statement.find()) return "other";
        int group = statement.group(1) != null ? 1 : statement.group(3) != null ? 3 : 5;
        String verb = statement.group(group).toLowerCase(Locale.ROOT);
        return (verb.equals("select") && line.endsWith("FOR UPDATE") ? "lock" : verb) + ":" + statement.group(group + 1);
    }

    private static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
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

    /** 관광공사가 돌려주는 자료의 상태. */
    private enum Provider { NORMAL, UNUSABLE, NO_POSTER, DOWN }

    private interface Action {
        Object run() throws Exception;
    }

    private interface Check {
        void run() throws Exception;
    }

    private record Scenario(String name, int requests, String result, Check action) {}

    private record State(Map<String, Map<String, Object>> rows, TreeMap<String, String> files) {
        /** 실행마다 달라지는 시각과 무작위 파일 이름만 바꾼 전체 데이터. 파일 이름은 사진 행의 순서로 다시 붙인다. */
        private String normalized() {
            var names = new LinkedHashMap<String, String>();
            rows.forEach((key, row) -> {
                if (key.startsWith("info_images#")) names.put((String) row.get("image_url"), "file-" + names.size());
            });
            var lines = new ArrayList<String>();
            rows.forEach((key, row) -> lines.add(key + row.entrySet().stream().map(cell -> cell.getKey() + "="
                    + (cell.getKey().equals("image_url") ? names.get(cell.getValue())
                    : cell.getValue() != null && cell.getKey().endsWith("_at") ? "set" : cell.getValue())).toList()));
            names.forEach((url, name) -> lines.add(name + "=" + files.get(url)));
            return String.join("\n", lines);
        }
    }

    private record Step(String name, String scope, String rows, String sql) {
        private String label() {
            return name + "@" + scope + (rows == null ? "" : "#" + rows);
        }
    }

    private static final class Trace implements TransactionSynchronization {
        private final Check atCommit;
        private final CountDownLatch entered = new CountDownLatch(1);
        private final List<Step> steps = new ArrayList<>();
        /** 이 요청이 연 트랜잭션들의 결과. 일괄등록은 항목마다 하나씩 남는다. */
        private final List<Integer> completions = new ArrayList<>();
        private Connection connection;
        private volatile long connectionId;
        private String outcome = "none";
        private String message = "";

        /** @param atCommit 커밋 직전마다 실행한다. 예외를 던지면 그 트랜잭션이 롤백된다. */
        private Trace(Check atCommit) {
            this.atCommit = atCommit;
        }

        /** 한 트랜잭션의 모든 SQL이 같은 연결을 쓰는지 확인하고 실제 격리 수준과 읽기 전용 여부를 돌려준다. */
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
            String isolation = switch (current.getTransactionIsolation()) {
                case Connection.TRANSACTION_READ_COMMITTED -> "rc";
                case Connection.TRANSACTION_REPEATABLE_READ -> "rr";
                default -> "other";
            };
            return TransactionSynchronizationManager.isCurrentTransactionReadOnly() ? isolation + "-ro" : isolation;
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

        private String summary() {
            return steps.stream().map(Step::label).collect(Collectors.joining(",")) + "=" + outcome;
        }

        /** 열린 순서대로 커밋(C)과 롤백(R). 하나도 열지 않았으면 "-". */
        private String transactions() {
            return completions.isEmpty() ? "-" : completions.stream()
                    .map(status -> status == COMMITTED ? "C" : status == ROLLED_BACK ? "R" : "?").collect(Collectors.joining(","));
        }

        private boolean finished(Integer... statuses) {
            return completions.equals(List.of(statuses));
        }

        /** 요청 하나가 트랜잭션 하나로 커밋되고 기대한 결과를 돌려주었는지 확인한다. */
        private void committed(String expected) {
            require(outcome.equals(expected) && finished(COMMITTED),
                    "Request did not commit once as " + expected + ": " + outcome + " " + completions + " " + message);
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
            boolean write = invocation.getMethod().getName().equals("update");
            Object result;
            try {
                result = invocation.proceed();
            } catch (Throwable failure) {
                trace.steps.add(new Step(name, scope, write ? "error" : null, sql));
                throw failure;
            }
            trace.steps.add(new Step(name, scope, write ? String.valueOf(result) : null, sql));
            return result;
        }
    }
}
