import com.tripbora.model.SocialProvider;
import com.tripbora.repository.user.AccountRecoveryTokenMapper;
import com.tripbora.repository.user.UserMapper;
import com.tripbora.service.file.DiaryPrivatePhotoStorage;
import com.tripbora.service.file.FileUploadService;
import com.tripbora.service.file.ManagedUploadFileDeleter;
import com.tripbora.service.user.AccountPurgeFileTaskWorker;
import com.tripbora.service.user.AccountPurgeOptions;
import com.tripbora.service.user.AccountPurgeTaskTransactionService;
import com.tripbora.service.user.AccountRecoveryService;
import com.tripbora.service.user.ResetTokenHasher;
import com.tripbora.repository.user.AccountPurgeMapper;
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

import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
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

/** 합성 MySQL과 임시 폴더에서 실제 서비스·Mapper로 최종 파기의 정리 범위, 롤백, 경합과 커밋 뒤 파일 처리를 확인한다. */
public class X3Verification {
    private static final long ADMIN = 1L;
    private static final int TIMEOUT = 25;
    private static final String CONSTRAINTS = "fk=49 check=50 unique=18 triggers=16";
    private static final LocalDateTime EARLIER = LocalDateTime.of(2026, 1, 2, 3, 4, 5);
    static final LocalDateTime DUE = LocalDateTime.of(2026, 5, 31, 0, 0);
    static final LocalDateTime NOW = LocalDateTime.of(2026, 6, 1, 3, 0);
    private static final Pattern TOMBSTONE_NICKNAME = Pattern.compile("탈퇴[0-9a-f]{10}");
    private static final List<String> MAPPERS = List.of("User", "AccountPurge", "SocialAccount", "AccountRecoveryToken",
            "DestinationCommentImage", "CommentLike", "PostComment", "CourseComment", "Bookmark", "Diary",
            "DiaryCoverDesign", "GoogleTranslationDailyUsage");
    private static final List<String> TABLES = List.of("users", "policy_versions", "user_policy_consents", "destinations",
            "destination_comments", "destination_comment_images", "comment_likes", "user_posts", "post_comments",
            "post_comment_likes", "courses", "course_comments", "course_comment_likes", "bookmarks", "diaries", "diary_pages",
            "diary_elements", "diary_covers", "diary_cover_elements", "diary_cover_designs", "diary_cover_design_elements",
            "diary_cover_library_items", "diary_cover_library_photo_assets", "diary_cover_library_elements", "social_accounts",
            "account_recovery_tokens", "google_translation_daily_usage", "inquiries", "inquiry_answers", "account_purge_jobs",
            "account_purge_tasks");
    /** 회원 데이터 가운데 파기가 행을 지우는 테이블과 회원을 찾는 조건. */
    private static final Map<String, String> ERASED = Map.of("comment_likes", "user_id = ?", "post_comment_likes", "user_id = ?",
            "course_comment_likes", "user_id = ?", "bookmarks", "user_id = ?", "diaries", "user_id = ?",
            "diary_cover_designs", "user_id = ?", "social_accounts", "user_id = ?", "account_recovery_tokens", "user_id = ?",
            "google_translation_daily_usage", "user_id = ?");

    /** 후처리 5건과 카카오 연결 해제가 있는 회원의 SQL 순서. 소유 Mapper가 바뀌어도 이 목록은 그대로여야 한다. */
    static final List<String> FULL_ORDER = Stream.of(
            List.of("lock:users", "update:destination_comment_images", "lock:account_purge_jobs", "insert:account_purge_jobs",
                    "select:diaries", "select:diary_cover_design_elements"),
            Collections.nCopies(5, "insert:account_purge_tasks"),
            List.of("select:social_accounts", "insert:account_purge_tasks", "update:destination_comments",
                    "delete:comment_likes", "delete:post_comment_likes", "delete:course_comment_likes", "delete:bookmarks",
                    "delete:diaries", "delete:diary_cover_designs", "delete:account_recovery_tokens",
                    "delete:google_translation_daily_usage", "delete:social_accounts", "update:users",
                    "update:account_purge_jobs")).flatMap(List::stream).toList();
    /** {@link #full}로 만든 회원 한 명을 파기했을 때 달라져야 하는 행. +는 추가, -는 삭제, ~는 변경이다. */
    static final Map<String, Integer> FULL_CHANGES = Map.ofEntries(Map.entry("~users", 1),
            Map.entry("~destination_comment_images", 6), Map.entry("+account_purge_jobs", 1), Map.entry("+account_purge_tasks", 6),
            Map.entry("~destination_comments", 1), Map.entry("-comment_likes", 1), Map.entry("-post_comment_likes", 1),
            Map.entry("-course_comment_likes", 1), Map.entry("-bookmarks", 2), Map.entry("-diaries", 1),
            Map.entry("-diary_pages", 1), Map.entry("-diary_elements", 3), Map.entry("-diary_covers", 1),
            Map.entry("-diary_cover_elements", 2), Map.entry("-diary_cover_designs", 1),
            Map.entry("-diary_cover_design_elements", 2), Map.entry("-account_recovery_tokens", 1),
            Map.entry("-google_translation_daily_usage", 1), Map.entry("-social_accounts", 3),
            // 표지 원본 디자인이 사라지면 FK가 공유 표지의 원본 참조만 비운다. 공유 표지 자체는 남는다.
            Map.entry("~diary_cover_library_items", 1));
    private static final ThreadLocal<Trace> TRACE = new ThreadLocal<>();

    final JdbcTemplate jdbc;
    private final String phase;
    private final DataSourceTransactionManager transactions;
    final SqlSessionTemplate session;
    final Purge purge;
    private final AccountRecoveryService recovery;
    final AccountPurgeFileTaskWorker files;
    private final ManagedUploadFileDeleter deleter;
    final Path root;
    private final ExecutorService workers = Executors.newFixedThreadPool(2);
    private final List<Trace> traces = new ArrayList<>();
    private int sequence;

    X3Verification(String phase, String stage, String password, Path root) throws Exception {
        this.phase = phase;
        String url = password == null ? "jdbc:tripbora-offline:"
                : "jdbc:mysql://x3-mysql:3306/tripbora_x3_fixture?sslMode=DISABLED&allowPublicKeyRetrieval=true"
                        + "&connectTimeout=5000&socketTimeout=35000&sessionVariables=innodb_lock_wait_timeout=20";
        var source = new DriverManagerDataSource(url, "tripbora_x3_runner", password);
        // 검사용 조회는 서비스의 트랜잭션과 섞이지 않게 별도 연결 하나를 쓴다.
        jdbc = new JdbcTemplate(new SingleConnectionDataSource(url, "tripbora_x3_runner", password, true));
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
        String uploads = root.resolve("public").toString();
        deleter = new ManagedUploadFileDeleter(uploads, new DiaryPrivatePhotoStorage(new FileUploadService(uploads), uploads,
                root.resolve("diary").toString()));
        Class<?> purgeType = purgeType();
        purge = new Purge(build(purgeType));
        recovery = proxy(new AccountRecoveryService(session.getMapper(UserMapper.class),
                session.getMapper(AccountRecoveryTokenMapper.class), null));
        files = new AccountPurgeFileTaskWorker(session.getMapper(AccountPurgeMapper.class),
                build(AccountPurgeTaskTransactionService.class), deleter);

        List<String> dependencies = Arrays.stream(constructor(purgeType).getParameterTypes())
                .map(Class::getSimpleName).toList();
        require(matches(stage, dependencies), "Bundle does not match " + stage);
    }

    /** 소유권을 옮기기 전에는 파기 서비스가 일기 Mapper를, 옮긴 뒤에는 일기 도메인의 계약을 받는다. */
    boolean matches(String stage, List<String> dependencies) {
        return dependencies.contains("DiaryMapper") == stage.equals("baseline")
                && dependencies.contains("MemberDiaryCleanup") == stage.equals("candidate");
    }

    /** 파기 서비스는 X4에서 operations 모듈로 옮겼다. X3 기준본도 계속 실행할 수 있게 두 위치를 모두 찾는다. */
    private static Class<?> purgeType() throws ClassNotFoundException {
        try {
            return Class.forName("com.tripbora.service.user.AccountPurgeTransactionService");
        } catch (ClassNotFoundException moved) {
            return Class.forName("com.tripbora.operations.application.AccountPurgeTransactionService");
        }
    }

    /** 생성자를 따라가며 실제 서비스와 Mapper를 Spring 트랜잭션 프록시로 조립한다. 두 번들이 같은 러너를 쓰게 하는 부분이다. */
    private <T> T build(Class<T> type) throws ReflectiveOperationException {
        Constructor<?> constructor = constructor(type);
        var arguments = new ArrayList<Object>();
        for (Class<?> dependency : constructor.getParameterTypes()) {
            if (dependency.isAnnotationPresent(Mapper.class)) arguments.add(session.getMapper(dependency));
            // 번역 사용량 서비스의 한도 설정과 IP 해시는 파기에서 쓰지 않는다. 쓰게 되면 NullPointerException으로 드러난다.
            else arguments.add(dependency.isAnnotationPresent(Service.class) ? build(dependency) : null);
        }
        return proxy(type.cast(constructor.newInstance(arguments.toArray())));
    }

    static Constructor<?> constructor(Class<?> type) {
        Constructor<?>[] constructors = type.getDeclaredConstructors();
        return constructors.length == 1 ? constructors[0] : Arrays.stream(constructors)
                .filter(candidate -> candidate.isAnnotationPresent(Autowired.class)).findFirst().orElseThrow();
    }

    @SuppressWarnings("unchecked")
    private <T> T proxy(T service) {
        var factory = new ProxyFactory(service);
        factory.setProxyTargetClass(true);
        factory.addAdvice(new TransactionInterceptor(transactions, new AnnotationTransactionAttributeSource()));
        return (T) factory.getProxy();
    }

    public static void main(String[] args) throws Exception {
        launch("X3", args, (stage, password, root) -> new X3Verification("X3", stage, password, root));
    }

    static void launch(String phase, String[] args, Factory factory) throws Exception {
        require(args.length >= 1 && List.of("baseline", "candidate").contains(args[0]), "Expected baseline or candidate");
        if (args.length == 2 && args[1].equals("--check-bundle")) {
            checkBundle(args[0], factory);
            return;
        }
        String password = System.getenv(phase + "_TEST_PASSWORD");
        require(args.length == 1 && password != null && !password.isBlank(), "Missing isolated runner credential");
        Path tmp = Path.of("/tmp");
        require(Files.getFileStore(tmp).type().equals("tmpfs") && !Files.isSymbolicLink(tmp), "Expected tmpfs");
        var runner = factory.create(args[0], password, Files.createTempDirectory(tmp, "x3-files-"));
        try {
            runner.run();
        } finally {
            runner.workers.shutdownNow();
        }
    }

    /** DB 없이 서비스 조립, 파기 SQL, 다섯 종류의 파일 삭제를 확인하고 비교기와 맞춰 볼 시나리오 목록을 출력한다. */
    private static void checkBundle(String stage, Factory factory) throws Exception {
        Path root = Files.createTempDirectory("x3-bundle-");
        var runner = factory.create(stage, null, root);
        try {
            var labels = new TreeSet<String>();
            for (Object statement : runner.session.getConfiguration().getMappedStatements())
                if (statement instanceof MappedStatement mapped && !mapped.getId().contains("!"))
                    if (mapped.getSqlSource() instanceof org.apache.ibatis.scripting.defaults.RawSqlSource)
                        labels.add(label(mapped.getBoundSql(null).getSql()));
            require(labels.containsAll(FULL_ORDER), "Purge statement is missing in the bundle");
            var keys = new ArrayList<String>();
            for (String directory : List.of("profiles", "diary-covers", "diary-pages", "diary-cover-elements",
                    "diary-cover-designs")) keys.add(runner.upload(directory));
            require(runner.files().size() == keys.size(), "Fixture files are missing");
            for (String key : keys) require(runner.deleter.delete(key) == ManagedUploadFileDeleter.DeletionOutcome.DELETED,
                    "Managed file cannot be deleted");
            require(runner.files().isEmpty(), "Managed file remains");
            for (Scenario scenario : runner.scenarios())
                System.out.printf("%s_SCENARIO %s requests=%d %s%n", runner.phase, scenario.name, scenario.requests,
                        scenario.result);
            System.out.println(runner.phase + "_BUNDLE_OK " + stage + " " + CONSTRAINTS);
        } finally {
            runner.workers.shutdownNow();
            try (Stream<Path> walk = Files.walk(root)) {
                for (Path path : walk.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }

    List<Scenario> scenarios() {
        return List.of(
                new Scenario("full-purge", 2, "cleanup=all tombstone=anonymous others=unchanged again=skipped", this::fullPurge),
                new Scenario("preserve", 1, "consents=kept content=kept inquiries=kept shared-covers=kept", this::preserve),
                new Scenario("photo-revoke", 1, "none=kept pending=revoked approved=revoked rejected=revoked licensed=revoked "
                        + "withdrawn-time=kept", this::photoRevoke),
                new Scenario("like-counter", 1, "decrement=ok floor=0 others=kept", this::likeCounter),
                new Scenario("file-tasks", 1, "kinds=5 duplicate=once unmanaged=rejected shared-photo=excluded", this::fileTasks),
                new Scenario("social-options", 4, "kakao=unlink others=none reauthenticated=suppressed blank=none",
                        this::socialOptions),
                new Scenario("job-reuse", 2, "leftover=reused stale-tasks=replaced no-task=completed", this::jobReuse),
                new Scenario("step-rollback", 16, "steps=15 rows=unchanged files=unchanged still-due=yes retry=ok",
                        this::stepRollback),
                new Scenario("finalize-rollback", 2, "zero-rows=rolled-back still-due=yes retry=ok", this::finalizeRollback),
                new Scenario("recovery-race", 4, "recovery-first=restored purge-first=purged waits=2", this::recoveryRace),
                new Scenario("purge-race", 5, "same-member=once different-members=one-deadlock victim=rolled-back retry=ok",
                        this::purgeRace),
                new Scenario("post-commit-files", 7, "before-commit=kept after-commit=deleted failure=retried missing=done "
                        + "unlink=pending", this::postCommitFiles));
    }

    private void run() throws Exception {
        require("tripbora_x3_fixture".equals(jdbc.queryForObject("SELECT DATABASE()", String.class)), "Wrong schema");
        require(number("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND engine = 'InnoDB'")
                == TABLES.size() + 2 && number("SELECT COUNT(*) FROM x3_fixture_fault") == 1
                && number("SELECT COUNT(*) FROM country_categories") == 1, "Unexpected fixture tables");
        String engine = jdbc.queryForObject("SELECT CONCAT(VERSION(),' ',@@transaction_isolation)", String.class);
        require(engine != null && engine.matches("9\\.2\\.0\\S* REPEATABLE-READ"), "Unexpected MySQL engine settings");
        System.out.println(phase + "_DB " + engine);
        requireConstraints();
        System.out.println(phase + "_CONSTRAINTS " + CONSTRAINTS);
        // 파기 대상이 아닌 회원 한 명을 같은 구성으로 두어 다른 회원의 데이터가 섞여 지워지면 행 수에서 드러나게 한다.
        full(LocalDateTime.of(2030, 1, 1, 0, 0));
        List<Scenario> scenarios = scenarios();
        for (Scenario scenario : scenarios) execute(scenario);
        System.out.println(phase + "_RUN COMPLETE " + scenarios.size());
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
            insert("social_accounts", "user_id", ADMIN, "provider", "BOGUS", "provider_user_id", "probe");
        } catch (DataAccessException refused) {
            require(sqlCode(refused) == 3819, "CHECK probe failed for another reason: " + sqlCode(refused));
            return;
        }
        throw new AssertionError("CHECK constraint is not enforced");
    }

    private void fullPurge() throws Exception {
        Full member = full(DUE);
        State before = state();
        Trace trace = request(() -> purge.purgeOne(member.id, NOW));
        trace.committed("DB_DONE:6");
        require(trace.names().equals(FULL_ORDER), "Purge order differs: " + trace.names());
        requireChanges(before, FULL_CHANGES);
        requireErased(member.id);
        requireTombstone(member.id, NOW);
        require(number("""
                SELECT COUNT(*) FROM account_purge_jobs WHERE user_id = ? AND status = 'DB_DONE'
                  AND db_completed_at = ? AND completed_at IS NULL
                """, member.id, NOW) == 1, "Purge job differs");

        before = state();
        Trace again = request(() -> purge.purgeOne(member.id, NOW));
        again.committed("skipped");
        require(again.names().equals(List.of("lock:users")) && state().equals(before), "A purged member was processed again");
    }

    private void preserve() throws Exception {
        Full member = full(DUE);
        Map<String, List<Map<String, Object>>> kept = new LinkedHashMap<>();
        for (String table : List.of("user_policy_consents", "user_posts", "post_comments", "courses", "course_comments",
                "inquiries")) kept.put(table, rows(table, "user_id = " + member.id));
        kept.put("inquiry_answers", rows("inquiry_answers", "inquiry_id IN (SELECT id FROM inquiries WHERE user_id = "
                + member.id + ")"));
        kept.put("destination_comments", rows("destination_comments", "user_id = " + member.id));
        kept.put("diary_cover_library_photo_assets", rows("diary_cover_library_photo_assets", "library_item_id = " + member.item));
        kept.put("diary_cover_library_elements", rows("diary_cover_library_elements", "library_item_id = " + member.item));
        kept.values().forEach(rows -> require(!rows.isEmpty(), "Preserved fixture rows are missing"));
        String nickname = text("SELECT nickname FROM users WHERE id = ?", member.id);

        // 표지를 받아 간 다른 회원의 디자인과 적용 표지는 공유 사진을 계속 참조해야 한다.
        long receiver = member(null);
        long design = insert("diary_cover_designs", "user_id", receiver, "name", "fixture", "source_library_item_id", member.item);
        insert("diary_cover_design_elements", "design_id", design, "element_type", "PHOTO", "library_photo_asset_id",
                member.asset);
        long cover = insert("diary_covers", "diary_id", diary(receiver, null));
        insert("diary_cover_elements", "cover_id", cover, "element_type", "PHOTO", "library_photo_asset_id", member.asset);
        kept.put("diary_cover_designs", rows("diary_cover_designs", "id = " + design));
        kept.put("diary_cover_design_elements", rows("diary_cover_design_elements", "design_id = " + design));
        kept.put("diary_cover_elements", rows("diary_cover_elements", "cover_id = " + cover));

        State before = state();
        request(() -> purge.purgeOne(member.id, NOW)).committed("DB_DONE:6");
        requireChanges(before, FULL_CHANGES);
        for (var entry : kept.entrySet()) {
            String table = entry.getKey();
            for (var row : entry.getValue())
                require(rows(table, "id = " + row.get("id")).equals(List.of(row)), "Preserved row changed in " + table);
        }
        // 공유 표지에 남는 등록 당시 닉네임은 X3 이전부터의 동작이다. 전후가 같은지만 확인하며 적절성은 Phase 09에서 정한다.
        require(number("""
                SELECT COUNT(*) FROM diary_cover_library_items WHERE id = ? AND creator_user_id = ? AND creator_display_name = ?
                  AND status = 'PUBLISHED' AND source_cover_design_id IS NULL
                """, member.item, member.id, nickname) == 1, "Shared cover differs");
        require(files().containsKey(member.sharedFile), "Shared photo file is missing");
    }

    private void photoRevoke() throws Exception {
        long member = member(DUE);
        long other = member(null);
        Map<Long, Photo> photos = photos(member);
        Map<Long, Photo> others = photos(other);
        State before = state();
        Trace trace = request(() -> purge.purgeOne(member, NOW));
        trace.committed("DB_DONE:1");
        requireChanges(before, Map.of("~destination_comment_images", 6, "~users", 1, "+account_purge_jobs", 1,
                "+account_purge_tasks", 1));
        for (var entry : photos.entrySet()) {
            Photo photo = entry.getValue();
            var row = rows("destination_comment_images", "id = " + entry.getKey()).get(0);
            boolean revoked = List.of("PENDING", "APPROVED", "REJECTED").contains(photo.status);
            var expected = new LinkedHashMap<>(before.rows.get("destination_comment_images#" + entry.getKey()));
            if (revoked) {
                require(row.get("gallery_consent_withdrawn_at") != null, "Withdrawal time is missing");
                expected.put("gallery_status", "REVOKED");
                expected.put("gallery_consent_withdrawn_at", row.get("gallery_consent_withdrawn_at"));
            }
            // 이미 철회한 사진의 철회 시각, 동의·이용조건 증거와 심사 기록은 그대로여야 한다.
            require(row.equals(expected), "Photo differs after the purge: " + photo);
        }
        for (var entry : others.entrySet())
            require(rows("destination_comment_images", "id = " + entry.getKey()).get(0)
                    .equals(before.rows.get("destination_comment_images#" + entry.getKey())), "Another member's photo changed");
    }

    private void likeCounter() throws Exception {
        long member = member(DUE);
        long other = member(null);
        long counted = comment(ADMIN, 3);
        long last = comment(ADMIN, 1);
        long drifted = comment(ADMIN, 0);
        long own = comment(member, 2);
        long unrelated = comment(ADMIN, 5);
        for (long comment : List.of(counted, last, drifted, own))
            insert("comment_likes", "user_id", member, "comment_id", comment);
        for (long comment : List.of(counted, own, unrelated)) insert("comment_likes", "user_id", other, "comment_id", comment);
        State before = state();
        Trace trace = request(() -> purge.purgeOne(member, NOW));
        trace.committed("DB_DONE:1");
        require(trace.names().indexOf("update:destination_comments") + 1 == trace.names().indexOf("delete:comment_likes"),
                "Likes were deleted before the counter was updated");
        // 0이던 카운터는 음수가 되지 않으므로 바뀐 댓글은 세 건이다.
        requireChanges(before, Map.of("~destination_comments", 3, "-comment_likes", 4, "~users", 1, "+account_purge_jobs", 1,
                "+account_purge_tasks", 1));
        var expected = Map.of(counted, 2L, last, 0L, drifted, 0L, own, 1L, unrelated, 5L);
        expected.forEach((comment, likes) -> require(number("SELECT likes FROM destination_comments WHERE id = ?", comment)
                == likes, "Like count differs"));
        require(number("SELECT COUNT(*) FROM comment_likes WHERE user_id = ?", other) == 3, "Another member's likes changed");
    }

    private void fileTasks() throws Exception {
        long member = member(DUE);
        String profile = text("SELECT profile_image FROM users WHERE id = ?", member);
        String cover = upload("diary-covers");
        String page = upload("diary-pages");
        String applied = upload("diary-cover-elements");
        String saved = upload("diary-cover-designs");
        long first = diary(member, cover);
        long second = diary(member, cover);
        for (String url : List.of(page, page, "https://example.invalid/outside.png", "/uploads/posts/public.png",
                "/uploads/diary-pages/../posts/public.png", "/images/diary/stickers/fixture.png"))
            pageElement(page(first), "PHOTO", null, url);
        pageElement(page(second), "PHOTO", null, page);
        pageElement(page(second), "STICKER", null, "/uploads/diary-pages/not-a-photo.png");
        long coverId = insert("diary_covers", "diary_id", first);
        insert("diary_cover_elements", "cover_id", coverId, "element_type", "PHOTO", "image_url", applied);
        long design = insert("diary_cover_designs", "user_id", member, "name", "fixture");
        insert("diary_cover_design_elements", "design_id", design, "element_type", "PHOTO", "image_url", saved);
        Shared shared = share(member(null), null);
        insert("diary_cover_design_elements", "design_id", design, "element_type", "PHOTO", "library_photo_asset_id",
                shared.asset);

        TreeMap<String, String> stored = files();
        request(() -> purge.purgeOne(member, NOW)).committed("DB_DONE:5");
        List<String> targets = jdbc.queryForList("""
                SELECT t.target_value FROM account_purge_tasks t JOIN account_purge_jobs j ON j.id = t.purge_job_id
                WHERE j.user_id = ? AND t.task_type = 'FILE_DELETE' AND t.provider IS NULL AND t.status = 'PENDING'
                  AND t.attempts = 0 ORDER BY t.id
                """, String.class, member);
        require(targets.size() == 5 && targets.get(0).equals(profile)
                && new TreeSet<>(targets).equals(new TreeSet<>(List.of(profile, cover, page, applied, saved))),
                "Recorded file targets differ");
        require(files().equals(stored), "The purge transaction touched a file");
    }

    private void socialOptions() throws Exception {
        long scheduled = member(DUE);
        for (String provider : List.of("GOOGLE", "KAKAO", "NAVER")) social(scheduled, provider, null);
        requireUnlink(scheduled, AccountPurgeOptions.scheduled(), true);

        long reauthenticated = member(DUE);
        social(reauthenticated, "KAKAO", null);
        requireUnlink(reauthenticated, AccountPurgeOptions.reauthenticated(SocialProvider.KAKAO), false);

        long another = member(DUE);
        social(another, "GOOGLE", null);
        social(another, "KAKAO", null);
        requireUnlink(another, AccountPurgeOptions.reauthenticated(SocialProvider.GOOGLE), true);

        long blank = member(DUE);
        social(blank, "KAKAO", " ");
        requireUnlink(blank, null, false);
    }

    private void requireUnlink(long member, AccountPurgeOptions options, boolean unlinked) {
        List<String> kakao = jdbc.queryForList(
                "SELECT provider_user_id FROM social_accounts WHERE user_id = ? AND provider = 'KAKAO'", String.class, member);
        request(() -> purge.purgeOne(member, NOW, options)).committed("DB_DONE:" + (unlinked ? 2 : 1));
        List<String> targets = jdbc.queryForList("""
                SELECT CONCAT(t.provider, ':', t.target_value) FROM account_purge_tasks t
                JOIN account_purge_jobs j ON j.id = t.purge_job_id WHERE j.user_id = ? AND t.task_type = 'SOCIAL_UNLINK'
                """, String.class, member);
        require(targets.equals(unlinked ? List.of("KAKAO:" + kakao.get(0)) : List.of()), "Unlink task differs");
        require(number("SELECT COUNT(*) FROM social_accounts WHERE user_id = ?", member) == 0, "Social account remains");
    }

    private void jobReuse() throws Exception {
        long member = member(DUE);
        long job = insert("account_purge_jobs", "user_id", member, "status", "PENDING");
        insert("account_purge_tasks", "purge_job_id", job, "task_type", "FILE_DELETE", "target_value",
                "/uploads/profiles/stale.png", "status", "FAILED", "attempts", 10, "last_error", "stale");
        insert("account_purge_tasks", "purge_job_id", job, "task_type", "SOCIAL_UNLINK", "provider", "KAKAO", "target_value",
                "stale", "status", "COMPLETED", "attempts", 1);
        State before = state();
        Trace trace = request(() -> purge.purgeOne(member, NOW));
        trace.committed("DB_DONE:1");
        require(trace.names().contains("delete:account_purge_tasks") && !trace.names().contains("insert:account_purge_jobs"),
                "Leftover job was not reused");
        requireChanges(before, Map.of("~users", 1, "~account_purge_jobs", 1, "-account_purge_tasks", 2,
                "+account_purge_tasks", 1));
        require(number("""
                SELECT COUNT(*) FROM account_purge_tasks WHERE purge_job_id = ? AND task_type = 'FILE_DELETE'
                  AND status = 'PENDING' AND attempts = 0 AND target_value <> '/uploads/profiles/stale.png'
                """, job) == 1, "Leftover tasks were not replaced");

        long empty = member(DUE);
        jdbc.update("UPDATE users SET profile_image = NULL WHERE id = ?", empty);
        before = state();
        request(() -> purge.purgeOne(empty, NOW)).committed("COMPLETED:0");
        requireChanges(before, Map.of("~users", 1, "+account_purge_jobs", 1));
        require(number("""
                SELECT COUNT(*) FROM account_purge_jobs WHERE user_id = ? AND status = 'COMPLETED'
                  AND db_completed_at = ? AND completed_at = ?
                """, empty, NOW, NOW) == 1, "Purge without tasks must complete at once");
    }

    /** 쓰기 SQL마다 한 번씩 실패시키고, 그때까지의 순서와 전체 롤백, 다음 배치 대상 유지를 확인한다. */
    private void stepRollback() throws Exception {
        Full member = full(DUE);
        var steps = new LinkedHashMap<String, String>();
        steps.put("REVOKE", "update:destination_comment_images");
        steps.put("JOB", "insert:account_purge_jobs");
        steps.put("TASK", "insert:account_purge_tasks");
        steps.put("COUNTER", "update:destination_comments");
        steps.put("COMMENT_LIKE", "delete:comment_likes");
        steps.put("POST_LIKE", "delete:post_comment_likes");
        steps.put("COURSE_LIKE", "delete:course_comment_likes");
        steps.put("BOOKMARK", "delete:bookmarks");
        steps.put("DIARY", "delete:diaries");
        steps.put("DESIGN", "delete:diary_cover_designs");
        steps.put("TOKEN", "delete:account_recovery_tokens");
        steps.put("USAGE", "delete:google_translation_daily_usage");
        steps.put("SOCIAL", "delete:social_accounts");
        steps.put("MEMBER", "update:users");
        steps.put("JOB_DONE", "update:account_purge_jobs");
        for (var step : steps.entrySet()) {
            long target = switch (step.getKey()) {
                case "REVOKE" -> member.photo;
                case "COUNTER" -> member.liked;
                default -> member.id;
            };
            Trace trace = failed(step.getKey(), target, "sql-1644", () -> purge.purgeOne(member.id, NOW));
            // TASK는 파일 작업 5건을 기록한 뒤 마지막 연결 해제 작업에서 실패한다.
            require(trace.names().equals(FULL_ORDER.subList(0, FULL_ORDER.lastIndexOf(step.getValue()) + 1))
                    && "error".equals(trace.steps.get(trace.steps.size() - 1).rows), "Failed step differs: " + step.getKey());
            requireStillDue(member.id);
        }
        State before = state();
        request(() -> purge.purgeOne(member.id, NOW)).committed("DB_DONE:6");
        requireChanges(before, FULL_CHANGES);
        requireErased(member.id);
    }

    /** 삭제를 모두 마친 뒤 마지막 조건부 갱신이 0행이면 서비스가 스스로 전체를 되돌려야 한다. */
    private void finalizeRollback() throws Exception {
        Full member = full(DUE);
        Trace trace = failed("NOT_DUE", member.id, "IllegalStateException", () -> purge.purgeOne(member.id, NOW));
        require(trace.names().equals(FULL_ORDER.subList(0, FULL_ORDER.indexOf("update:users") + 1))
                && "0".equals(trace.steps.get(trace.steps.size() - 1).rows), "Final update was not rejected");
        requireStillDue(member.id);
        State before = state();
        request(() -> purge.purgeOne(member.id, NOW)).committed("DB_DONE:6");
        requireChanges(before, FULL_CHANGES);
        requireTombstone(member.id, NOW);
    }

    /** 복구 서비스는 실제 시각을 쓰므로 유예가 하루 남은 회원을 이틀 뒤 시각으로 파기해 둘 다 대상이 되게 한다. */
    private void recoveryRace() throws Exception {
        LocalDateTime real = LocalDateTime.now().truncatedTo(ChronoUnit.SECONDS);
        LocalDateTime later = real.plusDays(2);
        for (boolean recoveryFirst : new boolean[]{true, false}) {
            Full member = full(real.plusDays(1));
            String token = "fixture-recovery-" + member.id;
            jdbc.update("UPDATE account_recovery_tokens SET token_hash = ?, expires_at = ? WHERE user_id = ?",
                    ResetTokenHasher.hash(token), real.plusMinutes(30), member.id);
            Action recover = () -> recovery.confirmRecovery(token);
            Action erase = () -> purge.purgeOne(member.id, later);
            State before = state();
            List<Trace> race = recoveryFirst ? race(recover, erase) : race(erase, recover);
            race.get(0).committed(recoveryFirst ? "true" : "DB_DONE:6");
            race.get(1).committed(recoveryFirst ? "skipped" : "false");
            if (recoveryFirst) {
                require(race.get(1).names().equals(List.of("lock:users")), "Purge continued after the recovery");
                requireChanges(before, Map.of("~users", 1, "~account_recovery_tokens", 1));
                require(number("""
                        SELECT COUNT(*) FROM users WHERE id = ? AND status = 'ACTIVE' AND purge_scheduled_at IS NULL
                          AND withdrawal_requested_at IS NULL AND deleted_at IS NULL
                        """, member.id) == 1, "Member was not restored");
            } else {
                requireChanges(before, FULL_CHANGES);
                requireErased(member.id);
                requireTombstone(member.id, later);
            }
        }
    }

    private void purgeRace() throws Exception {
        Full same = full(DUE);
        State before = state();
        List<Trace> race = race(() -> purge.purgeOne(same.id, NOW), () -> purge.purgeOne(same.id, NOW));
        race.get(0).committed("DB_DONE:6");
        race.get(1).committed("skipped");
        requireChanges(before, FULL_CHANGES);

        // 서로 다른 회원이라도 작업 행이 아직 없으면 같은 간격을 잠그고, 이어지는 INSERT가 서로를 기다린다.
        // 회원 사진을 먼저 철회한 쪽이 더 많은 행을 바꿨으므로 MySQL은 나중 회원의 트랜잭션을 되돌린다.
        settle();
        Full first = full(DUE);
        long second = member(DUE);
        before = state();
        var survivor = new Trace(false, "lock:account_purge_jobs");
        var victim = new Trace(false, "lock:account_purge_jobs");
        traces.add(survivor);
        traces.add(victim);
        Future<?> lead = workers.submit(() -> execute(survivor, () -> purge.purgeOne(first.id, NOW)));
        Future<?> tail = workers.submit(() -> execute(victim, () -> purge.purgeOne(second, NOW)));
        try {
            await(survivor.paused, "first purge before its job insert");
            await(victim.paused, "second purge before its job insert");
            survivor.resume.countDown();
            waitForLock(victim, survivor, lead);
        } finally {
            survivor.resume.countDown();
            victim.resume.countDown();
        }
        lead.get(TIMEOUT, TimeUnit.SECONDS);
        tail.get(TIMEOUT, TimeUnit.SECONDS);
        survivor.committed("DB_DONE:6");
        require(victim.outcome.equals("sql-1213") && victim.rolledBack() && victim.names().equals(List.of("lock:users",
                "update:destination_comment_images", "lock:account_purge_jobs", "insert:account_purge_jobs")),
                "Deadlock victim differs: " + victim.outcome);
        requireChanges(before, FULL_CHANGES);
        requireStillDue(second);

        before = state();
        request(() -> purge.purgeOne(second, NOW)).committed("DB_DONE:1");
        requireChanges(before, Map.of("~users", 1, "+account_purge_jobs", 1, "+account_purge_tasks", 1));
        requireTombstone(second, NOW);
    }

    /** 파기는 파일을 지우지 않고, 커밋한 작업만 뒤에서 처리된다. */
    private void postCommitFiles() throws Exception {
        // 앞 시나리오가 남긴 작업을 먼저 비워 이번 회원의 작업만 센다.
        while (files.processReadyFileDeleteTasks(NOW) > 0) continue;
        require(number("SELECT COUNT(*) FROM account_purge_tasks WHERE task_type = 'FILE_DELETE' AND status <> 'COMPLETED'") == 0,
                "Earlier file tasks remain");

        Full member = full(DUE);
        jdbc.update("DELETE FROM social_accounts WHERE user_id = ? AND provider = 'KAKAO'", member.id);
        // 옮기지 않은 예전 공개 사본이 남아 있으면 비공개 파일과 함께 지운다.
        String page = uploaded(member.id, "diary-pages");
        write(root.resolve("public").resolve(relative(page)), "legacy copy");
        TreeMap<String, String> stored = files();

        Trace holder = new Trace(true, null);
        traces.add(holder);
        Future<?> lead = workers.submit(() -> execute(holder, () -> purge.purgeOne(member.id, NOW)));
        try {
            await(holder.commitReady, "purge at commit");
            Trace early = request(() -> files.processReadyFileDeleteTasks(NOW));
            require(early.outcome.equals("0") && early.names().equals(List.of("select:account_purge_tasks")),
                    "An uncommitted task was processed: " + early.outcome);
            require(files().equals(stored), "A file was deleted before the commit");
        } finally {
            holder.allowCommit.countDown();
        }
        lead.get(TIMEOUT, TimeUnit.SECONDS);
        holder.committed("DB_DONE:5");
        require(files().equals(stored), "The purge itself deleted a file");
        long job = number("SELECT id FROM account_purge_jobs WHERE user_id = ?", member.id);

        // 프로필 경로를 비어 있지 않은 폴더로 바꿔 실제 파일시스템 실패를 만든다.
        String profile = text("SELECT target_value FROM account_purge_tasks WHERE purge_job_id = ? ORDER BY id LIMIT 1", job);
        Path blocked = root.resolve("public").resolve(relative(profile));
        String content = Files.readString(blocked);
        Files.delete(blocked);
        write(blocked.resolve("blocker"), "blocker");
        Trace partial = request(() -> files.processReadyFileDeleteTasks(NOW));
        require(partial.outcome.equals("4") && partial.completions.size() == 10, "Partial cleanup differs: " + partial.outcome);
        require(number("""
                SELECT COUNT(*) FROM account_purge_tasks WHERE purge_job_id = ? AND target_value = ? AND status = 'PENDING'
                  AND attempts = 1 AND next_retry_at = ? AND last_error LIKE 'DirectoryNotEmptyException:%'
                """, job, profile, NOW.plusMinutes(5)) == 1, "Failed file task differs");
        requireJob(job, "DB_DONE");

        Trace waiting = request(() -> files.processReadyFileDeleteTasks(NOW.plusMinutes(1)));
        require(waiting.outcome.equals("0") && waiting.names().size() == 1, "Retried before the backoff");
        Files.delete(blocked.resolve("blocker"));
        Files.delete(blocked);
        write(blocked, content);
        Trace retried = request(() -> files.processReadyFileDeleteTasks(NOW.plusMinutes(6)));
        require(retried.outcome.equals("1") && retried.completions.size() == 2, "Retry differs: " + retried.outcome);
        requireJob(job, "COMPLETED");

        var expected = new TreeMap<>(stored);
        List<String> deleted = jdbc.queryForList(
                "SELECT target_value FROM account_purge_tasks WHERE purge_job_id = ? AND status = 'COMPLETED'", String.class, job);
        for (String key : deleted) {
            expected.remove("diary/" + relative(key));
            expected.remove("public/" + relative(key));
        }
        require(deleted.size() == 5 && stored.size() - expected.size() == 6 && files().equals(expected),
                "Remaining files differ");

        // 파일이 이미 없어도 성공이며, 카카오 연결 해제가 남아 있으면 작업 전체는 끝나지 않는다.
        Full linked = full(DUE);
        Files.delete(root.resolve("diary").resolve(relative(uploaded(linked.id, "diary-covers"))));
        request(() -> purge.purgeOne(linked.id, NOW)).committed("DB_DONE:6");
        Trace last = request(() -> files.processReadyFileDeleteTasks(NOW));
        require(last.outcome.equals("5"), "File cleanup with a missing file differs: " + last.outcome);
        long linkedJob = number("SELECT id FROM account_purge_jobs WHERE user_id = ?", linked.id);
        requireJob(linkedJob, "DB_DONE");
        require(number("SELECT COUNT(*) FROM account_purge_tasks WHERE purge_job_id = ? AND status = 'PENDING' "
                + "AND task_type = 'SOCIAL_UNLINK' AND attempts = 0", linkedJob) == 1, "Unlink task was touched");
        require(files().containsKey(linked.sharedFile) && files().containsKey(member.sharedFile), "Shared photo was deleted");
    }

    void requireJob(long job, String status) {
        require(number("SELECT COUNT(*) FROM account_purge_jobs WHERE id = ? AND status = ? AND (completed_at IS NULL) = "
                + "(status = 'DB_DONE')", job, status) == 1, "Purge job is not " + status);
    }

    void requireErased(long member) {
        ERASED.forEach((table, condition) -> require(number("SELECT COUNT(*) FROM " + table + " WHERE " + condition, member) == 0,
                "Personal rows remain in " + table));
    }

    void requireTombstone(long member, LocalDateTime deletedAt) {
        var row = rows("users", "id = " + member).get(0);
        for (String column : List.of("full_name", "user_phone", "user_birth", "user_password", "verification_token",
                "verification_token_exp", "verification_requested_at", "email_verification_purpose", "profile_image",
                "last_login", "reset_token", "reset_token_exp"))
            require(row.containsKey(column) && row.get(column) == null, "Personal column remains: " + column);
        require(String.valueOf(row.get("user_email")).matches("withdrawn-" + member + "-[0-9a-f]{32}@example\\.invalid")
                && TOMBSTONE_NICKNAME.matcher(String.valueOf(row.get("nickname"))).matches(), "Anonymized identity differs");
        require(number("""
                SELECT COUNT(*) FROM users WHERE id = ? AND status = 'DEACTIVATED' AND user_role = 'USER' AND deleted_at = ?
                  AND withdrawal_requested_at = ? AND purge_scheduled_at IS NOT NULL AND created_at = ?
                """, member, deletedAt, EARLIER, EARLIER) == 1, "Tombstone differs");
    }

    void requireStillDue(long member) {
        require(session.getMapper(UserMapper.class).findDueWithdrawalUserIds(NOW, 100).contains(member),
                "Failed member is not selected by the next batch");
    }

    /** 앞 요청을 커밋 직전에 멈추고, 뒤 요청이 실제로 그 잠금을 기다릴 때만 진행한다. */
    private List<Trace> race(Action first, Action second) throws Exception {
        Trace holder = new Trace(true, null);
        Trace waiter = new Trace(false, null);
        traces.add(holder);
        traces.add(waiter);
        Future<?> lead = workers.submit(() -> execute(holder, first));
        Future<?> tail;
        try {
            await(holder.commitReady, "first request at commit");
            tail = workers.submit(() -> execute(waiter, second));
            await(waiter.entered, "second request started");
            waitForLock(holder, waiter, tail);
        } finally {
            holder.allowCommit.countDown();
        }
        lead.get(TIMEOUT, TimeUnit.SECONDS);
        tail.get(TIMEOUT, TimeUnit.SECONDS);
        return List.of(holder, waiter);
    }

    private void waitForLock(Trace holder, Trace waiter, Future<?> waiting) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            long count = number("""
                    SELECT COUNT(*) FROM performance_schema.data_lock_waits w
                    JOIN performance_schema.threads waiter ON waiter.THREAD_ID = w.REQUESTING_THREAD_ID
                    JOIN performance_schema.threads holder ON holder.THREAD_ID = w.BLOCKING_THREAD_ID
                    WHERE waiter.PROCESSLIST_ID = ? AND holder.PROCESSLIST_ID = ?
                    """, waiter.connectionId, holder.connectionId);
            if (count > 0) return;
            require(!waiting.isDone(), "Second request did not wait for the first");
            Thread.sleep(30);
        }
        throw new AssertionError("MySQL did not report the expected lock wait");
    }

    Trace request(Action action) {
        Trace trace = new Trace(false, null);
        traces.add(trace);
        execute(trace, action);
        return trace;
    }

    /** fixture 트리거로 지정한 단계만 실패시키고 행과 파일이 요청 전과 완전히 같은지 확인한다. */
    Trace failed(String fault, long target, String outcome, Action action) throws IOException {
        State before = state();
        Trace trace = faulty(fault, target, action);
        require(trace.outcome.equals(outcome) && trace.rolledBack(), "Injected failure differs: " + fault + " " + trace.outcome);
        require(state().equals(before), "Rolled back purge left rows or files: " + fault);
        return trace;
    }

    /** 요청 하나를 처리하는 동안에만 fixture 트리거의 실패 조건을 켠다. */
    Trace faulty(String fault, long target, Action action) {
        jdbc.update("UPDATE x3_fixture_fault SET fault = ?, target = ? WHERE id = 1", fault, target);
        try {
            return request(action);
        } finally {
            jdbc.update("UPDATE x3_fixture_fault SET fault = NULL, target = NULL WHERE id = 1");
        }
    }

    private static void execute(Trace trace, Action action) {
        TRACE.set(trace);
        try {
            trace.outcome = String.valueOf(action.run());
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

    /** 파기가 다루는 데이터와 보존하는 데이터를 모두 가진 회원. */
    Full full(LocalDateTime due) throws IOException {
        long member = member(due);
        long photo = photos(member).entrySet().stream().filter(entry -> entry.getValue().status.equals("APPROVED"))
                .findFirst().orElseThrow().getKey();
        long liked = comment(ADMIN, 2);
        insert("comment_likes", "user_id", member, "comment_id", liked);
        long post = insert("user_posts", "user_id", ADMIN, "title", "public", "post_type", "FREE");
        insert("post_comment_likes", "user_id", member, "comment_id",
                insert("post_comments", "post_id", post, "user_id", ADMIN, "content", "public", "likes", 1));
        long course = insert("courses", "user_id", ADMIN, "title", "public");
        insert("course_comment_likes", "user_id", member, "comment_id",
                insert("course_comments", "course_id", course, "user_id", ADMIN, "content", "public", "likes", 1));
        insert("bookmarks", "user_id", member, "target_id", 1, "target_type", "DESTINATION");
        insert("bookmarks", "user_id", member, "target_id", course, "target_type", "COURSE");

        long page = page(diary(member, upload("diary-covers")));
        pageElement(page, "PHOTO", null, upload("diary-pages"));
        pageElement(page, "STICKER", null, "/images/diary/stickers/fixture.png");
        pageElement(page, "NOTE", "fixture note", null);
        long cover = insert("diary_covers", "diary_id", number("SELECT diary_id FROM diary_pages WHERE id = ?", page));
        insert("diary_cover_elements", "cover_id", cover, "element_type", "PHOTO", "image_url", upload("diary-cover-elements"));
        insert("diary_cover_elements", "cover_id", cover, "element_type", "STICKER", "image_url", "/images/fixture.png");
        long design = insert("diary_cover_designs", "user_id", member, "name", "fixture");
        insert("diary_cover_design_elements", "design_id", design, "element_type", "PHOTO", "image_url",
                upload("diary-cover-designs"));
        insert("diary_cover_design_elements", "design_id", design, "element_type", "TEXT", "text_content", "fixture text");
        Shared shared = share(member, design);

        for (String provider : List.of("GOOGLE", "KAKAO", "NAVER")) social(member, provider, null);
        insert("account_recovery_tokens", "user_id", member, "token_hash", ResetTokenHasher.hash("unused-" + member),
                "expires_at", EARLIER);
        insert("google_translation_daily_usage", "usage_date", LocalDate.of(2026, 5, 1), "subject_type", "USER", "user_id",
                member, "used_characters", 10);
        // 회원에 묶이지 않는 IP 집계는 파기 뒤에도 남아야 한다.
        insert("google_translation_daily_usage", "usage_date", LocalDate.of(2026, 5, 1).plusDays(member), "subject_type", "IP",
                "ip_hash", new byte[32], "used_characters", 10);

        insert("post_comments", "post_id", insert("user_posts", "user_id", member, "title", "kept", "post_type", "FREE",
                "content", "kept"), "user_id", member, "content", "kept");
        insert("course_comments", "course_id", insert("courses", "user_id", member, "title", "kept"), "user_id", member,
                "content", "kept");
        insert("inquiry_answers", "inquiry_id", insert("inquiries", "user_id", member, "subject", "kept", "content", "kept"),
                "user_id", ADMIN, "content", "kept");
        return new Full(member, photo, liked, shared.item, shared.asset, shared.file);
    }

    /** 개인정보 컬럼을 모두 채운 회원. due가 null이면 탈퇴를 신청하지 않은 회원이다. */
    long member(LocalDateTime due) throws IOException {
        int number = ++sequence;
        return insert("users", "full_name", "fixture name", "user_phone", "phone-" + number, "user_birth",
                LocalDate.of(2000, 1, 1), "user_email", "member-" + number + "@example.invalid", "user_password", "fixture",
                "nickname", "member-" + number, "user_role", "USER", "verification_token", "verify-" + number,
                "verification_token_exp", EARLIER, "verification_requested_at", EARLIER, "email_verification_purpose",
                "LEGACY_SOCIAL_EMAIL", "profile_image", upload("profiles"), "status", due == null ? "ACTIVE" : "WITHDRAWAL_PENDING",
                "last_login", EARLIER, "withdrawal_requested_at", due == null ? null : EARLIER, "purge_scheduled_at", due,
                "created_at", EARLIER, "reset_token", "reset-" + number, "reset_token_exp", EARLIER);
    }

    /** 동의로 공개한 사진 다섯 상태와 업로드 이용조건으로 등록한 사진 네 상태. 동의 증명도 함께 만든다. */
    private Map<Long, Photo> photos(long member) {
        insert("user_policy_consents", "user_id", member, "policy_version_id", 1, "agreed", 1, "locale", "ko", "consent_source",
                "SIGNUP");
        long consent = insert("user_policy_consents", "user_id", member, "policy_version_id", 40, "agreed", 1, "locale", "ko",
                "consent_source", "MYPAGE", "decision_action", "AGREE");
        var photos = new LinkedHashMap<Long, Photo>();
        for (boolean licensed : new boolean[]{false, true}) {
            long comment = comment(member, 0);
            int order = 0;
            for (String status : List.of("PENDING", "APPROVED", "REJECTED", "REVOKED", "NONE")) {
                boolean agreed = !status.equals("NONE");
                if (licensed && !agreed) continue;
                long photo = insert("destination_comment_images", "comment_id", comment, "display_order", ++order, "image_url",
                        "/uploads/comments/fixture-" + comment + "-" + order + ".png", "gallery_status", status,
                        "gallery_consent_at", agreed && !licensed ? EARLIER : null,
                        "gallery_consent_version", agreed && !licensed ? "gallery-v2" : null,
                        "gallery_consent_id", agreed && !licensed ? consent : null,
                        "gallery_consent_withdrawn_at", status.equals("REVOKED") ? EARLIER : null,
                        "gallery_license_policy_id", licensed ? 50 : null,
                        "gallery_license_accepted_at", licensed ? EARLIER : null,
                        "reviewed_by", status.equals("REJECTED") ? ADMIN : null,
                        "reviewed_at", status.equals("REJECTED") ? EARLIER : null,
                        "review_reason", status.equals("REJECTED") ? "fixture" : null);
                photos.put(photo, new Photo(status, licensed));
            }
        }
        return photos;
    }

    private long comment(long author, int likes) {
        return insert("destination_comments", "user_id", author, "destination_id", 1, "content", "fixture", "likes", likes);
    }

    private void social(long member, String provider, String providerUserId) {
        insert("social_accounts", "user_id", member, "provider", provider, "provider_user_id",
                providerUserId == null ? provider + "-" + member : providerUserId, "provider_email", "social@example.invalid");
    }

    private long diary(long member, String cover) {
        return insert("diaries", "user_id", member, "title", "fixture", "start_date", LocalDate.of(2026, 1, 1), "end_date",
                LocalDate.of(2026, 1, 2), "cover_image_url", cover);
    }

    private long page(long diary) {
        long order = number("SELECT COUNT(*) FROM diary_pages WHERE diary_id = ?", diary) + 1;
        return insert("diary_pages", "diary_id", diary, "page_date", LocalDate.of(2026, 1, 1), "page_order", order);
    }

    private void pageElement(long page, String type, String text, String url) {
        insert("diary_elements", "page_id", page, "element_type", type, "text_content", text, "image_url", url, "style_type",
                type.equals("NOTE") ? "memo-lined" : null);
    }

    /** 공유 사진 한 장을 가진 라이브러리 표지. 공유 사진 파일은 회원 파일과 다른 저장소에 둔다. */
    private Shared share(long creator, Long design) throws IOException {
        String nickname = text("SELECT nickname FROM users WHERE id = ?", creator);
        long item = insert("diary_cover_library_items", "creator_user_id", creator, "creator_display_name", nickname,
                "source_cover_design_id", design, "title", "Fixture cover");
        String file = "library/photos/" + uuid(++sequence) + ".png";
        write(root.resolve(file), file);
        long asset = insert("diary_cover_library_photo_assets", "library_item_id", item, "original_uploader_user_id", creator,
                "original_uploader_display_name", nickname, "storage_key", file, "content_type", "image/png", "file_size",
                file.length(), "rights_confirmed_at", EARLIER, "rights_terms_version", "fixture");
        insert("diary_cover_library_elements", "library_item_id", item, "element_type", "PHOTO", "photo_style", "FULL",
                "photo_share_mode", "INCLUDED", "photo_asset_id", asset);
        return new Shared(item, asset, file);
    }

    /** 운영 규모에서처럼 회원 조건의 인덱스를 고르게 한다. 표본이 너무 작으면 전체를 훑어 관계없는 행까지 잠근다. */
    private void settle() throws IOException {
        long member = member(null);
        for (int count = 0; count < 8; count++) photos(member);
        for (String table : List.of("destination_comments", "destination_comment_images", "users", "account_purge_jobs"))
            jdbc.queryForList("ANALYZE TABLE " + table);
    }

    /** 실제 저장 위치에 파일을 만들고 DB에 남는 저장 키를 돌려준다. 이름은 두 번들에서 같도록 순번으로 정한다. */
    private String upload(String directory) throws IOException {
        String key = "/uploads/" + directory + "/" + uuid(++sequence) + ".png";
        write(root.resolve(directory.equals("profiles") ? "public" : "diary").resolve(relative(key)), key);
        return key;
    }

    String uploaded(long member, String directory) {
        String sql = directory.equals("diary-covers") ? "SELECT cover_image_url FROM diaries WHERE user_id = ?" : """
                SELECT e.image_url FROM diary_elements e JOIN diary_pages p ON p.id = e.page_id
                JOIN diaries d ON d.id = p.diary_id WHERE d.user_id = ? AND e.element_type = 'PHOTO'
                """;
        return text(sql, member);
    }

    static String relative(String key) {
        return key.substring("/uploads/".length());
    }

    private static String uuid(int number) {
        return String.format("%08x-0000-4000-8000-%012x", number, number);
    }

    static void write(Path file, String content) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
    }

    /** 컬럼 이름과 값을 번갈아 받아 한 행을 넣는다. 자동 증가 키가 있으면 그 값을 돌려준다. */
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

    private List<Map<String, Object>> rows(String table, String condition) {
        var rows = new ArrayList<Map<String, Object>>();
        // 좋아요 표는 복합 키라서 앞의 두 컬럼으로 정렬해야 순서가 고정된다.
        for (var row : jdbc.queryForList("SELECT * FROM " + table + " WHERE " + condition + " ORDER BY 1, 2")) {
            var copy = new LinkedHashMap<>(row);
            copy.replaceAll((column, value) -> value instanceof byte[] bytes ? HexFormat.of().formatHex(bytes) : value);
            rows.add(copy);
        }
        return rows;
    }

    /** 모든 표의 전체 컬럼과 저장소의 파일 내용. */
    State state()throws IOException {
        var rows = new LinkedHashMap<String, Map<String, Object>>();
        for (String table : TABLES)
            for (var row : rows(table, "TRUE"))
                rows.put(table + "#" + (row.containsKey("id") ? row.get("id") : row.get("user_id") + "-" + row.get("comment_id")),
                        row);
        return new State(rows, files());
    }

    TreeMap<String, String> files()throws IOException {
        var found = new TreeMap<String, String>();
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path file : walk.filter(Files::isRegularFile).toList())
                found.put(root.relativize(file).toString().replace('\\', '/'), sha256(Files.readAllBytes(file)));
        }
        return found;
    }

    /** 파기 전후에 추가·삭제·변경된 행의 수가 기대와 정확히 같고 파일은 그대로여야 한다. */
    void requireChanges(State before, Map<String, Integer> expected) throws IOException {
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
        require(after.files.equals(before.files), "Files changed inside the purge transaction");
    }

    private String text(String sql, Object... args) {
        return jdbc.queryForObject(sql, String.class, args);
    }

    long number(String sql, Object... args) {
        return jdbc.queryForObject(sql, Long.class, args);
    }

    private void execute(Scenario scenario) throws Exception {
        traces.clear();
        try {
            scenario.action.run();
        } catch (Exception | AssertionError failure) {
            // 실패한 요청의 결과를 함께 남겨 다시 실행하지 않고도 원인을 좁힐 수 있게 한다.
            System.out.printf("%s_FAILED %s requests=%d last=%s%n", phase, scenario.name, traces.size(),
                    traces.isEmpty() ? "-" : traces.get(traces.size() - 1).summary());
            throw failure;
        }
        require(traces.size() == scenario.requests, "Unexpected request count: " + traces.size());
        String order = traces.stream().map(Trace::summary).collect(Collectors.joining("|"));
        // 커밋·롤백 결과, SQL 본문과 바인딩 순서는 지문으로만 비교한다.
        String detail = traces.stream().map(trace -> trace.outcome + trace.completions
                + trace.steps.stream().map(step -> step.label() + step.sql).collect(Collectors.joining("\n")))
                .collect(Collectors.joining("\n"));
        System.out.printf("%s_RESULT %s integrity=OK %s order=%s data=%s sql=%s%n", phase, scenario.name, scenario.result, order,
                sha256(state().normalized().getBytes(StandardCharsets.UTF_8)), sha256(detail.getBytes(StandardCharsets.UTF_8)));
    }

    /** Mapper 이름 대신 SQL의 종류와 대상 표로 부른다. X3에서 문장을 소유한 Mapper가 바뀌기 때문이다. */
    private static String label(String sql) {
        String line = sql.strip().replaceAll("\\s+", " ");
        var statement = Pattern.compile("^(?:(UPDATE) (\\w+)|(INSERT) INTO (\\w+)|(SELECT|DELETE)\\b.*?\\bFROM (\\w+))").matcher(line);
        if (!statement.find()) return "other";
        int group = statement.group(1) != null ? 1 : statement.group(3) != null ? 3 : 5;
        String verb = statement.group(group).toLowerCase(java.util.Locale.ROOT);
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

    static void require(boolean condition, String reason) {
        if (!condition) throw new AssertionError(reason);
    }

    interface Factory {
        X3Verification create(String stage, String password, Path root) throws Exception;
    }

    interface Action {
        Object run() throws Exception;
    }

    interface Check {
        void run() throws Exception;
    }

    /** 패키지를 옮긴 파기 서비스를 이름 없이 호출한다. 결과는 "작업 상태:후처리 수" 또는 skipped로 줄인다. */
    record Purge(Object service) {
        String purgeOne(Long userId, LocalDateTime now) throws Exception {
            return summary(invoke(service, "purgeOne", new Class<?>[]{Long.class, LocalDateTime.class}, userId, now));
        }

        String purgeOne(Long userId, LocalDateTime now, AccountPurgeOptions options) throws Exception {
            return summary(invoke(service, "purgeOne",
                    new Class<?>[]{Long.class, LocalDateTime.class, AccountPurgeOptions.class}, userId, now, options));
        }

        private static String summary(Object outcome) throws Exception {
            return (boolean) read(outcome, "purged") ? read(outcome, "jobStatus") + ":" + read(outcome, "taskCount") : "skipped";
        }

        private static Object read(Object outcome, String component) throws Exception {
            return invoke(outcome, component, new Class<?>[0]);
        }

        /** 서비스가 던진 예외를 감싸지 않고 그대로 올려 직접 호출한 것과 같은 결과를 남긴다. */
        private static Object invoke(Object target, String method, Class<?>[] types, Object... arguments) throws Exception {
            try {
                return target.getClass().getMethod(method, types).invoke(target, arguments);
            } catch (InvocationTargetException failure) {
                if (failure.getCause() instanceof Error error) throw error;
                throw (Exception) failure.getCause();
            }
        }
    }

    record Scenario(String name, int requests, String result, Check action) {}

    record Full(long id, long photo, long liked, long item, long asset, String sharedFile) {}

    private record Photo(String status, boolean licensed) {}

    private record Shared(long item, long asset, String file) {}

    record State(Map<String, Map<String, Object>> rows, TreeMap<String, String> files) {
        /** 실행마다 달라지는 시각과 익명화 난수만 지운 전체 데이터. 기준본과 적용본의 저장 결과를 비교하는 데 쓴다. */
        String normalized() {
            var lines = new ArrayList<String>();
            rows.forEach((key, row) -> lines.add(key + row.entrySet().stream().map(cell -> cell.getKey() + "="
                    + (cell.getValue() != null && cell.getKey().endsWith("_at") ? "set" : cell.getValue())).toList()));
            files.forEach((name, hash) -> lines.add(name + "=" + hash));
            return TOMBSTONE_NICKNAME.matcher(String.join("\n", lines)
                    .replaceAll("(withdrawn-\\d+-)[0-9a-f]{32}@", "$1random@")).replaceAll("anonymous");
        }
    }

    record Step(String name, String scope, String rows, String sql) {
        String label() {
            return name + "@" + scope + (rows == null ? "" : "#" + rows);
        }
    }

    static final class Trace implements TransactionSynchronization {
        private final boolean pauseCommit;
        private final String pauseAfter;
        private final CountDownLatch entered = new CountDownLatch(1);
        private final CountDownLatch commitReady = new CountDownLatch(1);
        private final CountDownLatch allowCommit = new CountDownLatch(1);
        private final CountDownLatch paused = new CountDownLatch(1);
        private final CountDownLatch resume = new CountDownLatch(1);
        private final List<Step> steps = new ArrayList<>();
        final List<Integer> completions = new ArrayList<>();
        private Connection connection;
        private volatile long connectionId;
        String outcome = "none";

        Trace(boolean pauseCommit, String pauseAfter) {
            this.pauseCommit = pauseCommit;
            this.pauseAfter = pauseAfter;
        }

        /** 한 트랜잭션의 모든 SQL이 같은 연결을 쓰는지 확인하고 실제 격리 수준과 읽기 전용 여부를 돌려준다. */
        String scope(Connection current) throws SQLException {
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

        void recorded(Step step) {
            steps.add(step);
            if (step.name.equals(pauseAfter) && paused.getCount() > 0) {
                paused.countDown();
                await(resume, "resume after " + pauseAfter);
            }
        }

        @Override
        public void beforeCommit(boolean readOnly) {
            commitReady.countDown();
            if (pauseCommit) await(allowCommit, "allow commit");
        }

        /** 파일 작업자는 짧은 트랜잭션을 여러 번 열므로 끝날 때마다 연결을 비운다. */
        @Override
        public void afterCompletion(int status) {
            completions.add(status);
            connection = null;
        }

        List<String> names() {
            return steps.stream().map(step -> step.name).toList();
        }

        String summary() {
            return steps.stream().map(Step::label).collect(Collectors.joining(",")) + "=" + outcome;
        }

        boolean rolledBack() {
            return completions.equals(List.of(STATUS_ROLLED_BACK));
        }

        /** 요청 하나가 트랜잭션 하나로 커밋되고 기대한 결과를 돌려주었는지 확인한다. */
        void committed(String expected) {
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
                trace.recorded(new Step(name, scope, write ? "error" : null, sql));
                throw failure;
            }
            trace.recorded(new Step(name, scope, write ? String.valueOf(result) : null, sql));
            return result;
        }
    }
}
