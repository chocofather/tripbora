import ch.qos.logback.classic.Level;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tripbora.controller.admin.AdminDestinationImportController;
import com.tripbora.dto.destinationimport.DestinationUpdatePreview;
import com.tripbora.dto.destinationimport.DestinationUpdatePreview.Selection;
import com.tripbora.model.User;
import com.tripbora.model.UserRole;
import com.tripbora.security.CustomUserDetails;
import com.tripbora.service.destination.DestinationService;
import com.tripbora.service.destinationimport.DestinationImportUpdateService;
import com.zaxxer.hikari.HikariDataSource;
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
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import javax.sql.DataSource;
import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Proxy;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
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
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 합성 MySQL에서 기존 여행지 JSON 보강의 병합·보호·원자성·동시 저장과 커밋 결과 안내를 확인한다.
 *
 * <p>실제 Controller·서비스·Mapper와 운영과 같은 {@link JdbcTransactionManager}를 조립한다. 드라이버와 MySQL 사이에는
 * 로컬 중계기를 두어, 원하는 순간에 실제 연결을 끊는다. 예외를 만들어 던지지 않으므로 드라이버와 커넥션 풀이 실제로
 * 내는 예외가 서비스까지 올라온다.
 *
 * <p>저장된 데이터({@code data})와 화면에 돌려준 안내({@code answer})를 따로 출력한다. 데이터는 두 번들이 항상 같아야 하고,
 * 안내는 I4-2에서 바꾼 경우에만 달라야 한다. 비교기가 단계별 기대값과 대조한다.
 */
public class I4Verification {
    private static final int TIMEOUT = 25;
    private static final String CONSTRAINTS = "fk=31 check=3 unique=14 triggers=9";
    /** 비교하는 표와 행을 구분하는 키. */
    private static final Map<String, String> TABLES = tables();
    private static final long ADMIN = 1L;
    /** 미리 넣어 둔 보호 기록을 남긴 다른 관리자. */
    private static final long OTHER_ADMIN = 2L;
    private static final long PARIS = 3L;
    private static final long SEOUL = 5L;
    private static final long LYON = 6L;
    private static final String BODY = "translations.en.description";
    private static final String PROTECTION_INSERT = "insert:destination_field_protections";
    private static final int COMMITTED = TransactionSynchronization.STATUS_COMMITTED;
    private static final int ROLLED_BACK = TransactionSynchronization.STATUS_ROLLED_BACK;
    private static final int UNCONFIRMED = TransactionSynchronization.STATUS_UNKNOWN;
    private static final ThreadLocal<Trace> TRACE = new ThreadLocal<>();

    private final boolean candidate;
    private final String url;
    private final String password;
    private final JdbcTemplate jdbc;
    private final Relay relay;
    /** 운영처럼 HikariCP를 쓰는 조립과, 풀 없이 드라이버에 직접 연결하는 조립. */
    private final App app;
    private final App direct;
    private final ObjectMapper json = new ObjectMapper();
    private final ExecutorService workers = Executors.newFixedThreadPool(2);
    private final List<Trace> traces = new ArrayList<>();
    private final List<Trace> previews = new ArrayList<>();
    private int sequence;

    private I4Verification(String stage, String password) throws Exception {
        this.password = password;
        candidate = stage.equals("candidate");
        require(candidate == exists("com.tripbora.service.destination.DestinationUpdateStore")
                && candidate != exists("com.tripbora.service.destinationimport.DestinationUpdateStore"), "Bundle does not match " + stage);
        relay = new Relay("i4-mysql", 3306);
        String options = "/tripbora_i4_fixture?sslMode=DISABLED&allowPublicKeyRetrieval=true"
                + "&connectTimeout=5000&socketTimeout=35000&sessionVariables=innodb_lock_wait_timeout=20";
        url = "jdbc:mysql://127.0.0.1:" + relay.port() + options;
        // 검사용 조회는 중계기를 거치지 않는 별도 연결 하나를 쓴다.
        jdbc = new JdbcTemplate(new SingleConnectionDataSource("jdbc:mysql://i4-mysql:3306" + options, "tripbora_i4_runner", password, true));
        app = new App(true);
        direct = new App(false);
    }

    private static Map<String, String> tables() {
        var tables = new LinkedHashMap<String, String>();
        for (String name : List.of("users", "categories", "country_categories", "amenities", "amenity_translations", "destinations",
                "destination_translations", "destination_images")) tables.put(name, "id");
        tables.put("category_destination_types", "category_id, destination_type");
        tables.put("amenity_destination_types", "amenity_id, destination_type");
        tables.put("destination_categories", "destination_id, category_id");
        tables.put("destination_translation_sources", "destination_translation_id");
        tables.put("destination_field_protections", "destination_id, field_path");
        for (String type : List.of("attraction", "accommodation", "restaurant", "activity", "shop")) {
            tables.put(type + "_info", "destination_id");
            tables.put(type + "_info_translations", "id");
            tables.put(type + "_amenities", type + "_id, amenity_id");
        }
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

    private final class App implements AutoCloseable {
        private final DataSource source;
        private final SqlSessionTemplate session;
        private final AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
        private final AdminDestinationImportController controller;

        private App(boolean pooled) throws Exception {
            if (pooled) {
                var pool = new HikariDataSource();
                pool.setJdbcUrl(url);
                pool.setUsername("tripbora_i4_runner");
                pool.setPassword(password);
                pool.setMaximumPoolSize(4);
                source = pool;
            } else {
                source = new DriverManagerDataSource(url, "tripbora_i4_runner", password);
            }
            var config = new Configuration();
            config.setMapUnderscoreToCamelCase(true);
            var factory = new SqlSessionFactoryBean();
            factory.setDataSource(source);
            factory.setConfiguration(config);
            factory.setTypeAliasesPackage("com.tripbora.model");
            factory.setMapperLocations(new PathMatchingResourcePatternResolver().getResources("classpath:mapper/*.xml"));
            factory.setPlugins(new SqlTrace());
            session = new SqlSessionTemplate(factory.getObject());

            context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("i4",
                    Map.of("custom.upload-path", System.getProperty("java.io.tmpdir"))));
            context.register(Transactions.class);
            // Spring Boot가 자동 구성하는 것과 같은 종류다. 커밋 예외를 다른 예외로 바꾸므로 종류가 다르면 결과도 달라진다.
            context.registerBean("transactionManager", PlatformTransactionManager.class, () -> new JdbcTransactionManager(source));
            Constructor<?> constructor = DestinationImportUpdateService.class.getConstructors()[0];
            var seen = new HashSet<Class<?>>(Set.of(PlatformTransactionManager.class, DestinationService.class));
            for (Class<?> type : constructor.getParameterTypes()) register(type, seen);
            context.refresh();
            // 보강 서비스는 DestinationService의 상수만 쓴다. 관계없는 의존성을 끌어오지 않게 연결하지 않는다.
            var service = (DestinationImportUpdateService) constructor.newInstance(Arrays.stream(constructor.getParameterTypes())
                    .map(type -> type == DestinationService.class ? null : context.getBean(type)).toArray());
            controller = new AdminDestinationImportController(null, null, service);
        }

        private void register(Class<?> type, Set<Class<?>> seen) {
            if (!type.getName().startsWith("com.tripbora.") || !seen.add(type)) return;
            if (type.isAnnotationPresent(Mapper.class)) {
                registerMapper(type);
                return;
            }
            require(!type.isInterface(), "Unexpected contract " + type.getName());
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
            if (source instanceof HikariDataSource pool) pool.close();
        }
    }

    /** 조립 도중 실패하면 중계기 스레드가 남으므로 실패한 실행은 명시적으로 끝낸다. */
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
        String password = System.getenv("I4_TEST_PASSWORD");
        require(args.length == 1 && password != null && !password.isBlank(), "Missing isolated runner credential");
        Path tmp = Path.of("/tmp");
        require(Files.getFileStore(tmp).type().equals("tmpfs") && !Files.isSymbolicLink(tmp), "Expected tmpfs");
        var runner = new I4Verification(args[0], password);
        try {
            runner.run();
        } finally {
            runner.close();
        }
    }

    private void close() throws IOException {
        app.close();
        direct.close();
        workers.shutdownNow();
        relay.close();
    }

    /** DB 없이 조립과 중계기의 세 가지 끊기를 확인하고, 비교기와 맞춰 볼 시나리오 목록을 출력한다. */
    private static void checkBundle(String stage) throws Exception {
        var runner = new I4Verification(stage, null);
        try {
            checkRelay();
            for (Scenario scenario : runner.scenarios())
                System.out.printf("I4_SCENARIO %s requests=%d %s%n", scenario.name, scenario.requests, scenario.result);
            System.out.println("I4_BUNDLE_OK " + stage + " " + CONSTRAINTS);
        } finally {
            runner.close();
        }
    }

    /** 받은 패킷을 세고 OK 패킷으로 답하는 가짜 서버로 중계기의 동작만 확인한다. */
    private static void checkRelay() throws Exception {
        for (Cut cut : Cut.values()) {
            var received = new ArrayList<String>();
            try (var server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
                 var relay = new Relay("127.0.0.1", server.getLocalPort());
                 var client = new Socket(InetAddress.getLoopbackAddress(), relay.port())) {
                Thread answering = Relay.thread(() -> {
                    try (Socket peer = server.accept()) {
                        var input = new DataInputStream(peer.getInputStream());
                        while (true) {
                            received.add(new String(Relay.packet(input), 4, 6, StandardCharsets.ISO_8859_1));
                            peer.getOutputStream().write(new byte[]{1, 0, 0, 1, 0});
                        }
                    } catch (IOException closed) {
                        // 중계기가 연결을 끊으면 끝난다.
                    }
                });
                client.setSoTimeout(5_000);
                var input = new DataInputStream(client.getInputStream());
                client.getOutputStream().write(query("SELECT 1"));
                require(Relay.packet(input).length == 5, "The relay lost an answer");
                relay.arm(cut);
                client.getOutputStream().write(query(cut == Cut.BEFORE_WRITE ? "INSERT INTO destination_field_protections" : "COMMIT"));
                boolean closed;
                try {
                    closed = input.read() == -1;
                } catch (java.net.SocketException reset) {
                    closed = true;
                }
                answering.join(5_000);
                require(closed && !answering.isAlive() && relay.done() && received.size() == (cut == Cut.AFTER_COMMIT ? 2 : 1),
                        "The relay did not cut the connection as " + cut + ": " + received);
            }
        }
    }

    /** 질의 속성을 쓰는 드라이버처럼 명령 바이트와 본문 사이에 두 바이트가 더 있는 COM_QUERY. */
    private static byte[] query(String sql) {
        byte[] text = sql.getBytes(StandardCharsets.UTF_8);
        byte[] packet = Arrays.copyOf(new byte[]{(byte) (text.length + 3), 0, 0, 0, 3, 0, 1}, text.length + 7);
        System.arraycopy(text, 0, packet, 7, text.length);
        return packet;
    }

    private List<Scenario> scenarios() {
        return List.of(
                new Scenario("selected-merge", 3, "selected=saved others=kept wikipedia=marked first-protection=kept", this::selectedMerge),
                new Scenario("info-types", 6, "types=6 info=created original=copied-to-ko", this::infoTypes),
                new Scenario("relations", 2, "add=kept-existing replace=removed-others main=moved", this::relations),
                new Scenario("region-place", 1, "region=moved place-id=saved coordinates=paired", this::regionPlace),
                new Scenario("rollback", 11, "steps=10 rows=unchanged retry=ok", this::rollback),
                new Scenario("partial", 4, "failed=rolled-back others=kept retry=missing-only", this::partial),
                new Scenario("conflict", 7, "value=conflict protection=conflict deleted=conflict ticket=single-use", this::conflict),
                new Scenario("same-race", 2, "first=saved second=conflict waits=1", this::sameRace),
                new Scenario("other-race", 4, "destinations=separate observed=2", this::otherRace),
                new Scenario("lost-write", 8, "rows=unchanged retry=ok", () -> lost(Cut.BEFORE_WRITE)),
                new Scenario("commit-not-sent", 8, "rows=unchanged retry=ok", () -> lost(Cut.BEFORE_COMMIT)),
                new Scenario("commit-unanswered", 6, "rows=committed-once retry=nothing-left", () -> lost(Cut.AFTER_COMMIT)));
    }

    private void run() throws Exception {
        require("tripbora_i4_fixture".equals(jdbc.queryForObject("SELECT DATABASE()", String.class)), "Wrong schema");
        require(number("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND engine = 'InnoDB'")
                == TABLES.size() + 1 && number("SELECT COUNT(*) FROM i4_fixture_fault") == 1, "Unexpected fixture tables");
        require("서울".equals(jdbc.queryForObject("SELECT region_name FROM country_categories WHERE id = ?", String.class, SEOUL)),
                "Korean fixture text is damaged");
        String engine = jdbc.queryForObject("SELECT CONCAT(VERSION(),' ',@@transaction_isolation)", String.class);
        require(engine != null && engine.matches("9\\.2\\.0\\S* REPEATABLE-READ"), "Unexpected MySQL engine settings");
        System.out.println("I4_DB " + engine);
        requireConstraints();
        System.out.println("I4_CONSTRAINTS " + CONSTRAINTS);
        List<Scenario> scenarios = scenarios();
        for (Scenario scenario : scenarios) execute(scenario);
        System.out.println("I4_RUN COMPLETE " + scenarios.size());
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
        require(CONSTRAINTS.equals(counts) && number("SELECT @@foreign_key_checks") == 1, "Fixture constraints differ: " + counts);
        try {
            jdbc.update("INSERT INTO destinations (season, user_id, region_id, is_public) VALUES ('SPRING', ?, ?, 2)", ADMIN, SEOUL);
        } catch (DataAccessException refused) {
            require(sqlCode(refused) == 3819, "CHECK probe failed for another reason: " + sqlCode(refused));
            return;
        }
        throw new AssertionError("CHECK constraint is not enforced");
    }

    /** 선택한 필드만 저장하고 나머지 언어·사진·출처는 그대로 둔다. */
    private void selectedMerge() throws Exception {
        Place place = attraction();
        HttpSession session = session();
        State before = state();
        String token = token(session, file(place.item("""
                "translations":{"ko":{"description":"선택하지 않은 본문"},
                  "en":{"shortDescription":"Summary","description":"Merged body"},"ja":{"name":"場所"}}""")),
                select(0, false, "translations.en.shortDescription", BODY, "translations.ja.name"));
        apply(session, token).updated(3);
        requireRows(before, "~destination_translations", "+destination_translations", "~destination_translation_sources",
                "+destination_field_protections*3");
        require(place.text("en").equals("Merged body") && place.text("ko").equals("관리자가 쓴 본문") && place.modified() == 1,
                "Merged text differs");
        status(session, token, "UPDATED");

        // 원문으로 되돌리면 수정 표시가 풀리고, 이미 보호 중인 필드는 처음 기록이 남는다.
        State merged = state();
        apply(session, token(session, file(place.item("""
                "translations":{"ko":{"description":"관리자가 다시 고른 본문"},"en":{"description":"Old body"}}""")),
                select(0, false, BODY, "translations.ko.description"))).updated(2);
        requireRows(merged, "~destination_translations*2", "~destination_translation_sources");
        require(place.modified() == 0 && number("SELECT protected_by FROM destination_field_protections WHERE destination_id = ? AND field_path = ?",
                place.id, "translations.ko.description") == OTHER_ADMIN, "The first protection record changed");
    }

    /** 운영정보가 없던 여섯 유형에 기본 선택(빈 칸 보강)으로 저장한다. */
    private void infoTypes() throws Exception {
        for (var type : new LinkedHashMap<>(Map.of("ATTRACTION", "openingHours", "ACCOMMODATION", "roomType", "RESTAURANTS", "mainMenu",
                "CAFE", "mainMenu", "ACTIVITY", "requiredTime", "SHOP", "mainProducts")).entrySet().stream().sorted(Map.Entry.comparingByKey()).toList()) {
            Place place = place(type.getKey(), "KTO_TOURAPI", SEOUL);
            HttpSession session = session();
            State before = state();
            apply(session, token(session, file(place.item("""
                    "type":"%1$s","amenities":["WIFI"],
                    "info":{"%2$s":"원문","parkingAvailable":true,"translations":{"en":{"%2$s":"Original"}}}"""
                    .formatted(type.getKey(), type.getValue()))), new Selection(0, null, false, null, false))).updated(5);
            String table = switch (type.getKey()) {
                case "RESTAURANTS", "CAFE" -> "restaurant";
                default -> type.getKey().toLowerCase(Locale.ROOT);
            };
            requireRows(before, "+" + table + "_info", "+" + table + "_info_translations*2", "+" + table + "_amenities",
                    "+destination_field_protections*5");
        }
    }

    private void relations() throws Exception {
        Place place = attraction();
        HttpSession session = session();
        State before = state();
        apply(session, token(session, file(place.item("\"categories\":[\"FixtureGarden\"]")), select(0, false, "categories"))).updated(1);
        requireRows(before, "+destination_categories", "+destination_field_protections");

        State added = state();
        apply(session, token(session, file(place.item("""
                "categories":["FixtureGarden"],"mainCategory":"FixtureGarden","amenities":["ELEVATOR"]""")),
                select(0, true, "categories", "mainCategory", "amenities"))).updated(3);
        requireRows(added, "-destination_categories*2", "~destination_categories", "-attraction_amenities", "+attraction_amenities",
                "+destination_field_protections*2");
    }

    private void regionPlace() throws Exception {
        Place place = place("ATTRACTION", "WIKIDATA", PARIS);
        HttpSession session = session();
        State before = state();
        apply(session, token(session, file(place.item("""
                "season":"SPRING","region":{"country":"프랑스","city":"리옹"},"latitude":45.764,"longitude":4.8357""",
                "ChIJ-fixture-region-01")), select(0, false, "season", "regionId", "latitude", "longitude", "googlePlaceId"))).updated(5);
        requireRows(before, "~destinations", "+destination_field_protections*5");
        require("SPRING 6 45.76400000 4.83570000 ChIJ-fixture-region-01".equals(jdbc.queryForObject(
                "SELECT CONCAT_WS(' ', season, region_id, latitude, longitude, google_place_id) FROM destinations WHERE id = ?",
                String.class, place.id)), "Stored destination differs");
    }

    /** 어느 쓰기에서 실패해도 앞서 쓴 값까지 모두 되돌아가고, 다시 미리 보고 보내면 저장된다. */
    private void rollback() throws Exception {
        Place place = attraction();
        HttpSession session = session();
        String file = file(place.item("""
                "type":"ATTRACTION","season":"SPRING","categories":["FixtureGarden"],"mainCategory":"FixtureGarden",
                "amenities":["ELEVATOR"],"translations":{"en":{"description":"Merged body"}},
                "info":{"openingHours":"11:00","translations":{"en":{"openingHours":"Open 11:00"}}}"""));
        Selection fields = select(0, false, BODY, "info.openingHours", "info.translations.en.openingHours", "season", "categories",
                "mainCategory", "amenities");
        State before = state();
        var writes = new LinkedHashMap<String, String>();
        writes.put("TEXT", "update:destination_translations");
        writes.put("SOURCE", "update:destination_translation_sources");
        writes.put("INFO", "update:attraction_info");
        writes.put("INFO_TEXT", "insert:attraction_info_translations");
        writes.put("BASE", "update:destinations");
        writes.put("CATEGORY", "insert:destination_categories");
        writes.put("MAIN", "update:destination_categories");
        writes.put("AMENITY", "insert:attraction_amenities");
        writes.put("PROTECTION", PROTECTION_INSERT);
        for (var write : writes.entrySet()) {
            String token = token(session, file, fields);
            Trace trace = failing(write.getKey(), place, () -> apply(session, token));
            trace.answered("FAILED", ROLLED_BACK);
            require(trace.steps.get(trace.steps.size() - 1).label().equals(write.getValue() + "@rr#error") && state().equals(before),
                    "Injected failure differs or left rows: " + write.getKey() + " " + trace.summary());
        }
        // 모두 저장한 뒤 커밋을 보내기 직전에 실패하는 경우.
        String token = token(session, file, fields);
        request(() -> app.controller.applyUpdate(approval(token), session, null, admin()), () -> {
            throw new IllegalStateException("commit refused");
        }).answered("FAILED", ROLLED_BACK);
        require(state().equals(before), "A refused commit left rows");

        apply(session, token(session, file, fields)).updated(8);
        requireRows(before, "~destination_translations", "~destination_translation_sources", "~attraction_info",
                "+attraction_info_translations*2", "~destinations", "+destination_categories", "~destination_categories",
                "+attraction_amenities", "+destination_field_protections*8");
    }

    private Trace failing(String fault, Place target, Action<Trace> action) throws Exception {
        jdbc.update("UPDATE i4_fixture_fault SET fault = ?, target = ? WHERE id = 1", fault, target.id);
        try {
            return action.run();
        } finally {
            jdbc.update("UPDATE i4_fixture_fault SET fault = NULL, target = NULL WHERE id = 1");
        }
    }

    /** 한 파일의 가운데 여행지만 실패하면 그 여행지만 되돌아가고, 다시 미리 보면 빠진 여행지에만 저장할 것이 남는다. */
    private void partial() throws Exception {
        List<Place> places = List.of(attraction(), attraction(), attraction());
        String file = file(places.stream().map(place -> place.item(body("Merged body"))).toArray(String[]::new));
        Selection[] fields = {select(0, false, BODY), select(1, false, BODY), select(2, false, BODY)};
        HttpSession session = session();
        State before = state();
        var rows = preview(app, session, file, fields);
        apply(session, rows.get(0).token()).updated(1);
        failing("PROTECTION", places.get(1), () -> apply(session, rows.get(1).token())).answered("FAILED", ROLLED_BACK);
        apply(session, rows.get(2).token()).updated(1);
        requireRows(before, "~destination_translations*2", "~destination_translation_sources*2", "+destination_field_protections*2");

        var again = preview(app, session, file, fields);
        require(again.get(0).token() == null && again.get(2).token() == null, "A saved destination can be saved again");
        apply(session, again.get(1).token()).updated(1);
        requireRows(before, "~destination_translations*3", "~destination_translation_sources*3", "+destination_field_protections*3");
    }

    /** 미리보기 뒤에 달라진 여행지에는 아무것도 쓰지 않는다. 확인하지 않았거나 이미 쓴 티켓은 SQL도 보내지 않는다. */
    private void conflict() throws Exception {
        HttpSession session = session();
        List<Action<Integer>> changes = new ArrayList<>();
        List<Place> places = List.of(attraction(), attraction(), attraction());
        changes.add(() -> jdbc.update("UPDATE destination_translations SET description = '그사이 고친 본문' WHERE destination_id = ? AND language_code = 'ko'",
                places.get(0).id));
        changes.add(() -> jdbc.update("INSERT INTO destination_field_protections (destination_id, field_path, protected_by) VALUES (?, 'season', ?)",
                places.get(1).id, OTHER_ADMIN));
        changes.add(() -> jdbc.update("DELETE FROM destinations WHERE id = ?", places.get(2).id));
        for (int index = 0; index < places.size(); index++) {
            String token = token(session, file(places.get(index).item(body("Merged body"))), select(0, false, BODY));
            changes.get(index).run();
            State changed = state();
            apply(session, token).answered("CONFLICT", ROLLED_BACK);
            require(state().equals(changed), "A conflict wrote rows: " + index);
        }

        Place place = attraction();
        String token = token(session, file(place.item(body("Merged body"))), select(0, false, BODY));
        State before = state();
        request(() -> app.controller.applyUpdate(new DestinationUpdatePreview.ApplyRequest(token, false, true, true), session, null, admin()))
                .refused();
        apply(session(), token).refused();
        require(state().equals(before), "A refused ticket wrote rows");
        apply(session, token).updated(1);
        apply(session, token).refused();
        requireRows(before, "~destination_translations", "~destination_translation_sources", "+destination_field_protections");
    }

    /** 두 관리자가 같은 여행지를 저장하면 뒤 요청은 여행지 잠금을 기다렸다가 충돌로 끝난다. */
    private void sameRace() throws Exception {
        Place place = attraction();
        HttpSession first = session();
        HttpSession second = session();
        String winner = token(first, file(place.item(body("First body"))), select(0, false, BODY));
        String loser = token(second, file(place.item(body("Second body"))), select(0, false, BODY));
        State before = state();
        Race race = race(first, winner, second, loser);
        require("destinations.PRIMARY".equals(race.lock), "Unexpected wait of the second request: " + race.lock);
        race.first.updated(1);
        race.second.answered("CONFLICT", ROLLED_BACK);
        requireRows(before, "~destination_translations", "~destination_translation_sources", "+destination_field_protections");
        require(place.text("en").equals("First body"), "The second request replaced the first");
    }

    /**
     * 서로 다른 여행지의 동시 저장. 같은 지역을 쓸 때의 대기와 같은 Place ID의 중복 확인은 Phase 09로 넘긴 기존 동작이므로
     * 옳고 그름을 판정하지 않고, 관찰한 값이 두 번들에서 같은지만 비교기가 확인한다.
     */
    private void otherRace() throws Exception {
        for (boolean samePlaceId : List.of(false, true)) {
            Place[] places = samePlaceId ? new Place[]{place("ATTRACTION", "WIKIDATA", PARIS), place("ATTRACTION", "WIKIDATA", LYON)}
                    : new Place[]{attraction(), attraction()};
            HttpSession[] sessions = {session(), session()};
            String[] tokens = new String[2];
            for (int index = 0; index < 2; index++) tokens[index] = token(sessions[index], samePlaceId
                            ? file(places[index].item("\"key\":\"place\"", "ChIJ-fixture-shared-01")) : file(places[index].item(body("Merged body"))),
                    select(0, false, samePlaceId ? "googlePlaceId" : BODY));
            Race race = race(sessions[0], tokens[0], sessions[1], tokens[1]);
            race.first.updated(1);
            if (!samePlaceId) race.second.updated(1);
            System.out.printf("I4_OBSERVED other-race %s wait=%s second=%s%n", samePlaceId ? "same-place-id" : "same-region",
                    race.lock == null ? "none" : race.lock, race.second.answer);
        }
    }

    /**
     * 저장 도중, 커밋을 보내기 직전, 커밋이 끝났지만 응답을 받기 전에 실제 연결을 끊는다.
     *
     * <p>데이터는 MySQL이 정한다. 커밋을 받지 못했으면 되돌아가고, 받았으면 남는다. 안내는 서비스가 정한다. 적용본은 커밋을
     * 보냈는지만 보므로 커넥션 풀이 있든 없든 같다. 기준본은 이어진 롤백의 예외 종류를 보므로 풀이 있는지에 따라 달랐다.
     */
    private void lost(Cut cut) throws Exception {
        for (App target : List.of(app, direct)) {
            boolean pooled = target == app;
            Place place = attraction();
            HttpSession session = session();
            String file = file(place.item(body("Merged body")));
            String token = preview(target, session, file, select(0, false, BODY)).get(0).token();
            State before = state();
            relay.arm(cut);
            Trace trace = apply(target, session, token);
            require(relay.done(), "The connection was not cut: " + trace.summary());
            awaitClosed(trace.connectionId);

            boolean unknown = candidate ? cut != Cut.BEFORE_WRITE : pooled;
            trace.answered(unknown ? "UNKNOWN" : "FAILED", UNCONFIRMED);
            String[] saved = {"~destination_translations", "~destination_translation_sources", "+destination_field_protections"};
            requireRows(before, cut == Cut.AFTER_COMMIT ? saved : new String[0]);

            // 안내가 무엇이든 결과 확인은 읽기만 하고, 같은 티켓은 다시 저장하지 않는다.
            status(session, token, trace.answer);
            apply(target, session, token).refused();
            requireRows(before, cut == Cut.AFTER_COMMIT ? saved : new String[0]);

            // 새로 미리 보면 실제로 저장된 값이 보인다.
            var row = preview(target, session, file, select(0, false, BODY)).get(0);
            require((row.token() == null) == (cut == Cut.AFTER_COMMIT) && row.changes().stream()
                    .anyMatch(change -> change.path().equals(BODY) && change.changed() != (cut == Cut.AFTER_COMMIT)), "The new preview is stale");
            if (row.token() != null) apply(target, session, row.token()).updated(1);
            requireRows(before, saved);
        }
    }

    private void awaitClosed(long connectionId) throws InterruptedException {
        require(connectionId > 0, "The request did not reach MySQL");
        for (int attempt = 0; attempt < 250; attempt++) {
            if (number("SELECT COUNT(*) FROM performance_schema.threads WHERE PROCESSLIST_ID = ?", connectionId) == 0) return;
            Thread.sleep(40);
        }
        throw new AssertionError("MySQL kept the lost connection");
    }

    private static String body(String text) {
        return "\"translations\":{\"en\":{\"description\":\"" + text + "\"}}";
    }

    private static String file(String... items) {
        return "{\"version\":1,\"destinations\":[" + String.join(",", items) + "]}";
    }

    private static Selection select(int index, boolean replaceRelations, String... fields) {
        return new Selection(index, null, false, Set.of(fields), replaceRelations);
    }

    private String token(HttpSession session, String file, Selection selection) throws Exception {
        var row = preview(app, session, file, selection).get(0);
        require(row.token() != null, "Nothing can be saved: " + row.status() + " " + row.message());
        return row.token();
    }

    private List<DestinationUpdatePreview.Row> preview(App target, HttpSession session, String file, Selection... selections) throws Exception {
        Trace trace = new Trace(null);
        previews.add(trace);
        TRACE.set(trace);
        try {
            var preview = (DestinationUpdatePreview) body(target.controller.updatePreview(
                    new DestinationUpdatePreview.Request(file, List.of(selections)), session, null, admin()));
            require(preview.fileErrors().isEmpty() && preview.rows().size() == selections.length, "Preview failed: " + preview.fileErrors());
            // 미리보기마다 새로 만드는 토큰만 가린다.
            trace.reply = json.writeValueAsString(preview).replaceAll("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}", "token");
            return preview.rows();
        } finally {
            TRACE.remove();
        }
    }

    /** 세 API가 모두 상태와 관계없이 200과 no-store로 응답하는 기존 계약을 함께 확인한다. */
    private static Object body(ResponseEntity<?> response) {
        require(response.getStatusCode().value() == 200 && "no-store".equals(response.getHeaders().getCacheControl()), "HTTP contract differs");
        return response.getBody();
    }

    private Trace apply(HttpSession session, String token) {
        return apply(app, session, token);
    }

    private Trace apply(App target, HttpSession session, String token) {
        return request(() -> target.controller.applyUpdate(approval(token), session, null, admin()));
    }

    private static DestinationUpdatePreview.ApplyRequest approval(String token) {
        return new DestinationUpdatePreview.ApplyRequest(token, true, true, true);
    }

    private void status(HttpSession session, String token, String expected) {
        Trace trace = request(() -> app.controller.updateStatus(new DestinationUpdatePreview.StatusRequest(token), session, null, admin()));
        trace.answered(expected);
        require(trace.steps.isEmpty(), "Reading the result used the database");
    }

    private Place attraction() {
        Place place = place("ATTRACTION", "KTO_TOURAPI", SEOUL);
        jdbc.update("INSERT INTO attraction_info (destination_id, opening_hours) VALUES (?, '10:00')", place.id);
        jdbc.update("INSERT INTO attraction_amenities (attraction_id, amenity_id) VALUES (?, 1)", place.id);
        jdbc.update("INSERT INTO destination_field_protections VALUES (?, 'translations.ko.description', ?, '2026-01-01 00:00:00')",
                place.id, OTHER_ADMIN);
        return place;
    }

    private Place place(String type, String source, long region) {
        int number = 900000 + ++sequence;
        String external = source.equals("WIKIDATA") ? "Q" + number : String.valueOf(number);
        jdbc.update("INSERT INTO destinations (season, user_id, region_id, type, source_type, external_content_id) VALUES ('ALL_SEASONS', ?, ?, ?, ?, ?)",
                ADMIN, region, type, source, external);
        long id = number("SELECT LAST_INSERT_ID()");
        jdbc.update("INSERT INTO destination_translations (destination_id, language_code, name, short_description, description) VALUES"
                + " (?, 'ko', ?, '관리자가 쓴 요약', '관리자가 쓴 본문')", id, "장소 " + number);
        jdbc.update("INSERT INTO destination_translations (destination_id, language_code, name, description) VALUES (?, 'en', ?, 'Old body')",
                id, "Place " + number);
        jdbc.update("""
                INSERT INTO destination_translation_sources (destination_translation_id, wikidata_qid, source_title, source_url,
                    source_revision_id, source_language, license_name, license_url, attribution_text, original_content_sha256, source_checked_at)
                SELECT id, 'Q1', 'Page', 'https://en.wikipedia.org/wiki/Page', 1, 'en', 'CC BY-SA 4.0',
                    'https://creativecommons.org/licenses/by-sa/4.0/', 'Wikipedia', UNHEX(SHA2(description, 256)), '2026-01-01 00:00:00'
                FROM destination_translations WHERE destination_id = ? AND language_code = 'en'
                """, id);
        jdbc.update("INSERT INTO destination_categories (destination_id, category_id, is_main) VALUES (?, 1, 1), (?, 2, 0)", id, id);
        jdbc.update("INSERT INTO destination_images (destination_id, image_url, is_main) VALUES (?, '/uploads/fixture.jpg', 1)", id);
        return new Place(id, source.equals("WIKIDATA") ? "wikidataQid" : "tourApiContentId", external);
    }

    private final class Place {
        private final long id;
        private final String externalField;
        private final String externalId;

        private Place(long id, String externalField, String externalId) {
            this.id = id;
            this.externalField = externalField;
            this.externalId = externalId;
        }

        private String item(String fields) {
            return item(fields, null);
        }

        private String item(String fields, String placeId) {
            return "{\"external\":{\"" + externalField + "\":\"" + externalId + "\""
                    + (placeId == null ? "" : ",\"googlePlaceId\":\"" + placeId + "\"") + "}," + fields + "}";
        }

        private String text(String language) {
            return jdbc.queryForObject("SELECT description FROM destination_translations WHERE destination_id = ? AND language_code = ?",
                    String.class, id, language);
        }

        private long modified() {
            return number("SELECT s.content_modified + 0 FROM destination_translation_sources s JOIN destination_translations t"
                    + " ON t.id = s.destination_translation_id WHERE t.destination_id = ?", id);
        }
    }

    private static CustomUserDetails admin() {
        var user = new User();
        user.setId(ADMIN);
        user.setUserRole(UserRole.ADMIN);
        return new CustomUserDetails(user);
    }

    /** 보강 서비스가 쓰는 속성 읽기·쓰기만 지원하는 세션. */
    private static HttpSession session() {
        var attributes = new ConcurrentHashMap<String, Object>();
        return (HttpSession) Proxy.newProxyInstance(I4Verification.class.getClassLoader(), new Class<?>[]{HttpSession.class},
                (self, method, arguments) -> switch (method.getName()) {
                    case "getAttribute" -> attributes.get((String) arguments[0]);
                    case "setAttribute" -> {
                        attributes.put((String) arguments[0], arguments[1]);
                        yield null;
                    }
                    case "removeAttribute" -> {
                        attributes.remove((String) arguments[0]);
                        yield null;
                    }
                    default -> throw new AssertionError("Unexpected session call " + method.getName());
                });
    }

    private record Race(Trace first, Trace second, String lock) {}

    /** 앞 요청을 커밋 직전에 멈추고 뒤 요청을 시작해, 뒤 요청이 기다린 잠금의 "테이블.인덱스"를 함께 돌려준다. */
    private Race race(HttpSession firstSession, String first, HttpSession secondSession, String second) throws Exception {
        var ready = new CountDownLatch(1);
        var allow = new CountDownLatch(1);
        Trace holder = new Trace(() -> {
            ready.countDown();
            await(allow, "allow commit");
        });
        Trace waiter = new Trace(null);
        traces.add(holder);
        traces.add(waiter);
        Future<?> lead = workers.submit(() -> execute(holder, () -> app.controller.applyUpdate(approval(first), firstSession, null, admin())));
        Future<?> tail;
        String lock;
        try {
            await(ready, "first request at commit");
            tail = workers.submit(() -> execute(waiter, () -> app.controller.applyUpdate(approval(second), secondSession, null, admin())));
            await(waiter.entered, "second request started");
            lock = awaitedLock(holder, waiter, tail);
        } finally {
            allow.countDown();
        }
        lead.get(TIMEOUT, TimeUnit.SECONDS);
        tail.get(TIMEOUT, TimeUnit.SECONDS);
        return new Race(holder, waiter, lock);
    }

    /**
     * 뒤 요청이 앞 요청의 트랜잭션을 기다리면 그 잠금의 이름을, 기다리지 않고 끝나면 null을 돌려준다.
     *
     * <p>스레드 번호로는 판정하지 않는다. 앞 요청이 방금 넣은 행의 암묵적 잠금은 부딪힌 뒤 요청의 스레드가 대신
     * 명시적 잠금으로 만들어, BLOCKING_THREAD_ID가 소유자가 아닌 뒤 요청을 가리킬 수 있다.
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
                System.out.println("I4_LOCK_WAIT " + locks.get(0) + " owner=first");
                return locks.get(0);
            }
            if (waiting.isDone()) return null;
            Thread.sleep(30);
        }
        // 다시 실행하지 않고도 원인을 가릴 수 있게 잠금 상태를 남긴다.
        System.out.printf("I4_LOCK_TIMEOUT first=connection:%d,transactions:%s second=connection:%d,transactions:%s%n",
                holder.connectionId, transactions(holder), waiter.connectionId, transactions(waiter));
        jdbc.queryForList("""
                SELECT t.PROCESSLIST_ID AS connection, l.ENGINE_TRANSACTION_ID AS trx, l.OBJECT_NAME AS table_name,
                       l.INDEX_NAME AS index_name, l.LOCK_MODE AS lock_mode, l.LOCK_STATUS AS lock_status
                FROM performance_schema.data_locks l LEFT JOIN performance_schema.threads t ON t.THREAD_ID = l.THREAD_ID
                WHERE l.LOCK_STATUS = 'WAITING' OR l.LOCK_TYPE = 'TABLE'
                """).forEach(lock -> System.out.println("I4_LOCK_TIMEOUT lock " + lock));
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

    private Trace request(Action<ResponseEntity<?>> action) {
        return request(action, null);
    }

    private Trace request(Action<ResponseEntity<?>> action, Check atCommit) {
        Trace trace = new Trace(atCommit);
        traces.add(trace);
        execute(trace, action);
        return trace;
    }

    private void execute(Trace trace, Action<ResponseEntity<?>> action) {
        TRACE.set(trace);
        try {
            var result = (DestinationUpdatePreview.Result) body(action.run());
            trace.answer = result.status();
            trace.changedFields = result.changedFields();
            // 취소와 불명은 I4-2에서 바꾼 부분이다. 문구는 여기서 확인하고 지문에는 나머지 값만 남긴다.
            boolean unsettled = List.of("FAILED", "UNKNOWN").contains(result.status());
            require(!unsettled || result.message().contains(result.status().equals("FAILED") ? "변경을 모두 취소했습니다"
                    : "자동 재시도하지 말고 실제 여행지의 반영 상태를 확인해 주세요"), "Message does not match " + result.status());
            trace.reply = unsettled ? "unsettled " + result.destinationId() + " " + result.changedFields() : json.writeValueAsString(result);
        } catch (Exception | AssertionError failure) {
            trace.answer = failure.getClass().getSimpleName();
            trace.reply = String.valueOf(failure.getMessage());
        } finally {
            TRACE.remove();
        }
    }

    private static int sqlCode(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause())
            if (cause instanceof SQLException sql) return sql.getErrorCode();
        return 0;
    }

    /** 모든 표의 전체 컬럼. */
    private State state() {
        var rows = new LinkedHashMap<String, Map<String, Object>>();
        TABLES.forEach((table, key) -> {
            for (var row : jdbc.queryForList("SELECT * FROM " + table + " ORDER BY " + key)) {
                var copy = new LinkedHashMap<>(row);
                copy.replaceAll((column, value) -> value instanceof byte[] bytes ? HexFormat.of().formatHex(bytes) : value);
                rows.put(table + "#" + Arrays.stream(key.split(", ")).map(column -> String.valueOf(row.get(column)))
                        .collect(Collectors.joining(",")), copy);
            }
        });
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
        previews.clear();
        try {
            scenario.action.run();
            require(number("SELECT COUNT(*) FROM destination_translation_sources s JOIN destination_translations t"
                    + " ON t.id = s.destination_translation_id"
                    + " WHERE s.content_modified <> (UNHEX(SHA2(t.description, 256)) <> s.original_content_sha256)") == 0,
                    "A Wikipedia source does not match its text");
            require(traces.size() == scenario.requests, "Unexpected request count: " + traces.size());
        } catch (Exception | AssertionError failure) {
            // 실패한 요청의 결과를 함께 남겨 다시 실행하지 않고도 원인을 좁힐 수 있게 한다.
            Trace last = traces.isEmpty() ? null : traces.get(traces.size() - 1);
            System.out.printf("I4_FAILED %s requests=%d last=%s reply=%s%n", scenario.name, traces.size(),
                    last == null ? "-" : last.summary() + "=" + last.answer, last == null ? "-" : last.reply.lines().findFirst().orElse(""));
            throw failure;
        }
        var all = new ArrayList<>(previews);
        all.addAll(traces);
        System.out.printf("I4_RESULT %s integrity=OK %s answer=%s tx=%s order=%s data=%s sql=%s reply=%s%n", scenario.name, scenario.result,
                traces.stream().map(trace -> trace.answer).collect(Collectors.joining("|")),
                traces.stream().map(Trace::transactions).collect(Collectors.joining("|")),
                traces.stream().map(Trace::summary).collect(Collectors.joining("|")),
                sha256(state().normalized()),
                sha256(all.stream().flatMap(trace -> trace.steps.stream()).map(step -> step.label() + step.sql).collect(Collectors.joining("\n"))),
                sha256(all.stream().map(trace -> trace.reply).collect(Collectors.joining("\n"))));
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

    /** 연결을 끊는 순간. */
    enum Cut { BEFORE_WRITE, BEFORE_COMMIT, AFTER_COMMIT }

    /**
     * 드라이버와 MySQL 사이에서 패킷을 그대로 넘기다가 지정한 순간에 한 번만 양쪽 연결을 끊는다.
     * 커밋 응답을 버릴 때는 MySQL이 성공으로 답한 것을 확인한 뒤에 끊는다.
     */
    static final class Relay implements AutoCloseable {
        private final ServerSocket listener = new ServerSocket(0, 16, InetAddress.getLoopbackAddress());
        private final String host;
        private final int port;
        private final Set<Socket> open = ConcurrentHashMap.newKeySet();
        private Cut armed;
        private boolean cut;

        Relay(String host, int port) throws IOException {
            this.host = host;
            this.port = port;
            thread(() -> {
                while (!listener.isClosed()) {
                    try {
                        connect(listener.accept());
                    } catch (IOException closed) {
                        // 닫히면 끝나고, 서버에 연결하지 못하면 드라이버가 끊긴 연결로 처리한다.
                    }
                }
            });
        }

        int port() {
            return listener.getLocalPort();
        }

        synchronized void arm(Cut next) {
            require(armed == null, "The previous cut is still waiting");
            armed = next;
            cut = false;
        }

        synchronized boolean done() {
            return cut && armed == null;
        }

        /** 명령과 질의 속성 두 바이트 뒤에 본문이 온다. 드라이버는 COMMIT을 일반 질의로 보낸다. */
        private synchronized Cut take(byte[] packet) {
            if (armed == null || packet.length < 5 || packet[4] != 3) return null;
            String sql = new String(packet, 5, packet.length - 5, StandardCharsets.UTF_8);
            boolean matched = armed == Cut.BEFORE_WRITE ? sql.contains("INSERT INTO destination_field_protections")
                    : sql.length() < 16 && sql.strip().toUpperCase(Locale.ROOT).endsWith("COMMIT");
            if (!matched) return null;
            Cut taken = armed;
            armed = null;
            return taken;
        }

        private synchronized void markCut() {
            cut = true;
        }

        private void connect(Socket client) throws IOException {
            open.add(client);
            Socket server;
            try {
                server = new Socket(host, port);
            } catch (IOException unreachable) {
                client.close();
                throw unreachable;
            }
            open.add(server);
            client.setTcpNoDelay(true);
            server.setTcpNoDelay(true);
            var dropAnswer = new java.util.concurrent.atomic.AtomicBoolean();
            thread(() -> pump(client, server, packet -> {
                Cut taken = take(packet);
                if (taken == Cut.AFTER_COMMIT) dropAnswer.set(true);
                return taken == null || taken == Cut.AFTER_COMMIT;
            }));
            thread(() -> pump(server, client, packet -> {
                if (!dropAnswer.get()) return true;
                require(packet[4] == 0, "MySQL did not commit");
                return false;
            }));
        }

        private void pump(Socket from, Socket to, java.util.function.Predicate<byte[]> forward) {
            try (from; to) {
                var input = new DataInputStream(new BufferedInputStream(from.getInputStream()));
                var output = to.getOutputStream();
                while (true) {
                    byte[] packet = packet(input);
                    if (!forward.test(packet)) {
                        markCut();
                        return;
                    }
                    output.write(packet);
                }
            } catch (IOException closed) {
                // 한쪽이 끊기면 다른 쪽도 닫는다.
            } finally {
                open.remove(from);
                open.remove(to);
            }
        }

        /** 길이 3바이트, 순번 1바이트와 본문으로 된 MySQL 패킷 하나. */
        static byte[] packet(DataInputStream input) throws IOException {
            byte[] header = new byte[4];
            input.readFully(header);
            int length = (header[0] & 255) | (header[1] & 255) << 8 | (header[2] & 255) << 16;
            byte[] packet = Arrays.copyOf(header, length + 4);
            input.readFully(packet, 4, length);
            return packet;
        }

        static Thread thread(Runnable action) {
            var thread = new Thread(action, "i4-relay");
            thread.setDaemon(true);
            thread.start();
            return thread;
        }

        @Override
        public void close() throws IOException {
            listener.close();
            for (Socket socket : open) socket.close();
        }
    }

    private interface Action<T> {
        T run() throws Exception;
    }

    private interface Check {
        void run() throws Exception;
    }

    private record Scenario(String name, int requests, String result, Check action) {}

    private record State(Map<String, Map<String, Object>> rows) {
        /** 실행마다 달라지는 시각만 가린 전체 데이터. */
        private String normalized() {
            return rows.entrySet().stream().map(row -> row.getKey() + row.getValue().entrySet().stream().map(cell -> cell.getKey() + "="
                    + (cell.getValue() != null && cell.getKey().endsWith("_at") ? "set" : cell.getValue())).toList())
                    .collect(Collectors.joining("\n"));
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
        private String answer = "none";
        private String reply = "";
        private int changedFields;

        /** @param atCommit 커밋을 보내기 직전에 실행한다. 예외를 던지면 커밋을 보내지 않고 롤백한다. */
        private Trace(Check atCommit) {
            this.atCommit = atCommit;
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

        /** 커밋(C), 롤백(R), 연결이 끊겨 Spring도 결과를 모름(?). 트랜잭션을 열지 않았으면 "-". */
        private String transactions() {
            return completions.isEmpty() ? "-" : completions.stream()
                    .map(status -> status == COMMITTED ? "C" : status == ROLLED_BACK ? "R" : "?").collect(Collectors.joining(","));
        }

        private void answered(String expected, Integer... statuses) {
            require(answer.equals(expected) && completions.equals(List.of(statuses)),
                    "Expected " + expected + " but was " + answer + " " + transactions() + " " + reply + " " + summary());
        }

        private void updated(int fields) {
            answered("UPDATED", COMMITTED);
            require(changedFields == fields, "Changed fields differ: " + changedFields);
        }

        /** 저장 권한이 없는 요청은 SQL을 한 번도 보내지 않는다. */
        private void refused() {
            answered("INVALID");
            require(steps.isEmpty(), "A refused request used the database");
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
            // 보호 기록은 선택한 필드의 집합 순서로 저장해 실행마다 순서가 다르다. 행 수는 저장된 데이터로 확인한다.
            boolean counted = invocation.getMethod().getName().equals("update") && !name.equals(PROTECTION_INSERT);
            Object result;
            try {
                result = invocation.proceed();
            } catch (Throwable failure) {
                trace.steps.add(new Step(name, scope, "error", sql));
                throw failure;
            }
            trace.steps.add(new Step(name, scope, counted ? String.valueOf(result) : null, sql));
            return result;
        }
    }
}
