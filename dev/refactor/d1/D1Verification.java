import com.tripbora.dto.DiaryCoverLibraryModerationForm;
import com.tripbora.dto.DiaryCoverLibraryPhotoSelection;
import com.tripbora.dto.DiaryCoverLibraryRegistrationRequest;
import com.tripbora.dto.DiaryCoverLibraryReportDetailDto;
import com.tripbora.dto.DiaryCoverLibraryReportForm;
import com.tripbora.dto.DiaryCoverLibraryReportStatusFilter;
import com.tripbora.dto.DiaryCoverLibraryRestoreForm;
import com.tripbora.identity.contract.CommunityActorLookup;
import com.tripbora.model.DiaryCoverLibraryPhotoShareMode;
import com.tripbora.repository.diary.DiaryCoverDesignElementMapper;
import com.tripbora.repository.diary.DiaryCoverDesignMapper;
import com.tripbora.repository.diary.DiaryCoverLibraryElementMapper;
import com.tripbora.repository.diary.DiaryCoverLibraryItemMapper;
import com.tripbora.repository.diary.DiaryCoverLibraryModerationActionMapper;
import com.tripbora.repository.diary.DiaryCoverLibraryPhotoAssetMapper;
import com.tripbora.repository.diary.DiaryCoverLibraryReportMapper;
import com.tripbora.repository.user.UserMapper;
import com.tripbora.service.diary.DiaryCoverLibraryModerationException;
import com.tripbora.service.diary.DiaryCoverLibraryModerationServiceImpl;
import com.tripbora.service.diary.DiaryCoverLibraryRegistrationService;
import com.tripbora.service.diary.DiaryCoverLibraryRegistrationServiceImpl;
import com.tripbora.service.diary.DiaryCoverLibraryReportException;
import com.tripbora.service.diary.DiaryCoverLibraryReportServiceImpl;
import com.tripbora.service.file.DiaryCoverLibraryPhotoStorage;
import com.tripbora.service.file.DiaryPrivatePhotoStorage;
import com.tripbora.service.file.FileUploadService;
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
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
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
import java.util.HashMap;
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
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** 합성 MySQL과 임시 폴더에서 실제 서비스·Mapper로 표지 등록, 신고, 관리자 심사의 회원 조회와 정합성을 확인한다. */
public class D1Verification {
    private static final long ADMIN = 1L;
    private static final long SECOND_ADMIN = 2L;
    private static final int TIMEOUT = 25;
    private static final int PHOTO_A = 16;
    private static final int PHOTO_B = 48;
    private static final int COVER_ELEMENTS = 5;
    private static final String CONSTRAINTS = "fk=17 check=30 unique=7 triggers=4";
    private static final String GONE = "탈퇴한 사용자";
    private static final String NOT_ADMIN = "관리자만 신고를 처리할 수 있습니다.";
    private static final String ALREADY_DONE = "이미 처리된 신고입니다.";
    private static final String NOT_BLOCKABLE = "현재 상태에서는 표지를 차단할 수 없습니다.";
    private static final String NOT_BLOCKED_ITEM = "차단된 표지만 복구할 수 있습니다.";
    private static final String UNAVAILABLE = "공개 중인 표지만 신고할 수 있습니다.";
    private static final String DUPLICATE = "이미 신고한 항목입니다.";
    private static final List<String> MAPPERS = List.of("User", "DiaryCoverDesign", "DiaryCoverDesignElement",
            "DiaryCoverLibraryItem", "DiaryCoverLibraryPhotoAsset", "DiaryCoverLibraryElement",
            "DiaryCoverLibraryReport", "DiaryCoverLibraryModerationAction");
    private static final Map<String, String> TABLES = tables();
    private static final ThreadLocal<Trace> TRACE = new ThreadLocal<>();

    private final JdbcTemplate jdbc;
    private final DataSourceTransactionManager transactions;
    private final DiaryCoverLibraryRegistrationServiceImpl registration;
    private final DiaryCoverLibraryReportServiceImpl reports;
    private final DiaryCoverLibraryModerationServiceImpl moderation;
    private final DiaryPrivatePhotoStorage diaryPhotos;
    private final DiaryCoverLibraryPhotoStorage libraryPhotos;
    private final Path root;
    private final ExecutorService workers = Executors.newFixedThreadPool(2);
    private final List<Trace> traces = new ArrayList<>();
    private int members;

    private D1Verification(String stage, String password, Path root) throws Exception {
        String url = password == null ? "jdbc:tripbora-offline:"
                : "jdbc:mysql://d1-mysql:3306/tripbora_d1_fixture?sslMode=DISABLED&allowPublicKeyRetrieval=true"
                        + "&connectTimeout=5000&socketTimeout=35000&sessionVariables=innodb_lock_wait_timeout=20";
        var source = new DriverManagerDataSource(url, "tripbora_d1_runner", password);
        // 검사용 조회는 서비스의 트랜잭션과 섞이지 않게 별도 연결 하나를 쓴다.
        jdbc = new JdbcTemplate(new SingleConnectionDataSource(url, "tripbora_d1_runner", password, true));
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
        var session = new SqlSessionTemplate(factory.getObject());
        var items = session.getMapper(DiaryCoverLibraryItemMapper.class);
        var photos = session.getMapper(DiaryCoverLibraryPhotoAssetMapper.class);
        var elements = session.getMapper(DiaryCoverLibraryElementMapper.class);
        var reportMapper = session.getMapper(DiaryCoverLibraryReportMapper.class);

        this.root = root;
        String uploads = root.resolve("public").toString();
        diaryPhotos = new DiaryPrivatePhotoStorage(new FileUploadService(uploads), uploads,
                root.resolve("diary").toString());
        libraryPhotos = new DiaryCoverLibraryPhotoStorage(uploads, root.resolve("library").toString());

        // 기준본 번들은 d1-verification.init.gradle이 아래 한 줄을 이전의 UserMapper 직접 주입으로 바꿔 컴파일한다.
        var memberLookup = new CommunityActorLookup(session.getMapper(UserMapper.class));
        registration = proxy(new DiaryCoverLibraryRegistrationServiceImpl(items, photos, elements,
                session.getMapper(DiaryCoverDesignMapper.class), session.getMapper(DiaryCoverDesignElementMapper.class),
                memberLookup, libraryPhotos, diaryPhotos));
        moderation = proxy(new DiaryCoverLibraryModerationServiceImpl(reportMapper,
                session.getMapper(DiaryCoverLibraryModerationActionMapper.class), items, photos, elements, memberLookup));
        reports = proxy(new DiaryCoverLibraryReportServiceImpl(items, photos, reportMapper));

        Class<?> expected = stage.equals("baseline") ? UserMapper.class : CommunityActorLookup.class;
        for (Class<?> service : List.of(DiaryCoverLibraryRegistrationServiceImpl.class,
                DiaryCoverLibraryModerationServiceImpl.class)) {
            require(Arrays.stream(service.getDeclaredConstructors()).allMatch(
                    constructor -> List.of(constructor.getParameterTypes()).contains(expected)),
                    "Bundle does not match " + stage);
        }
    }

    @SuppressWarnings("unchecked")
    private <T> T proxy(T service) {
        var factory = new ProxyFactory(service);
        factory.setProxyTargetClass(true);
        factory.addAdvice(new TransactionInterceptor(transactions, new AnnotationTransactionAttributeSource()));
        return (T) factory.getProxy();
    }

    public static void main(String[] args) throws Exception {
        require(args.length >= 1 && List.of("baseline", "candidate").contains(args[0]), "Expected baseline or candidate");
        if (args.length == 2 && args[1].equals("--check-bundle")) {
            checkBundle(args[0]);
            return;
        }
        String password = System.getenv("D1_TEST_PASSWORD");
        require(args.length == 1 && password != null && !password.isBlank(), "Missing isolated runner credential");
        Path tmp = Path.of("/tmp");
        require(Files.getFileStore(tmp).type().equals("tmpfs") && !Files.isSymbolicLink(tmp), "Expected tmpfs");
        var runner = new D1Verification(args[0], password, Files.createTempDirectory(tmp, "d1-photos-"));
        try {
            runner.run();
        } finally {
            runner.workers.shutdownNow();
        }
    }

    /** DB 없이 Mapper XML, 서비스 연결, 사진 복사·삭제를 확인하고 비교기와 맞춰 볼 시나리오 목록을 출력한다. */
    private static void checkBundle(String stage) throws Exception {
        Path root = Files.createTempDirectory("d1-bundle-");
        var runner = new D1Verification(stage, null, root);
        try {
            require(new Png(PHOTO_A).getSize() != new Png(PHOTO_B).getSize(), "Fixture photos must differ in size");
            String key = runner.diaryPhotos.save(new Png(PHOTO_A), DiaryPrivatePhotoStorage.COVER_DESIGN_DIRECTORY);
            Path original = runner.diaryPhotos.resolveManagedSource(key);
            String shared = runner.libraryPhotos.copyFromDiaryPrivateStorage(original).storageKey();
            // 사진 저장 실패는 파일 크기로 지정하므로 두 저장소 모두 받은 바이트를 그대로 보관해야 한다.
            byte[] photo = new Png(PHOTO_A).content;
            require(Arrays.equals(photo, Files.readAllBytes(original))
                    && Arrays.equals(photo, Files.readAllBytes(runner.libraryPhotos.resolveForRead(shared)))
                    && runner.files().size() == 2, "Shared photo copy differs");
            require(runner.libraryPhotos.delete(shared) && runner.diaryPhotos.delete(key) && runner.files().isEmpty(),
                    "Photo storage is unavailable");
            for (Scenario scenario : runner.scenarios())
                System.out.printf("D1_SCENARIO %s requests=%d %s%n", scenario.name, scenario.requests, scenario.result);
            System.out.println("D1_BUNDLE_OK " + stage + " " + CONSTRAINTS);
        } finally {
            runner.workers.shutdownNow();
            try (Stream<Path> walk = Files.walk(root)) {
                for (Path path : walk.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }

    private List<Scenario> scenarios() {
        return List.of(
                new Scenario("register", 2, "items=2 creator=member shared-photos=1 sources=kept", this::register),
                new Scenario("register-rejected", 9, "404=4 401=1 409=1 400=3 rows=unchanged files=unchanged",
                        this::registerRejected),
                new Scenario("register-rollback", 5, "first-photo=clean later-photo=clean element=clean missing-file=clean retry=ok",
                        this::registerRollback),
                new Scenario("report", 11, "stored=4 duplicate=rejected concurrent=serialized missing-member=fk", this::report),
                new Scenario("withdrawn-reporter", 6, "deleted=fallback blank=fallback pending=nickname process=ok",
                        this::withdrawnReporter),
                new Scenario("admin-access", 16, "403=16 rows=unchanged files=unchanged", this::adminAccess),
                new Scenario("moderation-states", 14, "processed=5 restored=3 refused=6 history=8", this::moderationStates),
                new Scenario("moderation-rollback", 8, "item=kept photo=kept report=pending restore=kept retry=ok",
                        this::moderationRollback),
                new Scenario("admin-race", 10, "processed-once=ok same-cover=once report=unavailable restore=once deadlocks=0",
                        this::adminRace),
                new Scenario("account-status", 8, "members=allowed admins=allowed restricted-user=403 accounts=unchanged",
                        this::accountStatus));
    }

    private void run() throws Exception {
        require("tripbora_d1_fixture".equals(jdbc.queryForObject("SELECT DATABASE()", String.class)), "Wrong schema");
        require(number("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND engine = 'InnoDB'")
                == TABLES.size() + 1 && number("SELECT COUNT(*) FROM d1_fixture_fault") == 1, "Unexpected fixture tables");
        String engine = jdbc.queryForObject("SELECT CONCAT(VERSION(),' ',@@transaction_isolation)", String.class);
        require(engine != null && engine.matches("9\\.2\\.0\\S* REPEATABLE-READ"), "Unexpected MySQL engine settings");
        System.out.println("D1_DB " + engine);
        requireConstraints();
        System.out.println("D1_CONSTRAINTS " + CONSTRAINTS);
        List<Scenario> scenarios = scenarios();
        for (Scenario scenario : scenarios) execute(scenario);
        System.out.println("D1_RUN COMPLETE " + scenarios.size());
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
            jdbc.update("INSERT INTO diary_cover_library_items (creator_display_name, title, status) VALUES ('x', 'x', 'BOGUS')");
        } catch (DataAccessException refused) {
            require(sqlCode(refused) == 3819, "CHECK probe failed for another reason: " + sqlCode(refused));
            return;
        }
        throw new AssertionError("CHECK constraint is not enforced");
    }

    private void register() throws Exception {
        long user = member("USER", "ACTIVE");
        Design design = design(user);
        for (boolean share : new boolean[]{true, false}) {
            State before = state();
            Trace trace = request(() -> registration.register(user, request(design.id, share ? include(design.photoA) : null)));
            trace.succeeded();
            var expected = new ArrayList<>(List.of("CoverDesign.findByIdAndUserId", "CoverDesignElement.findAllByDesignId",
                    "User.findById", "Item.insert"));
            if (share) expected.add("PhotoAsset.insert");
            expected.addAll(Collections.nCopies(COVER_ELEMENTS, "Element.insert"));
            require(trace.names().equals(expected) && trace.writes().stream().allMatch(write -> write.endsWith("#1")),
                    "Registration order or row count differs");
            requireChanges(before, share ? Map.of("items", 1, "photos", 1, "elements", COVER_ELEMENTS, "files", 1)
                    : Map.of("items", 1, "elements", COVER_ELEMENTS));

            long item = latest("diary_cover_library_items");
            require(number("""
                    SELECT COUNT(*) FROM diary_cover_library_items i JOIN users u ON u.id = i.creator_user_id
                    WHERE i.id = ? AND u.id = ? AND i.creator_display_name = u.nickname AND i.source_cover_design_id = ?
                      AND i.title = 'Fixture cover' AND i.description = 'fixture description' AND i.status = 'PUBLISHED'
                      AND i.download_count = 0 AND i.snapshot_version = 1
                    """, item, user, design.id) == 1, "Stored cover or creator differs");
            // 사진의 개인 저장 키는 옮기지 않고, 나머지 값은 원본 요소와 같아야 한다.
            require(number("""
                    SELECT COUNT(*) FROM diary_cover_library_elements e
                    JOIN diary_cover_design_elements s ON s.design_id = ? AND s.z_index = e.z_index
                    WHERE e.library_item_id = ? AND e.element_type = s.element_type AND e.text_content <=> s.text_content
                      AND e.image_url <=> IF(s.element_type = 'PHOTO', NULL, s.image_url)
                      AND e.style_type <=> s.style_type AND e.color_type <=> s.color_type
                      AND e.photo_style <=> s.photo_style AND e.text_font <=> s.text_font AND e.text_color <=> s.text_color
                      AND e.position_x = s.position_x AND e.position_y = s.position_y AND e.width = s.width
                      AND e.height = s.height AND e.rotation = s.rotation
                      AND e.photo_share_mode <=> CASE WHEN s.element_type <> 'PHOTO' THEN NULL
                          WHEN s.id = ? THEN 'INCLUDED' ELSE 'EXCLUDED' END
                    """, design.id, item, share ? design.photoA : 0) == COVER_ELEMENTS, "Copied cover elements differ");
            if (share) {
                long photo = latest("diary_cover_library_photo_assets");
                require(number("""
                        SELECT COUNT(*) FROM diary_cover_library_photo_assets p JOIN users u ON u.id = p.original_uploader_user_id
                        JOIN diary_cover_library_elements e ON e.photo_asset_id = p.id AND e.library_item_id = p.library_item_id
                        WHERE p.id = ? AND p.library_item_id = ? AND u.id = ? AND p.original_uploader_display_name = u.nickname
                          AND p.status = 'ACTIVE' AND p.content_type = 'image/png' AND p.file_size = ?
                        """, photo, item, user, new Png(PHOTO_A).getSize()) == 1, "Stored photo or uploader differs");
                String key = jdbc.queryForObject("SELECT storage_key FROM diary_cover_library_photo_assets WHERE id = ?",
                        String.class, photo);
                require(Arrays.equals(Files.readAllBytes(libraryPhotos.resolveForRead(key)), new Png(PHOTO_A).content),
                        "Shared photo content differs");
            }
        }
    }

    private void registerRejected() throws Exception {
        long owner = member("USER", "ACTIVE");
        Design design = design(owner);
        long other = member("USER", "ACTIVE");
        Design otherDesign = design(other);
        long gone = member("USER", "ACTIVE");
        Design goneDesign = design(gone);
        jdbc.update("DELETE FROM users WHERE id = ?", gone);
        require(number("SELECT COUNT(*) FROM diary_cover_designs WHERE id = ?", goneDesign.id) == 0, "Design outlived its owner");
        long blank = member("USER", "ACTIVE");
        Design blankDesign = design(blank);
        String blankName = nickname(blank);
        long source = cover("PUBLISHED").id;
        Design received = design(owner);
        jdbc.update("UPDATE diary_cover_designs SET source_library_item_id = ? WHERE id = ?", source, received.id);
        jdbc.update("UPDATE users SET nickname = '' WHERE id = ?", blank);

        String noDesign = "표지 디자인을 찾을 수 없습니다.";
        refused("404", noDesign, () -> registration.register(owner, request(otherDesign.id, null)));
        refused("404", noDesign, () -> registration.register(owner, request(Long.MAX_VALUE, null)));
        // 실제 DB에서는 회원을 지우면 디자인도 CASCADE로 사라져 회원 조회보다 앞선 검사에서 거부된다.
        refused("404", noDesign, () -> registration.register(gone, request(goneDesign.id, null)));
        Trace unnamed = refused("404", "회원 정보를 찾을 수 없습니다.",
                () -> registration.register(blank, request(blankDesign.id, include(blankDesign.photoA))));
        require(unnamed.names().equals(List.of("CoverDesign.findByIdAndUserId", "CoverDesignElement.findAllByDesignId",
                "User.findById")), "Creator check order differs");
        refused("401", "로그인이 필요합니다.", () -> registration.register(null, request(design.id, null)));
        refused("409", DiaryCoverLibraryRegistrationService.LIBRARY_SOURCED_SHARE_MESSAGE,
                () -> registration.register(owner, request(received.id, null)));
        refused("400", "사진 공유 권리를 확인해 주세요.", () -> registration.register(owner, request(design.id,
                Map.of(design.photoA, new DiaryCoverLibraryPhotoSelection(DiaryCoverLibraryPhotoShareMode.INCLUDED, false)))));
        refused("400", "사진 공유 대상을 다시 선택해 주세요.",
                () -> registration.register(owner, request(design.id, include(otherDesign.photoA))));
        refused("400", "라이브러리 제목을 입력해 주세요.",
                () -> registration.register(owner, new DiaryCoverLibraryRegistrationRequest(design.id, "  ", null, null)));
        jdbc.update("UPDATE users SET nickname = ? WHERE id = ?", blankName, blank);
    }

    /** 첫 사진, 이후 사진, 마지막 요소와 원본 파일 누락에서 각각 실패시키고 행과 복사 파일이 모두 되돌아가는지 본다. */
    private void registerRollback() throws Exception {
        long user = member("USER", "ACTIVE");
        Design design = design(user);
        Action both = () -> registration.register(user, request(design.id, include(design.photoA, design.photoB)));
        // 롤백 정리가 등록되기 전이면 서비스의 catch가, 등록된 뒤에는 트랜잭션 완료 콜백이 복사본을 지운다.
        failed("PHOTO", new Png(PHOTO_A).getSize(), 0, List.of("Item.insert#1", "PhotoAsset.insert#error"), both);
        failed("PHOTO", new Png(PHOTO_B).getSize(), 2, List.of("Item.insert#1", "PhotoAsset.insert#1", "Element.insert#1",
                "PhotoAsset.insert#error"), both);
        failed("ELEMENT", COVER_ELEMENTS - 1, 2, List.of("Item.insert#1", "PhotoAsset.insert#1", "Element.insert#1",
                "PhotoAsset.insert#1", "Element.insert#1", "Element.insert#1", "Element.insert#1", "Element.insert#error"), both);

        Path original = diaryPhotos.resolveManagedSource(design.keyB);
        byte[] content = Files.readAllBytes(original);
        Files.delete(original);
        State before = state();
        Trace missing = request(both);
        require(missing.outcome.equals("IllegalArgumentException") && missing.rolledBack()
                && missing.copiedFiles(before) == 1
                && missing.writes().equals(List.of("Item.insert#1", "PhotoAsset.insert#1", "Element.insert#1"))
                && state().equals(before), "Missing original left a row or file: " + missing.outcome);
        Files.write(original, content);

        before = state();
        request(both).succeeded();
        requireChanges(before, Map.of("items", 1, "photos", 2, "elements", COVER_ELEMENTS, "files", 2));
    }

    private void report() throws Exception {
        Cover cover = cover("PUBLISHED");
        Cover other = cover("PUBLISHED");
        Cover withdrawn = cover("WITHDRAWN");
        long first = member("USER", "ACTIVE");
        long second = member("USER", "ACTIVE");
        long gone = member("USER", "ACTIVE");
        jdbc.update("DELETE FROM users WHERE id = ?", gone);

        State start = state();
        for (Action submit : List.<Action>of(
                () -> reports.submitReport(first, cover.id, reportForm(null, "COPYRIGHT", null)),
                () -> reports.submitReport(first, cover.id, reportForm(cover.photo, "PORTRAIT_PRIVACY", " fixture detail ")),
                () -> reports.submitReport(second, cover.id, reportForm(null, "OTHER", "fixture detail")))) {
            State before = state();
            Trace trace = request(submit);
            trace.succeeded();
            require(trace.names().get(0).equals("Item.findPublishedByIdForUpdate")
                    && trace.writes().equals(List.of("Report.insert#1")), "Report order differs");
            requireChanges(before, Map.of("reports", 1));
        }
        require(number("""
                SELECT COUNT(*) FROM diary_cover_library_reports WHERE library_item_id = ? AND reported_snapshot_version = 1
                  AND status = 'PENDING' AND resolution_action IS NULL AND processed_at IS NULL AND processed_by_user_id IS NULL
                  AND target_photo_asset_key = COALESCE(photo_asset_id, 0)
                """, cover.id) == 3, "Stored report differs");

        List<String> refusedInsert = List.of("Report.insert#error");
        refused("DUPLICATE", DUPLICATE, refusedInsert,
                () -> reports.submitReport(first, cover.id, reportForm(null, "SPAM", null)));
        refused("DUPLICATE", DUPLICATE, refusedInsert,
                () -> reports.submitReport(first, cover.id, reportForm(cover.photo, "SPAM", null)));
        refused("UNAVAILABLE", UNAVAILABLE, () -> reports.submitReport(first, withdrawn.id, reportForm(null, "SPAM", null)));
        refused("INVALID_PHOTO", "신고할 공유 사진을 찾을 수 없습니다.",
                () -> reports.submitReport(second, cover.id, reportForm(other.photo, "SPAM", null)));
        refused("INVALID_REQUEST", "기타 사유의 상세 설명을 입력해 주세요.",
                () -> reports.submitReport(second, other.id, reportForm(null, "OTHER", "  ")));
        refused("sql-1452", null, refusedInsert,
                () -> reports.submitReport(gone, other.id, reportForm(null, "SPAM", null)));

        Action submit = () -> reports.submitReport(second, other.id, reportForm(null, "INAPPROPRIATE", null));
        List<Trace> race = race(submit, submit);
        race.get(0).succeeded();
        requireRefused(race.get(1), "DUPLICATE", DUPLICATE, refusedInsert);
        requireChanges(start, Map.of("reports", 4));
    }

    private void withdrawnReporter() throws Exception {
        Cover cover = cover("PUBLISHED");
        long named = member("USER", "ACTIVE");
        long gone = member("USER", "ACTIVE");
        long blank = member("USER", "ACTIVE");
        long pending = member("USER", "WITHDRAWAL_PENDING");
        String blankName = nickname(blank);
        long namedReport = reported(cover, named, false);
        long goneReport = reported(cover, gone, true);
        long blankReport = reported(cover, blank, false);
        long pendingReport = reported(cover, pending, false);
        jdbc.update("DELETE FROM users WHERE id = ?", gone);
        require(number("SELECT COUNT(*) FROM diary_cover_library_reports WHERE id = ? AND reporter_user_id IS NULL",
                goneReport) == 1, "Deleted reporter must be cleared by the foreign key");
        jdbc.update("UPDATE users SET nickname = '' WHERE id = ?", blank);
        var expected = Map.of(namedReport, nickname(named), goneReport, GONE, blankReport, GONE, pendingReport, nickname(pending));

        State before = state();
        Trace listed = request(() -> {
            var shown = new HashMap<Long, String>();
            moderation.getReports(ADMIN, DiaryCoverLibraryReportStatusFilter.ALL, 1).items()
                    .forEach(row -> shown.put(row.getReportId(), row.getReporterDisplayName()));
            shown.keySet().retainAll(expected.keySet());
            require(shown.equals(expected), "Reporter names in the list differ");
        });
        listed.succeeded();
        require(listed.names().equals(List.of("User.findById", "Report.countForAdmin", "Report.findForAdmin")),
                "Report list order differs");
        for (long report : List.of(namedReport, goneReport, blankReport, pendingReport)) {
            var detail = new DiaryCoverLibraryReportDetailDto[1];
            Trace trace = request(() -> detail[0] = moderation.getReportDetail(ADMIN, report));
            trace.succeeded();
            require(detail[0].reporterDisplayName().equals(expected.get(report))
                    && detail[0].item().getId() == cover.id && detail[0].elements().size() == COVER_ELEMENTS
                    && detail[0].elements().stream().filter(element -> element.getPhotoAssetId() != null).allMatch(
                            element -> ("/diaries/cover-library/assets/" + cover.photo).equals(element.getImageUrl()))
                    && (detail[0].targetPhotoAsset() != null) == (report == goneReport), "Report detail differs");
            // 신고자가 없으면 회원을 조회하지 않고, 있으면 관리자 확인과 별도로 한 번 조회한다.
            require(Collections.frequency(trace.names(), "User.findById") == (report == goneReport ? 1 : 2)
                    && trace.writes().isEmpty(), "Report detail lookups differ");
        }
        require(state().equals(before), "Reading reports changed data");

        request(() -> moderation.process(ADMIN, goneReport, decision("REJECT", null, null))).succeeded();
        requireChanges(before, Map.of("reports", 1));
        requireProcessed(goneReport, "REJECTED", "NO_ACTION", ADMIN);
        jdbc.update("UPDATE users SET nickname = ? WHERE id = ?", blankName, blank);
    }

    private void adminAccess() throws Exception {
        Cover blocked = cover("PUBLISHED");
        long processed = reported(blocked, member("USER", "ACTIVE"), true);
        moderation.process(ADMIN, processed, decision("BLOCK_ITEM_AND_PHOTO", blocked.photo, "fixture reason"));
        long waiting = reported(cover("PUBLISHED"), member("USER", "ACTIVE"), false);
        long user = member("USER", "ACTIVE");
        long gone = member("ADMIN", "ACTIVE");
        jdbc.update("DELETE FROM users WHERE id = ?", gone);
        long demoted = member("ADMIN", "ACTIVE");
        jdbc.update("UPDATE users SET user_role = 'USER' WHERE id = ?", demoted);

        for (Long actor : Arrays.asList(user, gone, null)) {
            for (Action action : List.<Action>of(
                    () -> moderation.getReports(actor, DiaryCoverLibraryReportStatusFilter.PENDING, 1),
                    () -> moderation.getReportDetail(actor, waiting),
                    () -> moderation.process(actor, waiting, decision("BLOCK_ITEM", null, "fixture reason")),
                    () -> moderation.restoreItem(actor, blocked.id, restoration()),
                    () -> moderation.restorePhoto(actor, blocked.photo, restoration()))) {
                Trace trace = refused("403", NOT_ADMIN, action);
                require(trace.names().equals(actor == null ? List.of() : List.of("User.findById")),
                        "Administrator check must come first");
            }
        }
        // 권한은 로그인 당시 값이 아니라 현재 DB의 역할로 판정한다.
        refused("403", NOT_ADMIN, () -> moderation.process(demoted, waiting, decision("REJECT", null, null)));
    }

    private void moderationStates() throws Exception {
        List<String> blockItem = List.of("Item.blockByAdmin#1", "ModerationAction.insert#1", "Report.markProcessed#1");
        List<String> restoreItem = List.of("Item.restoreByAdmin#1", "ModerationAction.insert#1");
        long history = number("SELECT COUNT(*) FROM diary_cover_library_moderation_actions");

        long rejected = reported(cover("PUBLISHED"), member("USER", "ACTIVE"), false);
        process(rejected, decision("REJECT", null, null), List.of("Report.markProcessed#1"), Map.of("reports", 1));
        requireProcessed(rejected, "REJECTED", "NO_ACTION", ADMIN);
        refused(ALREADY_DONE, () -> moderation.process(ADMIN, rejected, decision("BLOCK_ITEM", null, "fixture reason")));

        Cover published = cover("PUBLISHED");
        long firstReport = reported(published, member("USER", "ACTIVE"), false);
        long secondReport = reported(published, member("USER", "ACTIVE"), false);
        process(firstReport, decision("BLOCK_ITEM", null, "fixture reason"), blockItem,
                Map.of("items", 1, "reports", 1, "actions", 1));
        requireProcessed(firstReport, "RESOLVED", "ITEM_BLOCKED", ADMIN);
        requireStatus("items", published.id, "BLOCKED");
        refused(NOT_BLOCKABLE, () -> moderation.process(ADMIN, secondReport, decision("BLOCK_ITEM", null, "fixture reason")));
        restore(firstReport, () -> moderation.restoreItem(ADMIN, published.id, restoration()), restoreItem, "items");
        requireStatus("items", published.id, "PUBLISHED");
        refused(NOT_BLOCKED_ITEM, () -> moderation.restoreItem(ADMIN, published.id, restoration()));

        Cover withdrawn = cover("PUBLISHED");
        long withdrawnReport = reported(withdrawn, member("USER", "ACTIVE"), false);
        withdraw(withdrawn.id);
        process(withdrawnReport, decision("BLOCK_ITEM", null, "fixture reason"), blockItem,
                Map.of("items", 1, "reports", 1, "actions", 1));
        restore(withdrawnReport, () -> moderation.restoreItem(ADMIN, withdrawn.id, restoration()), restoreItem, "items");
        requireStatus("items", withdrawn.id, "WITHDRAWN");

        Cover photo = cover("PUBLISHED");
        long photoReport = reported(photo, member("USER", "ACTIVE"), true);
        refused("신고 대상 사진이 일치하지 않습니다.",
                () -> moderation.process(ADMIN, photoReport, decision("BLOCK_PHOTO", published.photo, "fixture reason")));
        process(photoReport, decision("BLOCK_PHOTO", photo.photo, "fixture reason"),
                List.of("PhotoAsset.blockByAdmin#1", "ModerationAction.insert#1", "Report.markProcessed#1"),
                Map.of("photos", 1, "reports", 1, "actions", 1));
        requireProcessed(photoReport, "RESOLVED", "PHOTO_BLOCKED", ADMIN);
        requireStatus("photos", photo.photo, "BLOCKED");
        requireStatus("items", photo.id, "PUBLISHED");
        restore(photoReport, () -> moderation.restorePhoto(ADMIN, photo.photo, restoration()),
                List.of("PhotoAsset.restoreByAdmin#1", "ModerationAction.insert#1"), "photos");
        requireStatus("photos", photo.photo, "ACTIVE");
        refused("차단된 사진만 복구할 수 있습니다.", () -> moderation.restorePhoto(ADMIN, photo.photo, restoration()));

        Cover both = cover("PUBLISHED");
        long bothReport = reported(both, member("USER", "ACTIVE"), true);
        Trace trace = process(bothReport, decision("BLOCK_ITEM_AND_PHOTO", both.photo, "fixture reason"),
                List.of("Item.blockByAdmin#1", "ModerationAction.insert#1", "PhotoAsset.blockByAdmin#1",
                        "ModerationAction.insert#1", "Report.markProcessed#1"),
                Map.of("items", 1, "photos", 1, "reports", 1, "actions", 2));
        require(trace.names().subList(0, 4).equals(List.of("User.findById", "Report.findByIdForUpdate",
                "Item.findByIdForUpdate", "PhotoAsset.findByIdForUpdate")), "Moderation lock order differs");
        requireProcessed(bothReport, "RESOLVED", "ITEM_AND_PHOTO_BLOCKED", ADMIN);
        requireStatus("items", both.id, "BLOCKED");
        requireStatus("photos", both.photo, "BLOCKED");

        refused("차단 사유를 입력해 주세요.",
                () -> moderation.process(ADMIN, secondReport, decision("BLOCK_ITEM", null, "  ")));
        requireHistory(firstReport, "BLOCK_ITEM:PUBLISHED>BLOCKED:-:1", "RESTORE_ITEM:BLOCKED>PUBLISHED:-:1");
        requireHistory(withdrawnReport, "BLOCK_ITEM:WITHDRAWN>BLOCKED:-:1", "RESTORE_ITEM:BLOCKED>WITHDRAWN:-:1");
        requireHistory(photoReport, "BLOCK_PHOTO:ACTIVE>BLOCKED:photo:1", "RESTORE_PHOTO:BLOCKED>ACTIVE:photo:1");
        requireHistory(bothReport, "BLOCK_ITEM:PUBLISHED>BLOCKED:-:1", "BLOCK_PHOTO:ACTIVE>BLOCKED:photo:1");
        require(number("SELECT COUNT(*) FROM diary_cover_library_moderation_actions") == history + 8, "History count differs");
    }

    private void moderationRollback() throws Exception {
        Cover cover = cover("PUBLISHED");
        long report = reported(cover, member("USER", "ACTIVE"), true);
        Action process = () -> moderation.process(ADMIN, report, decision("BLOCK_ITEM_AND_PHOTO", cover.photo, "fixture reason"));
        failed("BLOCK_ITEM", cover.id, 0, List.of("Item.blockByAdmin#1", "ModerationAction.insert#error"), process);
        failed("BLOCK_PHOTO", cover.id, 0, List.of("Item.blockByAdmin#1", "ModerationAction.insert#1",
                "PhotoAsset.blockByAdmin#1", "ModerationAction.insert#error"), process);
        failed("REPORT", report, 0, List.of("Item.blockByAdmin#1", "ModerationAction.insert#1",
                "PhotoAsset.blockByAdmin#1", "ModerationAction.insert#1", "Report.markProcessed#error"), process);
        requireStatus("reports", report, "PENDING");

        State before = state();
        request(process).succeeded();
        requireChanges(before, Map.of("items", 1, "photos", 1, "reports", 1, "actions", 2));

        Action restoreItem = () -> moderation.restoreItem(ADMIN, cover.id, restoration());
        Action restorePhoto = () -> moderation.restorePhoto(ADMIN, cover.photo, restoration());
        failed("RESTORE_ITEM", cover.id, 0, List.of("Item.restoreByAdmin#1", "ModerationAction.insert#error"), restoreItem);
        failed("RESTORE_PHOTO", cover.id, 0, List.of("PhotoAsset.restoreByAdmin#1", "ModerationAction.insert#error"), restorePhoto);
        before = state();
        request(restoreItem).succeeded();
        request(restorePhoto).succeeded();
        requireChanges(before, Map.of("items", 1, "photos", 1, "actions", 2));
        requireStatus("items", cover.id, "PUBLISHED");
        requireStatus("photos", cover.photo, "ACTIVE");
    }

    private void adminRace() throws Exception {
        for (boolean blockFirst : new boolean[]{true, false}) {
            Cover cover = cover("PUBLISHED");
            long report = reported(cover, member("USER", "ACTIVE"), false);
            Action block = () -> moderation.process(ADMIN, report, decision("BLOCK_ITEM", null, "fixture reason"));
            Action reject = () -> moderation.process(SECOND_ADMIN, report, decision("REJECT", null, null));
            State before = state();
            List<Trace> race = blockFirst ? race(block, reject) : race(reject, block);
            race.get(0).succeeded();
            requireRefused(race.get(1), "moderation", ALREADY_DONE, List.of());
            requireChanges(before, blockFirst ? Map.of("items", 1, "reports", 1, "actions", 1) : Map.of("reports", 1));
            requireProcessed(report, blockFirst ? "RESOLVED" : "REJECTED", blockFirst ? "ITEM_BLOCKED" : "NO_ACTION",
                    blockFirst ? ADMIN : SECOND_ADMIN);
            requireStatus("items", cover.id, blockFirst ? "BLOCKED" : "PUBLISHED");
        }

        Cover shared = cover("PUBLISHED");
        long one = reported(shared, member("USER", "ACTIVE"), false);
        long two = reported(shared, member("USER", "ACTIVE"), false);
        State before = state();
        List<Trace> race = race(() -> moderation.process(ADMIN, one, decision("BLOCK_ITEM", null, "fixture reason")),
                () -> moderation.process(SECOND_ADMIN, two, decision("BLOCK_ITEM", null, "fixture reason")));
        race.get(0).succeeded();
        requireRefused(race.get(1), "moderation", NOT_BLOCKABLE, List.of());
        requireChanges(before, Map.of("items", 1, "reports", 1, "actions", 1));
        requireStatus("reports", two, "PENDING");

        Cover reporting = cover("PUBLISHED");
        long earlier = reported(reporting, member("USER", "ACTIVE"), false);
        long reporter = member("USER", "ACTIVE");
        before = state();
        race = race(() -> moderation.process(ADMIN, earlier, decision("BLOCK_ITEM", null, "fixture reason")),
                () -> reports.submitReport(reporter, reporting.id, reportForm(null, "SPAM", null)));
        race.get(0).succeeded();
        requireRefused(race.get(1), "UNAVAILABLE", UNAVAILABLE, List.of());
        requireChanges(before, Map.of("items", 1, "reports", 1, "actions", 1));

        before = state();
        race = race(() -> moderation.restoreItem(ADMIN, shared.id, restoration()),
                () -> moderation.restoreItem(SECOND_ADMIN, shared.id, restoration()));
        race.get(0).succeeded();
        requireRefused(race.get(1), "moderation", NOT_BLOCKED_ITEM, List.of());
        requireChanges(before, Map.of("items", 1, "actions", 1));
        requireStatus("items", shared.id, "PUBLISHED");
    }

    /** 서비스는 회원 상태를 검사하지 않고 접근 필터에 맡긴다. 이 기존 동작이 전후 같은지만 확인하며 정책의 적절성은 판단하지 않는다. */
    private void accountStatus() throws Exception {
        long restricted = member("USER", "RESTRICTED");
        for (long user : List.of(restricted, member("USER", "SUSPENDED"))) {
            Design design = design(user);
            State before = state();
            request(() -> registration.register(user, request(design.id, null))).succeeded();
            requireChanges(before, Map.of("items", 1, "elements", COVER_ELEMENTS));
        }
        Cover cover = cover("PUBLISHED");
        State before = state();
        request(() -> reports.submitReport(restricted, cover.id, reportForm(null, "SPAM", null))).succeeded();
        requireChanges(before, Map.of("reports", 1));
        long report = latest("diary_cover_library_reports");
        long blockReport = reported(cover, member("USER", "ACTIVE"), false);

        long restrictedAdmin = member("ADMIN", "RESTRICTED");
        long suspendedAdmin = member("ADMIN", "SUSPENDED");
        before = state();
        request(() -> moderation.getReports(restrictedAdmin, DiaryCoverLibraryReportStatusFilter.PENDING, 1)).succeeded();
        require(state().equals(before), "Reading reports changed data");
        request(() -> moderation.process(restrictedAdmin, report, decision("REJECT", null, null))).succeeded();
        requireProcessed(report, "REJECTED", "NO_ACTION", restrictedAdmin);
        request(() -> moderation.process(suspendedAdmin, blockReport, decision("BLOCK_ITEM", null, "fixture reason"))).succeeded();
        requireProcessed(blockReport, "RESOLVED", "ITEM_BLOCKED", suspendedAdmin);
        request(() -> moderation.restoreItem(restrictedAdmin, cover.id, restoration())).succeeded();
        // 차단과 복구를 모두 거친 표지는 변경 시각만 달라지고, 회원 행은 바뀌지 않는다.
        requireChanges(before, Map.of("items", 1, "reports", 2, "actions", 2));
        refused("403", NOT_ADMIN, () -> moderation.process(restricted, report, decision("REJECT", null, null)));
    }

    private Trace process(long report, DiaryCoverLibraryModerationForm form, List<String> writes, Map<String, Integer> changes)
            throws IOException {
        State before = state();
        Trace trace = request(() -> moderation.process(ADMIN, report, form));
        trace.succeeded();
        require(trace.writes().equals(writes), "Moderation writes differ: " + trace.writes());
        requireChanges(before, changes);
        return trace;
    }

    private void restore(long report, Restoration action, List<String> writes, String table) throws IOException {
        State before = state();
        var returned = new Long[1];
        Trace trace = request(() -> returned[0] = action.run());
        trace.succeeded();
        require(trace.writes().equals(writes) && Objects.equals(returned[0], report), "Restoration differs: " + trace.writes());
        requireChanges(before, Map.of(table, 1, "actions", 1));
    }

    private void requireProcessed(long report, String status, String resolution, long admin) {
        require(number("""
                SELECT COUNT(*) FROM diary_cover_library_reports WHERE id = ? AND status = ? AND resolution_action = ?
                  AND processed_by_user_id = ? AND processed_at IS NOT NULL AND admin_note = 'fixture note'
                """, report, status, resolution, admin) == 1, "Processed report differs");
    }

    private void requireStatus(String alias, long id, String status) {
        String table = TABLES.entrySet().stream().filter(entry -> entry.getValue().equals(alias)).findFirst().orElseThrow().getKey();
        String blocked = alias.equals("reports") ? ""
                : " AND (blocked_at IS NOT NULL) = (status = 'BLOCKED') AND (blocked_reason IS NOT NULL) = (status = 'BLOCKED')";
        require(number("SELECT COUNT(*) FROM " + table + " WHERE id = ? AND status = ?" + blocked, id, status) == 1,
                "Unexpected status in " + alias);
    }

    private void requireHistory(long report, String... expected) {
        require(jdbc.queryForList("""
                SELECT CONCAT(action_type, ':', previous_status, '>', resulting_status, ':',
                    IF(photo_asset_id IS NULL, '-', 'photo'), ':', action_by_user_id)
                FROM diary_cover_library_moderation_actions WHERE report_id = ? ORDER BY id
                """, String.class, report).equals(List.of(expected)), "Moderation history differs");
    }

    /** 앞 요청을 커밋 직전에 멈추고, 뒤 요청이 실제로 그 잠금을 기다릴 때만 진행한다. */
    private List<Trace> race(Action first, Action second) throws Exception {
        Trace holder = new Trace(true);
        Trace waiter = new Trace(false);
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

    private Trace request(Action action) {
        Trace trace = new Trace(false);
        traces.add(trace);
        execute(trace, action);
        return trace;
    }

    private Trace refused(String reason, Action action) throws IOException {
        return refused("moderation", reason, action);
    }

    private Trace refused(String outcome, String reason, Action action) throws IOException {
        return refused(outcome, reason, List.of(), action);
    }

    private Trace refused(String outcome, String reason, List<String> writes, Action action) throws IOException {
        State before = state();
        Trace trace = request(action);
        requireRefused(trace, outcome, reason, writes);
        require(state().equals(before), "Refused request " + traces.size() + " changed rows or files");
        return trace;
    }

    private void requireRefused(Trace trace, String outcome, String reason, List<String> writes) {
        require(trace.outcome.equals(outcome) && Objects.equals(reason, trace.reason) && trace.writes().equals(writes)
                && (trace.steps.isEmpty() ? trace.completions.isEmpty() : trace.rolledBack()),
                "Refusal differs at request " + traces.size() + ": " + trace.outcome);
    }

    /** fixture 트리거로 지정한 쓰기만 실패시킨다. copied는 롤백 직전 실제로 남아 있던 복사 파일 수다. */
    private void failed(String fault, long target, int copied, List<String> writes, Action action) throws IOException {
        jdbc.update("UPDATE d1_fixture_fault SET fault = ?, target = ? WHERE id = 1", fault, target);
        State before = state();
        Trace trace;
        try {
            trace = request(action);
        } finally {
            jdbc.update("UPDATE d1_fixture_fault SET fault = NULL, target = NULL WHERE id = 1");
        }
        require(trace.outcome.equals("sql-1644") && trace.rolledBack() && trace.writes().equals(writes),
                "Injected failure differs: " + trace.outcome + " " + trace.writes());
        require(trace.copiedFiles(before) == copied, "Copied file count before rollback differs: " + trace.copiedFiles(before));
        require(state().equals(before), "Rolled back request left rows or files: " + fault);
    }

    private static void execute(Trace trace, Action action) {
        TRACE.set(trace);
        try {
            action.run();
            trace.outcome = "ok";
        } catch (ResponseStatusException refused) {
            trace.outcome = String.valueOf(refused.getStatusCode().value());
            trace.reason = refused.getReason();
        } catch (DiaryCoverLibraryReportException refused) {
            trace.outcome = refused.getReason().name();
            trace.reason = refused.getMessage();
        } catch (DiaryCoverLibraryModerationException refused) {
            trace.outcome = "moderation";
            trace.reason = refused.getMessage();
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

    private long member(String role, String status) {
        jdbc.update("INSERT INTO users (nickname, user_role, status) VALUES (?, ?, ?)", "member-" + ++members, role, status);
        return latest("users");
    }

    private String nickname(long user) {
        return jdbc.queryForObject("SELECT nickname FROM users WHERE id = ?", String.class, user);
    }

    /** 사진 2장, 스티커, 메모, 글을 겹침 순서 0~4로 가진 본인 디자인. */
    private Design design(long user) {
        jdbc.update("INSERT INTO diary_cover_designs (user_id, name, background_color) VALUES (?, 'fixture', '#ffffff')", user);
        long design = latest("diary_cover_designs");
        String keyA = diaryPhotos.save(new Png(PHOTO_A), DiaryPrivatePhotoStorage.COVER_DESIGN_DIRECTORY);
        String keyB = diaryPhotos.save(new Png(PHOTO_B), DiaryPrivatePhotoStorage.COVER_DESIGN_DIRECTORY);
        long photoA = element(design, 0, "PHOTO", null, keyA, null, null, "FULL", null, null);
        long photoB = element(design, 1, "PHOTO", null, keyB, null, null, "POLAROID", null, null);
        element(design, 2, "STICKER", null, "/images/fixture-sticker.png", null, null, null, null, null);
        element(design, 3, "NOTE", "fixture note", null, "memo-lined", "IVORY", null, null, null);
        element(design, 4, "TEXT", "fixture text", null, null, null, null, "fixture-font", "#123456");
        return new Design(design, photoA, photoB, keyB);
    }

    private long element(long design, int order, String type, String text, String url, String style, String color,
                         String photoStyle, String font, String textColor) {
        jdbc.update("""
                INSERT INTO diary_cover_design_elements (design_id, z_index, element_type, text_content, image_url, style_type,
                    color_type, photo_style, text_font, text_color, position_x, position_y, rotation)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0.12345, 0.54321, 12.5)
                """, design, order, type, text, url, style, color, photoStyle, font, textColor);
        return latest("diary_cover_design_elements");
    }

    /** 공유 사진 1장을 가진 표지. 등록 시나리오를 통과한 서비스로 만들며 이 준비 과정은 요청 기록에 넣지 않는다. */
    private Cover cover(String status) {
        long user = member("USER", "ACTIVE");
        Design design = design(user);
        long item = registration.register(user, request(design.id, include(design.photoA))).getId();
        if (status.equals("WITHDRAWN")) withdraw(item);
        return new Cover(item, latest("diary_cover_library_photo_assets"));
    }

    private void withdraw(long item) {
        jdbc.update("UPDATE diary_cover_library_items SET status = 'WITHDRAWN', withdrawn_at = CURRENT_TIMESTAMP(6) WHERE id = ?", item);
    }

    private long reported(Cover cover, long reporter, boolean photo) {
        reports.submitReport(reporter, cover.id, reportForm(photo ? cover.photo : null, "COPYRIGHT", null));
        return latest("diary_cover_library_reports");
    }

    private static DiaryCoverLibraryRegistrationRequest request(
            long design, Map<Long, DiaryCoverLibraryPhotoSelection> selections) {
        return new DiaryCoverLibraryRegistrationRequest(design, "  Fixture cover  ", "  fixture description  ", selections);
    }

    private static Map<Long, DiaryCoverLibraryPhotoSelection> include(long... photos) {
        return Arrays.stream(photos).boxed().collect(Collectors.toMap(photo -> photo,
                photo -> new DiaryCoverLibraryPhotoSelection(DiaryCoverLibraryPhotoShareMode.INCLUDED, true)));
    }

    private static DiaryCoverLibraryReportForm reportForm(Long photo, String reason, String description) {
        var form = new DiaryCoverLibraryReportForm();
        form.setPhotoAssetId(photo);
        form.setReasonCode(reason);
        form.setDescription(description);
        return form;
    }

    private static DiaryCoverLibraryModerationForm decision(String decision, Long photo, String reason) {
        var form = new DiaryCoverLibraryModerationForm();
        form.setDecision(decision);
        form.setPhotoAssetId(photo);
        form.setReason(reason);
        form.setAdminNote(" fixture note ");
        return form;
    }

    private static DiaryCoverLibraryRestoreForm restoration() {
        var form = new DiaryCoverLibraryRestoreForm();
        form.setReason("fixture restore");
        return form;
    }

    /** 모든 표지·회원 행의 전체 컬럼과 저장소의 파일 내용. */
    private State state() throws IOException {
        var rows = new LinkedHashMap<String, Map<String, Object>>();
        TABLES.forEach((table, alias) -> {
            for (var row : jdbc.queryForList("SELECT * FROM " + table + " ORDER BY id"))
                rows.put(alias + "#" + row.get("id"), new LinkedHashMap<>(row));
        });
        return new State(rows, files());
    }

    private TreeMap<String, String> files() throws IOException {
        var files = new TreeMap<String, String>();
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path file : walk.filter(Files::isRegularFile).toList())
                files.put(root.relativize(file).toString().replace('\\', '/'), sha256(Files.readAllBytes(file)));
        }
        require(files.keySet().stream().noneMatch(name -> name.startsWith("public/")), "Private photo reached the public folder");
        return files;
    }

    /** 요청 전후에 추가·변경·삭제된 행과 파일의 수가 기대와 정확히 같아야 한다. */
    private void requireChanges(State before, Map<String, Integer> expected) throws IOException {
        State after = state();
        var changes = new TreeMap<String, Integer>();
        var keys = new TreeSet<>(before.rows.keySet());
        keys.addAll(after.rows.keySet());
        for (String key : keys)
            if (!Objects.equals(before.rows.get(key), after.rows.get(key)))
                changes.merge(key.substring(0, key.indexOf('#')), 1, Integer::sum);
        var names = new TreeSet<>(before.files.keySet());
        names.addAll(after.files.keySet());
        for (String name : names)
            if (!Objects.equals(before.files.get(name), after.files.get(name))) changes.merge("files", 1, Integer::sum);
        require(changes.equals(new TreeMap<>(expected)), "Changed rows or files differ: " + changes);
    }

    private long latest(String table) {
        return number("SELECT MAX(id) FROM " + table);
    }

    private long number(String sql, Object... args) {
        return jdbc.queryForObject(sql, Long.class, args);
    }

    private void execute(Scenario scenario) throws Exception {
        traces.clear();
        scenario.action.run();
        require(traces.size() == scenario.requests, "Unexpected request count: " + traces.size());
        String order = traces.stream().map(trace -> trace.steps.stream().map(Step::label).collect(Collectors.joining(","))
                + "=" + trace.outcome).collect(Collectors.joining("|"));
        // 문구, 커밋·롤백 결과, SQL 본문과 바인딩 순서는 지문으로만 비교한다.
        String detail = traces.stream().map(trace -> trace.outcome + trace.reason + trace.completions
                + trace.steps.stream().map(step -> step.label() + step.sql).collect(Collectors.joining("\n")))
                .collect(Collectors.joining("\n"));
        System.out.printf("D1_RESULT %s integrity=OK %s order=%s data=%s sql=%s%n", scenario.name, scenario.result, order,
                sha256(state().normalized().getBytes(StandardCharsets.UTF_8)), sha256(detail.getBytes(StandardCharsets.UTF_8)));
    }

    private static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static Map<String, String> tables() {
        var tables = new LinkedHashMap<String, String>();
        tables.put("users", "users");
        tables.put("diary_cover_designs", "designs");
        tables.put("diary_cover_design_elements", "designElements");
        tables.put("diary_cover_library_items", "items");
        tables.put("diary_cover_library_photo_assets", "photos");
        tables.put("diary_cover_library_elements", "elements");
        tables.put("diary_cover_library_reports", "reports");
        tables.put("diary_cover_library_moderation_actions", "actions");
        return Collections.unmodifiableMap(tables);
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

    private interface Action {
        void run() throws Exception;
    }

    private interface Restoration {
        Long run() throws Exception;
    }

    private record Scenario(String name, int requests, String result, Action action) {}

    private record Design(long id, long photoA, long photoB, String keyB) {}

    private record Cover(long id, long photo) {}

    private record State(Map<String, Map<String, Object>> rows, TreeMap<String, String> files) {
        /** 실행마다 달라지는 시각과 UUID만 지운 전체 데이터. 기준본과 적용본의 저장 결과를 비교하는 데 쓴다. */
        String normalized() {
            var lines = new ArrayList<String>();
            rows.forEach((key, row) -> lines.add(key + row.entrySet().stream().map(cell -> cell.getKey() + "="
                    + (cell.getValue() != null && cell.getKey().endsWith("_at") ? "set" : cell.getValue())).toList()));
            files.entrySet().stream().map(file -> file.getKey().substring(0, file.getKey().lastIndexOf('/')) + "="
                    + file.getValue()).sorted().forEach(lines::add);
            return String.join("\n", lines)
                    .replaceAll("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}", "uuid");
        }
    }

    private record Step(String name, String scope, String rows, String sql) {
        String label() {
            return name + "@" + scope + (rows == null ? "" : "#" + rows);
        }
    }

    private final class Trace implements TransactionSynchronization {
        private final boolean pauseCommit;
        private final CountDownLatch entered = new CountDownLatch(1);
        private final CountDownLatch commitReady = new CountDownLatch(1);
        private final CountDownLatch allowCommit = new CountDownLatch(1);
        private final List<Step> steps = new ArrayList<>();
        private final List<Integer> completions = new ArrayList<>();
        private Connection connection;
        private volatile long connectionId;
        private int filesBeforeCompletion = -1;
        private String outcome = "none";
        private String reason;

        Trace(boolean pauseCommit) {
            this.pauseCommit = pauseCommit;
        }

        /** 요청 하나의 모든 SQL이 한 트랜잭션의 같은 연결을 쓰는지 확인하고 실제 격리 수준과 읽기 전용 여부를 돌려준다. */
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
            require(connection == current, "One request used two transactions");
            String isolation = switch (current.getTransactionIsolation()) {
                case Connection.TRANSACTION_READ_COMMITTED -> "rc";
                case Connection.TRANSACTION_REPEATABLE_READ -> "rr";
                default -> "other";
            };
            return TransactionSynchronizationManager.isCurrentTransactionReadOnly() ? isolation + "-ro" : isolation;
        }

        @Override
        public void beforeCommit(boolean readOnly) {
            commitReady.countDown();
            if (pauseCommit) await(allowCommit, "allow commit");
        }

        @Override
        public void beforeCompletion() {
            try {
                filesBeforeCompletion = files().size();
            } catch (IOException failure) {
                throw new IllegalStateException(failure);
            }
        }

        @Override
        public void afterCompletion(int status) {
            completions.add(status);
        }

        int copiedFiles(State before) {
            return filesBeforeCompletion - before.files.size();
        }

        List<String> names() {
            return steps.stream().map(step -> step.name).toList();
        }

        List<String> writes() {
            return steps.stream().filter(step -> step.rows != null).map(step -> step.name + "#" + step.rows).toList();
        }

        boolean rolledBack() {
            return completions.equals(List.of(STATUS_ROLLED_BACK));
        }

        void succeeded() {
            require(outcome.equals("ok") && completions.equals(List.of(STATUS_COMMITTED)),
                    "Request did not commit once: " + outcome + " " + reason);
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
            // 여러 Mapper에 같은 이름의 문장이 있어 "Item.insert"처럼 Mapper 이름을 함께 남긴다.
            String[] id = statement.getId().split("\\.");
            String name = id[id.length - 2].replaceFirst("^DiaryCoverLibrary|^Diary", "").replaceFirst("Mapper$", "")
                    + "." + id[id.length - 1];
            String sql = bound.getSql().strip().replaceAll("\\s+", " ")
                    + bound.getParameterMappings().stream().map(mapping -> mapping.getProperty()).toList();
            String scope = trace.scope(((Executor) invocation.getTarget()).getTransaction().getConnection());
            boolean write = invocation.getMethod().getName().equals("update");
            try {
                Object result = invocation.proceed();
                trace.steps.add(new Step(name, scope, write ? String.valueOf(result) : null, sql));
                return result;
            } catch (Throwable failure) {
                trace.steps.add(new Step(name, scope, write ? "error" : null, sql));
                throw failure;
            }
        }
    }

    /** 크기로 구분되는 결정적인 PNG. 네트워크나 외부 파일을 사용하지 않는다. */
    private static final class Png implements MultipartFile {
        private final byte[] content;

        Png(int side) {
            var image = new BufferedImage(side, side, BufferedImage.TYPE_INT_RGB);
            for (int x = 0; x < side; x++)
                for (int y = 0; y < side; y++) image.setRGB(x, y, (x * 7919 + y * 104729) & 0xffffff);
            try (var output = new ByteArrayOutputStream()) {
                require(ImageIO.write(image, "png", output), "PNG writer is missing");
                content = output.toByteArray();
            } catch (IOException failure) {
                throw new IllegalStateException(failure);
            }
        }

        @Override public String getName() { return "photo"; }
        @Override public String getOriginalFilename() { return "fixture.png"; }
        @Override public String getContentType() { return "image/png"; }
        @Override public boolean isEmpty() { return false; }
        @Override public long getSize() { return content.length; }
        @Override public byte[] getBytes() { return Arrays.copyOf(content, content.length); }
        @Override public InputStream getInputStream() { return new ByteArrayInputStream(content); }
        @Override public void transferTo(File target) throws IOException { Files.write(target.toPath(), content); }
    }
}
