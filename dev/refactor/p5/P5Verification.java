import com.tripbora.dto.MyPageTravelInfoBookmarkDto;
import com.tripbora.dto.TravelInfoDetailDto;
import com.tripbora.dto.TravelInfoListItemDto;
import com.tripbora.model.TravelInfoContentType;
import com.tripbora.repository.bookmark.BookmarkMapper;
import com.tripbora.service.bookmark.ContentBookmarkService;
import com.tripbora.service.bookmark.MyPageBookmarkService;
import com.tripbora.service.file.FileUploadService;
import com.tripbora.service.kto.KtoFestivalImageDownloadService;
import com.tripbora.service.travelinfo.FestivalAdminService;
import com.tripbora.service.travelinfo.FestivalDetailService;
import com.tripbora.service.travelinfo.TravelInfoService;
import com.tripbora.service.travelinfo.structured.StructuredContentService;
import com.tripbora.service.travelinfo.structured.StructuredImagePolicy;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.executor.Executor;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.plugin.Intercepts;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.plugin.Signature;
import org.apache.ibatis.scripting.defaults.RawSqlSource;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.ResultHandler;
import org.apache.ibatis.session.RowBounds;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.unit.DataSize;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.lang.reflect.Constructor;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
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

/** 합성 MySQL과 임시 폴더에서 실제 서비스·Mapper로 여행정보·축제의 북마크 표시, 삭제 순서, 롤백과 경합을 확인한다. */
public class P5Verification {
    private static final long LATE_MEMBER = 1L;
    private static final long MEMBER = 2L;
    private static final long OTHER = 3L;
    private static final long GENERAL = 1L;
    private static final long FESTIVALS = 2L;
    private static final long HIDDEN = 3L;
    private static final long LISTED = 4L;
    private static final long CLOSING = 5L;
    private static final int TIMEOUT = 25;
    private static final String CONSTRAINTS = "fk=9 check=5 unique=9 triggers=2";
    private static final LocalDateTime CREATED = LocalDateTime.of(2026, 1, 2, 3, 4, 5);
    private static final List<String> MAPPERS = List.of("Bookmark", "MyPageBookmark", "TravelInfo", "FestivalInfo",
            "InfoCategory");
    private static final List<String> TABLES = List.of("users", "info_categories", "info_category_translations", "travel_info",
            "travel_info_translations", "festival_info", "festival_info_translations", "info_periods", "info_images", "bookmarks");
    /** 북마크 표시·쓰기·삭제에서 쓰지 않는 의존성. 쓰게 되면 NullPointerException으로 드러난다. */
    private static final Set<String> UNUSED = Set.of("PostService", "CourseService", "CountryCategoryService",
            "DestinationImageService", "HomeFestivalRegionService");
    /** 삭제가 실행하는 SQL의 순서. 북마크 SQL을 소유한 모듈이 바뀌어도 이 목록은 그대로여야 한다. */
    private static final List<String> DELETE_ORDER = List.of("lock:travel_info", "select:info_images", "delete:bookmarks",
            "delete:travel_info");
    private static final ThreadLocal<Trace> TRACE = new ThreadLocal<>();

    private final JdbcTemplate jdbc;
    private final DataSourceTransactionManager transactions;
    private final SqlSessionTemplate session;
    private final Path root;
    private final TravelInfoService articles;
    private final FestivalAdminService festivalAdmin;
    private final FestivalDetailService festivals;
    private final ContentBookmarkService bookmarks;
    private final MyPageBookmarkService myPage;
    private final ExecutorService workers = Executors.newFixedThreadPool(2);
    private final List<Trace> traces = new ArrayList<>();
    private int sequence;

    private P5Verification(String stage, String password, Path root) throws Exception {
        String url = password == null ? "jdbc:tripbora-offline:"
                : "jdbc:mysql://p5-mysql:3306/tripbora_p5_fixture?sslMode=DISABLED&allowPublicKeyRetrieval=true"
                        + "&connectTimeout=5000&socketTimeout=35000&sessionVariables=innodb_lock_wait_timeout=20";
        var source = new DriverManagerDataSource(url, "tripbora_p5_runner", password);
        // 검사용 조회는 서비스의 트랜잭션과 섞이지 않게 별도 연결 하나를 쓴다.
        jdbc = new JdbcTemplate(new SingleConnectionDataSource(url, "tripbora_p5_runner", password, true));
        transactions = new DataSourceTransactionManager(source);
        var config = new Configuration();
        config.setMapUnderscoreToCamelCase(true);
        var factory = new SqlSessionFactoryBean();
        factory.setDataSource(source);
        factory.setConfiguration(config);
        factory.setTypeAliasesPackage("com.tripbora.model");
        factory.setMapperLocations(MAPPERS.stream()
                .map(name -> new ClassPathResource("mapper/" + name + "Mapper.xml")).toArray(Resource[]::new));
        factory.setPlugins(new SqlTrace());
        session = new SqlSessionTemplate(factory.getObject());
        this.root = root;

        articles = build(TravelInfoService.class);
        festivalAdmin = build(FestivalAdminService.class);
        festivals = build(FestivalDetailService.class);
        bookmarks = build(ContentBookmarkService.class);
        myPage = build(MyPageBookmarkService.class);
        for (Class<?> type : List.of(TravelInfoService.class, FestivalAdminService.class)) {
            List<Class<?>> dependencies = List.of(constructor(type).getParameterTypes());
            boolean contract = dependencies.stream().anyMatch(dependency -> dependency.getSimpleName().equals("TravelInfoBookmarks"));
            require(dependencies.contains(BookmarkMapper.class) == stage.equals("baseline")
                    && contract == stage.equals("candidate"), "Bundle does not match " + stage + ": " + type.getSimpleName());
        }
    }

    /** 생성자를 따라가며 실제 서비스와 Mapper를 Spring 트랜잭션 프록시로 조립한다. 두 번들이 같은 러너를 쓰게 하는 부분이다. */
    @SuppressWarnings("unchecked")
    private <T> T build(Class<T> type) throws ReflectiveOperationException {
        Constructor<?> constructor = constructor(type);
        var arguments = new ArrayList<Object>();
        for (Class<?> dependency : constructor.getParameterTypes()) arguments.add(resolve(dependency));
        constructor.setAccessible(true);
        Object service = constructor.newInstance(arguments.toArray());
        if (!type.isAnnotationPresent(Service.class)) return (T) service;
        var factory = new ProxyFactory(service);
        factory.setProxyTargetClass(true);
        factory.addAdvice(new TransactionInterceptor(transactions, new AnnotationTransactionAttributeSource()));
        return (T) factory.getProxy();
    }

    private Object resolve(Class<?> type) throws ReflectiveOperationException {
        if (type.isAnnotationPresent(Mapper.class))
            return session.getConfiguration().hasMapper(type) ? session.getMapper(type) : null;
        if (type == String.class) return uploads().toString();
        if (type == DataSize.class) return DataSize.ofMegabytes(10);
        if (UNUSED.contains(type.getSimpleName())) return null;
        // 적용본에만 있는 계약은 커뮤니티의 구현으로 조립한다.
        if (type.getName().equals("com.tripbora.travelinfo.contract.TravelInfoBookmarks"))
            return build(Class.forName("com.tripbora.community.application.TravelInfoBookmarkService"));
        // I3-2부터 축제 관리 서비스는 사진 파일의 삭제만 계약으로 받는다. 구현은 전과 같은 다운로드 서비스다.
        if (type.getName().equals("com.tripbora.travelinfo.contract.FestivalImageFiles"))
            return build(KtoFestivalImageDownloadService.class);
        require(type.getName().startsWith("com.tripbora.") && !type.isInterface(), "Unexpected dependency " + type.getName());
        return build(type);
    }

    private static Constructor<?> constructor(Class<?> type) {
        Constructor<?>[] constructors = type.getDeclaredConstructors();
        return constructors.length == 1 ? constructors[0] : Arrays.stream(constructors)
                .filter(candidate -> candidate.isAnnotationPresent(Autowired.class)).findFirst().orElseThrow();
    }

    public static void main(String[] args) throws Exception {
        require(args.length >= 1 && List.of("baseline", "candidate").contains(args[0]), "Expected baseline or candidate");
        if (args.length == 2 && args[1].equals("--check-bundle")) {
            checkBundle(args[0]);
            return;
        }
        String password = System.getenv("P5_TEST_PASSWORD");
        require(args.length == 1 && password != null && !password.isBlank(), "Missing isolated runner credential");
        Path tmp = Path.of("/tmp");
        require(Files.getFileStore(tmp).type().equals("tmpfs") && !Files.isSymbolicLink(tmp), "Expected tmpfs");
        var runner = new P5Verification(args[0], password, Files.createTempDirectory(tmp, "p5-files-"));
        try {
            runner.run();
        } finally {
            runner.workers.shutdownNow();
        }
    }

    /** DB 없이 서비스 조립, 삭제 SQL, 파일 삭제 경로와 본문 이미지 JSON을 확인하고 비교기와 맞춰 볼 시나리오 목록을 출력한다. */
    private static void checkBundle(String stage) throws Exception {
        Path root = Files.createTempDirectory("p5-bundle-");
        var runner = new P5Verification(stage, null, root);
        try {
            var labels = new TreeSet<String>();
            for (Object statement : runner.session.getConfiguration().getMappedStatements())
                if (statement instanceof MappedStatement mapped && !mapped.getId().contains("!")
                        && mapped.getSqlSource() instanceof RawSqlSource) labels.add(label(mapped.getBoundSql(null).getSql()));
            require(labels.containsAll(DELETE_ORDER) && labels.containsAll(List.of("insert:bookmarks", "select:bookmarks",
                    "update:travel_info")), "Statement is missing in the bundle: " + labels);

            var uploads = runner.build(FileUploadService.class);
            String thumbnail = runner.upload("thumbnails", "jpg");
            String content = runner.upload("content", "webp");
            String festival = runner.upload("festivals", "jpg");
            require(uploads.deleteTravelInfoThumbnail(thumbnail) && uploads.deleteTravelInfoContentImage(content)
                    && runner.build(KtoFestivalImageDownloadService.class).deleteDownloadedFestivalImage(festival)
                    && runner.files().isEmpty(), "Managed file cannot be deleted");
            var structured = runner.build(StructuredContentService.class);
            require(structured.collectImageUrls(structured.readStored(document(content), StructuredImagePolicy.TRAVEL_INFO))
                    .equals(Set.of(content)), "Structured fixture is not readable");
            for (Scenario scenario : runner.scenarios())
                System.out.printf("P5_SCENARIO %s requests=%d %s%n", scenario.name, scenario.requests, scenario.result);
            System.out.println("P5_BUNDLE_OK " + stage + " " + CONSTRAINTS);
        } finally {
            runner.workers.shutdownNow();
            try (Stream<Path> walk = Files.walk(root)) {
                for (Path path : walk.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }

    private List<Scenario> scenarios() {
        return List.of(
                new Scenario("list-display", 5, "own=marked others=unmarked other-types=unmarked guest=no-query festival=marked",
                        this::listDisplay),
                new Scenario("detail-display", 6, "own=marked guest=unmarked views=counted hidden=404 wrong-screen=404",
                        this::detailDisplay),
                new Scenario("bookmark-write", 6, "add=once remove=once hidden=404 missing=404 views=kept", this::bookmarkWrite),
                new Scenario("info-delete", 2, "bookmarks=deleted article=deleted files=after-commit shared-image=kept",
                        this::infoDelete),
                new Scenario("festival-delete", 1, "bookmarks=deleted article=deleted files=after-commit", this::festivalDelete),
                new Scenario("delete-reject", 3, "wrong-type=404 missing=404 rows=unchanged files=unchanged", this::deleteReject),
                new Scenario("info-rollback", 4, "steps=3 rows=unchanged files=unchanged retry=ok", () -> rollback(Screen.INFO)),
                new Scenario("festival-rollback", 4, "steps=3 rows=unchanged files=unchanged retry=ok",
                        () -> rollback(Screen.FESTIVAL)),
                new Scenario("bookmark-delete-race", 8, "bookmark-first=deleted delete-first=404 orphans=0 waits=4",
                        this::bookmarkDeleteRace),
                new Scenario("concurrent-delete", 4, "first=deleted second=404 waits=2", this::concurrentDelete),
                new Scenario("neighbour-bookmark", 4, "neighbour=saved deleted=gone", this::neighbourBookmark),
                new Scenario("mypage", 6, "deleted=removed hidden=removed count=matches", this::myPageList));
    }

    private void run() throws Exception {
        require("tripbora_p5_fixture".equals(jdbc.queryForObject("SELECT DATABASE()", String.class)), "Wrong schema");
        require(number("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND engine = 'InnoDB'")
                == TABLES.size() + 1 && number("SELECT COUNT(*) FROM p5_fixture_fault") == 1, "Unexpected fixture tables");
        String engine = jdbc.queryForObject("SELECT CONCAT(VERSION(),' ',@@transaction_isolation)", String.class);
        require(engine != null && engine.matches("9\\.2\\.0\\S* REPEATABLE-READ"), "Unexpected MySQL engine settings");
        System.out.println("P5_DB " + engine);
        requireConstraints();
        System.out.println("P5_CONSTRAINTS " + CONSTRAINTS);
        List<Scenario> scenarios = scenarios();
        for (Scenario scenario : scenarios) execute(scenario);
        System.out.println("P5_RUN COMPLETE " + scenarios.size());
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
            insert("travel_info", "title", "probe", "content", "probe", "content_format", "BOGUS", "category_id", GENERAL,
                    "user_id", LATE_MEMBER);
        } catch (DataAccessException refused) {
            require(sqlCode(refused) == 3819, "CHECK probe failed for another reason: " + sqlCode(refused));
            return;
        }
        throw new AssertionError("CHECK constraint is not enforced");
    }

    private void listDisplay() throws Exception {
        long first = article(TravelInfoContentType.GENERAL, LISTED);
        long second = article(TravelInfoContentType.GENERAL, LISTED);
        long third = article(TravelInfoContentType.GENERAL, LISTED);
        long festival = article(TravelInfoContentType.FESTIVAL, FESTIVALS);
        // 번호가 같은 다른 유형의 북마크와 다른 회원의 북마크는 표시하지 않는다.
        bookmark(MEMBER, "DESTINATION", first);
        bookmark(MEMBER, "TRAVEL_INFO", second);
        bookmark(OTHER, "TRAVEL_INFO", third);
        bookmark(MEMBER, "TRAVEL_INFO", festival);
        State before = state();
        requireList(TravelInfoContentType.GENERAL, LISTED, MEMBER, "false,true,false", 1);
        requireList(TravelInfoContentType.GENERAL, LISTED, OTHER, "true,false,false", 1);
        requireList(TravelInfoContentType.GENERAL, LISTED, null, "false,false,false", 0);
        requireList(TravelInfoContentType.FESTIVAL, FESTIVALS, MEMBER, "true", 1);
        requireList(TravelInfoContentType.FESTIVAL, FESTIVALS, OTHER, "false", 1);
        require(state().equals(before), "Reading a list changed data");
    }

    /** 최신순이므로 나중에 만든 글이 먼저 나온다. 북마크 조회는 글 수와 관계없이 한 번이다. */
    private void requireList(TravelInfoContentType type, long category, Long member, String expected, int queries) {
        Trace trace = request(() -> {
            List<TravelInfoListItemDto> items = articles.getPublicList(null, type, List.of(category), null, null, "latest", 0, 12);
            articles.populatePublicListBookmarks(items, member);
            return items.stream().map(item -> String.valueOf(item.isBookmarked())).collect(Collectors.joining(","));
        });
        require(trace.outcome.equals(expected) && Collections.frequency(trace.names(), "select:bookmarks") == queries,
                "List differs for " + member + ": " + trace.summary());
    }

    private void detailDisplay() throws Exception {
        long article = article(TravelInfoContentType.GENERAL, GENERAL);
        long festival = article(TravelInfoContentType.FESTIVAL, FESTIVALS);
        long hidden = article(TravelInfoContentType.GENERAL, HIDDEN);
        for (long id : new long[]{article, festival, hidden}) bookmark(MEMBER, "TRAVEL_INFO", id);
        State before = state();
        requireDetail(() -> articles.getPublicDetail(article), MEMBER, "true/1");
        requireDetail(() -> articles.getPublicDetail(article), OTHER, "false/2");
        requireDetail(() -> articles.getPublicDetail(article), null, "false/3");
        requireDetail(() -> festivals.getPublicDetail(festival).getTravelInfo(), MEMBER, "true/1");
        // 거절한 요청은 조회수를 올리지 않는다.
        requireDetail(() -> articles.getPublicDetail(hidden), MEMBER, "http-404");
        requireDetail(() -> festivals.getPublicDetail(article).getTravelInfo(), MEMBER, "http-404");
        requireRows(before, Map.of("~travel_info", 2));
        require(views(article) == 3 && views(festival) == 1 && views(hidden) == 0, "Stored views differ");
    }

    private void requireDetail(Detail detail, Long member, String expected) {
        Trace trace = request(() -> {
            TravelInfoDetailDto shown = detail.read();
            articles.populatePublicDetailBookmark(shown, member);
            return shown.isBookmarked() + "/" + shown.getViews();
        });
        require(trace.outcome.equals(expected), "Detail differs for " + member + ": " + trace.summary());
    }

    private void bookmarkWrite() throws Exception {
        long article = article(TravelInfoContentType.GENERAL, GENERAL);
        long hidden = article(TravelInfoContentType.GENERAL, HIDDEN);
        bookmark(MEMBER, "POST", article);
        bookmark(OTHER, "TRAVEL_INFO", article);
        State before = state();
        for (int attempt = 0; attempt < 2; attempt++) {
            request(() -> add(article, MEMBER)).committed("ok");
            requireRows(before, Map.of("+bookmarks", 1));
            require(count(MEMBER, "TRAVEL_INFO", article) == 1, "Bookmark is missing or duplicated");
        }
        for (int attempt = 0; attempt < 2; attempt++) {
            request(() -> {
                bookmarks.unbookmarkTravelInfo(article, MEMBER);
                return "ok";
            }).committed("ok");
            require(state().equals(before), "Removing a bookmark changed other rows");
        }
        for (long target : new long[]{hidden, 987_654_321L}) {
            Trace refused = request(() -> add(target, MEMBER));
            require(refused.outcome.equals("http-404") && refused.rolledBack() && state().equals(before),
                    "Bookmark was not refused: " + refused.summary());
        }
    }

    private void infoDelete() throws Exception {
        delete(Screen.INFO, full(Screen.INFO), DELETE_ORDER);

        // 본문 이미지는 다른 글이 쓰지 않는 것만 지운다. 참조 수는 본체를 지운 뒤 같은 트랜잭션에서 센다.
        String own = upload("content", "webp");
        String shared = upload("content", "webp");
        structured(shared);
        Article article = full(Screen.INFO);
        jdbc.update("UPDATE travel_info SET content_format = 'STRUCTURED', structured_content = ? WHERE id = ?",
                document(own, shared), article.id);
        var files = new ArrayList<>(article.files);
        files.add(own);
        var order = new ArrayList<>(DELETE_ORDER);
        order.addAll(List.of("select:travel_info", "select:travel_info"));
        delete(Screen.INFO, new Article(article.id, article.neighbour, files), order);
        require(files().containsKey(stored(shared)), "A shared image was deleted");
    }

    private void festivalDelete() throws Exception {
        delete(Screen.FESTIVAL, full(Screen.FESTIVAL), DELETE_ORDER);
    }

    /** 삭제 한 번으로 바뀐 행과 파일이 정확히 그 글의 것뿐인지, 파일은 커밋 직전까지 남아 있는지 확인한다. */
    private void delete(Screen screen, Article article, List<String> order) throws Exception {
        State before = state();
        Trace trace = new Trace(() -> require(files().equals(before.files), "A file was deleted before the commit"));
        traces.add(trace);
        execute(trace, () -> remove(screen, article.id));
        trace.committed("ok");
        require(trace.names().equals(order), "Delete order differs: " + trace.names());
        requireDeleted(screen, article, before);
    }

    private void requireDeleted(Screen screen, Article article, State before) throws IOException {
        requireRows(before, screen.deleted);
        var expected = new TreeMap<>(before.files);
        for (String url : article.files) require(expected.remove(stored(url)) != null, "Fixture file is missing");
        require(files().equals(expected), "Remaining files differ");
        requireGone(article);
    }

    /** 지운 글의 북마크만 사라지고, 번호가 같은 다른 유형과 이웃 글의 북마크는 남아야 한다. */
    private void requireGone(Article article) {
        require(number("SELECT COUNT(*) FROM travel_info WHERE id = ?", article.id) == 0
                && number("SELECT COUNT(*) FROM bookmarks WHERE target_type = 'TRAVEL_INFO' AND target_id = ?", article.id) == 0,
                "Article or its bookmarks remain");
        for (String type : List.of("DESTINATION", "POST", "COURSE"))
            require(count(MEMBER, type, article.id) == 1, "Bookmark of another type was deleted: " + type);
        require(count(MEMBER, "TRAVEL_INFO", article.neighbour) == 1 && count(OTHER, "TRAVEL_INFO", article.neighbour) == 1,
                "Bookmark of another article was deleted");
    }

    private void deleteReject() throws Exception {
        Article general = full(Screen.INFO);
        State before = state();
        requireRejected(Screen.FESTIVAL, general.id, before);
        requireRejected(Screen.FESTIVAL, 987_654_321L, before);
        requireRejected(Screen.INFO, 987_654_321L, before);
    }

    private void requireRejected(Screen screen, long id, State before) throws IOException {
        Trace trace = request(() -> remove(screen, id));
        require(trace.outcome.equals("http-404") && trace.rolledBack() && trace.names().equals(List.of("lock:travel_info"))
                && state().equals(before), "Delete was not refused cleanly: " + trace.summary());
    }

    private void rollback(Screen screen) throws Exception {
        Article article = full(screen);
        State before = state();
        for (String fault : List.of("BOOKMARK", "ARTICLE")) {
            jdbc.update("UPDATE p5_fixture_fault SET fault = ?, target = ? WHERE id = 1", fault, article.id);
            Trace trace;
            try {
                trace = request(() -> remove(screen, article.id));
            } finally {
                jdbc.update("UPDATE p5_fixture_fault SET fault = NULL, target = NULL WHERE id = 1");
            }
            require(trace.outcome.equals("sql-1644") && trace.rolledBack()
                    && trace.names().equals(DELETE_ORDER.subList(0, fault.equals("BOOKMARK") ? 3 : 4)),
                    "Injected failure differs: " + fault + " " + trace.summary());
            require(state().equals(before), "Rolled back delete left rows or files: " + fault);
        }
        // 북마크와 본체를 모두 지운 뒤 커밋만 실패하는 경우
        Trace refused = new Trace(() -> {
            throw new IllegalStateException("commit refused");
        });
        traces.add(refused);
        execute(refused, () -> remove(screen, article.id));
        require(refused.outcome.equals("IllegalStateException") && refused.rolledBack()
                && refused.names().equals(DELETE_ORDER) && state().equals(before),
                "Failure at commit left rows or files: " + refused.summary());

        request(() -> remove(screen, article.id)).committed("ok");
        requireDeleted(screen, article, before);
    }

    private void bookmarkDeleteRace() throws Exception {
        for (Screen screen : Screen.values()) {
            Article added = full(screen);
            State before = state();
            List<Trace> pair = race(() -> add(added.id, LATE_MEMBER), () -> remove(screen, added.id), true);
            pair.get(0).committed("ok");
            pair.get(1).committed("ok");
            requireDeleted(screen, added, before);

            Article removed = full(screen);
            State current = state();
            pair = race(() -> remove(screen, removed.id), () -> add(removed.id, LATE_MEMBER), true);
            pair.get(0).committed("ok");
            require(pair.get(1).outcome.equals("http-404") && pair.get(1).rolledBack(),
                    "A deleted article was bookmarked: " + pair.get(1).summary());
            requireDeleted(screen, removed, current);
        }
    }

    private void concurrentDelete() throws Exception {
        for (Screen screen : Screen.values()) {
            Article article = full(screen);
            State before = state();
            List<Trace> pair = race(() -> remove(screen, article.id), () -> remove(screen, article.id), true);
            pair.get(0).committed("ok");
            require(pair.get(1).outcome.equals("http-404") && pair.get(1).rolledBack()
                    && pair.get(1).names().equals(List.of("lock:travel_info")),
                    "Second delete differs: " + pair.get(1).summary());
            requireDeleted(screen, article, before);
        }
    }

    /** 이웃 글의 북마크가 기다리는지는 MySQL의 실행 계획에 달려 있어 기록만 하고, 저장 결과로 판정한다. */
    private void neighbourBookmark() throws Exception {
        for (Screen screen : Screen.values()) {
            Article article = full(screen);
            List<Trace> pair = race(() -> remove(screen, article.id), () -> add(article.neighbour, LATE_MEMBER), false);
            pair.get(0).committed("ok");
            pair.get(1).committed("ok");
            requireGone(article);
            require(count(LATE_MEMBER, "TRAVEL_INFO", article.neighbour) == 1, "Neighbour bookmark was lost");
        }
    }

    private void myPageList() throws Exception {
        long member = insert("users", "nickname", "FixtureMyPage", "user_role", "USER", "status", "ACTIVE");
        Map<Long, String> names = new LinkedHashMap<>();
        long closing = article(TravelInfoContentType.GENERAL, CLOSING);
        long general = article(TravelInfoContentType.GENERAL, GENERAL);
        long festival = article(TravelInfoContentType.FESTIVAL, FESTIVALS);
        names.put(closing, "closing");
        names.put(general, "general");
        names.put(festival, "festival");
        for (long id : names.keySet()) bookmark(member, "TRAVEL_INFO", id);

        requireMyPage(member, names, "3:festival+general+closing");
        request(() -> remove(Screen.INFO, general)).committed("ok");
        requireMyPage(member, names, "2:festival+closing");
        request(() -> remove(Screen.FESTIVAL, festival)).committed("ok");
        requireMyPage(member, names, "1:closing");
        jdbc.update("UPDATE info_categories SET is_visible = 0 WHERE id = ?", CLOSING);
        requireMyPage(member, names, "0:");
        // 숨긴 글의 북마크는 목록에서만 빠지고 행은 남는다.
        require(count(member, "TRAVEL_INFO", closing) == 1, "Hiding a category deleted a bookmark");
    }

    private void requireMyPage(long member, Map<Long, String> names, String expected) {
        Trace trace = request(() -> {
            var page = myPage.getBookmarks(member, "travel-info", "all", "all", 1);
            return page.getTotalCount() + ":" + page.getBookmarks().stream()
                    .map(item -> names.get(((MyPageTravelInfoBookmarkDto) item).getTargetId())).collect(Collectors.joining("+"));
        });
        require(trace.outcome.equals(expected), "My page differs: " + trace.summary());
    }

    private Object add(long article, long member) {
        bookmarks.bookmarkTravelInfo(article, member);
        return "ok";
    }

    private Object remove(Screen screen, long id) {
        if (screen == Screen.INFO) articles.delete(id);
        else festivalAdmin.delete(id);
        return "ok";
    }

    /** 앞 요청을 커밋 직전에 멈추고 뒤 요청을 시작한다. mustWait이면 뒤 요청이 실제로 그 잠금을 기다릴 때만 진행한다. */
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
            boolean waited = waitedForLock(holder, waiter, tail);
            if (mustWait) require(waited, "Second request did not wait for the first");
            else System.out.println("P5_OBSERVED neighbour " + (waited ? "waited" : "free"));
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

    private static void execute(Trace trace, Action action) {
        TRACE.set(trace);
        try {
            trace.outcome = String.valueOf(action.run());
        } catch (ResponseStatusException refused) {
            trace.outcome = "http-" + refused.getStatusCode().value();
        } catch (Exception failure) {
            int code = sqlCode(failure);
            trace.outcome = code == 0 ? failure.getClass().getSimpleName() : "sql-" + code;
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

    /** 모든 하위 행과 파일, 두 회원의 북마크를 가진 글. 번호가 같은 다른 유형의 북마크와 북마크된 이웃 글을 함께 만든다. */
    private Article full(Screen screen) throws IOException {
        long id = article(screen.type, screen.category);
        long neighbour = article(screen.type, screen.category);
        insert("travel_info_translations", "travel_info_id", id, "language_code", "ko", "title", "title", "content", "<p>x</p>");
        var files = new ArrayList<String>();
        if (screen == Screen.FESTIVAL) {
            insert("festival_info_translations", "info_id", id, "language_code", "en", "event_place", "place");
            for (int index = 1; index <= 2; index++) {
                files.add(upload("festivals", "jpg"));
                insert("info_images", "info_id", id, "image_url", files.get(index - 1), "is_main", index == 1 ? 1 : 0,
                        "is_thumbnail", index == 1 ? 1 : 0, "order_index", index);
            }
        } else {
            files.add(upload("thumbnails", "jpg"));
            insert("info_images", "info_id", id, "image_url", files.get(0), "is_main", 1);
        }
        for (long member : new long[]{MEMBER, OTHER}) {
            bookmark(member, "TRAVEL_INFO", id);
            bookmark(member, "TRAVEL_INFO", neighbour);
        }
        for (String type : List.of("DESTINATION", "POST", "COURSE")) bookmark(MEMBER, type, id);
        return new Article(id, neighbour, files);
    }

    private long article(TravelInfoContentType type, long category) {
        sequence++;
        long id = insert("travel_info", "title", "Article " + sequence, "content", "<p>content</p>", "scope", "DOMESTIC",
                "content_type", type.name(), "category_id", category, "user_id", LATE_MEMBER,
                "created_at", CREATED.plusMinutes(sequence));
        if (type == TravelInfoContentType.FESTIVAL) {
            jdbc.update("INSERT INTO festival_info (info_id, event_place, event_year) VALUES (?, 'place', 2026)", id);
            insert("info_periods", "info_id", id, "start_date", "2026-05-01", "end_date", "2026-05-03");
        }
        return id;
    }

    private void structured(String image) {
        long id = article(TravelInfoContentType.GENERAL, GENERAL);
        jdbc.update("UPDATE travel_info SET content_format = 'STRUCTURED', structured_content = ? WHERE id = ?",
                document(image), id);
    }

    private static String document(String... images) {
        var blocks = new ArrayList<String>();
        for (String image : images)
            blocks.add("{\"id\":\"b" + blocks.size() + "\",\"type\":\"FULL_IMAGE\",\"image\":{\"url\":\"" + image
                    + "\",\"width\":1200,\"height\":800},\"alt\":\"image\"}");
        return "{\"version\":1,\"blocks\":[" + String.join(",", blocks) + "]}";
    }

    private void bookmark(long member, String type, long target) {
        sequence++;
        insert("bookmarks", "user_id", member, "target_type", type, "target_id", target,
                "created_at", CREATED.plusMinutes(sequence));
    }

    private long count(long member, String type, long target) {
        return number("SELECT COUNT(*) FROM bookmarks WHERE user_id = ? AND target_type = ? AND target_id = ?",
                member, type, target);
    }

    private long views(long id) {
        return number("SELECT views FROM travel_info WHERE id = ?", id);
    }

    private Path uploads() {
        return root.resolve("public");
    }

    private String upload(String directory, String extension) throws IOException {
        String name = "00000000-0000-4000-8000-%012d.%s".formatted(++sequence, extension);
        Path file = uploads().resolve("travel-info").resolve(directory).resolve(name);
        Files.createDirectories(file.getParent());
        Files.writeString(file, directory + "/" + name);
        return "/uploads/travel-info/" + directory + "/" + name;
    }

    private static String stored(String url) {
        return "public/" + url.substring("/uploads/".length());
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
                rows.put(table + "#" + (copy.containsKey("id") ? copy.get("id") : copy.get("info_id")), copy);
            }
        return new State(rows, files());
    }

    private TreeMap<String, String> files() throws IOException {
        var found = new TreeMap<String, String>();
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path file : walk.filter(Files::isRegularFile).toList())
                found.put(root.relativize(file).toString().replace('\\', '/'), sha256(Files.readAllBytes(file)));
        }
        return found;
    }

    /** 추가(+)·삭제(-)·변경(~)된 행의 수가 표마다 기대와 정확히 같아야 한다. */
    private void requireRows(State before, Map<String, Integer> expected) throws IOException {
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
        require(changes.equals(new TreeMap<>(expected)), "Changed rows differ: " + changes);
    }

    private long number(String sql, Object... args) {
        return jdbc.queryForObject(sql, Long.class, args);
    }

    private void execute(Scenario scenario) throws Exception {
        traces.clear();
        try {
            scenario.action.run();
            require(number("""
                    SELECT COUNT(*) FROM bookmarks b LEFT JOIN travel_info t ON t.id = b.target_id
                    WHERE b.target_type = 'TRAVEL_INFO' AND t.id IS NULL
                    """) == 0, "Orphan bookmarks remain");
        } catch (Exception | AssertionError failure) {
            // 실패한 요청의 결과를 함께 남겨 다시 실행하지 않고도 원인을 좁힐 수 있게 한다.
            System.out.printf("P5_FAILED %s requests=%d last=%s%n", scenario.name, traces.size(),
                    traces.isEmpty() ? "-" : traces.get(traces.size() - 1).summary());
            throw failure;
        }
        require(traces.size() == scenario.requests, "Unexpected request count: " + traces.size());
        String order = traces.stream().map(Trace::summary).collect(Collectors.joining("|"));
        // 커밋·롤백 결과, SQL 본문과 바인딩 순서는 지문으로만 비교한다.
        String detail = traces.stream().map(trace -> trace.outcome + trace.completions
                + trace.steps.stream().map(step -> step.label() + step.sql).collect(Collectors.joining("\n")))
                .collect(Collectors.joining("\n"));
        System.out.printf("P5_RESULT %s integrity=OK %s order=%s data=%s sql=%s%n", scenario.name, scenario.result, order,
                sha256(state().normalized().getBytes(StandardCharsets.UTF_8)), sha256(detail.getBytes(StandardCharsets.UTF_8)));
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

    /** 관리자 화면별 글 유형과, 글 하나를 지웠을 때 사라져야 하는 행. */
    private enum Screen {
        INFO(TravelInfoContentType.GENERAL, GENERAL, Map.of("-travel_info", 1, "-travel_info_translations", 1,
                "-info_images", 1, "-bookmarks", 2)),
        FESTIVAL(TravelInfoContentType.FESTIVAL, FESTIVALS, Map.of("-travel_info", 1, "-travel_info_translations", 1,
                "-info_images", 2, "-bookmarks", 2, "-festival_info", 1, "-festival_info_translations", 1, "-info_periods", 1));

        private final TravelInfoContentType type;
        private final long category;
        private final Map<String, Integer> deleted;

        Screen(TravelInfoContentType type, long category, Map<String, Integer> deleted) {
            this.type = type;
            this.category = category;
            this.deleted = deleted;
        }
    }

    private interface Action {
        Object run() throws Exception;
    }

    private interface Check {
        void run() throws Exception;
    }

    private interface Detail {
        TravelInfoDetailDto read();
    }

    private record Scenario(String name, int requests, String result, Check action) {}

    private record Article(long id, long neighbour, List<String> files) {}

    private record State(Map<String, Map<String, Object>> rows, TreeMap<String, String> files) {
        /** 실행마다 달라지는 시각만 지운 전체 데이터. 기준본과 적용본의 저장 결과를 비교하는 데 쓴다. */
        private String normalized() {
            var lines = new ArrayList<String>();
            rows.forEach((key, row) -> lines.add(key + row.entrySet().stream().map(cell -> cell.getKey() + "="
                    + (cell.getValue() != null && cell.getKey().endsWith("_at") ? "set" : cell.getValue())).toList()));
            files.forEach((name, hash) -> lines.add(name + "=" + hash));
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

        private List<String> names() {
            return steps.stream().map(step -> step.name).toList();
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
