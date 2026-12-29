import ch.qos.logback.classic.Level;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tripbora.config.i18n.SupportedLanguage;
import com.tripbora.controller.admin.AdminDestinationCatalogController;
import com.tripbora.dto.DestinationForm;
import com.tripbora.dto.DestinationTranslationForm;
import com.tripbora.model.DestinationType;
import com.tripbora.service.destination.DestinationSavePersistenceService;
import com.tripbora.service.destination.DestinationService;
import com.tripbora.service.destination.TranslationSourceHash;
import com.tripbora.service.kto.KtoPhotoImportPersistenceService;
import com.tripbora.service.kto.PreparedKtoPhoto;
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
import org.springframework.beans.BeanWrapper;
import org.springframework.beans.PropertyAccessorFactory;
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
import org.springframework.web.multipart.MultipartFile;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Timestamp;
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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Phase 07-4 검증. 합성 MySQL과 임시 폴더에서 여섯 유형의 여행지 등록·수정·상세 조회가 실행하는 SQL의 순서, 저장된 데이터,
 * 외래 키, 단계별 롤백과 재시도, 동시 수정의 잠금 대기를 확인한다.
 *
 * <p>실제 서비스와 Mapper를 Spring 컨텍스트로 조립하고 07-4에서 바뀌지 않은 진입점으로만 부른다. 두 번들이 같은 러너를 쓴다.
 * 이름이 {@code known-}으로 시작하는 시나리오는 07-4 이전부터 있던 결함의 현재 결과다. 고쳐야 할 동작이지만 여기서는
 * 정리 작업이 결과를 바꾸지 않았는지만 본다.
 *
 * <p>한 시나리오가 실패해도 나머지를 계속 실행해 한 번의 실행으로 모두 확인한다. 외부 연결은 하지 않는다.
 */
public class C4Verification {
    private static final int TIMEOUT = 25;
    private static final String CONSTRAINTS = "fk=29 check=3 unique=14 triggers=27";
    private static final List<String> SUBTYPES = List.of("attraction", "accommodation", "restaurant", "activity", "shop");
    /** 비교하는 표와 행을 구분하는 키. */
    private static final Map<String, String> TABLES = tables();
    /** 같은 여행지의 동시 수정은 맨 앞의 UPDATE destinations에서 기다려야 한다. */
    private static final String DESTINATION_ROW = "destinations.PRIMARY";
    private static final long ADMIN = 1L;
    private static final int UNKNOWN_AMENITY = 999;
    private static final int COMMITTED = TransactionSynchronization.STATUS_COMMITTED;
    private static final int ROLLED_BACK = TransactionSynchronization.STATUS_ROLLED_BACK;
    private static final ThreadLocal<Trace> TRACE = new ThreadLocal<>();

    private final JdbcTemplate jdbc;
    private final SqlSessionTemplate session;
    private final AnnotationConfigApplicationContext context;
    private final DestinationSavePersistenceService registration;
    private final DestinationService destinations;
    private final KtoPhotoImportPersistenceService ktoPhotos;
    private final AdminDestinationCatalogController controller;
    private final ObjectMapper json = new ObjectMapper();
    private final Path root;
    private final ExecutorService workers = Executors.newFixedThreadPool(2);
    private final List<Trace> traces = new ArrayList<>();
    private final byte[] photo;
    private int sequence;

    private C4Verification(String stage, String password, Path root) throws Exception {
        this.root = root;
        photo = jpeg();
        String url = password == null ? "jdbc:tripbora-offline:"
                : "jdbc:mysql://c4-mysql:3306/tripbora_c4_fixture?sslMode=DISABLED&allowPublicKeyRetrieval=true"
                        + "&connectTimeout=5000&socketTimeout=35000&sessionVariables=innodb_lock_wait_timeout=20";
        var source = new DriverManagerDataSource(url, "tripbora_c4_runner", password);
        // 검사용 조회는 서비스의 트랜잭션과 섞이지 않게 별도 연결 하나를 쓴다.
        jdbc = new JdbcTemplate(new SingleConnectionDataSource(url, "tripbora_c4_runner", password, true));
        var config = new Configuration();
        config.setMapUnderscoreToCamelCase(true);
        var factory = new SqlSessionFactoryBean();
        factory.setDataSource(source);
        factory.setConfiguration(config);
        factory.setTypeAliasesPackage("com.tripbora.model");
        factory.setMapperLocations(new PathMatchingResourcePatternResolver().getResources("classpath:mapper/*.xml"));
        factory.setPlugins(new SqlTrace());
        session = new SqlSessionTemplate(factory.getObject());

        requireBundle(stage);
        context = context(new DataSourceTransactionManager(source));
        registration = context.getBean(DestinationSavePersistenceService.class);
        destinations = context.getBean(DestinationService.class);
        ktoPhotos = context.getBean(KtoPhotoImportPersistenceService.class);
        // REST 수정이 쓰는 서비스만 연결한다. 이 러너는 다른 관리자 요청을 부르지 않는다.
        controller = new AdminDestinationCatalogController(destinations, null, null, registration, null, null, null, null,
                null, json);
    }

    /** 번들을 뒤바꾸거나 같은 소스로 두 번 만들면 비교가 의미 없으므로 07-4가 바꾼 두 가지로 구분한다. */
    private static void requireBundle(String stage) {
        boolean separated;
        try {
            Class.forName("com.tripbora.service.destination.DestinationTypeDetails");
            separated = true;
        } catch (ClassNotFoundException absent) {
            separated = false;
        }
        boolean unusedUpdate = Arrays.stream(KtoPhotoImportPersistenceService.class.getMethods())
                .anyMatch(method -> method.getName().equals("updateDestination"));
        boolean candidate = stage.equals("candidate");
        require(separated == candidate && unusedUpdate != candidate, "Bundle does not match " + stage);
    }

    private static Map<String, String> tables() {
        var tables = new LinkedHashMap<String, String>();
        for (String name : List.of("users", "categories", "amenities", "amenity_translations", "country_categories",
                "destinations", "destination_translations", "destination_images")) tables.put(name, "id");
        tables.put("destination_translation_sources", "destination_translation_id");
        tables.put("destination_image_sources", "destination_image_id");
        tables.put("destination_categories", "destination_id, category_id");
        for (String subtype : SUBTYPES) {
            tables.put(subtype + "_info", "destination_id");
            tables.put(subtype + "_info_translations", "id");
            tables.put(subtype + "_amenities", subtype + "_id, amenity_id");
        }
        return tables;
    }

    /** 생성자와 필드 주입을 따라가며 실제 구현을 등록한다. */
    private AnnotationConfigApplicationContext context(PlatformTransactionManager transactions) {
        var application = new AnnotationConfigApplicationContext();
        application.getEnvironment().getPropertySources().addFirst(new MapPropertySource("c4",
                Map.of("custom.upload-path", uploads().toString())));
        application.getBeanFactory().setConversionService(ApplicationConversionService.getSharedInstance());
        application.register(Transactions.class);
        application.registerBean("transactionManager", PlatformTransactionManager.class, () -> transactions);
        register(application, KtoPhotoImportPersistenceService.class, new HashSet<>());
        application.refresh();
        return application;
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

    /** 작업 스레드가 남아 끝나지 않는 일이 없도록 실패한 실행은 명시적으로 끝낸다. */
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
        String password = System.getenv("C4_TEST_PASSWORD");
        require(args.length == 1 && password != null && !password.isBlank(), "Missing isolated runner credential");
        Path tmp = Path.of("/tmp");
        require(Files.getFileStore(tmp).type().equals("tmpfs") && !Files.isSymbolicLink(tmp), "Expected tmpfs");
        var runner = new C4Verification(args[0], password, Files.createTempDirectory(tmp, "c4-files-"));
        try {
            runner.run();
        } finally {
            runner.close();
        }
    }

    private void close() {
        context.close();
        workers.shutdownNow();
    }

    /** DB 없이 조립을 확인하고, 비교기·합성 스키마와 맞춰 볼 시나리오 목록과 입력값의 길이를 출력한다. */
    private static void checkBundle(String stage) throws Exception {
        Path root = Files.createTempDirectory("c4-bundle-");
        var runner = new C4Verification(stage, null, root);
        try {
            for (Scenario scenario : runner.scenarios())
                System.out.printf("C4_SCENARIO %s requests=%d %s%n", scenario.name, scenario.requests, scenario.result);
            for (DestinationType type : DestinationType.values()) runner.printLengths(type);
            System.out.println("C4_BUNDLE_OK " + stage + " " + CONSTRAINTS);
        } finally {
            runner.close();
            try (Stream<Path> walk = Files.walk(root)) {
                for (Path path : walk.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }

    private void printLengths(DestinationType type) {
        BeanWrapper form = wrap(form(type, "place", 3, 3, "en", "ja", "zh-CN", "zh-TW"));
        for (var property : wrap(form.getPropertyValue(subtype(type) + "Info")).getPropertyDescriptors()) {
            if (property.getPropertyType() != String.class) continue;
            String column = property.getName().replaceAll("([A-Z])", "_$1").toLowerCase(Locale.ROOT);
            System.out.printf("C4_LENGTH %s_info %s %d%n", subtype(type), column,
                    String.valueOf(form.getPropertyValue(subtype(type) + "Info." + property.getName())).length());
        }
    }

    private List<Scenario> scenarios() {
        return List.of(
                new Scenario("register-types", 6, "types=6 info=own-type-only photo=stored", this::registerTypes),
                new Scenario("register-empty", 12, "types=6 info=none amenities=none", this::registerEmpty),
                new Scenario("update-types", 6, "types=6 relations=replaced sources=marked", this::updateTypes),
                new Scenario("update-keeps-info", 6, "types=6 info=kept", this::updateKeepsInfo),
                new Scenario("update-amenities", 12, "types=6 null=cleared empty=cleared", this::updateAmenities),
                new Scenario("update-sources", 3, "unlinked=removed cleared=removed others=kept", this::updateSources),
                new Scenario("update-categories", 4, "main=moved smallest=default none=cleared", this::updateCategories),
                new Scenario("detail-read", 12, "types=6 admin=original public=translated", this::detailRead),
                new Scenario("kto-photos", 3, "register=with-photo add=photo-only failure=rolled-back", this::ktoPhotos),
                new Scenario("refused", 3, "rows=unchanged", this::refused),
                new Scenario("constraints", 18, "foreign-key=1452 duplicate=1062 rows=unchanged", this::constraints),
                new Scenario("register-rollback", 54, "types=6 steps=8 rows=unchanged files=cleaned retry=ok", this::registerRollback),
                new Scenario("update-rollback", 66, "types=6 steps=10 rows=unchanged retry=ok", this::updateRollback),
                new Scenario("same-update-race", 12, "types=6 second=waited last=kept", this::sameUpdateRace),
                new Scenario("other-update-race", 4, "destinations=separate observed=2", this::otherUpdateRace),
                new Scenario("register-race", 2, "destinations=separate observed=1", this::registerRace),
                new Scenario("known-missing-info", 18, "types=6 phone=silently-lost text=1452 amenity=1452", this::knownMissingInfo),
                new Scenario("known-type-change", 2, "old-info=left new-info=missing amenity=1452", this::knownTypeChange),
                new Scenario("known-null-translation", 2, "register=skipped update=failed", this::knownNullTranslation),
                new Scenario("known-stale-update", 2, "second=waited then=1062", this::knownStaleUpdate));
    }

    private void run() throws Exception {
        require("tripbora_c4_fixture".equals(jdbc.queryForObject("SELECT DATABASE()", String.class)), "Wrong schema");
        require(number("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND engine = 'InnoDB'")
                == TABLES.size() + 1 && number("SELECT COUNT(*) FROM c4_fixture_fault") == 1, "Unexpected fixture tables");
        // 초기화 클라이언트의 문자 집합이 어긋나면 이름 비교가 엉뚱한 이유로 실패한다.
        require("서울".equals(jdbc.queryForObject("SELECT region_name FROM country_categories WHERE id = 5", String.class)),
                "Korean fixture text is damaged");
        String engine = jdbc.queryForObject("SELECT CONCAT(VERSION(),' ',@@transaction_isolation)", String.class);
        require(engine != null && engine.matches("9\\.2\\.0\\S* REPEATABLE-READ"), "Unexpected MySQL engine settings");
        System.out.println("C4_DB " + engine);
        requireConstraints();
        System.out.println("C4_CONSTRAINTS " + CONSTRAINTS);
        List<Scenario> scenarios = scenarios();
        long failed = 0;
        for (Scenario scenario : scenarios) if (!execute(scenario)) failed++;
        if (failed > 0) throw new AssertionError(failed + " scenarios failed");
        System.out.println("C4_RUN COMPLETE " + scenarios.size());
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

    // ---- 정상 등록·수정·조회 ----

    /** 폼에는 다섯 유형의 값을 모두 채운다. 늘어난 행을 정확히 세므로 다른 유형의 값이 저장되면 드러난다. */
    private void registerTypes() throws Exception {
        for (DestinationType type : DestinationType.values()) {
            String place = place();
            State before = state();
            request(() -> register(withPhoto(first(type, place)))).committed("ok");
            requireRows(before, registeredRows(type, true));
            requireFiles(before, 1);
            require(type.name().equals(jdbc.queryForObject("SELECT type FROM destinations WHERE id = ?", String.class, idOf(place))),
                    "Stored type differs: " + type);
        }
    }

    /** 상세정보를 보내지 않으면 번역까지 건너뛰고, 편의시설은 null과 빈 목록이 같다. */
    private void registerEmpty() throws Exception {
        for (DestinationType type : DestinationType.values()) {
            for (var amenities : Arrays.<List<Integer>>asList(null, List.of())) {
                var form = form(type, place(), 1, 1);
                form.setCategoryIds(new ArrayList<>());
                form.setMainCategoryId(null);
                own(form, "Info", null);
                own(form, "AmenityIds", amenities);
                State before = state();
                request(() -> register(form)).committed("ok");
                requireRows(before, rows(type, "+destinations 1", "+destination_translations 1"));
            }
        }
    }

    /** 고침, 추가, 삭제가 번역·상세정보 번역·카테고리·편의시설에서 모두 일어나는 수정. */
    private void updateTypes() throws Exception {
        for (DestinationType type : DestinationType.values()) {
            String place = place();
            long id = seed(type, place, true);
            State before = state();
            request(() -> update(id, second(type, place))).committed("ok");
            requireRows(before, updatedRows(type));
            require(jdbc.queryForList("""
                    SELECT CONCAT(t.language_code, '|', s.content_modified + 0) FROM destination_translation_sources s
                    JOIN destination_translations t ON t.id = s.destination_translation_id
                    WHERE t.destination_id = ? ORDER BY t.language_code
                    """, String.class, id).equals(List.of("en|1", "ko|0")), "Translation sources differ");
            require(number("SELECT category_id FROM destination_categories WHERE destination_id = ? AND is_main = 1", id) == 3,
                    "Main category differs");
        }
    }

    private void updateKeepsInfo() throws Exception {
        for (DestinationType type : DestinationType.values()) {
            String place = place();
            long id = seed(type, place, false);
            var form = second(type, place);
            own(form, "Info", null);
            State before = state();
            request(() -> update(id, form)).committed("ok");
            requireRows(before, rows(type, "~destinations 1",
                    "~destination_translations 2", "-destination_translations 1", "+destination_translations 1",
                    "+destination_categories 1", "-destination_categories 1", "+X_amenities 1", "-X_amenities 1"));
        }
    }

    /** 등록과 달리 수정은 null과 빈 목록 모두 기존 연결을 지운다. */
    private void updateAmenities() throws Exception {
        for (DestinationType type : DestinationType.values()) {
            for (var amenities : Arrays.<List<Integer>>asList(null, List.of())) {
                String place = place();
                long id = seed(type, place, false);
                var form = first(type, place);
                own(form, "AmenityIds", amenities);
                State before = state();
                request(() -> update(id, form)).committed("ok");
                requireRows(before, rows(type, "-X_amenities 2"));
            }
        }
    }

    private void updateSources() throws Exception {
        var type = DestinationType.ATTRACTION;
        // 연결 해제를 고른 언어만 지운다. 처음 상태의 en은 표시가 0이라 고친 설명으로 바뀐다.
        updateFromSeed(form -> form.setWikipediaUnlinkLanguages(List.of("en")), rows(type, "-destination_translation_sources 1"));
        updateFromSeed(form -> form.getTranslations().get(0).setDescription(" "), rows(type, "~destination_translations 1",
                "-destination_translation_sources 1", "~destination_translation_sources 1"));
        updateFromSeed(form -> { }, rows(type, "~destination_translation_sources 1"));
    }

    private void updateFromSeed(Edit edit, TreeMap<String, Integer> expected) throws Exception {
        String place = place();
        long id = seed(DestinationType.ATTRACTION, place, true);
        var form = first(DestinationType.ATTRACTION, place);
        edit.apply(form);
        State before = state();
        request(() -> update(id, form)).committed("ok");
        requireRows(before, expected);
    }

    private void updateCategories() throws Exception {
        var type = DestinationType.ATTRACTION;
        String place = place();
        long id = seed(type, place, false);
        // 대표만 옮기면 연결은 그대로 두고 표시만 바꾼다.
        categories(id, place, List.of(2L, 1L), 1L, rows(type, "~destination_categories 2"));
        // 대표를 정하지 않으면 가장 작은 ID가 대표다.
        categories(id, place, List.of(4L, 1L), null, rows(type, "+destination_categories 1", "-destination_categories 1"));
        categories(id, place, List.of(), null, rows(type, "-destination_categories 2"));
        categories(id, place, List.of(3L), 3L, rows(type, "+destination_categories 1"));
    }

    private void categories(long id, String place, List<Long> ids, Long main, TreeMap<String, Integer> expected) throws Exception {
        var form = first(DestinationType.ATTRACTION, place);
        form.setCategoryIds(new ArrayList<>(ids));
        form.setMainCategoryId(main);
        State before = state();
        request(() -> update(id, form)).committed("ok");
        requireRows(before, expected);
        require(jdbc.queryForList("SELECT category_id FROM destination_categories WHERE destination_id = ? AND is_main = 1",
                Long.class, id).equals(ids.isEmpty() ? List.of() : List.of(main == null ? Collections.min(ids) : main)),
                "Main category differs");
    }

    /** 읽은 값 전체를 지문에 넣는다. 카페는 식당과 같은 칸에 담긴다. */
    private void detailRead() throws Exception {
        for (DestinationType type : DestinationType.values()) {
            long id = seed(type, place(), false);
            State before = state();
            for (boolean localized : new boolean[]{false, true}) {
                Trace trace = request(() -> {
                    var detail = wrap(localized
                            ? destinations.getPublicDestinationDetailWithInfo(id, SupportedLanguage.JAPANESE)
                            : destinations.getDestinationDetailWithInfo(id));
                    var found = new TreeMap<String, Object>();
                    for (String subtype : SUBTYPES)
                        for (String part : List.of("Info", "Amenities"))
                            found.put(subtype + part, detail.getPropertyValue(subtype + part));
                    for (var part : found.entrySet())
                        require((part.getValue() != null) == part.getKey().startsWith(subtype(type)),
                                "Detail of another type: " + part.getKey());
                    TRACE.get().message = json.writeValueAsString(found);
                    return "ok";
                });
                require(trace.outcome.equals("ok") && trace.message.contains(localized ? "j1" : "가1"),
                        "Detail differs: " + trace.summary());
            }
            require(state().equals(before), "Reading a detail changed the data");
        }
    }

    /** 07-4가 미사용 메서드를 지운 서비스. 남은 등록과 사진 추가가 그대로인지 확인한다. */
    private void ktoPhotos() throws Exception {
        var type = DestinationType.ATTRACTION;
        String place = place();
        State before = state();
        request(() -> registered(place, ktoPhotos.registerDestination(first(type, place), ADMIN, List.of(ktoPhoto(true)))))
                .committed("ok");
        var expected = registeredRows(type, true);
        expected.put("+destination_image_sources", 1);
        requireRows(before, expected);
        requireFiles(before, 1);

        long id = idOf(place);
        State saved = state();
        request(() -> {
            ktoPhotos.persistPhotos(id, List.of(ktoPhoto(false)));
            return "ok";
        }).committed("ok");
        requireRows(saved, rows(type, "+destination_images 1", "+destination_image_sources 1"));
        requireFiles(saved, 1);

        String failing = place();
        PreparedKtoPhoto prepared = ktoPhoto(true);
        State next = state();
        Trace trace = failing("IMAGE", failing,
                () -> registered(failing, ktoPhotos.registerDestination(first(type, failing), ADMIN, List.of(prepared))));
        rolledBack(trace, "sql-1644", next);
        // 받은 파일은 이 서비스를 부르는 쪽이 지운다.
        Files.delete(uploads().resolve(prepared.localImageUrl().substring("/uploads/".length())));
    }

    // ---- 거절과 제약 ----

    private void refused() throws Exception {
        var type = DestinationType.SHOP;
        String place = place();
        long id = seed(type, place, false);
        State before = state();
        var unselected = first(type, place());
        unselected.setMainCategoryId(4L);
        Trace registered = request(() -> register(unselected));
        // SQL을 하나도 실행하지 않아 트랜잭션 결과가 기록되지 않는다.
        require(registered.outcome.equals("InvalidMainCategoryException") && registered.steps.isEmpty()
                && registered.finished() && state().equals(before), "Unselected main category: " + registered.summary());
        var moved = first(type, place);
        moved.setMainCategoryId(4L);
        rolledBack(request(() -> update(id, moved)), "InvalidMainCategoryException", before);
        rolledBack(request(() -> update(id + 1000, first(type, place))), "DestinationNotFoundException", before);
    }

    /** 실제 외래 키와 기본 키가 막은 저장은 앞에서 쓴 행까지 모두 되돌아간다. */
    private void constraints() throws Exception {
        for (DestinationType type : DestinationType.values())
            refusedBySql(type, "sql-1452", form -> own(form, "AmenityIds", List.of(amenity(type), UNKNOWN_AMENITY)));
        var type = DestinationType.CAFE;
        refusedBySql(type, "sql-1452", form -> form.setCategoryIds(new ArrayList<>(List.of(2L, 1L, 99L))));
        refusedBySql(type, "sql-1452", form -> form.setRegionId(99L));
        refusedBySql(type, "sql-1062", form -> own(form, "AmenityIds", List.of(amenity(type), amenity(type))));
    }

    private void refusedBySql(DestinationType type, String code, Edit edit) throws Exception {
        String place = place();
        long id = seed(type, place, false);
        State before = state();
        var created = first(type, place());
        edit.apply(created);
        rolledBack(request(() -> register(created)), code, before);
        var updated = first(type, place);
        edit.apply(updated);
        rolledBack(request(() -> update(id, updated)), code, before);
    }

    // ---- 단계별 롤백과 재시도 ----

    /** 어느 단계에서 실패해도 행과 올린 파일이 모두 되돌아가고, 같은 요청을 다시 보내면 저장된다. */
    private void registerRollback() throws Exception {
        for (DestinationType type : DestinationType.values()) {
            String place = place();
            rollback(place, List.of("INFO", "INFO_TEXT", "TEXT", "CATEGORY", "MAIN", "AMENITY", "IMAGE"), 1,
                    () -> register(withPhoto(first(type, place))), registeredRows(type, true));
        }
    }

    private void updateRollback() throws Exception {
        for (DestinationType type : DestinationType.values()) {
            String place = place();
            long id = seed(type, place, true);
            rollback(place, List.of("BASE", "INFO", "INFO_TEXT", "TEXT", "SOURCE", "CATEGORY", "UNLINK", "MAIN", "AMENITY"), 0,
                    () -> update(id, second(type, place)), updatedRows(type));
        }
    }

    private void rollback(String place, List<String> faults, int files, Action action, TreeMap<String, Integer> rows)
            throws Exception {
        State before = state();
        for (String fault : faults) rolledBack(failing(fault, place, action), "sql-1644", before);
        // 모두 저장한 뒤 커밋만 실패하는 경우. 커밋 전의 행은 다른 연결에서 보이지 않아야 한다.
        Trace refused = request(action, () -> {
            requireRows(before, new TreeMap<>());
            requireFiles(before, files);
            throw new IllegalStateException("commit refused");
        });
        rolledBack(refused, "IllegalStateException", before);

        request(action).committed("ok");
        requireRows(before, rows);
        requireFiles(before, files);
    }

    private Trace failing(String fault, String place, Action action) {
        jdbc.update("UPDATE c4_fixture_fault SET fault = ?, target = ? WHERE id = 1", fault, place);
        try {
            return request(action);
        } finally {
            jdbc.update("UPDATE c4_fixture_fault SET fault = NULL, target = NULL WHERE id = 1");
        }
    }

    private void rolledBack(Trace trace, String outcome, State before) throws IOException {
        require(trace.outcome.equals(outcome) && trace.finished(ROLLED_BACK), "Expected a rollback as " + outcome + ": "
                + trace.outcome + " " + trace.completions);
        // 롤백된 요청이 받은 파일을 지우는 일도 끝난 뒤다.
        require(state().equals(before), "A rolled back request left rows or files");
    }

    // ---- 동시 요청 ----

    /** 기존 줄만 고치는 두 수정. 뒤 요청은 여행지 행에서 기다렸다가 이어서 저장하고, 마지막 값이 남는다. */
    private void sameUpdateRace() throws Exception {
        for (DestinationType type : DestinationType.values()) {
            String place = place();
            long id = seed(type, place, false);
            State before = state();
            Raced raced = race(() -> update(id, form(type, place, 1, 2, "en", "ja")),
                    () -> update(id, form(type, place, 1, 3, "en", "ja")));
            raced.first.committed("ok");
            raced.second.committed("ok");
            requireWait("same-update-race", raced);
            requireRows(before, rows(type, "~destinations 1", "~X_info 1", "~X_info_translations 3", "~destination_translations 3"));
            require("이름 3".equals(jdbc.queryForObject(
                    "SELECT name FROM destination_translations WHERE destination_id = ? AND language_code = 'ko'", String.class, id)),
                    "The last update was not kept");
        }
    }

    /**
     * 서로 다른 여행지의 수정. 작은 표에서는 실행 계획에 따라 잠기는 범위가 달라질 수 있어 대기 여부를 정해 두지 않고
     * 관측한 값이 수정 전후에 같은지만 본다. 맞닿은 행의 간격 잠금을 피하려고 사이에 다른 여행지를 둔다.
     */
    private void otherUpdateRace() throws Exception {
        for (var pair : List.of(List.of(DestinationType.ATTRACTION, DestinationType.ATTRACTION),
                List.of(DestinationType.CAFE, DestinationType.RESTAURANTS))) {
            String firstPlace = place();
            long first = seed(pair.get(0), firstPlace, true);
            seed(pair.get(0), place(), true);
            String secondPlace = place();
            long second = seed(pair.get(1), secondPlace, true);
            State before = state();
            Raced raced = race(() -> update(first, second(pair.get(0), firstPlace)),
                    () -> update(second, second(pair.get(1), secondPlace)));
            raced.first.committed("ok");
            raced.second.committed("ok");
            System.out.printf("C4_OBSERVED other-update-race %s-%s wait=%s%n", pair.get(0), pair.get(1), raced.lock);
            var expected = updatedRows(pair.get(0));
            updatedRows(pair.get(1)).forEach((key, count) -> expected.merge(key, count, Integer::sum));
            requireRows(before, expected);
        }
    }

    private void registerRace() throws Exception {
        State before = state();
        Raced raced = race(() -> register(first(DestinationType.CAFE, place())),
                () -> register(first(DestinationType.RESTAURANTS, place())));
        raced.first.committed("ok");
        raced.second.committed("ok");
        System.out.printf("C4_OBSERVED register-race CAFE-RESTAURANTS wait=%s%n", raced.lock);
        var expected = registeredRows(DestinationType.CAFE, false);
        expected.replaceAll((key, count) -> count * 2);
        requireRows(before, expected);
    }

    private static void requireWait(String scenario, Raced raced) {
        System.out.printf("C4_LOCK_WAIT %s %s%n", scenario, raced.lock);
        require(DESTINATION_ROW.equals(raced.lock), "Unexpected wait of the second request: " + raced.lock);
    }

    // ---- 07-4 이전부터 있던 결함의 현재 결과 ----

    /** 상세정보 행이 없는 여행지의 수정. 번역하지 않는 값은 오류 없이 사라지고, 나머지는 외래 키에서 실패한다. */
    private void knownMissingInfo() throws Exception {
        for (DestinationType type : DestinationType.values()) {
            String place = place();
            var bare = first(type, place);
            own(bare, "Info", null);
            own(bare, "AmenityIds", null);
            register(bare);
            long id = idOf(place);
            State before = state();

            Trace phone = request(() -> update(id, onlyPhone(type, place)));
            phone.committed("ok");
            require(phone.steps.stream().anyMatch(step -> step.label().equals("update:" + subtype(type) + "_info@rr#0"))
                    && state().equals(before), "The lost value differs: " + phone.summary());

            var texts = first(type, place);
            own(texts, "AmenityIds", null);
            rolledBack(request(() -> update(id, texts)), "sql-1452", before);

            var amenities = onlyPhone(type, place);
            own(amenities, "AmenityIds", List.of(amenity(type)));
            rolledBack(request(() -> update(id, amenities)), "sql-1452", before);
        }
    }

    private DestinationForm onlyPhone(DestinationType type, String place) {
        var form = first(type, place);
        BeanWrapper bean = wrap(form);
        String info = subtype(type) + "Info";
        var phone = create(bean.getPropertyType(info));
        wrap(phone).setPropertyValue("contactNumber", "02-000-0000");
        bean.setPropertyValue(info, phone);
        bean.setPropertyValue(info + "Translations", new ArrayList<>());
        own(form, "AmenityIds", null);
        return form;
    }

    /** REST 수정은 유형 변경을 막지 않는다. 이전 유형의 행은 남고 새 유형의 상세정보는 생기지 않는다. */
    private void knownTypeChange() throws Exception {
        var type = DestinationType.ATTRACTION;
        String place = place();
        long id = seed(type, place, false);
        State before = state();
        request(() -> put(id, place, "")).committed("ok");
        requireRows(before, rows(type, "~destinations 1", "~destination_translations 1"));
        require("SHOP".equals(jdbc.queryForObject("SELECT type FROM destinations WHERE id = ?", String.class, id))
                && number("SELECT COUNT(*) FROM attraction_info WHERE destination_id = ?", id) == 1
                && number("SELECT COUNT(*) FROM shop_info WHERE destination_id = ?", id) == 0, "Changed type differs");

        String other = place();
        long otherId = seed(type, other, false);
        State next = state();
        rolledBack(request(() -> put(otherId, other, ",\"shopAmenityIds\":[\"13\"]")), "sql-1452", next);
    }

    private Object put(long id, String place, String more) throws Exception {
        controller.update(id, json.readTree("""
                {"regionId":"3","type":"SHOP","season":"SPRING","googlePlaceId":"%s","categoryIds":["2","1"],"mainCategoryId":"2",
                 "translations":[{"languageCode":"ko","name":"이름 1"}],"shopInfo":{"contactNumber":"02-000-0000"}%s}"""
                .formatted(place, more)));
        return "ok";
    }

    private void knownNullTranslation() throws Exception {
        var type = DestinationType.ACTIVITY;
        String place = place();
        State before = state();
        request(() -> register(withNullTranslation(first(type, place)))).committed("ok");
        requireRows(before, rows(type, "+destinations 1", "+destination_translations 1", "+X_info 1", "+X_info_translations 3",
                "+destination_categories 2", "+X_amenities 2"));
        State saved = state();
        rolledBack(request(() -> update(idOf(place), withNullTranslation(first(type, place)))), "NullPointerException", saved);
    }

    private static DestinationForm withNullTranslation(DestinationForm form) {
        form.setTranslations(new ArrayList<>(Arrays.asList(null, form.getTranslations().get(0))));
        return form;
    }

    /**
     * 두 관리자가 같은 번역 언어를 함께 추가하면 뒤 요청이 실패한다. 뒤 요청은 기다리기 전에 읽기 시점이 정해져,
     * 앞 요청이 추가한 줄을 보지 못하고 다시 넣다가 유일 키에 걸린다.
     */
    private void knownStaleUpdate() throws Exception {
        var type = DestinationType.ATTRACTION;
        String place = place();
        long id = seed(type, place, false);
        State before = state();
        Raced raced = race(() -> update(id, form(type, place, 1, 2, "en", "ja", "zh-CN")),
                () -> update(id, form(type, place, 1, 3, "en", "ja", "zh-CN")));
        raced.first.committed("ok");
        require(raced.second.outcome.equals("sql-1062") && raced.second.finished(ROLLED_BACK),
                "The second update differs: " + raced.second.outcome + " " + raced.second.completions);
        requireWait("known-stale-update", raced);
        requireRows(before, rows(type, "~destinations 1", "~X_info 1", "~X_info_translations 3", "+X_info_translations 1",
                "~destination_translations 3", "+destination_translations 1"));
    }

    // ---- 입력 ----

    /** 처음 등록하는 값. 한국어, 영어, 일본어 번역이 있다. */
    private static DestinationForm first(DestinationType type, String place) {
        return form(type, place, 1, 1, "en", "ja");
    }

    /** 고친 값. 일본어를 비우고 중국어를 추가하며 지역, 카테고리, 편의시설도 바꾼다. */
    private static DestinationForm second(DestinationType type, String place) {
        return form(type, place, 2, 2, "en", "zh-CN");
    }

    /**
     * @param relations 지역, 카테고리, 편의시설의 판. 1과 2는 카테고리와 편의시설을 하나씩만 함께 갖는다.
     * @param texts     나머지 값의 판
     * @param languages 한국어 말고 채울 번역 언어. 고르지 않은 언어의 칸은 비어 있다.
     */
    private static DestinationForm form(DestinationType type, String place, int relations, int texts, String... languages) {
        var filled = List.of(languages);
        var form = new DestinationForm();
        form.setType(type);
        form.setGooglePlaceId(place);
        form.setSeason(texts == 1 ? "SPRING" : texts == 2 ? "SUMMER" : "WINTER");
        form.setRegionId(relations == 1 ? 3L : 6L);
        form.setLatitude(new BigDecimal(48 + texts));
        form.setLongitude(new BigDecimal(2 + texts));
        for (DestinationTranslationForm slot : form.getTranslations()) {
            String language = slot.getLanguageCode();
            if (!language.equals("ko") && !filled.contains(language)) continue;
            slot.setName(language.equals("ko") ? "이름 " + texts : "Name " + language + " " + texts);
            slot.setShortDescription("짧은 설명 " + language + " " + texts);
            slot.setDescription(description(language, texts));
        }
        form.setCategoryIds(new ArrayList<>(relations == 1 ? List.of(2L, 1L) : List.of(3L, 1L)));
        form.setMainCategoryId(relations == 1 ? 2L : 3L);
        BeanWrapper bean = wrap(form);
        for (String subtype : SUBTYPES) {
            Object info = create(bean.getPropertyType(subtype + "Info"));
            fill(info, "가", texts);
            bean.setPropertyValue(subtype + "Info", info);
            for (Object slot : (List<?>) bean.getPropertyValue(subtype + "InfoTranslations")) {
                String language = (String) wrap(slot).getPropertyValue("languageCode");
                if (filled.contains(language)) fill(slot, language.substring(0, 1), texts);
            }
            int amenity = 3 * SUBTYPES.indexOf(subtype) + relations;
            bean.setPropertyValue(subtype + "AmenityIds", List.of(amenity, amenity + 1));
        }
        return form;
    }

    private static String description(String language, int texts) {
        return "설명 " + language + " " + texts;
    }

    /** 가장 짧은 칸(10자)에도 들어가면서 칸마다 다른 값을 넣는다. */
    private static void fill(Object target, String prefix, int version) {
        BeanWrapper bean = wrap(target);
        for (var property : bean.getPropertyDescriptors()) {
            String name = property.getName();
            if (property.getWriteMethod() == null || name.equals("languageCode") || name.equals("destinationId")) continue;
            Class<?> type = property.getPropertyType();
            bean.setPropertyValue(name, type == String.class ? prefix + version + name.substring(0, Math.min(7, name.length()))
                    : type == Integer.class ? (Object) (10 * version + name.length())
                    : type == Double.class ? (Object) (version + 0.5) : name.length() % 2 == version % 2);
        }
    }

    private static void own(DestinationForm form, String part, Object value) {
        wrap(form).setPropertyValue(subtype(form.getType()) + part, value);
    }

    private static int amenity(DestinationType type) {
        return 3 * SUBTYPES.indexOf(subtype(type)) + 1;
    }

    /** 카페는 식당의 표를 함께 쓴다. */
    private static String subtype(DestinationType type) {
        return switch (type) {
            case ATTRACTION -> "attraction";
            case ACCOMMODATION -> "accommodation";
            case RESTAURANTS, CAFE -> "restaurant";
            case ACTIVITY -> "activity";
            case SHOP -> "shop";
        };
    }

    private static BeanWrapper wrap(Object target) {
        return PropertyAccessorFactory.forBeanPropertyAccess(target);
    }

    private static Object create(Class<?> type) {
        try {
            return type.getDeclaredConstructor().newInstance();
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException(failure);
        }
    }

    private DestinationForm withPhoto(DestinationForm form) {
        form.setImages(new MultipartFile[]{new Upload(photo)});
        form.setMain(true);
        return form;
    }

    private PreparedKtoPhoto ktoPhoto(boolean main) throws IOException {
        String name = "destinations/" + UUID.randomUUID() + ".jpg";
        Files.createDirectories(uploads().resolve("destinations"));
        Files.write(uploads().resolve(name), photo);
        return new PreparedKtoPhoto("/uploads/" + name, "https://tong.visitkorea.or.kr/cms2/website/10/source.jpg", "content-1",
                "사진", "촬영자", main, Timestamp.valueOf("2026-08-21 03:04:05"));
    }

    /** 실패시킬 여행지를 번호 없이 가리킬 수 있도록 Google Place ID를 매번 새로 쓴다. */
    private synchronized String place() {
        return "place-" + (1000 + ++sequence);
    }

    private long idOf(String place) {
        synchronized (jdbc) {
            return number("SELECT id FROM destinations WHERE google_place_id = ?", place);
        }
    }

    // ---- 실제 진입점 ----

    private Object register(DestinationForm form) {
        return registered(form.getGooglePlaceId(), registration.registerDestination(form, ADMIN, null));
    }

    /** 돌려준 번호가 실제로 저장된 여행지인지 확인한다. 검사용 연결에서 보이므로 이미 커밋된 뒤다. */
    private Object registered(String place, Long id) {
        require(id != null && id == idOf(place), "Returned id differs from the stored destination");
        return "ok";
    }

    private Object update(long id, DestinationForm form) {
        destinations.updateDestination(id, form);
        return "ok";
    }

    /** 수정할 여행지를 만든다. 요청으로 세지 않는다. */
    private long seed(DestinationType type, String place, boolean sources) {
        register(first(type, place));
        long id = idOf(place);
        if (sources) {
            // ko는 고친 설명과 원문이 같아지고, en은 원문에서 벗어나며, ja는 번역과 함께 사라진다.
            source(id, "ko", description("ko", 2), 1);
            source(id, "en", "Original", 0);
            source(id, "ja", "原文", 1);
        }
        return id;
    }

    private void source(long destination, String language, String original, int modified) {
        long translation = number("SELECT id FROM destination_translations WHERE destination_id = ? AND language_code = ?",
                destination, language);
        insert("destination_translation_sources", "destination_translation_id", translation, "wikidata_qid", "Q1",
                "source_title", "Title", "source_url", "https://example.invalid/wiki", "source_revision_id", 10,
                "source_language", language, "license_name", "CC BY-SA 4.0", "license_url", "https://example.invalid/license",
                "attribution_text", "Wikipedia", "original_content_sha256", TranslationSourceHash.sha256(original),
                "content_modified", modified, "source_checked_at", "2026-08-21 03:04:05");
    }

    // ---- 기대하는 행 ----

    /** "+표 수"(추가), "-표 수"(삭제), "~표 수"(변경). X는 유형에 맞는 표 이름으로 바꾼다. */
    private static TreeMap<String, Integer> rows(DestinationType type, String... changes) {
        var rows = new TreeMap<String, Integer>();
        for (String change : changes) {
            String[] parts = change.split(" ");
            rows.put(parts[0].replace("X_", subtype(type) + "_"), Integer.valueOf(parts[1]));
        }
        return rows;
    }

    private static TreeMap<String, Integer> registeredRows(DestinationType type, boolean photo) {
        var rows = rows(type, "+destinations 1", "+X_info 1", "+X_info_translations 3", "+destination_translations 3",
                "+destination_categories 2", "+X_amenities 2");
        if (photo) rows.put("+destination_images", 1);
        return rows;
    }

    private static TreeMap<String, Integer> updatedRows(DestinationType type) {
        return rows(type, "~destinations 1", "~X_info 1", "~X_info_translations 2", "-X_info_translations 1",
                "+X_info_translations 1", "~destination_translations 2", "-destination_translations 1",
                "+destination_translations 1", "~destination_translation_sources 2", "-destination_translation_sources 1",
                "+destination_categories 1", "-destination_categories 1", "+X_amenities 1", "-X_amenities 1");
    }

    // ---- 실행과 기록 ----

    /** 앞 요청을 커밋 직전에 멈추고 뒤 요청을 시작해, 뒤 요청이 기다리는지 확인한 뒤 앞 요청을 커밋한다. */
    private Raced race(Action first, Action second) throws Exception {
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
        String lock;
        try {
            await(ready, "first request at commit");
            tail = workers.submit(() -> execute(waiter, second));
            await(waiter.entered, "second request started");
            lock = awaitedLock(holder, waiter, tail);
        } finally {
            allow.countDown();
        }
        lead.get(TIMEOUT, TimeUnit.SECONDS);
        tail.get(TIMEOUT, TimeUnit.SECONDS);
        return new Raced(holder, waiter, lock);
    }

    /**
     * 뒤 요청이 앞 요청의 트랜잭션을 기다리면 그 잠금의 "테이블.인덱스"를, 기다리지 않고 끝나면 "none"을 돌려준다.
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
                            SELECT CONCAT(l.OBJECT_NAME, '.', l.INDEX_NAME)
                            FROM performance_schema.data_lock_waits w
                            JOIN performance_schema.data_locks l ON l.ENGINE_LOCK_ID = w.REQUESTING_ENGINE_LOCK_ID
                            WHERE w.REQUESTING_ENGINE_TRANSACTION_ID = ? AND w.BLOCKING_ENGINE_TRANSACTION_ID = ?
                            """, String.class, requester, owner.get(0));
                    if (!locks.isEmpty()) return locks.get(0);
                }
            }
            if (waiting.isDone()) return "none";
            Thread.sleep(30);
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
            // NullPointerException의 문구는 지역 변수 이름을 담으므로 비교하지 않는다.
            trace.message = failure instanceof NullPointerException ? "" : String.valueOf(failure.getMessage());
            trace.outcome = code != 0 ? "sql-" + code : failure.getClass().getSimpleName();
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

    /** 컬럼 이름과 값을 번갈아 받아 한 행을 넣는다. */
    private void insert(String table, Object... cells) {
        var columns = new ArrayList<String>();
        var values = new ArrayList<Object>();
        for (int index = 0; index < cells.length; index += 2) {
            columns.add((String) cells[index]);
            values.add(cells[index + 1]);
        }
        jdbc.update("INSERT INTO " + table + " (" + String.join(", ", columns) + ") VALUES ("
                + String.join(", ", Collections.nCopies(columns.size(), "?")) + ")", values.toArray());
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
        require(changes.equals(expected), "Changed rows differ: " + changes + " instead of " + expected);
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

    /** @return 시나리오가 기대대로 끝났는지. 실패해도 요청별 기록을 남기고 다음 시나리오로 넘어간다. */
    private boolean execute(Scenario scenario) throws Exception {
        traces.clear();
        Throwable problem = null;
        try {
            scenario.action.run();
            State state = state();
            // 모든 사진 행에 파일이 있고, 행이 없는 파일은 남지 않아야 한다.
            require(state.rows.entrySet().stream().filter(row -> row.getKey().startsWith("destination_images#"))
                    .map(row -> (String) row.getValue().get("image_url")).collect(Collectors.toCollection(TreeSet::new))
                    .equals(state.files.keySet()), "Rows and files do not match");
            require(traces.size() == scenario.requests, "Unexpected request count: " + traces.size());
        } catch (Exception | AssertionError failure) {
            problem = failure;
        }
        // 커밋·롤백 결과, 오류 문구, SQL 본문과 바인딩 순서는 지문으로만 비교한다.
        int number = 0;
        for (Trace trace : List.copyOf(traces)) {
            String detail = trace.outcome + trace.message + trace.completions
                    + trace.steps.stream().map(step -> step.label() + step.sql).collect(Collectors.joining("\n"));
            System.out.printf("C4_REQUEST %s %d %s detail=%s%n", scenario.name, ++number, trace.summary(),
                    sha256(detail.getBytes(StandardCharsets.UTF_8)));
        }
        if (problem != null) {
            Trace last = traces.isEmpty() ? null : traces.get(traces.size() - 1);
            System.out.printf("C4_FAILED %s requests=%d reason=%s last-message=%s%n", scenario.name, traces.size(),
                    String.valueOf(problem).lines().findFirst().orElse(""),
                    last == null ? "-" : last.message.lines().filter(line -> !line.isBlank()).findFirst().orElse(""));
            return false;
        }
        System.out.printf("C4_RESULT %s integrity=OK %s data=%s%n", scenario.name, scenario.result,
                sha256(state().normalized().getBytes(StandardCharsets.UTF_8)));
        return true;
    }

    private static byte[] jpeg() throws IOException {
        var bytes = new ByteArrayOutputStream();
        require(ImageIO.write(new BufferedImage(3, 2, BufferedImage.TYPE_INT_RGB), "jpg", bytes), "Unable to create a photo");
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

    private interface Edit {
        void apply(DestinationForm form);
    }

    private record Scenario(String name, int requests, String result, Script action) {}

    private record Raced(Trace first, Trace second, String lock) {}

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
        /** 이 요청이 연 트랜잭션들의 결과. */
        private final List<Integer> completions = new ArrayList<>();
        private Connection connection;
        private volatile long connectionId;
        private String outcome = "none";
        private String message = "";

        /** @param atCommit 커밋 직전에 실행한다. 예외를 던지면 그 트랜잭션이 롤백된다. */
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
