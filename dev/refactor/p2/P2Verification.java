import com.tripbora.identity.contract.CommunityActorLookup;
import com.tripbora.repository.comment.DestinationCommentImageMapper;
import com.tripbora.repository.comment.DestinationCommentMapper;
import com.tripbora.repository.policy.PolicyMapper;
import com.tripbora.repository.policy.UserPolicyConsentMapper;
import com.tripbora.repository.user.UserMapper;
import com.tripbora.service.comment.GalleryConsentService;
import com.tripbora.service.comment.ReviewImageCleanup;
import com.tripbora.service.comment.ReviewImageService;
import com.tripbora.service.file.FileUploadService;
import com.tripbora.service.policy.GalleryPolicyService;
import com.tripbora.service.policy.PolicyConsentService;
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
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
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
import java.nio.file.attribute.FileTime;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** 합성 MySQL과 임시 폴더에서 실제 서비스·Mapper로 동의 철회, 심사, 업로드, 파일 정합성을 확인한다. */
public class P2Verification {
    private static final long ADMIN = 1L;
    private static final long RETIRED_POLICY = 39L;
    private static final long GALLERY_POLICY = 40L;
    private static final long RETIRED_UPLOAD = 49L;
    private static final long UPLOAD_POLICY = 50L;
    private static final String GALLERY_VERSION = "gallery-v2";
    private static final Set<String> REVOCABLE = Set.of("PENDING", "APPROVED", "REJECTED");
    private static final int TIMEOUT = 25;
    private static final ThreadLocal<Trace> TRACE = new ThreadLocal<>();

    private final JdbcTemplate jdbc;
    private final DataSourceTransactionManager transactions;
    private final DestinationCommentImageMapper images;
    private final GalleryConsentService gallery;
    private final ReviewImageService reviews;
    private final ReviewImageCleanup cleanup;
    private final FileUploadService files;
    private final Path comments;
    private final ExecutorService workers = Executors.newFixedThreadPool(2);
    private final List<Trace> traces = new ArrayList<>();

    private P2Verification(String stage, String password, Path root) throws Exception {
        var source = password == null
                ? new DriverManagerDataSource("jdbc:tripbora-offline:")
                : new DriverManagerDataSource(
                        "jdbc:mysql://p2-mysql:3306/tripbora_p2_fixture?sslMode=DISABLED&allowPublicKeyRetrieval=true"
                                + "&connectTimeout=5000&socketTimeout=35000&sessionVariables=innodb_lock_wait_timeout=20",
                        "tripbora_p2_runner", password);
        jdbc = new JdbcTemplate(source);
        transactions = new DataSourceTransactionManager(source);
        var config = new Configuration();
        config.setMapUnderscoreToCamelCase(true);
        var factory = new SqlSessionFactoryBean();
        factory.setDataSource(source);
        factory.setConfiguration(config);
        factory.setTypeAliasesPackage("com.tripbora.model");
        factory.setMapperLocations(List.of("User", "Policy", "UserPolicyConsent", "DestinationComment", "DestinationCommentImage")
                .stream().map(name -> new ClassPathResource("mapper/" + name + "Mapper.xml")).toArray(Resource[]::new));
        factory.setPlugins(new SqlTrace());
        var session = new SqlSessionTemplate(factory.getObject());
        var policies = session.getMapper(PolicyMapper.class);
        var consents = session.getMapper(UserPolicyConsentMapper.class);
        images = session.getMapper(DestinationCommentImageMapper.class);

        // 기준본 번들은 p2-verification.init.gradle이 아래 표시된 줄을 이전 생성자로 바꿔 컴파일한다.
        var policyConsents = proxy(new PolicyConsentService(policies, consents)); // p2:policy-consents
        var galleryPolicies = proxy(new GalleryPolicyService(policies, policyConsents)); // p2:gallery-policies
        gallery = proxy(new GalleryConsentService(galleryPolicies, policyConsents, images)); // p2:gallery

        files = new FileUploadService(root.toString());
        comments = Files.createDirectories(root.resolve("comments"));
        var reviewService = new ReviewImageService(images, session.getMapper(DestinationCommentMapper.class),
                new CommunityActorLookup(session.getMapper(UserMapper.class)), files);
        reviewService.setGalleryConsentService(gallery);
        reviews = proxy(reviewService);
        cleanup = new ReviewImageCleanup(images, files, root.toString());

        Class<?> owner = stage.equals("baseline") ? UserPolicyConsentMapper.class : DestinationCommentImageMapper.class;
        Class<?> other = stage.equals("baseline") ? DestinationCommentImageMapper.class : UserPolicyConsentMapper.class;
        require(config.hasStatement(owner.getName() + ".revokeGalleryImages", true)
                && !config.hasStatement(other.getName() + ".revokeGalleryImages", true), "Bundle does not match " + stage);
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
        String password = System.getenv("P2_TEST_PASSWORD");
        require(args.length == 1 && password != null && !password.isBlank(), "Missing isolated runner credential");
        Path tmp = Path.of("/tmp");
        require(Files.getFileStore(tmp).type().equals("tmpfs") && !Files.isSymbolicLink(tmp), "Expected tmpfs");
        var runner = new P2Verification(args[0], password, Files.createTempDirectory(tmp, "p2-photos-"));
        try {
            runner.run();
        } finally {
            runner.workers.shutdownNow();
        }
    }

    /** DB 없이 Mapper XML, 서비스 연결과 사진 저장·삭제만 확인한다. */
    private static void checkBundle(String stage) throws Exception {
        Path root = Files.createTempDirectory("p2-bundle-");
        var runner = new P2Verification(stage, null, root);
        try {
            String url = runner.files.saveFile(new Png(), "comments");
            require(runner.stored().size() == 1 && runner.files.deleteCommentFile(url) && runner.stored().isEmpty(),
                    "Photo storage is unavailable");
            System.out.println("P2_BUNDLE_OK " + stage);
        } finally {
            runner.workers.shutdownNow();
            Files.delete(runner.comments);
            Files.delete(root);
        }
    }

    private void run() throws Exception {
        require("tripbora_p2_fixture".equals(jdbc.queryForObject("SELECT DATABASE()", String.class)), "Wrong schema");
        require(number("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND engine = 'InnoDB'") == 9
                && number("SELECT COUNT(*) FROM p2_fixture_fault") == 1, "Unexpected fixture tables");
        String engine = jdbc.queryForObject("SELECT CONCAT(VERSION(),' ',@@transaction_isolation)", String.class);
        require(engine != null && engine.matches("9\\.2\\.0\\S* REPEATABLE-READ"), "Unexpected MySQL engine settings");
        System.out.println("P2_DB " + engine);
        scenario("withdraw-scope", "routes=3 revoked=legacy-only gallery=hidden files=kept", this::withdrawScope);
        scenario("withdraw-repeat", "proofs=1 photos=unchanged concurrent=serialized", this::withdrawRepeat);
        scenario("revoke-failure", "proof=rolled-back photos=unchanged retry=ok", this::revokeFailure);
        scenario("approve-race", "withdraw-first=409 approve-first=revoked deadlocks=0", this::approveRace);
        scenario("upload-race", "legacy=revoked new=pending accepted=after-lock deadlocks=0", this::uploadRace);
        scenario("rejected", "requests=14 rows=unchanged files=unchanged", this::rejectedRequests);
        scenario("photo-files", "delete=committed rollback=kept failed-upload=clean orphan=removed", this::photoFiles);
        System.out.println("P2_RUN COMPLETE 7");
    }

    private void withdrawScope() throws Exception {
        for (String route : List.of("explicit", "boolean", "retired")) {
            long policy = route.equals("retired") ? RETIRED_POLICY : GALLERY_POLICY;
            long destination = destination();
            Member member = member("ACTIVE", policy, destination);
            Member other = member("ACTIVE", GALLERY_POLICY, destination);
            boolean current = policy == GALLERY_POLICY;
            var visible = new HashSet<>(Set.of(member.licensed, other.licensed, other.photo("APPROVED")));
            if (current) visible.add(member.photo("APPROVED"));
            require(galleryIds(destination).equals(visible) && images.photoRights(member.photo("PENDING")) == current,
                    "Initial gallery differs: " + route);

            State before = state();
            Trace trace = request(() -> {
                if (route.equals("boolean")) gallery.decide(member.id, false, GALLERY_VERSION);
                else gallery.decide(member.id, "WITHDRAW", current ? GALLERY_VERSION : "gallery-v1", policy);
            });
            trace.succeeded();
            requireWithdrawalSteps(trace);
            requireWithdrawn(before, state(), member, policy, 0, Set.of());

            visible.remove(member.photo("APPROVED"));
            require(galleryIds(destination).equals(visible), "Withdrawn photo remained in the gallery: " + route);
            for (String status : REVOCABLE)
                require(!images.photoRights(member.photo(status)), "Withdrawn photo kept its rights: " + route);
            require(images.photoRights(member.licensed) && images.photoRights(other.licensed)
                    && images.photoRights(other.photo("APPROVED")), "Unrelated photo lost its rights: " + route);
        }
    }

    private void withdrawRepeat() throws Exception {
        Member member = member("ACTIVE", GALLERY_POLICY, destination());
        State before = state();
        request(() -> gallery.decide(member.id, "WITHDRAW", GALLERY_VERSION, GALLERY_POLICY)).succeeded();
        State withdrawn = state();
        requireWithdrawn(before, withdrawn, member, GALLERY_POLICY, 0, Set.of());
        for (Action repeat : List.<Action>of(
                () -> gallery.decide(member.id, "WITHDRAW", GALLERY_VERSION, GALLERY_POLICY),
                () -> gallery.decide(member.id, false, GALLERY_VERSION))) {
            Trace trace = request(repeat);
            trace.succeeded();
            require(trace.writes().isEmpty() && state().equals(withdrawn), "Repeated withdrawal changed evidence or photos");
        }

        Member pair = member("ACTIVE", GALLERY_POLICY, destination());
        State beforePair = state();
        Action withdraw = () -> gallery.decide(pair.id, "WITHDRAW", GALLERY_VERSION, GALLERY_POLICY);
        List<Trace> race = race(withdraw, withdraw, () -> { });
        race.get(0).succeeded();
        race.get(1).succeeded();
        requireWithdrawalSteps(race.get(0));
        require(race.get(1).writes().isEmpty(), "Second concurrent withdrawal wrote again");
        requireWithdrawn(beforePair, state(), pair, GALLERY_POLICY, 0, Set.of());
    }

    private void revokeFailure() throws Exception {
        for (boolean explicit : new boolean[]{true, false}) {
            Member member = member("ACTIVE", GALLERY_POLICY, destination());
            Action withdraw = () -> {
                if (explicit) gallery.decide(member.id, "WITHDRAW", GALLERY_VERSION, GALLERY_POLICY);
                else gallery.decide(member.id, false, GALLERY_VERSION);
            };
            jdbc.update("UPDATE p2_fixture_fault SET revoke_image_id = ? WHERE id = 1", member.photo("REJECTED"));
            State before = state();
            Trace failed;
            try {
                failed = request(withdraw);
            } finally {
                jdbc.update("UPDATE p2_fixture_fault SET revoke_image_id = NULL WHERE id = 1");
            }
            require(failed.outcome.equals("sql-1644") && failed.rolledBack()
                    && failed.writes().equals(List.of("insertConsent#1", "revokeGalleryImages#error")),
                    "Failure must follow a stored proof and roll back: " + failed.outcome);
            require(state().equals(before), "Failed revocation left a proof or photo change");
            Trace retry = request(withdraw);
            retry.succeeded();
            requireWithdrawn(before, state(), member, GALLERY_POLICY, 0, Set.of());
        }
    }

    private void approveRace() throws Exception {
        for (boolean withdrawFirst : new boolean[]{true, false}) {
            Member member = member("ACTIVE", GALLERY_POLICY, destination());
            long photo = member.photo("PENDING");
            Action withdraw = () -> gallery.decide(member.id, "WITHDRAW", GALLERY_VERSION, GALLERY_POLICY);
            Action approve = () -> reviews.review(photo, ADMIN, "APPROVE", null);
            State before = state();
            List<Trace> race = withdrawFirst ? race(withdraw, approve, () -> { }) : race(approve, withdraw, () -> { });
            Trace withdrawal = race.get(withdrawFirst ? 0 : 1);
            Trace approval = race.get(withdrawFirst ? 1 : 0);
            withdrawal.succeeded();
            requireWithdrawalSteps(withdrawal);
            if (withdrawFirst) {
                require(approval.outcome.equals("409") && approval.writes().isEmpty() && approval.rolledBack(),
                        "Approval after withdrawal must be rejected: " + approval.outcome);
            } else {
                approval.succeeded();
                require(approval.writes().equals(List.of("review#1")), "Approval did not finish first");
            }
            State after = state();
            requireWithdrawn(before, after, member, GALLERY_POLICY, 0, withdrawFirst ? Set.of() : Set.of(photo));
            require(java.util.Objects.equals(after.photos.get(photo).get("reviewed_by"), withdrawFirst ? null : ADMIN),
                    "Review evidence differs");
        }
    }

    private void uploadRace() throws Exception {
        for (boolean withdrawFirst : new boolean[]{true, false}) {
            Member member = member("ACTIVE", GALLERY_POLICY, destination());
            Action withdraw = () -> gallery.decide(member.id, "WITHDRAW", GALLERY_VERSION, GALLERY_POLICY);
            Action upload = () -> reviews.add(member.uploadComment, member.id, List.of(new Png()), UPLOAD_POLICY);
            var waitingSince = new LocalDateTime[1];
            Action readClock = () -> waitingSince[0] =
                    jdbc.queryForObject("SELECT CURRENT_TIMESTAMP(6)", LocalDateTime.class);
            State before = state();
            List<Trace> race = withdrawFirst ? race(withdraw, upload, readClock) : race(upload, withdraw, readClock);
            race.forEach(Trace::succeeded);
            requireWithdrawalSteps(race.get(withdrawFirst ? 0 : 1));
            State after = state();
            requireWithdrawn(before, after, member, GALLERY_POLICY, 1, Set.of());

            long added = after.photos.keySet().stream().filter(id -> !before.photos.containsKey(id)).findFirst().orElseThrow();
            require(number("""
                    SELECT COUNT(*) FROM destination_comment_images WHERE id = ? AND comment_id = ?
                      AND gallery_status = 'PENDING' AND gallery_license_policy_id = ? AND gallery_license_accepted_at <= created_at
                      AND gallery_consent_id IS NULL AND gallery_consent_at IS NULL AND gallery_consent_withdrawn_at IS NULL
                    """, added, member.uploadComment, UPLOAD_POLICY) == 1, "New photo lost its own license");
            LocalDateTime accepted = jdbc.queryForObject(
                    "SELECT gallery_license_accepted_at FROM destination_comment_images WHERE id = ?", LocalDateTime.class, added);
            // 나중에 시작한 업로드는 회원 잠금을 얻은 뒤의 DB 시각을 수락 시각으로 저장해야 한다.
            require(accepted != null && accepted.isBefore(waitingSince[0]) != withdrawFirst, "License time was read before the lock");
            String url = (String) after.photos.get(added).get("image_url");
            require(after.files.contains(url.substring(url.lastIndexOf('/') + 1)) && images.photoRights(added),
                    "New photo file or rights are missing");
        }
    }

    private void rejectedRequests() throws Exception {
        long destination = destination();
        Member active = member("ACTIVE", GALLERY_POLICY, destination);
        Member inactive = member("SUSPENDED", GALLERY_POLICY, destination);
        Member undecided = member("ACTIVE", null, destination);
        String changed = "사진 활용 정책이 변경되었거나 본문을 확인할 수 없습니다. 새 정책을 확인한 뒤 다시 선택해 주세요.";
        String missing = "현재 사진 활용 정책을 다시 확인해 주세요.";
        String retired = "사진 활용 선택 동의는 종료되었습니다. 사진 업로드 시 업로드 약관이 적용됩니다.";
        String terms = "사진 업로드 약관이 변경되었거나 본문을 확인할 수 없습니다. 약관을 확인한 뒤 다시 업로드해 주세요.";
        State before = state();
        rejected(409, changed, () -> gallery.decide(active.id, false, "stale"));
        rejected(409, changed, () -> gallery.decide(active.id, "WITHDRAW", "stale", GALLERY_POLICY));
        rejected(409, changed, () -> gallery.decide(active.id, "WITHDRAW", GALLERY_VERSION, RETIRED_POLICY));
        // 두 형식의 검사 순서와 403 문구는 서로 다르며 그대로 보존한다.
        rejected(409, changed, () -> gallery.decide(inactive.id, false, "stale"));
        rejected(403, "활성 회원만 동의를 변경할 수 있습니다.", () -> gallery.decide(inactive.id, false, GALLERY_VERSION));
        rejected(403, "활성 회원만 사진 활용 동의를 변경할 수 있습니다.",
                () -> gallery.decide(inactive.id, "WITHDRAW", "stale", GALLERY_POLICY));
        rejected(409, missing, () -> gallery.decide(undecided.id, false, GALLERY_VERSION));
        rejected(409, missing, () -> gallery.decide(undecided.id, "WITHDRAW", GALLERY_VERSION, GALLERY_POLICY));
        rejected(410, retired, () -> gallery.decide(active.id, true, GALLERY_VERSION));
        rejected(410, retired, () -> gallery.decide(active.id, "DECLINE", GALLERY_VERSION, GALLERY_POLICY));
        rejected(409, terms, () -> reviews.add(active.uploadComment, active.id, List.of(new Png()), RETIRED_UPLOAD));
        rejected(409, terms, () -> reviews.add(active.uploadComment, active.id, List.of(new Png()), null));
        rejected(403, "활성 회원만 관리할 수 있습니다.",
                () -> reviews.add(inactive.uploadComment, inactive.id, List.of(new Png()), UPLOAD_POLICY));
        rejected(403, "본인 사진만 관리할 수 있습니다.",
                () -> reviews.add(active.uploadComment, undecided.id, List.of(new Png()), UPLOAD_POLICY));
        require(traces.size() == 14 && state().equals(before), "Rejected request changed rows or files");
    }

    private void photoFiles() throws Exception {
        Member member = member("ACTIVE", GALLERY_POLICY, destination());
        Member other = member("ACTIVE", GALLERY_POLICY, destination());
        long photo = member.photo("APPROVED");
        State before = state();
        rejected(403, "본인 사진만 관리할 수 있습니다.", () -> reviews.remove(member.legacyComment, photo, other.id));
        require(state().equals(before), "Another member removed a photo");

        Trace rolledBack = request(() -> new TransactionTemplate(transactions).executeWithoutResult(status -> {
            reviews.remove(member.legacyComment, photo, member.id);
            status.setRollbackOnly();
        }));
        require(rolledBack.outcome.equals("ok") && rolledBack.rolledBack() && rolledBack.writes().equals(List.of("deleteById#1"))
                && state().equals(before), "Rolled back deletion lost a row or file");

        Trace removed = request(() -> reviews.remove(member.legacyComment, photo, member.id));
        removed.succeeded();
        State after = state();
        var expectedPhotos = new LinkedHashMap<>(before.photos);
        String url = (String) expectedPhotos.remove(photo).get("image_url");
        var expectedFiles = new TreeSet<>(before.files);
        expectedFiles.remove(url.substring(url.lastIndexOf('/') + 1));
        require(after.equals(new State(expectedPhotos, before.proofs, expectedFiles)), "Committed deletion differs");

        // 첫 사진의 행과 두 파일이 저장된 뒤 두 번째 INSERT가 실패한다.
        jdbc.update("UPDATE p2_fixture_fault SET insert_comment_id = ?, insert_order = 3 WHERE id = 1", member.uploadComment);
        Trace failed;
        try {
            failed = request(() -> reviews.add(member.uploadComment, member.id, List.of(new Png(), new Png()), UPLOAD_POLICY));
        } finally {
            jdbc.update("UPDATE p2_fixture_fault SET insert_comment_id = NULL, insert_order = NULL WHERE id = 1");
        }
        require(failed.outcome.equals("sql-1644") && failed.rolledBack()
                && failed.writes().equals(List.of("insert#1", "insert#error")) && state().equals(after),
                "Failed upload left a row or file: " + failed.outcome);

        Path orphan = photoFile();
        Path recent = photoFile();
        String referencedUrl = (String) after.photos.get(member.licensed).get("image_url");
        Path referenced = comments.resolve(referencedUrl.substring(referencedUrl.lastIndexOf('/') + 1));
        FileTime old = FileTime.from(Instant.now().minus(2, ChronoUnit.DAYS));
        Files.setLastModifiedTime(orphan, old);
        Files.setLastModifiedTime(referenced, old);
        Trace cleaned = request(cleanup::clean);
        require(cleaned.outcome.equals("ok") && cleaned.steps.size() == 2, "Cleanup must check only expired files");
        require(Files.notExists(orphan) && Files.exists(recent) && Files.exists(referenced), "Cleanup removed the wrong file");
        Files.delete(recent);
        require(state().equals(after), "Cleanup changed referenced data");
    }

    /** 앞 요청을 커밋 직전에 멈추고, 뒤 요청이 실제로 그 잠금을 기다릴 때만 진행한다. */
    private List<Trace> race(Action first, Action second, Action whileWaiting) throws Exception {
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
            whileWaiting.run();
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

    private void rejected(int status, String reason, Action action) {
        Trace trace = request(action);
        require(trace.outcome.equals(String.valueOf(status)) && reason.equals(trace.reason) && trace.writes().isEmpty()
                && trace.completions.stream().noneMatch(done -> done == TransactionSynchronization.STATUS_COMMITTED),
                "Rejection contract differs at request " + traces.size() + ": " + trace.outcome);
    }

    private static void execute(Trace trace, Action action) {
        TRACE.set(trace);
        LocaleContextHolder.setLocale(Locale.KOREAN);
        try {
            action.run();
            trace.outcome = "ok";
        } catch (ResponseStatusException rejected) {
            trace.outcome = String.valueOf(rejected.getStatusCode().value());
            trace.reason = rejected.getReason();
        } catch (Exception failure) {
            trace.outcome = failure.getClass().getSimpleName();
            for (Throwable cause = failure; cause != null; cause = cause.getCause())
                if (cause instanceof SQLException sql) trace.outcome = "sql-" + sql.getErrorCode();
        } finally {
            LocaleContextHolder.resetLocaleContext();
            TRACE.remove();
        }
    }

    /** 잠금 다음에 증명, 그다음에 사진 순서로 한 트랜잭션 안에서 기록했는지 확인한다. */
    private static void requireWithdrawalSteps(Trace trace) {
        List<String> names = trace.steps.stream().map(step -> step.name).toList();
        require(trace.writes().equals(List.of("insertConsent#1", "revokeGalleryImages#3"))
                && names.contains("lockUser") && names.indexOf("lockUser") < names.indexOf("insertConsent")
                && names.indexOf("revokeGalleryImages") == names.indexOf("insertConsent") + 1
                && trace.steps.stream().allMatch(step -> step.scope.equals("rc")),
                "Withdrawal order, row count or isolation differs");
    }

    private void requireWithdrawn(State before, State after, Member member, long policy, int added, Set<Long> reviewed) {
        Set<Long> revoked = REVOCABLE.stream().map(member::photo).collect(Collectors.toSet());
        for (var entry : before.photos.entrySet()) {
            var expected = new HashMap<>(entry.getValue());
            var actual = new HashMap<>(after.photos.getOrDefault(entry.getKey(), Map.of()));
            if (revoked.contains(entry.getKey())) {
                require("REVOKED".equals(actual.get("gallery_status")) && actual.get("gallery_consent_withdrawn_at") != null,
                        "Legacy photo was not revoked");
                for (String column : List.of("gallery_status", "gallery_consent_withdrawn_at")) {
                    expected.remove(column);
                    actual.remove(column);
                }
            }
            if (reviewed.contains(entry.getKey())) {
                for (String column : List.of("reviewed_by", "reviewed_at")) {
                    expected.remove(column);
                    actual.remove(column);
                }
            }
            require(expected.equals(actual), "Unrelated photo data changed");
        }
        require(after.photos.size() == before.photos.size() + added && after.files.containsAll(before.files)
                && after.files.size() == before.files.size() + added, "Unexpected photo rows or files");
        require(after.proofs.size() == before.proofs.size() + 1
                && after.proofs.subList(0, before.proofs.size()).equals(before.proofs)
                && after.proofs.get(before.proofs.size()).endsWith(
                        ":" + member.id + ":" + policy + ":0:WITHDRAW:ko:MYPAGE"), "Withdrawal evidence differs");
    }

    private long destination() {
        jdbc.update("INSERT INTO destinations (type) VALUES ('ATTRACTION')");
        return number("SELECT MAX(id) FROM destinations");
    }

    /** 과거 동의 사진 5장과 업로드 이용조건 사진 1장을 가진 회원. 동의가 없으면 NONE 사진만 둔다. */
    private Member member(String status, Long agreedPolicy, long destination) throws IOException {
        jdbc.update("INSERT INTO users (nickname, user_role, status) VALUES (?, 'USER', ?)", UUID.randomUUID().toString(), status);
        long id = number("SELECT MAX(id) FROM users");
        long legacy = comment(id, destination);
        long upload = comment(id, destination);
        Long consent = null;
        if (agreedPolicy != null) {
            jdbc.update("""
                    INSERT INTO user_policy_consents
                        (user_id, policy_version_id, agreed, decision_action, locale, consent_source, created_at)
                    VALUES (?, ?, 1, 'AGREE', 'ko', 'MYPAGE', '2024-06-01 09:00:00.123456')
                    """, id, agreedPolicy);
            consent = number("SELECT MAX(id) FROM user_policy_consents");
        }
        var photos = new HashMap<String, Long>();
        int order = 1;
        for (String state : agreedPolicy == null ? List.of("NONE") : List.of("PENDING", "APPROVED", "REJECTED", "NONE", "REVOKED")) {
            boolean agreed = !state.equals("NONE");
            jdbc.update("""
                    INSERT INTO destination_comment_images (comment_id, image_url, display_order, created_at, gallery_status,
                        gallery_consent_id, gallery_consent_at, gallery_consent_version, gallery_consent_withdrawn_at)
                    VALUES (?, ?, ?, '2024-07-01', ?, ?, ?, ?, ?)
                    """, legacy, url(photoFile()), order++, state, agreed ? consent : null,
                    agreed ? "2024-06-01 09:00:00.123456" : null,
                    agreed ? (agreedPolicy == GALLERY_POLICY ? GALLERY_VERSION : "gallery-v1") : null,
                    state.equals("REVOKED") ? "2024-08-01" : null);
            photos.put(state, number("SELECT MAX(id) FROM destination_comment_images"));
        }
        jdbc.update("""
                INSERT INTO destination_comment_images (comment_id, image_url, display_order, created_at, gallery_status,
                    gallery_license_policy_id, gallery_license_accepted_at)
                VALUES (?, ?, 1, '2024-07-01', 'APPROVED', ?, '2024-07-01')
                """, upload, url(photoFile()), UPLOAD_POLICY);
        return new Member(id, legacy, upload, photos, number("SELECT MAX(id) FROM destination_comment_images"));
    }

    private long comment(long user, long destination) {
        jdbc.update("INSERT INTO destination_comments (user_id, destination_id, content) VALUES (?, ?, 'fixture')", user, destination);
        return number("SELECT MAX(id) FROM destination_comments");
    }

    private Path photoFile() throws IOException {
        return Files.write(comments.resolve(UUID.randomUUID() + ".png"), Png.CONTENT);
    }

    private static String url(Path file) {
        return "/uploads/comments/" + file.getFileName();
    }

    private Set<Long> galleryIds(long destination) {
        return images.findApprovedGallery(destination, 50, LocalDateTime.now()).stream()
                .map(photo -> photo.getId()).collect(Collectors.toSet());
    }

    private State state() throws IOException {
        var photos = new LinkedHashMap<Long, Map<String, Object>>();
        for (var row : jdbc.queryForList("SELECT * FROM destination_comment_images ORDER BY id"))
            photos.put(((Number) row.get("id")).longValue(), new HashMap<>(row));
        return new State(photos, jdbc.queryForList("""
                SELECT CONCAT(created_at, ':', id, ':', user_id, ':', policy_version_id, ':', agreed + 0, ':',
                    COALESCE(decision_action, '-'), ':', locale, ':', consent_source)
                FROM user_policy_consents ORDER BY id
                """, String.class), stored());
    }

    private TreeSet<String> stored() throws IOException {
        try (Stream<Path> list = Files.list(comments)) {
            return list.map(path -> path.getFileName().toString()).collect(Collectors.toCollection(TreeSet::new));
        }
    }

    private long number(String sql, Object... args) {
        return jdbc.queryForObject(sql, Long.class, args);
    }

    private void scenario(String name, String result, Action action) throws Exception {
        traces.clear();
        action.run();
        require(!traces.isEmpty(), "No request was recorded");
        String order = traces.stream().map(trace -> trace.steps.stream().map(Step::label).collect(Collectors.joining(","))
                + "=" + trace.outcome).collect(Collectors.joining("|"));
        // 문구, 커밋·롤백 결과, SQL 본문과 바인딩 순서는 지문으로만 비교한다.
        String detail = traces.stream().map(trace -> trace.outcome + trace.reason + trace.completions
                + trace.steps.stream().map(step -> step.label() + step.sql).collect(Collectors.joining("\n")))
                .collect(Collectors.joining("\n"));
        var digest = MessageDigest.getInstance("SHA-256").digest(detail.getBytes(StandardCharsets.UTF_8));
        System.out.printf("P2_RESULT %s integrity=OK %s order=%s sql=%s%n", name, result, order, HexFormat.of().formatHex(digest));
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

    private record Member(long id, long legacyComment, long uploadComment, Map<String, Long> photos, long licensed) {
        long photo(String status) {
            return photos.get(status);
        }
    }

    private record State(Map<Long, Map<String, Object>> photos, List<String> proofs, Set<String> files) {}

    private record Step(String name, String scope, String rows, String sql) {
        String label() {
            return name + "@" + scope + (rows == null ? "" : "#" + rows);
        }
    }

    private static final class Trace implements TransactionSynchronization {
        private final boolean pauseCommit;
        private final CountDownLatch entered = new CountDownLatch(1);
        private final CountDownLatch commitReady = new CountDownLatch(1);
        private final CountDownLatch allowCommit = new CountDownLatch(1);
        private final List<Step> steps = new ArrayList<>();
        private final List<Integer> completions = new ArrayList<>();
        private Connection connection;
        private volatile long connectionId;
        private String outcome = "none";
        private String reason;

        Trace(boolean pauseCommit) {
            this.pauseCommit = pauseCommit;
        }

        /** 요청 하나의 모든 트랜잭션 SQL이 같은 연결을 쓰는지 확인하고 실제 세션의 격리 수준을 돌려준다. */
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
            return switch (current.getTransactionIsolation()) {
                case Connection.TRANSACTION_READ_COMMITTED -> "rc";
                case Connection.TRANSACTION_REPEATABLE_READ -> "rr";
                default -> "other";
            };
        }

        @Override
        public void beforeCommit(boolean readOnly) {
            commitReady.countDown();
            if (pauseCommit) await(allowCommit, "allow commit");
        }

        @Override
        public void afterCompletion(int status) {
            completions.add(status);
        }

        List<String> writes() {
            return steps.stream().filter(step -> step.rows != null).map(step -> step.name + "#" + step.rows).toList();
        }

        boolean rolledBack() {
            return completions.equals(List.of(STATUS_ROLLED_BACK));
        }

        void succeeded() {
            require(outcome.equals("ok") && completions.equals(List.of(STATUS_COMMITTED)),
                    "Request did not commit once: " + outcome);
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
            String name = statement.getId().substring(statement.getId().lastIndexOf('.') + 1);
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

    /** 서버가 실제로 펼쳐 보는 작은 PNG. 네트워크나 외부 파일을 사용하지 않는다. */
    private static final class Png implements MultipartFile {
        private static final byte[] CONTENT = encode();

        private static byte[] encode() {
            try (var output = new ByteArrayOutputStream()) {
                require(ImageIO.write(new BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB), "png", output), "PNG writer is missing");
                return output.toByteArray();
            } catch (IOException failure) {
                throw new IllegalStateException(failure);
            }
        }

        @Override public String getName() { return "images"; }
        @Override public String getOriginalFilename() { return "fixture.png"; }
        @Override public String getContentType() { return "image/png"; }
        @Override public boolean isEmpty() { return false; }
        @Override public long getSize() { return CONTENT.length; }
        @Override public byte[] getBytes() { return Arrays.copyOf(CONTENT, CONTENT.length); }
        @Override public InputStream getInputStream() { return new ByteArrayInputStream(CONTENT); }
        @Override public void transferTo(File target) throws IOException { Files.write(target.toPath(), CONTENT); }
    }
}
