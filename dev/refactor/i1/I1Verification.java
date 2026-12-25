import ch.qos.logback.classic.Level;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.tripbora.dto.kto.KtoSelectedPhotoRequest;
import com.tripbora.service.category.CountryCategoryService;
import com.tripbora.service.destination.DestinationSavePersistenceService;
import com.tripbora.service.kto.KtoPhotoDownloadService;
import com.tripbora.service.kto.KtoPhotoImportService;
import com.tripbora.service.kto.KtoPhotoItemFailureException;
import com.tripbora.service.kto.KtoTourService;
import com.tripbora.service.kto.LocalPhotoDownloads;
import com.tripbora.service.pixabay.PixabayApiClient;
import com.tripbora.service.pixabay.PixabayImageSearchService;
import com.tripbora.service.pixabay.PixabayPhotoException;
import com.tripbora.service.wikidata.CommonsApiClient;
import com.tripbora.service.wikidata.CommonsPhotoImportService;
import com.tripbora.service.wikidata.CommonsPhotoPreviewService;
import com.tripbora.service.wikidata.ExternalApiRateLimiter;
import com.tripbora.service.wikidata.WikidataApiClient;
import com.tripbora.service.wikidata.WikidataAutofillCache;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriComponentsBuilder;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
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
import java.time.Clock;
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
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * 합성 MySQL과 임시 폴더에서 관광공사·Commons·Pixabay 사진 추가의 저장, 롤백, 파일 정리와 경합을 확인한다.
 *
 * <p>실제 서비스와 Mapper를 Spring 컨텍스트로 조립하고 공급자 응답만 이 프로세스 안의 로컬 HTTP 서버로 대신한다.
 * I1에서 서비스의 패키지와 준비 타입이 바뀌었으므로 옮긴 서비스는 이름으로 찾아 부른다. 두 번들이 같은 러너를 쓴다.
 */
public class I1Verification {
    private static final int TIMEOUT = 25;
    private static final String CONSTRAINTS = "fk=4 check=2 unique=4 triggers=2";
    private static final List<String> TABLES = List.of("users", "country_categories", "destinations", "destination_images",
            "destination_image_sources");
    /** 옮긴 서비스의 위치. 앞이 I1 이전, 뒤가 이후다. */
    private static final Map<String, List<String>> MOVED = Map.of(
            "DestinationKtoImageManagementService", List.of("destination", "kto"),
            "DestinationCommonsImageManagementService", List.of("destination", "wikidata"),
            "DestinationPixabayImageManagementService", List.of("destination", "pixabay"));
    private static final long PARIS = 3L;
    private static final long NO_DESTINATION = 987_654_321L;
    private static final String KTO_HOST = "https://tong.visitkorea.or.kr";
    private static final ThreadLocal<Trace> TRACE = new ThreadLocal<>();

    private final JdbcTemplate jdbc;
    private final SqlSessionTemplate session;
    private final AnnotationConfigApplicationContext context;
    private final Path root;
    private final HttpServer server;
    private final ExecutorService serverThreads = Executors.newCachedThreadPool();
    private final ExecutorService workers = Executors.newFixedThreadPool(2);
    /** 로컬 공급자 서버가 받은 요청. 병렬 요청의 순서는 정해지지 않으므로 정렬해서 비교한다. */
    private final List<String> requests = Collections.synchronizedList(new ArrayList<>());
    private final List<Trace> traces = new ArrayList<>();
    private final byte[] photo;
    private int sequence;

    private I1Verification(String stage, String password, Path root) throws Exception {
        this.root = root;
        var bytes = new ByteArrayOutputStream();
        require(ImageIO.write(new BufferedImage(3, 2, BufferedImage.TYPE_INT_RGB), "jpg", bytes), "Unable to create a photo");
        photo = bytes.toByteArray();
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(serverThreads);
        server.createContext("/", this::answer);
        server.start();

        String url = password == null ? "jdbc:tripbora-offline:"
                : "jdbc:mysql://i1-mysql:3306/tripbora_i1_fixture?sslMode=DISABLED&allowPublicKeyRetrieval=true"
                        + "&connectTimeout=5000&socketTimeout=35000&sessionVariables=innodb_lock_wait_timeout=20";
        var source = new DriverManagerDataSource(url, "tripbora_i1_runner", password);
        // 검사용 조회는 서비스의 트랜잭션과 섞이지 않게 별도 연결 하나를 쓴다.
        jdbc = new JdbcTemplate(new SingleConnectionDataSource(url, "tripbora_i1_runner", password, true));
        var config = new Configuration();
        config.setMapUnderscoreToCamelCase(true);
        var factory = new SqlSessionFactoryBean();
        factory.setDataSource(source);
        factory.setConfiguration(config);
        factory.setTypeAliasesPackage("com.tripbora.model");
        factory.setMapperLocations(new PathMatchingResourcePatternResolver().getResources("classpath:mapper/*.xml"));
        factory.setPlugins(new SqlTrace());
        session = new SqlSessionTemplate(factory.getObject());
        context = context(stage, new DataSourceTransactionManager(source));
    }

    /** 공급자 클라이언트는 로컬 서버로 연결하고, 나머지는 생성자와 필드 주입을 따라가며 실제 구현을 등록한다. */
    private AnnotationConfigApplicationContext context(String stage, PlatformTransactionManager transactions) throws Exception {
        String local = "http://127.0.0.1:" + server.getAddress().getPort();
        var json = new ObjectMapper();
        var limiter = new ExternalApiRateLimiter();
        var downloads = LocalPhotoDownloads.pixabay(uploads(), local, uri -> { });
        var wikidata = create(WikidataApiClient.class, RestClient.create(local + "/wikidata"), limiter);
        var commons = create(CommonsApiClient.class, RestClient.create(local + "/commons"), json, limiter);
        var tour = create(KtoTourService.class, RestClient.builder(), json, "sample-key", local + "/KorService2");
        var pixabay = create(PixabayApiClient.class, RestClient.create(local + "/pixabay"), json, "sample-key", Clock.systemUTC());
        var preview = create(CommonsPhotoPreviewService.class, wikidata, commons, create(WikidataAutofillCache.class, wikidata));

        var application = new AnnotationConfigApplicationContext();
        application.getEnvironment().getPropertySources().addFirst(new MapPropertySource("i1",
                Map.of("custom.upload-path", uploads().toString())));
        application.getBeanFactory().setConversionService(ApplicationConversionService.getSharedInstance());
        application.register(Transactions.class);
        application.registerBean("transactionManager", PlatformTransactionManager.class, () -> transactions);
        application.registerBean(KtoPhotoDownloadService.class, () -> downloads);
        application.registerBean(KtoPhotoImportService.class, () -> new KtoPhotoImportService(downloads, tour));
        application.registerBean(CommonsPhotoImportService.class,
                () -> new CommonsPhotoImportService(preview, commons, downloads, json, limiter));
        application.registerBean(PixabayImageSearchService.class, () -> new PixabayImageSearchService(pixabay));
        var seen = new HashSet<Class<?>>(List.of(KtoPhotoDownloadService.class, KtoPhotoImportService.class,
                CommonsPhotoImportService.class, PixabayImageSearchService.class));
        for (var moved : MOVED.entrySet()) {
            int place = stage.equals("baseline") ? 0 : 1;
            require(find(moved.getValue().get(1 - place), moved.getKey()) == null, "Bundle does not match " + stage);
            Class<?> type = find(moved.getValue().get(place), moved.getKey());
            require(type != null, "Bundle does not match " + stage + ": " + moved.getKey());
            register(application, type, seen);
        }
        register(application, DestinationSavePersistenceService.class, seen);
        register(application, CountryCategoryService.class, seen);
        application.refresh();
        return application;
    }

    private static Class<?> find(String module, String name) {
        try {
            return Class.forName("com.tripbora.service." + module + "." + name);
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
                .filter(candidate -> candidate.isAnnotationPresent(Autowired.class)).findFirst().orElseThrow();
        for (Class<?> dependency : constructor.getParameterTypes()) register(application, dependency, seen);
        for (Field field : type.getDeclaredFields())
            if (field.isAnnotationPresent(Autowired.class)) register(application, field.getType(), seen);
    }

    private <T> void registerMapper(AnnotationConfigApplicationContext application, Class<T> type) {
        require(session.getConfiguration().hasMapper(type), "Mapper XML is missing: " + type.getSimpleName());
        application.registerBean(type, () -> session.getMapper(type));
    }

    /** 외부 주소를 바꿀 수 있는 생성자는 패키지 안에만 공개돼 있으므로 인자 타입으로 찾는다. */
    private static <T> T create(Class<T> type, Object... arguments) throws ReflectiveOperationException {
        for (Constructor<?> candidate : type.getDeclaredConstructors()) {
            Class<?>[] parameters = candidate.getParameterTypes();
            boolean fits = parameters.length == arguments.length;
            for (int index = 0; fits && index < parameters.length; index++) fits = parameters[index].isInstance(arguments[index]);
            if (!fits) continue;
            candidate.setAccessible(true);
            return type.cast(candidate.newInstance(arguments));
        }
        throw new AssertionError("No matching constructor: " + type.getSimpleName());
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
        String password = System.getenv("I1_TEST_PASSWORD");
        require(args.length == 1 && password != null && !password.isBlank(), "Missing isolated runner credential");
        Path tmp = Path.of("/tmp");
        require(Files.getFileStore(tmp).type().equals("tmpfs") && !Files.isSymbolicLink(tmp), "Expected tmpfs");
        var runner = new I1Verification(args[0], password, Files.createTempDirectory(tmp, "i1-files-"));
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
        Path root = Files.createTempDirectory("i1-bundle-");
        var runner = new I1Verification(stage, null, root);
        try {
            var kto = runner.context.getBean(KtoPhotoImportService.class);
            var prepared = kto.preparePhotos(List.of(gallery("1", true), tour("3", false)));
            require(prepared.size() == 2 && runner.files().size() == 2, "KTO photos were not prepared");
            kto.cleanupPreparedPhotos(prepared);

            // 준비 타입이 두 번들에서 다르므로 이름으로 부른다.
            Object commons = runner.context.getBean(CommonsPhotoImportService.class);
            var selections = List.of(new CommonsPhotoImportService.Selection("Tour.jpg", true),
                    new CommonsPhotoImportService.Selection("View.jpg", false));
            Object photos = call(commons, "prepareForExistingDestination", "Q243", selections, false);
            require(runner.files().size() == 2, "Commons photos were not prepared");
            call(commons, "cleanup", photos);

            var search = runner.context.getBean(PixabayImageSearchService.class);
            require(search.search("Eiffel Tower", 0).hits().size() == 4, "Pixabay search is not readable");
            var downloads = runner.context.getBean(KtoPhotoDownloadService.class);
            var downloaded = downloads.downloadPixabayImage(search.findSearchedHit(1).orElseThrow().largeImageUrl());
            require(downloads.deleteDownloadedPhoto(downloaded) && runner.files().isEmpty(), "Files were not cleaned up");

            for (Scenario scenario : runner.scenarios())
                System.out.printf("I1_SCENARIO %s requests=%d %s%n", scenario.name, scenario.requests, scenario.result);
            // 실행 이미지의 JRE에도 있는 기본 모듈인지 확인한다.
            require(HttpServer.class.getClassLoader() == ClassLoader.getPlatformClassLoader(), "HTTP server is not a platform module");
            System.out.println("I1_BUNDLE_OK " + stage + " " + CONSTRAINTS);
        } finally {
            runner.close();
            try (Stream<Path> walk = Files.walk(root)) {
                for (Path path : walk.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }

    private List<Scenario> scenarios() {
        return List.of(
                new Scenario("kto-add", 2, "sources=stored main=moved main=kept", this::ktoAdd),
                new Scenario("commons-add", 2, "sources=stored main=moved main=first", this::commonsAdd),
                new Scenario("pixabay-add", 2, "sources=stored main=kept main=first", this::pixabayAdd),
                new Scenario("reject", 7, "transactions=0 rows=unchanged files=unchanged", this::reject),
                new Scenario("missing-destination", 2, "rows=unchanged files=cleaned", this::missingDestination),
                new Scenario("kto-rollback", 4, "steps=3 rows=unchanged files=cleaned retry=ok", () -> rollback(Provider.KTO)),
                new Scenario("commons-rollback", 4, "steps=3 rows=unchanged files=cleaned retry=ok",
                        () -> rollback(Provider.COMMONS)),
                new Scenario("pixabay-rollback", 4, "steps=3 rows=unchanged files=cleaned retry=ok",
                        () -> rollback(Provider.PIXABAY)),
                new Scenario("same-photo-race", 4, "first=saved second=rejected files=cleaned waits=2", this::samePhotoRace),
                new Scenario("mixed-race", 2, "both=saved order=sequential main=one waits=1", this::mixedRace),
                // 알려진 후속 과제: 관광공사 추가에는 행 잠금과 중복 검사가 없다. 이 동작이 전후 같은지만 확인한다.
                new Scenario("kto-unlocked", 2, "duplicate=saved order=shared waits=0", this::ktoUnlocked));
    }

    private void run() throws Exception {
        require("tripbora_i1_fixture".equals(jdbc.queryForObject("SELECT DATABASE()", String.class)), "Wrong schema");
        require(number("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND engine = 'InnoDB'")
                == TABLES.size() + 1 && number("SELECT COUNT(*) FROM i1_fixture_fault") == 1, "Unexpected fixture tables");
        String engine = jdbc.queryForObject("SELECT CONCAT(VERSION(),' ',@@transaction_isolation)", String.class);
        require(engine != null && engine.matches("9\\.2\\.0\\S* REPEATABLE-READ"), "Unexpected MySQL engine settings");
        System.out.println("I1_DB " + engine);
        requireConstraints();
        System.out.println("I1_CONSTRAINTS " + CONSTRAINTS);
        // 화면처럼 먼저 검색해 둔다. 저장 요청은 여기서 받은 사진 ID만 쓸 수 있다.
        context.getBean(PixabayImageSearchService.class).search("Eiffel Tower", 0);
        List<Scenario> scenarios = scenarios();
        for (Scenario scenario : scenarios) execute(scenario);
        System.out.println("I1_RUN COMPLETE " + scenarios.size());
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

    private void ktoAdd() throws Exception {
        long moved = destination(true);
        String[] stored = {"KTO_PHOTO_GALLERY|1|0|5|G-1|KOGL_TYPE_1|null|Photographer|" + KTO_HOST + "/cms2/website/1/photo.jpg",
                "KTO_TOURAPI|0|0|6|126508|KOGL_TYPE_3|null|null|" + KTO_HOST + "/cms/resource/3/photo.jpg"};
        add(moved, true, () -> kto(moved, gallery("1", true), tour("3", false)), stored);

        long kept = destination(true);
        add(kept, false, () -> kto(kept, gallery("2", false)),
                "KTO_PHOTO_GALLERY|0|0|5|G-2|KOGL_TYPE_1|null|Photographer|" + KTO_HOST + "/cms2/website/2/photo.jpg");
    }

    private void commonsAdd() throws Exception {
        long moved = wikidataDestination(true);
        add(moved, true, () -> commons(moved, "Tour.jpg:true", "View.jpg:false"),
                "WIKIMEDIA_COMMONS|1|0|5|M1008|CREATIVE_COMMONS|CC BY 4.0|Artist|" + commonsOriginal("Tour.jpg"),
                "WIKIMEDIA_COMMONS|0|0|6|M1008|CREATIVE_COMMONS|CC BY 4.0|Artist|" + commonsOriginal("View.jpg"));

        // QID가 없는 해외 여행지는 검색으로 고른 사진을 저장한다. 대표가 없으면 첫 사진이 대표가 된다.
        long first = destination(false);
        add(first, false, () -> commons(first, "Found.jpg:false"),
                "WIKIMEDIA_COMMONS|1|0|5|M1009|CREATIVE_COMMONS|CC BY 4.0|Artist|" + commonsOriginal("Found.jpg"));
    }

    private void pixabayAdd() throws Exception {
        long kept = destination(true);
        add(kept, false, () -> pixabay(kept, 1L, 2L), pixabayRow(0, 5, 1), pixabayRow(0, 6, 2));
        long first = destination(false);
        add(first, false, () -> pixabay(first, 2L, 1L), pixabayRow(1, 5, 2), pixabayRow(0, 6, 1));
    }

    private static String pixabayRow(int main, int order, long id) {
        return "PIXABAY|" + main + "|0|" + order + "|" + id + "|PIXABAY_CONTENT_LICENSE|Pixabay Content License|Hans"
                + "|https://pixabay.com/get/" + id + "_1280.jpg";
    }

    /** 추가 한 번으로 늘어난 행과 파일이 정확히 고른 사진뿐이고, 저장된 출처와 대표 지정이 기대와 같은지 확인한다. */
    private void add(long destination, boolean mainMoved, Action action, String... stored) throws Exception {
        State before = state();
        request(action).committed("ok");
        var rows = new TreeMap<>(Map.of("+destination_images", stored.length, "+destination_image_sources", stored.length));
        if (mainMoved) rows.put("~destination_images", 1);
        requireRows(before, rows);
        requireFiles(before, stored.length);
        require(stored(destination).equals(List.of(stored)), "Stored sources differ: " + stored(destination));
    }

    /** 저장 전에 거절한 요청은 트랜잭션을 열지 않고, 먼저 받은 파일도 남기지 않는다. */
    private void reject() throws Exception {
        long kto = destination(true);
        long commons = wikidataDestination(true);
        long pixabay = destination(true);
        registered(commons, "WIKIMEDIA_COMMONS", "commons_file_title", "File:Known.jpg");
        registered(pixabay, "PIXABAY", "external_content_id", "3");
        State before = state();
        rejected(before, "photo-license", () -> kto(kto, gallery("1", false), tour("2", false)));
        rejected(before, "photo-download", () -> kto(kto, gallery("1", false), gallery("missing", false)));
        rejected(before, "input", () -> commons(commons, "Tour.jpg:false", "Known.jpg:false"));
        rejected(before, "CommonsPhotoDownloadException", () -> commons(commons, "Tour.jpg:false", "Missing.jpg:false"));
        rejected(before, "input", () -> pixabay(pixabay, 1L, 3L));
        rejected(before, "input", () -> pixabay(pixabay, 1L, 999L));
        rejected(before, "input", () -> pixabay(pixabay, 1L, 4L));
    }

    private void rejected(State before, String outcome, Action action) throws IOException {
        Trace trace = request(action);
        require(trace.outcome.equals(outcome) && trace.completions.isEmpty() && state().equals(before),
                "Request was not refused cleanly: " + trace.summary());
    }

    private void missingDestination() throws Exception {
        State before = state();
        Trace kto = request(() -> kto(NO_DESTINATION, gallery("1", false)));
        require(kto.outcome.equals("sql-1452") && kto.rolledBack() && state().equals(before),
                "KTO photo of a missing destination: " + kto.summary());
        Trace pixabay = request(() -> pixabay(NO_DESTINATION, 1L));
        require(pixabay.outcome.equals("input") && pixabay.rolledBack() && state().equals(before),
                "Pixabay photo of a missing destination: " + pixabay.summary());
    }

    private void rollback(Provider provider) throws Exception {
        long destination = provider == Provider.COMMONS ? wikidataDestination(true) : destination(true);
        Action action = switch (provider) {
            case KTO -> () -> kto(destination, gallery("1", true), gallery("2", false));
            case COMMONS -> () -> commons(destination, "Tour.jpg:true", "View.jpg:false");
            case PIXABAY -> () -> pixabay(destination, 1L, 2L);
        };
        State before = state();
        for (String fault : List.of("IMAGE", "SOURCE")) {
            jdbc.update("UPDATE i1_fixture_fault SET fault = ?, target = ? WHERE id = 1", fault, destination);
            Trace trace;
            try {
                trace = request(action);
            } finally {
                jdbc.update("UPDATE i1_fixture_fault SET fault = NULL, target = NULL WHERE id = 1");
            }
            require(trace.outcome.equals("sql-1644") && trace.rolledBack(), "Injected failure differs: " + trace.summary());
            require(state().equals(before), "Rolled back add left rows or files: " + fault);
        }
        // 두 장을 모두 저장한 뒤 커밋만 실패하는 경우. 커밋 직전에는 받은 파일이 두 개 있어야 한다.
        Trace refused = new Trace(() -> {
            requireFiles(before, 2);
            throw new IllegalStateException("commit refused");
        });
        traces.add(refused);
        execute(refused, action);
        require(refused.outcome.equals("IllegalStateException") && refused.rolledBack() && state().equals(before),
                "Failure at commit left rows or files: " + refused.summary());

        request(action).committed("ok");
        requireFiles(before, 2);
        require(stored(destination).size() == 2, "Retry did not save both photos");
    }

    /** 두 요청이 모두 사전 확인을 통과해도 행 잠금 뒤의 재확인에서 뒤 요청이 막히고, 그 요청의 파일만 지워진다. */
    private void samePhotoRace() throws Exception {
        long commons = wikidataDestination(true);
        long pixabay = destination(true);
        for (Action action : List.<Action>of(() -> commons(commons, "Tour.jpg:false", "View.jpg:false"),
                () -> pixabay(pixabay, 1L, 2L))) {
            State before = state();
            List<Trace> pair = race(action, action, true);
            pair.get(0).committed("ok");
            require(pair.get(1).outcome.equals("input") && pair.get(1).rolledBack(),
                    "The same photo was saved twice: " + pair.get(1).summary());
            requireRows(before, new TreeMap<>(Map.of("+destination_images", 2, "+destination_image_sources", 2)));
            requireFiles(before, 2);
        }
    }

    /** 서로 다른 공급자의 추가도 같은 여행지 행에서 기다린다. 대표가 없던 여행지에서 둘 다 대표를 골라도 하나만 남는다. */
    private void mixedRace() throws Exception {
        long destination = wikidataDestination(false);
        List<Trace> pair = race(() -> commons(destination, "Tour.jpg:false"), () -> pixabay(destination, 1L), true);
        for (Trace trace : pair) trace.committed("ok");
        require(stored(destination).equals(List.of(
                "WIKIMEDIA_COMMONS|0|0|5|M1008|CREATIVE_COMMONS|CC BY 4.0|Artist|" + commonsOriginal("Tour.jpg"),
                pixabayRow(1, 6, 1))), "Concurrent adds differ: " + stored(destination));
    }

    private void ktoUnlocked() throws Exception {
        long destination = destination(true);
        Action action = () -> kto(destination, gallery("1", false));
        for (Trace trace : race(action, action, false)) trace.committed("ok");
        String row = "KTO_PHOTO_GALLERY|0|0|5|G-1|KOGL_TYPE_1|null|Photographer|" + KTO_HOST + "/cms2/website/1/photo.jpg";
        require(stored(destination).equals(List.of(row, row)), "Concurrent KTO adds differ: " + stored(destination));
    }

    private Object kto(long destination, KtoSelectedPhotoRequest... photos) throws Exception {
        call(moved("DestinationKtoImageManagementService"), "addPhotos", destination, List.of(photos));
        return "ok";
    }

    /** 사진은 "파일명:대표여부". QID가 있는 여행지는 후보에서, 없으면 검색에서 고른 것으로 보낸다. */
    private Object commons(long destination, String... photos) throws Exception {
        String selected = Arrays.stream(photos).map(photo -> photo.split(":"))
                .map(photo -> "{\"fileName\":\"" + photo[0] + "\",\"main\":" + photo[1] + "}").collect(Collectors.joining(","));
        String qid = jdbc.queryForObject("SELECT external_content_id FROM destinations WHERE id = ?", String.class, destination);
        String origin = qid == null ? "\"source\":\"SEARCH\"" : "\"qid\":\"" + qid + "\"";
        Object added = call(moved("DestinationCommonsImageManagementService"), "addPhotos", destination,
                "{" + origin + ",\"photos\":[" + selected + "]}");
        require(added.equals(photos.length), "Unexpected Commons count: " + added);
        return "ok";
    }

    private Object pixabay(long destination, Long... ids) throws Exception {
        Object added = call(moved("DestinationPixabayImageManagementService"), "addPhotos", destination, List.of(ids));
        require(added.equals(ids.length), "Unexpected Pixabay count: " + added);
        return "ok";
    }

    private Object moved(String name) {
        return context.getBean(Arrays.stream(context.getBeanDefinitionNames()).map(context::getType)
                .filter(type -> type != null && type.getSimpleName().equals(name)).findFirst().orElseThrow());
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

    private static KtoSelectedPhotoRequest gallery(String name, boolean main) {
        return new KtoSelectedPhotoRequest("G-" + name, KTO_HOST + "/cms2/website/" + name + "/photo.jpg", "Title",
                "Photographer", main);
    }

    /** 이용 유형 번호를 이름으로 쓴다. 2유형은 저장할 수 없다. */
    private static KtoSelectedPhotoRequest tour(String type, boolean main) {
        return new KtoSelectedPhotoRequest("126508", KTO_HOST + "/cms/resource/" + type + "/photo.jpg", "Title", null, main);
    }

    /** 앞 요청을 커밋 직전에 멈추고 뒤 요청을 시작한다. mustWait에 따라 뒤 요청이 그 잠금을 기다리는지 확인한다. */
    private List<Trace> race(Action first, Action second, boolean mustWait) throws Exception {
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
            require(waitedForLock(holder, waiter, tail) == mustWait, "Unexpected wait of the second request");
        } finally {
            allow.countDown();
        }
        lead.get(TIMEOUT, TimeUnit.SECONDS);
        tail.get(TIMEOUT, TimeUnit.SECONDS);
        return List.of(holder, waiter);
    }

    private boolean waitedForLock(Trace holder, Trace waiter, Future<?> waiting) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            long count = number("""
                    SELECT COUNT(*) FROM performance_schema.data_lock_waits w
                    JOIN performance_schema.threads waiter ON waiter.THREAD_ID = w.REQUESTING_THREAD_ID
                    JOIN performance_schema.threads holder ON holder.THREAD_ID = w.BLOCKING_THREAD_ID
                    WHERE waiter.PROCESSLIST_ID = ? AND holder.PROCESSLIST_ID = ?
                    """, waiter.connectionId, holder.connectionId);
            if (count > 0) return true;
            if (waiting.isDone()) return false;
            Thread.sleep(30);
        }
        throw new AssertionError("Second request neither finished nor waited for the first");
    }

    private Trace request(Action action) {
        Trace trace = new Trace(null);
        traces.add(trace);
        execute(trace, action);
        return trace;
    }

    /** 관리자 화면과 API가 같은 입력 오류로 다루는 예외는 타입이 달라도 input으로 모으고 문구를 비교한다. */
    private static void execute(Trace trace, Action action) {
        TRACE.set(trace);
        try {
            trace.outcome = String.valueOf(action.run());
        } catch (Exception failure) {
            int code = sqlCode(failure);
            trace.message = String.valueOf(failure.getMessage());
            trace.outcome = code != 0 ? "sql-" + code
                    : failure instanceof KtoPhotoItemFailureException item ? "photo-" + item.stage().code()
                    : failure instanceof IllegalArgumentException || failure instanceof PixabayPhotoException ? "input"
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

    private long destination(boolean main) throws IOException {
        return destination(main, "ADMIN", null);
    }

    /** QID는 여행지마다 하나만 연결할 수 있어 번호를 새로 붙인다. 로컬 서버는 어느 QID에나 같은 후보를 돌려준다. */
    private long wikidataDestination(boolean main) throws IOException {
        return destination(main, "WIKIDATA", "Q" + (1000 + ++sequence));
    }

    /** 순서 4번의 기존 사진 한 장을 가진 해외 여행지. */
    private long destination(boolean main, String source, String externalId) throws IOException {
        long id = insert("destinations", "season", "SPRING", "user_id", 1L, "region_id", PARIS, "source_type", source,
                "external_content_id", externalId);
        insert("destination_images", "destination_id", id, "image_url", upload(), "is_main", main ? 1 : 0, "order_index", 4);
        return id;
    }

    /** 이미 등록된 공급자 사진. 순서는 기존 사진보다 앞이라 새 사진의 순서를 바꾸지 않는다. */
    private void registered(long destination, String type, String column, String value) throws IOException {
        long image = insert("destination_images", "destination_id", destination, "image_url", upload(), "source_type", type,
                "order_index", 3);
        jdbc.update("INSERT INTO destination_image_sources (destination_image_id, " + column + ") VALUES (?, ?)", image, value);
    }

    /** 이번에 추가한 사진(순서 5번부터)의 핵심 값. 전체 컬럼은 데이터 해시로 비교한다. */
    private List<String> stored(long destination) {
        return jdbc.query("""
                SELECT i.source_type, i.is_main + 0, i.is_slide + 0, i.order_index, s.external_content_id, s.license_type,
                    s.license_name, s.author_text, s.original_image_url
                FROM destination_images i LEFT JOIN destination_image_sources s ON s.destination_image_id = i.id
                WHERE i.destination_id = ? AND i.order_index > 4 ORDER BY i.order_index, i.id
                """, (row, number) -> {
            var values = new ArrayList<String>();
            for (int column = 1; column <= 9; column++) values.add(String.valueOf(row.getString(column)));
            return String.join("|", values);
        }, destination);
    }

    private Path uploads() {
        return root.resolve("public");
    }

    private String upload() throws IOException {
        String name = "00000000-0000-4000-8000-%012d.jpg".formatted(++sequence);
        Path file = uploads().resolve("destinations").resolve(name);
        Files.createDirectories(file.getParent());
        Files.writeString(file, name);
        return "/uploads/destinations/" + name;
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
        for (String table : TABLES)
            for (var row : jdbc.queryForList("SELECT * FROM " + table + " ORDER BY 1")) {
                var copy = new LinkedHashMap<>(row);
                copy.replaceAll((column, value) -> value instanceof byte[] bytes ? HexFormat.of().formatHex(bytes) : value);
                rows.put(table + "#" + (copy.containsKey("id") ? copy.get("id") : copy.get("destination_image_id")), copy);
            }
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
        require(current.size() == added && current.values().stream().allMatch(sha256(photo)::equals),
                "New files differ: " + current.size());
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
            System.out.printf("I1_FAILED %s requests=%d last=%s%n", scenario.name, traces.size(),
                    traces.isEmpty() ? "-" : traces.get(traces.size() - 1).summary());
            throw failure;
        }
        require(traces.size() == scenario.requests, "Unexpected request count: " + traces.size());
        String order = traces.stream().map(Trace::summary).collect(Collectors.joining("|"));
        // 커밋·롤백 결과, 오류 문구, SQL 본문과 바인딩 순서, 공급자 요청은 지문으로만 비교한다.
        String detail = traces.stream().map(trace -> trace.outcome + trace.message + trace.completions
                + trace.steps.stream().map(step -> step.label() + step.sql).collect(Collectors.joining("\n")))
                .collect(Collectors.joining("\n")) + new ArrayList<>(requests).stream().sorted().toList();
        System.out.printf("I1_RESULT %s integrity=OK %s order=%s data=%s sql=%s%n", scenario.name, scenario.result, order,
                sha256(state().normalized().getBytes(StandardCharsets.UTF_8)), sha256(detail.getBytes(StandardCharsets.UTF_8)));
    }

    private void answer(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        requests.add(exchange.getRequestURI().toString());
        try (exchange) {
            var query = UriComponentsBuilder.fromUri(exchange.getRequestURI()).build().getQueryParams().toSingleValueMap()
                    .entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey,
                            entry -> URLDecoder.decode(String.valueOf(entry.getValue()), StandardCharsets.UTF_8)));
            if (path.startsWith("/wikidata")) json(exchange, wikidata(query));
            else if (path.startsWith("/commons")) json(exchange, commons(query));
            else if (path.startsWith("/KorService2")) json(exchange, tour(path));
            else if (path.startsWith("/pixabay")) json(exchange, "{\"totalHits\":4,\"hits\":["
                    + Stream.of("1", "2", "3", "4").map(I1Verification::hit).collect(Collectors.joining(",")) + "]}");
            else if (path.toLowerCase(Locale.ROOT).contains("missing") || path.equals("/get/4_1280.jpg"))
                exchange.sendResponseHeaders(404, -1);
            else respond(exchange, "image/jpeg", photo);
        }
    }

    private static String hit(String id) {
        return """
                {"id":%1$s,"type":"photo","tags":"eiffel, paris","user":"Hans","imageWidth":4000,"imageHeight":3000,
                 "pageURL":"https://pixabay.com/photos/sample-%1$s/","webformatURL":"https://pixabay.com/get/%1$s_640.jpg",
                 "largeImageURL":"https://pixabay.com/get/%1$s_1280.jpg"}""".formatted(id);
    }

    private static String tour(String path) {
        String type = "\"%s\":\"" + KTO_HOST + "/cms/resource/%s/photo.jpg\",\"cpyrhtDivCd\":\"Type%s\"";
        String items = path.endsWith("/detailCommon2") ? "{\"title\":\"Title\"," + type.formatted("firstimage", "1", "1") + "}"
                : "{" + type.formatted("originimgurl", "2", "2") + "},{" + type.formatted("originimgurl", "3", "3") + "}";
        return "{\"response\":{\"header\":{\"resultCode\":\"0000\",\"resultMsg\":\"OK\"},\"body\":{\"items\":{\"item\":["
                + items + "]}}}}";
    }

    private static String wikidata(Map<String, String> query) {
        if ("wbgetentities".equals(query.get("action"))) {
            String id = query.get("ids");
            return "{\"entities\":{\"" + id + "\":{\"id\":\"" + id + "\"}}}";
        }
        String property = query.get("property");
        return "{\"claims\":{\"" + property + "\":[{\"mainsnak\":{\"datavalue\":{\"value\":\""
                + (property.equals("P18") ? "Tour.jpg" : "Eiffel Tower") + "\"}}}]}}";
    }

    private static String commons(Map<String, String> query) {
        if (query.containsKey("list")) return "{\"query\":{\"categorymembers\":["
                + Stream.of("View.jpg", "Known.jpg", "Missing.jpg").map(name -> "{\"ns\":6,\"title\":\"File:" + name + "\"}")
                .collect(Collectors.joining(",")) + "]}}";
        return "{\"query\":{\"pages\":[" + Arrays.stream(query.get("titles").split("\\|"))
                .map(title -> page(title.substring("File:".length()))).collect(Collectors.joining(",")) + "]}}";
    }

    private static String page(String name) {
        return """
                {"title":"File:%1$s","pageid":%2$d,"lastrevid":9001,"imageinfo":[{"mime":"image/jpeg","width":3000,"height":2000,
                 "thumburl":"https://thumb.wikimedia.org/wikipedia/commons/thumb/a/a8/%1$s/1920px-%1$s","url":"%3$s",
                 "descriptionurl":"https://commons.wikimedia.org/wiki/File:%1$s","extmetadata":{
                 "Artist":{"value":"Artist"},"License":{"value":"cc-by-4.0"},"LicenseShortName":{"value":"CC BY 4.0"},
                 "LicenseUrl":{"value":"https://creativecommons.org/licenses/by/4.0"},"AttributionRequired":{"value":"true"}}}]}"""
                .formatted(name, 1000 + name.length(), commonsOriginal(name));
    }

    private static String commonsOriginal(String name) {
        return "https://upload.wikimedia.org/wikipedia/commons/a/a8/" + name;
    }

    private static void json(HttpExchange exchange, String body) throws IOException {
        respond(exchange, "application/json;charset=UTF-8", body.getBytes(StandardCharsets.UTF_8));
    }

    private static void respond(HttpExchange exchange, String type, byte[] body) throws IOException {
        exchange.getResponseHeaders().add("Content-Type", type);
        exchange.sendResponseHeaders(200, body.length);
        exchange.getResponseBody().write(body);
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

    private enum Provider { KTO, COMMONS, PIXABAY }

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
        private final List<Integer> completions = new ArrayList<>();
        private Connection connection;
        private volatile long connectionId;
        private String outcome = "none";
        private String message = "";

        /** @param atCommit 커밋 직전에 한 번 실행한다. 예외를 던지면 트랜잭션이 롤백된다. */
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

        private boolean rolledBack() {
            return completions.equals(List.of(STATUS_ROLLED_BACK));
        }

        /** 요청 하나가 트랜잭션 하나로 커밋되고 기대한 결과를 돌려주었는지 확인한다. */
        private void committed(String expected) {
            require(outcome.equals(expected) && completions.equals(List.of(STATUS_COMMITTED)),
                    "Request did not commit once as " + expected + ": " + outcome + " " + completions);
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
