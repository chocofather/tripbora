import ch.qos.logback.classic.Level;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.tripbora.controller.admin.AdminDestinationCatalogController;
import com.tripbora.dto.DestinationForm;
import com.tripbora.dto.kto.KtoSelectedPhotoRequest;
import com.tripbora.dto.kto.KtoTourBulkImportRequest;
import com.tripbora.model.DestinationType;
import com.tripbora.model.User;
import com.tripbora.model.UserRole;
import com.tripbora.security.CustomUserDetails;
import com.tripbora.service.category.CountryCategoryService;
import com.tripbora.service.destination.DestinationSavePersistenceService;
import com.tripbora.service.kto.KtoPhotoDownloadService;
import com.tripbora.service.kto.KtoPhotoImportService;
import com.tripbora.service.kto.KtoPhotoItemFailureException;
import com.tripbora.service.kto.KtoTourBulkImportService;
import com.tripbora.service.kto.KtoTourImageImportService;
import com.tripbora.service.kto.KtoTourService;
import com.tripbora.service.kto.LocalPhotoDownloads;
import com.tripbora.service.wikidata.CommonsPhotoImportService;
import com.tripbora.service.wikidata.LocalWikimedia;
import com.tripbora.service.wikidata.WikidataApiClient;
import com.tripbora.service.wikidata.WikidataAutofillCache;
import com.tripbora.service.wikidata.WikidataDestinationService;
import com.tripbora.service.wikidata.WikidataRegistrationService;
import com.tripbora.service.wikidata.WikipediaApiClient;
import com.tripbora.service.wikidata.WikipediaDescriptionService;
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
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.dao.DataAccessException;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.client.RestClient;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.util.UriComponentsBuilder;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.math.BigDecimal;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.SQLException;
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
 * 합성 MySQL과 임시 폴더에서 여행지 등록(직접 입력·TourAPI·Wikidata·JSON·REST)과 관광공사 일괄 등록의
 * 원자성, 항목별 트랜잭션, 재시도, 파일 정리와 동시 등록을 확인한다.
 *
 * <p>실제 서비스와 Mapper를 Spring 컨텍스트로 조립하고 공급자 응답만 이 프로세스 안의 로컬 HTTP 서버로 대신한다.
 * I2-1에서 조율 서비스의 패키지가, I2-2에서 트랜잭션 진입점이 바뀌었으므로 조율 서비스는 이름으로 찾고
 * 저장은 바뀌지 않은 바깥 진입점으로만 부른다. 두 번들이 같은 러너를 쓴다.
 */
public class I2Verification {
    private static final int TIMEOUT = 25;
    private static final String CONSTRAINTS = "fk=10 check=3 unique=8 triggers=4";
    /** 비교하는 표와 행을 구분하는 키. */
    private static final Map<String, String> TABLES = tables();
    private static final String ORCHESTRATION = "DestinationSaveOrchestrationService";
    /** 같은 외부 ID의 동시 등록이 부딪혀야 하는 유일 키. */
    private static final String SOURCE_KEY = "destinations.uq_destinations_source_content";
    private static final long ADMIN = 1L;
    private static final long PARIS = 3L;
    private static final String KTO_HOST = "https://tong.visitkorea.or.kr";
    private static final String KOREAN_TEXT = "에펠탑은 파리에 있는 철탑이다.\n1889년에 세웠다.";
    private static final String ENGLISH_TEXT = "The Eiffel Tower is a tower in Paris.";
    private static final int COMMITTED = TransactionSynchronization.STATUS_COMMITTED;
    private static final int ROLLED_BACK = TransactionSynchronization.STATUS_ROLLED_BACK;
    private static final ThreadLocal<Trace> TRACE = new ThreadLocal<>();

    private final JdbcTemplate jdbc;
    private final SqlSessionTemplate session;
    private final AnnotationConfigApplicationContext context;
    private final Object orchestration;
    private final AdminDestinationCatalogController controller;
    private final ObjectMapper json = new ObjectMapper();
    private final Path root;
    private final HttpServer server;
    private final ExecutorService serverThreads = Executors.newCachedThreadPool();
    private final ExecutorService workers = Executors.newFixedThreadPool(2);
    /** 로컬 공급자 서버가 받은 요청. 병렬 요청의 순서는 정해지지 않으므로 정렬해서 비교한다. */
    private final List<String> requests = Collections.synchronizedList(new ArrayList<>());
    private final List<Trace> traces = new ArrayList<>();
    /** 다음 사진 다운로드 때 한 번 실행한다. 사전 확인과 저장 트랜잭션 사이에 끼어든 다른 요청을 흉내 낸다. */
    private final AtomicReference<Runnable> onDownload = new AtomicReference<>();
    private final byte[] photo;
    /** 일괄 등록은 같은 내용의 사진을 한 번만 쓰므로 대표와 추가 사진의 크기를 다르게 한다. */
    private final byte[] mainPhoto;
    private final byte[] extraPhoto;
    private int sequence;

    private I2Verification(String stage, String password, Path root) throws Exception {
        this.root = root;
        photo = jpeg(3, 2);
        mainPhoto = jpeg(800, 500);
        extraPhoto = jpeg(640, 400);
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(serverThreads);
        server.createContext("/", this::answer);
        server.start();

        String url = password == null ? "jdbc:tripbora-offline:"
                : "jdbc:mysql://i2-mysql:3306/tripbora_i2_fixture?sslMode=DISABLED&allowPublicKeyRetrieval=true"
                        + "&connectTimeout=5000&socketTimeout=35000&sessionVariables=innodb_lock_wait_timeout=20";
        var source = new DriverManagerDataSource(url, "tripbora_i2_runner", password);
        // 검사용 조회는 서비스의 트랜잭션과 섞이지 않게 별도 연결 하나를 쓴다.
        jdbc = new JdbcTemplate(new SingleConnectionDataSource(url, "tripbora_i2_runner", password, true));
        var config = new Configuration();
        config.setMapUnderscoreToCamelCase(true);
        var factory = new SqlSessionFactoryBean();
        factory.setDataSource(source);
        factory.setConfiguration(config);
        factory.setTypeAliasesPackage("com.tripbora.model");
        factory.setMapperLocations(new PathMatchingResourcePatternResolver().getResources("classpath:mapper/*.xml"));
        factory.setPlugins(new SqlTrace());
        session = new SqlSessionTemplate(factory.getObject());

        int place = stage.equals("baseline") ? 0 : 1;
        List<String> modules = List.of("destination", "destinationimport"); // 앞이 I2 이전, 뒤가 이후의 위치다.
        Class<?> orchestrationType = find(modules.get(place));
        require(orchestrationType != null && find(modules.get(1 - place)) == null, "Bundle does not match " + stage);
        context = context(orchestrationType, new DataSourceTransactionManager(source));
        orchestration = context.getBean(orchestrationType);
        // 등록이 쓰는 저장 서비스만 연결한다. 이 러너는 조회·수정·삭제 경로를 부르지 않는다.
        controller = new AdminDestinationCatalogController(null, null, null,
                context.getBean(DestinationSavePersistenceService.class), null, null, null, null, null, json);
    }

    private static Map<String, String> tables() {
        var tables = new LinkedHashMap<String, String>();
        for (String name : List.of("users", "categories", "country_categories", "destinations", "destination_translations",
                "attraction_info_translations", "destination_images")) tables.put(name, "id");
        tables.put("attraction_info", "destination_id");
        tables.put("destination_categories", "destination_id, category_id");
        tables.put("destination_translation_sources", "destination_translation_id");
        tables.put("destination_image_sources", "destination_image_id");
        return tables;
    }

    /** 공급자 클라이언트는 로컬 서버로 연결하고, 나머지는 생성자와 필드 주입을 따라가며 실제 구현을 등록한다. */
    private AnnotationConfigApplicationContext context(Class<?> orchestrationType, PlatformTransactionManager transactions) {
        String local = "http://127.0.0.1:" + server.getAddress().getPort();
        var downloads = LocalPhotoDownloads.commons(uploads(), local, uri -> { });
        var application = new AnnotationConfigApplicationContext();
        application.getEnvironment().getPropertySources().addFirst(new MapPropertySource("i2",
                Map.of("custom.upload-path", uploads().toString())));
        application.getBeanFactory().setConversionService(ApplicationConversionService.getSharedInstance());
        application.register(Transactions.class);
        application.registerBean("transactionManager", PlatformTransactionManager.class, () -> transactions);
        application.registerBean(KtoPhotoDownloadService.class, () -> downloads);
        application.registerBean(KtoTourService.class,
                () -> new KtoTourService(RestClient.builder(), json, "sample-key", local + "/KorService2"));
        LocalWikimedia.register(application, local, downloads, json);
        var seen = new HashSet<Class<?>>(List.of(KtoPhotoDownloadService.class, KtoTourService.class,
                WikidataApiClient.class, WikipediaApiClient.class, WikidataAutofillCache.class, CommonsPhotoImportService.class,
                WikidataDestinationService.class, WikipediaDescriptionService.class, WikidataRegistrationService.class));
        register(application, orchestrationType, seen);
        register(application, KtoTourBulkImportService.class, seen);
        register(application, CountryCategoryService.class, seen);
        application.refresh();
        return application;
    }

    private static Class<?> find(String module) {
        try {
            return Class.forName("com.tripbora.service." + module + "." + ORCHESTRATION);
        } catch (ClassNotFoundException absent) {
            return null;
        }
    }

    private void register(AnnotationConfigApplicationContext application, Class<?> type, Set<Class<?>> seen) {
        if (!type.getName().startsWith("com.tripbora.") || !seen.add(type)) return;
        if (type.isAnnotationPresent(Mapper.class)) {
            registerMapper(application, type);
            return;
        }
        require(!type.isInterface(), "Unexpected contract " + type.getName());
        application.register(type);
        Constructor<?>[] constructors = type.getDeclaredConstructors();
        Constructor<?> constructor = constructors.length == 1 ? constructors[0] : Arrays.stream(constructors)
                .filter(candidate -> candidate.isAnnotationPresent(Autowired.class) || candidate.getParameterCount() == 0)
                .findFirst().orElseThrow();
        for (Class<?> dependency : constructor.getParameterTypes()) register(application, dependency, seen);
        for (Field field : type.getDeclaredFields())
            if (field.isAnnotationPresent(Autowired.class)) register(application, field.getType(), seen);
    }

    private <T> void registerMapper(AnnotationConfigApplicationContext application, Class<T> type) {
        require(session.getConfiguration().hasMapper(type), "Mapper XML is missing: " + type.getSimpleName());
        application.registerBean(type, () -> session.getMapper(type));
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
        String password = System.getenv("I2_TEST_PASSWORD");
        require(args.length == 1 && password != null && !password.isBlank(), "Missing isolated runner credential");
        Path tmp = Path.of("/tmp");
        require(Files.getFileStore(tmp).type().equals("tmpfs") && !Files.isSymbolicLink(tmp), "Expected tmpfs");
        var runner = new I2Verification(args[0], password, Files.createTempDirectory(tmp, "i2-files-"));
        try {
            runner.run();
        } finally {
            runner.close();
        }
    }

    private void close() {
        context.close();
        workers.shutdownNow();
        server.stop(0);
        serverThreads.shutdownNow();
    }

    /** DB 없이 조립, 로컬 공급자 응답, 다운로드와 파일 정리를 확인하고 비교기와 맞춰 볼 시나리오 목록을 출력한다. */
    private static void checkBundle(String stage) throws Exception {
        Path root = Files.createTempDirectory("i2-bundle-");
        var runner = new I2Verification(stage, null, root);
        try {
            var kto = runner.context.getBean(KtoPhotoImportService.class);
            var selected = kto.preparePhotos(List.of(gallery("1", true), tourPhoto("900001")));
            require(selected.size() == 2 && runner.files().size() == 2, "KTO photos were not prepared");
            kto.cleanupPreparedPhotos(selected);
            var bulk = runner.context.getBean(KtoTourImageImportService.class).preparePhotos("900001", "장소");
            require(bulk.size() == 2 && runner.files().size() == 2, "Bulk photos were not prepared");
            kto.cleanupPreparedPhotos(bulk);

            var pages = runner.context.getBean(WikipediaDescriptionService.class).preview("Q1001").languages();
            require(pages.stream().filter(page -> "AVAILABLE".equals(page.status())).map(page -> page.revisionId()).toList()
                    .equals(List.of(101L, 102L)), "Wikipedia pages are not readable");
            var commons = runner.context.getBean(CommonsPhotoImportService.class);
            var entity = runner.context.getBean(WikidataApiClient.class).getAutofillEntities(List.of("Q1001")).get("Q1001");
            var photos = commons.prepare("Q1001", List.of(new CommonsPhotoImportService.Selection("Tour.jpg", true),
                    new CommonsPhotoImportService.Selection("View.jpg", false)), false, entity);
            require(photos.size() == 2 && runner.files().size() == 2, "Commons photos were not prepared");
            commons.cleanup(photos);
            require(runner.files().isEmpty(), "Files were not cleaned up");

            for (Scenario scenario : runner.scenarios())
                System.out.printf("I2_SCENARIO %s requests=%d %s%n", scenario.name, scenario.requests, scenario.result);
            // 실행 이미지의 JRE에도 있는 기본 모듈인지 확인한다.
            require(HttpServer.class.getClassLoader() == ClassLoader.getPlatformClassLoader(), "HTTP server is not a platform module");
            System.out.println("I2_BUNDLE_OK " + stage + " " + CONSTRAINTS);
        } finally {
            runner.close();
            try (Stream<Path> walk = Files.walk(root)) {
                for (Path path : walk.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }

    private List<Scenario> scenarios() {
        return List.of(
                new Scenario("manual-register", 3, "manual=saved import=saved rest=201", this::manualRegister),
                new Scenario("kto-register", 2, "content=linked photos=with-destination", this::ktoRegister),
                new Scenario("wikidata-register", 2, "translations=sourced photos=sourced", this::wikidataRegister),
                new Scenario("reject", 9, "transactions=0 rows=unchanged files=unchanged", this::reject),
                new Scenario("saved-meanwhile", 3, "recheck=refused rows=unchanged files=cleaned", this::savedMeanwhile),
                new Scenario("bulk-import", 2, "items=own-transaction resend=skipped", this::bulkImport),
                new Scenario("bulk-partial", 8, "steps=4 failed=rolled-back others=kept retry=missing-only", this::bulkPartial),
                new Scenario("kto-rollback", 5, "steps=4 rows=unchanged files=cleaned retry=ok", this::ktoRollback),
                new Scenario("wikidata-rollback", 6, "steps=5 rows=unchanged files=cleaned retry=ok", this::wikidataRollback),
                new Scenario("manual-rollback", 4, "steps=3 rows=unchanged files=cleaned retry=ok", this::manualRollback),
                new Scenario("rest-rollback", 4, "steps=3 rows=unchanged files=cleaned retry=ok", this::restRollback),
                new Scenario("same-id-race", 4, "first=saved second=refused files=cleaned waits=2", this::sameIdRace),
                new Scenario("other-id-race", 2, "both=saved waits=0", this::otherIdRace));
    }

    private void run() throws Exception {
        require("tripbora_i2_fixture".equals(jdbc.queryForObject("SELECT DATABASE()", String.class)), "Wrong schema");
        require(number("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND engine = 'InnoDB'")
                == TABLES.size() + 1 && number("SELECT COUNT(*) FROM i2_fixture_fault") == 1, "Unexpected fixture tables");
        // 초기화 클라이언트의 문자 집합이 어긋나면 지역 이름 대조가 엉뚱한 이유로 실패한다.
        require("서울".equals(jdbc.queryForObject("SELECT region_name FROM country_categories WHERE id = 5", String.class)),
                "Korean fixture text is damaged");
        String engine = jdbc.queryForObject("SELECT CONCAT(VERSION(),' ',@@transaction_isolation)", String.class);
        require(engine != null && engine.matches("9\\.2\\.0\\S* REPEATABLE-READ"), "Unexpected MySQL engine settings");
        System.out.println("I2_DB " + engine);
        requireConstraints();
        System.out.println("I2_CONSTRAINTS " + CONSTRAINTS);
        List<Scenario> scenarios = scenarios();
        for (Scenario scenario : scenarios) execute(scenario);
        System.out.println("I2_RUN COMPLETE " + scenarios.size());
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
            insert("destination_images", "image_url", "probe", "card_position_x", 101);
        } catch (DataAccessException refused) {
            require(sqlCode(refused) == 3819, "CHECK probe failed for another reason: " + sqlCode(refused));
            return;
        }
        throw new AssertionError("CHECK constraint is not enforced");
    }

    private void manualRegister() throws Exception {
        String manual = name();
        saved(() -> manual(manual, 2), manual, "ADMIN|null", rows(1, 0, 2, 0, 2), 2, "ADMIN_UPLOAD|1|0|null", "ADMIN_UPLOAD|0|1|null");
        String imported = name();
        saved(() -> imported(form(imported)), imported, "ADMIN|null", rows(1, 0, 0, 0, 0), 0);
        String rest = name();
        saved(() -> rest(rest, 1), rest, "ADMIN|null", rows(1, 0, 1, 0, 1), 1, "ADMIN_UPLOAD|0|0|null");
    }

    private void ktoRegister() throws Exception {
        String linked = name();
        String contentId = contentId();
        saved(() -> tour(linked, contentId, gallery("1", true), tourPhoto(contentId)), linked, "KTO_TOURAPI|" + contentId,
                rows(1, 0, 0, 2, 2), 2, "KTO_PHOTO_GALLERY|1|0|KOGL_TYPE_1", "KTO_TOURAPI|0|1|KOGL_TYPE_3");
        // contentId 없이 관광사진만 고른 등록은 관리자 직접 등록으로 남는다.
        String unlinked = name();
        saved(() -> tour(unlinked, null, gallery("2", false)), unlinked, "ADMIN|null", rows(1, 0, 0, 1, 1), 1,
                "KTO_PHOTO_GALLERY|0|0|KOGL_TYPE_1");
    }

    private void wikidataRegister() throws Exception {
        String single = name();
        String qid = qid();
        saved(() -> wikidata(single, qid, "Tour.jpg:false", "View.jpg:true"), single, "WIKIDATA|" + qid,
                rows(2, 2, 0, 2, 2), 2, "WIKIMEDIA_COMMONS|0|0|CREATIVE_COMMONS", "WIKIMEDIA_COMMONS|1|1|CREATIVE_COMMONS");
        require(jdbc.queryForList("""
                SELECT CONCAT_WS('|', t.language_code, s.wikidata_qid, s.source_revision_id, s.content_modified)
                FROM destination_translation_sources s JOIN destination_translations t ON t.id = s.destination_translation_id
                WHERE s.wikidata_qid = ? ORDER BY s.source_revision_id
                """, String.class, qid).equals(List.of("ko|" + qid + "|101|0", "en|" + qid + "|102|1")), "Wikipedia sources differ");
        String imported = name();
        String importedQid = qid();
        saved(() -> imported(wikidataForm(imported, importedQid)), imported, "WIKIDATA|" + importedQid, rows(2, 2, 0, 0, 0), 0);
    }

    /** 번역, 번역 출처, 카테고리, 사진 출처, 사진 순서로 늘어나는 행. 여행지는 언제나 한 행이다. */
    private static TreeMap<String, Integer> rows(int translations, int translationSources, int categories, int imageSources,
                                                 int images) {
        var rows = new TreeMap<String, Integer>(Map.of("+destinations", 1, "+destination_translations", translations,
                "+destination_translation_sources", translationSources, "+destination_categories", categories,
                "+destination_image_sources", imageSources, "+destination_images", images));
        rows.values().removeIf(count -> count == 0);
        return rows;
    }

    /** 등록 한 번이 한 트랜잭션으로 커밋되고, 늘어난 행·파일과 연결된 출처가 기대와 정확히 같은지 확인한다. */
    private void saved(Action action, String name, String origin, TreeMap<String, Integer> rows, int files, String... images)
            throws Exception {
        State before = state();
        request(action).committed("ok");
        requireRows(before, rows);
        requireFiles(before, files);
        long id = registeredId(name);
        require(origin.equals(jdbc.queryForObject(
                "SELECT CONCAT(source_type, '|', COALESCE(external_content_id, 'null')) FROM destinations WHERE id = ?",
                String.class, id)), "Destination origin differs");
        var stored = jdbc.queryForList("""
                SELECT CONCAT(i.source_type, '|', i.is_main + 0, '|', i.order_index, '|', COALESCE(s.license_type, 'null'))
                FROM destination_images i LEFT JOIN destination_image_sources s ON s.destination_image_id = i.id
                WHERE i.destination_id = ? ORDER BY i.order_index
                """, String.class, id);
        require(stored.equals(List.of(images)), "Stored photos differ: " + stored);
    }

    private long registeredId(String name) {
        return number("SELECT destination_id FROM destination_translations WHERE language_code = 'ko' AND name = ?", name);
    }

    /** 저장 전에 거절한 요청은 트랜잭션을 열지 않고, 먼저 받은 파일도 남기지 않는다. */
    private void reject() throws Exception {
        String qid = qid();
        String contentId = contentId();
        String known = name();
        existing("WIKIDATA", qid);
        existing("KTO_TOURAPI", contentId);
        long nearby = existing("ADMIN", null);
        insert("destination_translations", "destination_id", nearby, "language_code", "ko", "name", known);
        State before = state();
        rejected(before, "DuplicateWikidataDestinationException", () -> wikidata(name(), qid, "Tour.jpg:true"));
        rejected(before, "DuplicateDestinationException", () -> tour(name(), contentId, gallery("1", true)));
        rejected(before, "DuplicateDestinationException", () -> tour(known, contentId(), gallery("1", true)));
        rejected(before, "DuplicateDestinationException", () -> imported(form(known)));
        rejected(before, "IllegalArgumentException", () -> {
            var both = wikidataForm(name(), qid());
            both.setKtoContentId(contentId());
            return imported(both);
        });
        rejected(before, "photo-download", () -> tour(name(), contentId(), gallery("1", true), gallery("missing", false)));
        rejected(before, "CommonsPhotoDownloadException", () -> wikidata(name(), qid(), "Tour.jpg:true", "Missing.jpg:false"));
        rejected(before, "IllegalArgumentException", () -> {
            var stale = wikidataForm(name(), qid());
            stale.setWikipediaRevisionIds(Arrays.asList(100L, null, null, null, null));
            return imported(stale);
        });
        rejected(before, "DUPLICATE,FAILED", () -> bulk(contentId, "unmatched"));
    }

    private void rejected(State before, String outcome, Action action) throws IOException {
        Trace trace = request(action);
        require(trace.outcome.equals(outcome) && trace.completions.isEmpty() && state().equals(before),
                "Request was not refused cleanly: " + trace.summary());
    }

    /** 사전 확인을 통과한 뒤 다른 요청이 먼저 저장하면 저장 트랜잭션 안의 재확인이 막는다. */
    private void savedMeanwhile() throws Exception {
        String single = contentId();
        String item = contentId();
        String qid = qid();
        refusedInside("KTO_TOURAPI", single, "DuplicateTourApiDestinationException", () -> tour(name(), single, gallery("1", true)));
        refusedInside("KTO_TOURAPI", item, "DUPLICATE", () -> bulk(item));
        refusedInside("WIKIDATA", qid, "DuplicateWikidataDestinationException", () -> wikidata(name(), qid, "Tour.jpg:true"));
    }

    private void refusedInside(String source, String externalId, String outcome, Action action) throws IOException {
        State before = state();
        onDownload.set(() -> existing(source, externalId));
        Trace trace = request(action);
        require(onDownload.get() == null && trace.outcome.equals(outcome) && trace.finished(ROLLED_BACK),
                "The check inside the transaction differs: " + trace.summary());
        requireRows(before, new TreeMap<>(Map.of("+destinations", 1)));
        requireFiles(before, 0);
    }

    private void bulkImport() throws Exception {
        String[] ids = {contentId(), contentId()};
        State before = state();
        Trace first = request(() -> bulk(ids));
        require(first.outcome.equals("SUCCESS,SUCCESS") && first.finished(COMMITTED, COMMITTED),
                "Items did not commit separately: " + first.summary());
        requireRows(before, bulkRows(2));
        requireFiles(before, 4);

        State saved = state();
        Trace again = request(() -> bulk(ids));
        require(again.outcome.equals("DUPLICATE,DUPLICATE") && again.completions.isEmpty() && state().equals(saved),
                "Saved items were not skipped: " + again.summary());
    }

    private static TreeMap<String, Integer> bulkRows(int items) {
        return new TreeMap<>(Map.of("+destinations", items, "+destination_translations", items, "+attraction_info", items,
                "+attraction_info_translations", items, "+destination_images", 2 * items, "+destination_image_sources", 2 * items));
    }

    /** 가운데 항목만 실패하면 그 항목의 행과 파일만 사라지고, 같은 선택을 다시 보내면 빠진 항목만 저장된다. */
    private void bulkPartial() throws Exception {
        for (String fault : List.of("TRANSLATION", "IMAGE", "SOURCE", "COMMIT")) {
            String[] ids = {contentId(), contentId(), contentId()};
            State before = state();
            Trace trace;
            if (fault.equals("COMMIT")) {
                var commits = new AtomicInteger();
                trace = request(() -> bulk(ids), () -> {
                    if (commits.incrementAndGet() == 2) throw new IllegalStateException("commit refused");
                });
            } else {
                trace = failing(fault, "장소 " + ids[1], () -> bulk(ids));
            }
            require(trace.outcome.equals("SUCCESS,FAILED,SUCCESS") && trace.finished(COMMITTED, ROLLED_BACK, COMMITTED),
                    "Partial failure differs at " + fault + ": " + trace.summary());
            requireRows(before, bulkRows(2));
            requireFiles(before, 4);
            require(number("SELECT COUNT(*) FROM destinations WHERE external_content_id = ?", ids[1]) == 0,
                    "The failed item was saved");

            Trace again = request(() -> bulk(ids));
            require(again.outcome.equals("DUPLICATE,SUCCESS,DUPLICATE") && again.finished(COMMITTED),
                    "Retry differs at " + fault + ": " + again.summary());
            requireRows(before, bulkRows(3));
            requireFiles(before, 6);
        }
    }

    private void ktoRollback() throws Exception {
        String name = name();
        String contentId = contentId();
        rollback(name, List.of("TRANSLATION", "IMAGE", "SOURCE"),
                () -> tour(name, contentId, gallery("1", true), tourPhoto(contentId)), rows(1, 0, 0, 2, 2));
    }

    private void wikidataRollback() throws Exception {
        String name = name();
        String qid = qid();
        rollback(name, List.of("TRANSLATION", "WIKIPEDIA", "IMAGE", "SOURCE"),
                () -> wikidata(name, qid, "Tour.jpg:true", "View.jpg:false"), rows(2, 2, 0, 2, 2));
    }

    private void manualRollback() throws Exception {
        String name = name();
        rollback(name, List.of("TRANSLATION", "IMAGE"), () -> manual(name, 2), rows(1, 0, 2, 0, 2));
    }

    private void restRollback() throws Exception {
        String name = name();
        rollback(name, List.of("TRANSLATION", "IMAGE"), () -> rest(name, 2), rows(1, 0, 1, 0, 2));
    }

    /** 어느 단계에서 실패해도 여행지까지 모두 되돌아가고, 같은 요청을 다시 보내면 저장된다. 모두 사진 두 장짜리다. */
    private void rollback(String name, List<String> faults, Action action, TreeMap<String, Integer> rows) throws Exception {
        State before = state();
        for (String fault : faults) {
            Trace trace = failing(fault, name, action);
            require(trace.outcome.equals("sql-1644") && trace.finished(ROLLED_BACK), "Injected failure differs: " + trace.summary());
            require(state().equals(before), "Rolled back registration left rows or files: " + fault);
        }
        // 모두 저장한 뒤 커밋만 실패하는 경우. 커밋 직전에는 새 파일이 두 개 있어야 한다.
        Trace refused = request(action, () -> {
            requireFiles(before, 2);
            throw new IllegalStateException("commit refused");
        });
        require(refused.outcome.equals("IllegalStateException") && refused.finished(ROLLED_BACK) && state().equals(before),
                "Failure at commit left rows or files: " + refused.summary());

        request(action).committed("ok");
        requireRows(before, rows);
        requireFiles(before, 2);
    }

    private Trace failing(String fault, String target, Action action) {
        jdbc.update("UPDATE i2_fixture_fault SET fault = ?, target = ? WHERE id = 1", fault, target);
        try {
            return request(action);
        } finally {
            jdbc.update("UPDATE i2_fixture_fault SET fault = NULL, target = NULL WHERE id = 1");
        }
    }

    /** 두 요청이 모두 재확인까지 통과해도 유일 키에서 뒤 요청이 막히고, 그 요청의 파일만 지워진다. */
    private void sameIdRace() throws Exception {
        String contentId = contentId();
        State before = state();
        List<Trace> tours = race(() -> tour(name(), contentId, gallery("1", true)), () -> bulk(contentId), SOURCE_KEY);
        tours.get(0).committed("ok");
        require(tours.get(1).outcome.equals("DUPLICATE") && tours.get(1).finished(ROLLED_BACK),
                "The same content was saved twice: " + tours.get(1).summary());
        requireRows(before, rows(1, 0, 0, 1, 1));
        requireFiles(before, 1);

        String qid = qid();
        State next = state();
        List<Trace> candidates = race(() -> wikidata(name(), qid, "Tour.jpg:true"),
                () -> wikidata(name(), qid, "View.jpg:true"), SOURCE_KEY);
        candidates.get(0).committed("ok");
        require(candidates.get(1).outcome.equals("sql-1062") && candidates.get(1).finished(ROLLED_BACK),
                "The same QID was saved twice: " + candidates.get(1).summary());
        requireRows(next, rows(2, 2, 0, 1, 1));
        requireFiles(next, 1);
    }

    private void otherIdRace() throws Exception {
        State before = state();
        String first = contentId();
        String second = contentId();
        for (Trace trace : race(() -> tour(name(), first, gallery("1", false)),
                () -> tour(name(), second, gallery("2", false)), null)) trace.committed("ok");
        requireRows(before, new TreeMap<>(Map.of("+destinations", 2, "+destination_translations", 2,
                "+destination_images", 2, "+destination_image_sources", 2)));
        requireFiles(before, 2);
    }

    private Object tour(String name, String contentId, KtoSelectedPhotoRequest... photos) throws Exception {
        var form = form(name);
        form.setKtoContentId(contentId);
        return registered(name, call(orchestration, "registerDestination", form, ADMIN, List.of(photos)));
    }

    private Object wikidata(String name, String qid, String... photos) throws Exception {
        var form = wikidataForm(name, qid);
        form.setCommonsSelectedPhotosJson("{\"qid\":\"" + qid + "\",\"photos\":[" + Arrays.stream(photos)
                .map(photo -> photo.split(":"))
                .map(photo -> "{\"fileName\":\"" + photo[0] + "\",\"main\":" + photo[1] + "}")
                .collect(Collectors.joining(",")) + "]}");
        return registered(name, call(orchestration, "registerDestination", form, ADMIN, List.of()));
    }

    private Object manual(String name, int uploads) throws Exception {
        var form = form(name);
        form.setCategoryIds(new ArrayList<>(List.of(2L, 1L)));
        form.setMain(true);
        form.setImages(uploads(uploads));
        return registered(name, call(orchestration, "registerDestination", form, ADMIN, List.of()));
    }

    private Object imported(DestinationForm form) throws Exception {
        return registered(form.getTranslations().get(0).getName(),
                call(orchestration, "registerImportedDestination", form, ADMIN));
    }

    private Object rest(String name, int uploads) throws Exception {
        var user = new User();
        user.setId(ADMIN);
        user.setUserRole(UserRole.ADMIN);
        var body = json.readTree("""
                {"regionId":"3","type":"ATTRACTION","season":"SPRING","categoryIds":["2"],"mainCategoryId":"2",
                 "translations":[{"languageCode":"ko","name":"%s"}]}""".formatted(name));
        var response = (ResponseEntity<?>) call(controller, "createWithImages", body, uploads(uploads), new CustomUserDetails(user));
        String location = String.valueOf(response.getHeaders().getLocation());
        require(response.getStatusCode().value() == 201 && location.startsWith("/admin/api/v1/destinations/"),
                "Unexpected REST response");
        return registered(name, Long.valueOf(location.substring(location.lastIndexOf('/') + 1)));
    }

    /** 돌려준 번호가 실제로 저장된 여행지인지 확인한다. 검사용 연결에서 보이므로 이미 커밋된 뒤다. */
    private Object registered(String name, Object id) {
        // 경합의 앞 요청도 커밋을 마친 뒤에 돌아온다.
        require(id instanceof Long, "Registration returned no id");
        synchronized (jdbc) {
            require(id.equals(registeredId(name)), "Returned id differs from the stored destination");
        }
        return "ok";
    }

    /** 항목별 상태를 결과로 돌려주고, 번호·이름·문구는 지문에 넣어 비교한다. */
    private Object bulk(String... contentIds) {
        var response = context.getBean(KtoTourBulkImportService.class).importSelected(Arrays.stream(contentIds)
                .map(id -> new KtoTourBulkImportRequest.Item(id, "12")).toList(), ADMIN);
        TRACE.get().message = response.toString();
        return response.results().stream().map(result -> result.status().name()).collect(Collectors.joining(","));
    }

    private static DestinationForm form(String name) {
        var form = new DestinationForm();
        form.setType(DestinationType.ATTRACTION);
        form.setSeason("ALL_SEASONS");
        form.setRegionId(PARIS);
        form.setLatitude(new BigDecimal("48.8584"));
        form.setLongitude(new BigDecimal("2.2945"));
        form.getTranslations().get(0).setName(name);
        return form;
    }

    /** 한국어는 원문 그대로, 영어는 관리자가 고친 설명을 보낸다. */
    private static DestinationForm wikidataForm(String name, String qid) {
        var form = form(name);
        form.setWikidataQid(qid);
        form.setWikipediaRevisionIds(Arrays.asList(101L, 102L, null, null, null));
        form.getTranslations().get(0).setDescription(KOREAN_TEXT.replace("\n", "\r\n"));
        form.getTranslations().get(1).setName("Eiffel " + qid);
        form.getTranslations().get(1).setDescription(ENGLISH_TEXT + " Edited.");
        return form;
    }

    private MultipartFile[] uploads(int count) {
        var files = new MultipartFile[count];
        Arrays.fill(files, new Upload(photo));
        return files;
    }

    private static KtoSelectedPhotoRequest gallery(String name, boolean main) {
        return new KtoSelectedPhotoRequest("G-" + name, KTO_HOST + "/cms2/website/" + name + "/photo.jpg", "사진", "촬영자", main);
    }

    /** TourAPI 여행지의 추가 사진. 이용 유형은 상세조회로 다시 확인한다. */
    private static KtoSelectedPhotoRequest tourPhoto(String contentId) {
        return new KtoSelectedPhotoRequest(contentId, KTO_HOST + "/cms/resource/" + contentId + "/extra.jpg", "사진", "촬영자", false);
    }

    /** 위치가 같은 여행지끼리 이름으로 중복 판정되지 않게 매번 새 이름과 번호를 쓴다. */
    private synchronized String name() {
        return "등록 " + (1000 + ++sequence);
    }

    private synchronized String contentId() {
        return String.valueOf(900000 + ++sequence);
    }

    private synchronized String qid() {
        return "Q" + (5000 + ++sequence);
    }

    /** 이미 등록된 여행지. 새 등록과 같은 자리에 둔다. */
    private long existing(String source, String externalId) {
        return insert("destinations", "season", "SPRING", "user_id", ADMIN, "region_id", PARIS, "latitude", "48.8590",
                "longitude", "2.2945", "source_type", source, "external_content_id", externalId);
    }

    private static Object call(Object target, String name, Object... arguments) throws Exception {
        var method = Arrays.stream(target.getClass().getMethods())
                .filter(candidate -> candidate.getName().equals(name) && candidate.getParameterCount() == arguments.length)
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
                    System.out.printf("I2_LOCK_WAIT %s owner=first created-by=%s%n", name, creator == null ? "unknown"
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
        System.out.printf("I2_LOCK_TIMEOUT first=connection:%d,transactions:%s second=connection:%d,transactions:%s%n",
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
        System.out.println("I2_LOCK_TIMEOUT waits=" + waits.size());
        waits.forEach(wait -> System.out.println("I2_LOCK_TIMEOUT wait " + wait));
        jdbc.queryForList("""
                SELECT PROCESSLIST_ID AS connection, PROCESSLIST_COMMAND AS command, PROCESSLIST_TIME AS seconds,
                       PROCESSLIST_STATE AS state
                FROM performance_schema.threads WHERE PROCESSLIST_ID IN (?, ?)
                """, holder.connectionId, waiter.connectionId)
                .forEach(session -> System.out.println("I2_LOCK_TIMEOUT session " + session));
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

    private static void execute(Trace trace, Action action) {
        TRACE.set(trace);
        try {
            trace.outcome = String.valueOf(action.run());
        } catch (Exception failure) {
            int code = sqlCode(failure);
            trace.message = String.valueOf(failure.getMessage());
            trace.outcome = code != 0 ? "sql-" + code
                    : failure instanceof KtoPhotoItemFailureException item ? "photo-" + item.stage().code()
                    : failure.getClass().getSimpleName();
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

    /** 컬럼 이름과 값을 번갈아 받아 한 행을 넣고 자동 증가 키를 돌려준다. */
    private long insert(String table, Object... cells) {
        var columns = new ArrayList<String>();
        var values = new ArrayList<Object>();
        for (int index = 0; index < cells.length; index += 2) {
            columns.add((String) cells[index]);
            values.add(cells[index + 1]);
        }
        jdbc.update("INSERT INTO " + table + " (" + String.join(", ", columns) + ") VALUES ("
                + String.join(", ", Collections.nCopies(columns.size(), "?")) + ")", values.toArray());
        return number("SELECT LAST_INSERT_ID()");
    }

    /** 모든 표의 전체 컬럼과 저장소의 파일 내용. */
    private State state() throws IOException {
        var rows = new LinkedHashMap<String, Map<String, Object>>();
        TABLES.forEach((table, key) -> {
            for (var row : jdbc.queryForList("SELECT * FROM " + table + " ORDER BY " + key)) {
                var copy = new LinkedHashMap<>(row);
                copy.replaceAll((column, value) -> value instanceof byte[] bytes ? HexFormat.of().formatHex(bytes) : value);
                rows.put(table + "#" + Arrays.stream(key.split(", ")).map(column -> String.valueOf(copy.get(column)))
                        .collect(Collectors.joining("-")), copy);
            }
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
        var originals = Set.of(sha256(photo), sha256(mainPhoto), sha256(extraPhoto));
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
            require(state.rows.entrySet().stream().filter(row -> row.getKey().startsWith("destination_images#"))
                    .map(row -> (String) row.getValue().get("image_url")).collect(Collectors.toCollection(TreeSet::new))
                    .equals(state.files.keySet()), "Rows and files do not match");
            require(number("SELECT COUNT(*) FROM (SELECT destination_id FROM destination_images WHERE is_main = 1"
                    + " GROUP BY destination_id HAVING COUNT(*) > 1) repeated") == 0, "A destination has two main photos");
        } catch (Exception | AssertionError failure) {
            // 실패한 요청의 결과를 함께 남겨 다시 실행하지 않고도 원인을 좁힐 수 있게 한다.
            Trace last = traces.isEmpty() ? null : traces.get(traces.size() - 1);
            System.out.printf("I2_FAILED %s requests=%d last=%s message=%s%n", scenario.name, traces.size(),
                    last == null ? "-" : last.summary(), last == null ? "-" : last.message.lines().findFirst().orElse(""));
            throw failure;
        }
        require(traces.size() == scenario.requests, "Unexpected request count: " + traces.size());
        String order = traces.stream().map(Trace::summary).collect(Collectors.joining("|"));
        // 커밋·롤백 결과, 응답과 오류 문구, SQL 본문과 바인딩 순서, 공급자 요청은 지문으로만 비교한다.
        String detail = traces.stream().map(trace -> trace.outcome + trace.message + trace.completions
                + trace.steps.stream().map(step -> step.label() + step.sql).collect(Collectors.joining("\n")))
                .collect(Collectors.joining("\n")) + new ArrayList<>(requests).stream().sorted().toList();
        System.out.printf("I2_RESULT %s integrity=OK %s order=%s data=%s sql=%s%n", scenario.name, scenario.result, order,
                sha256(state().normalized().getBytes(StandardCharsets.UTF_8)), sha256(detail.getBytes(StandardCharsets.UTF_8)));
    }

    private void answer(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        requests.add(exchange.getRequestURI().toString());
        try (exchange) {
            var query = UriComponentsBuilder.fromUri(exchange.getRequestURI()).build().getQueryParams().toSingleValueMap()
                    .entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey,
                            entry -> URLDecoder.decode(String.valueOf(entry.getValue()), StandardCharsets.UTF_8)));
            if (path.startsWith("/wikidata")) json(exchange, wikidata(query.get("ids")));
            else if (path.startsWith("/pedia")) json(exchange, wikipedia(path.split("/")[2], query.get("titles")));
            else if (path.startsWith("/commons")) json(exchange, commons(query));
            else if (path.startsWith("/KorService2")) json(exchange, tourApi(path, query.get("contentId")));
            else if (path.toLowerCase(Locale.ROOT).contains("missing")) exchange.sendResponseHeaders(404, -1);
            else {
                Runnable meanwhile = onDownload.getAndSet(null);
                if (meanwhile != null) meanwhile.run();
                respond(exchange, "image/jpeg", path.endsWith("/main.jpg") ? mainPhoto
                        : path.endsWith("/extra.jpg") ? extraPhoto : photo);
            }
        }
    }

    private static String tourApi(String path, String contentId) {
        String photo = "\":\"" + KTO_HOST + "/cms/resource/" + contentId;
        String item = path.endsWith("/detailCommon2") ? """
                {"title":"장소 %s","addr1":"%s 종로구","mapx":"126.991","mapy":"37.579","overview":"설명",
                 "firstimage%s/main.jpg","cpyrhtDivCd":"Type1"}"""
                .formatted(contentId, contentId.equals("unmatched") ? "알수없는곳" : "서울특별시", photo)
                : path.endsWith("/detailImage2") ? "{\"originimgurl" + photo + "/extra.jpg\",\"cpyrhtDivCd\":\"Type3\"}"
                : "{\"usetime\":\"09:00~18:00\"}";
        return "{\"response\":{\"header\":{\"resultCode\":\"0000\",\"resultMsg\":\"OK\"},\"body\":{\"items\":{\"item\":["
                + item + "]}}}}";
    }

    /** 문서 이름에 QID를 넣어 Wikipedia 응답이 같은 QID를 돌려줄 수 있게 한다. */
    private static String wikidata(String id) {
        if (id.equals("Q142"))
            return "{\"entities\":{\"Q142\":{\"id\":\"Q142\",\"labels\":{\"ko\":{\"language\":\"ko\",\"value\":\"프랑스\"}}}}}";
        return """
                {"entities":{"%1$s":{"id":"%1$s","claims":{
                  "P17":[{"mainsnak":{"datavalue":{"value":{"id":"Q142"}}}}],
                  "P18":[{"mainsnak":{"datavalue":{"value":"Tour.jpg"}}}],
                  "P373":[{"mainsnak":{"datavalue":{"value":"Eiffel Tower"}}}],
                  "P625":[{"mainsnak":{"datavalue":{"value":{"latitude":48.8584,"longitude":2.2945}}}}]},
                 "sitelinks":{"kowiki":{"title":"Page %1$s"},"enwiki":{"title":"Page %1$s"}}}}}""".formatted(id);
    }

    private static String wikipedia(String language, String title) {
        boolean korean = language.equals("ko");
        return """
                {"query":{"pages":[{"title":"%1$s","pagelanguage":"%2$s","extract":"%3$s","lastrevid":%4$d,
                  "fullurl":"https://%2$s.wikipedia.org/wiki/%5$s","pageprops":{"wikibase_item":"%6$s"}}],
                 "rightsinfo":{"text":"CC BY-SA 4.0","url":"https://creativecommons.org/licenses/by-sa/4.0/"}}}"""
                .formatted(title, language, (korean ? KOREAN_TEXT : ENGLISH_TEXT).replace("\n", "\\n"), korean ? 101 : 102,
                        title.replace(' ', '_'), title.substring("Page ".length()));
    }

    private static String commons(Map<String, String> query) {
        if (query.containsKey("list")) return "{\"query\":{\"categorymembers\":["
                + Stream.of("View.jpg", "Missing.jpg").map(name -> "{\"ns\":6,\"title\":\"File:" + name + "\"}")
                .collect(Collectors.joining(",")) + "]}}";
        return "{\"query\":{\"pages\":[" + Arrays.stream(query.get("titles").split("\\|"))
                .map(title -> page(title.substring("File:".length()))).collect(Collectors.joining(",")) + "]}}";
    }

    private static String page(String name) {
        return """
                {"title":"File:%1$s","pageid":%2$d,"lastrevid":9001,"imageinfo":[{"mime":"image/jpeg","width":3000,"height":2000,
                 "thumburl":"https://thumb.wikimedia.org/wikipedia/commons/thumb/a/a8/%1$s/1920px-%1$s",
                 "url":"https://upload.wikimedia.org/wikipedia/commons/a/a8/%1$s",
                 "descriptionurl":"https://commons.wikimedia.org/wiki/File:%1$s","extmetadata":{
                 "Artist":{"value":"Artist"},"License":{"value":"cc-by-4.0"},"LicenseShortName":{"value":"CC BY 4.0"},
                 "LicenseUrl":{"value":"https://creativecommons.org/licenses/by/4.0"},"AttributionRequired":{"value":"true"}}}]}"""
                .formatted(name, 1000 + name.length());
    }

    private static void json(HttpExchange exchange, String body) throws IOException {
        respond(exchange, "application/json;charset=UTF-8", body.getBytes(StandardCharsets.UTF_8));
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

    private interface Action {
        Object run() throws Exception;
    }

    private interface Check {
        void run() throws Exception;
    }

    private interface Script {
        void run() throws Exception;
    }

    private record Scenario(String name, int requests, String result, Script action) {}

    /** 관리자가 직접 올린 사진. 서버가 실제 바이트를 다시 검사한다. */
    private record Upload(byte[] content) implements MultipartFile {
        @Override public String getName() { return "images"; }
        @Override public String getOriginalFilename() { return "photo.jpg"; }
        @Override public String getContentType() { return "image/jpeg"; }
        @Override public boolean isEmpty() { return content.length == 0; }
        @Override public long getSize() { return content.length; }
        @Override public byte[] getBytes() { return content; }
        @Override public InputStream getInputStream() { return new ByteArrayInputStream(content); }
        @Override public void transferTo(File target) throws IOException { Files.write(target.toPath(), content); }
    }

    private record State(Map<String, Map<String, Object>> rows, TreeMap<String, String> files) {
        /** 실행마다 달라지는 시각과 무작위 파일 이름만 바꾼 전체 데이터. 파일 이름은 사진 행의 순서로 다시 붙인다. */
        private String normalized() {
            var names = new LinkedHashMap<String, String>();
            rows.forEach((key, row) -> {
                if (key.startsWith("destination_images#")) names.put((String) row.get("image_url"), "file-" + names.size());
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
        /** 이 요청이 연 트랜잭션들의 결과. 일괄 등록은 항목마다 하나씩 남는다. */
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
