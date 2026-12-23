import com.tripbora.model.CourseItem;
import com.tripbora.repository.bookmark.BookmarkMapper;
import com.tripbora.repository.comment.DestinationCommentImageMapper;
import com.tripbora.repository.course.CourseMapper;
import com.tripbora.repository.course.CourseStructureMapper;
import com.tripbora.repository.destination.DestinationMapper;
import com.tripbora.service.comment.DestinationCommentService;
import com.tripbora.service.course.CourseServiceImpl;
import com.tripbora.service.destination.DestinationImageService;
import com.tripbora.service.destination.DestinationService;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.ToIntFunction;

/** 일회용 MySQL과 컨테이너의 임시 파일만 사용하는 여행지 삭제 전후 검증. */
public class X1Verification {
    private static final List<Integer> IDS = List.of(1, 2, 3, 4);
    private static final ThreadLocal<Trace> CURRENT = new ThreadLocal<>();
    private final String phase;
    private final JdbcTemplate jdbc;
    private final DataSourceTransactionManager manager;
    private final Path root;
    private final Deletion deletion;
    private final CourseMapper courses;
    private final CourseStructureMapper schedule;

    private X1Verification(String stage, String phase, Path root, String password, DeletionFactory factoryForStage)
            throws Exception {
        this.phase = phase;
        this.root = root;
        var source = new DriverManagerDataSource(
                "jdbc:mysql://x1-mysql:3306/tripbora_x1_fixture?sslMode=DISABLED&allowPublicKeyRetrieval=true"
                        + "&connectTimeout=5000&socketTimeout=40000&sessionVariables=innodb_lock_wait_timeout=25",
                "tripbora_x1_runner", password);
        jdbc = new JdbcTemplate(source);
        manager = new DataSourceTransactionManager(source);
        var config = new Configuration();
        config.setMapUnderscoreToCamelCase(true);
        var factory = new SqlSessionFactoryBean();
        factory.setDataSource(source);
        factory.setConfiguration(config);
        factory.setTypeAliasesPackage("com.tripbora.model");
        factory.setMapperLocations(List.of("Destination", "DestinationCommentImage", "Bookmark", "Course", "CourseStructure")
                .stream().map(name -> new ClassPathResource("mapper/" + name + "Mapper.xml")).toArray(Resource[]::new));
        factory.setPlugins(new SqlTrace());
        var session = new SqlSessionTemplate(factory.getObject());
        session.getConfiguration().getMappedStatementNames();
        courses = session.getMapper(CourseMapper.class);
        schedule = session.getMapper(CourseStructureMapper.class);
        var mapper = session.getMapper(DestinationMapper.class);
        var files = new FileUploadService(root.toString());
        var images = proxy(new DestinationImageService(mapper, files));
        var comments = proxy(new DestinationCommentService(null, null,
                session.getMapper(DestinationCommentImageMapper.class), null, files, null, null));
        var stops = proxy(new CourseServiceImpl(courses, null, null, null, null, images, null, null, null, null));
        deletion = factoryForStage.create(new DeletionDependencies(manager, mapper,
                session.getMapper(BookmarkMapper.class), images, comments, stops), stage);
    }

    record Deletion(Consumer<Long> single, ToIntFunction<List<Long>> bulk) {}

    @FunctionalInterface
    interface DeletionFactory {
        Deletion create(DeletionDependencies dependencies, String stage) throws ReflectiveOperationException;
    }

    record DeletionDependencies(DataSourceTransactionManager manager, DestinationMapper mapper,
                                BookmarkMapper bookmarks, DestinationImageService images,
                                DestinationCommentService comments, CourseServiceImpl stops) {
        <T> T proxy(T service) {
            return X1Verification.proxy(manager, service);
        }
    }

    /** X1 당시의 두 생성자와 진입점을 각 번들의 클래스에서 가져온다. */
    static Deletion legacyDeletion(DeletionDependencies deps, String stage) throws ReflectiveOperationException {
        var constructor = DestinationService.class.getConstructors()[0];
        var parameters = constructor.getParameterTypes();
        boolean baseline = stage.equals("baseline");
        require(parameters.length == 12
                && parameters[4].getSimpleName().equals(baseline ? "DestinationCommentService" : "DestinationCommentFiles")
                && parameters[5].getSimpleName().equals(baseline ? "CourseService" : "DestinationCourseStops"),
                "Unexpected service bundle for " + stage);
        var single = DestinationService.class.getMethod("deleteById", Long.class);
        var bulk = DestinationService.class.getMethod("deleteByIds", List.class);
        var destinations = deps.proxy(constructor.newInstance(deps.mapper(), deps.images(), deps.bookmarks(), null,
                deps.comments(), deps.stops(), null, null, null, null, null, null));
        return new Deletion(id -> invoke(single, destinations, id),
                ids -> (int) invoke(bulk, destinations, ids));
    }

    private static Object invoke(Method method, Object target, Object argument) {
        try {
            return method.invoke(target, argument);
        } catch (InvocationTargetException failure) {
            if (failure.getCause() instanceof RuntimeException runtimeFailure) throw runtimeFailure;
            if (failure.getCause() instanceof Error error) throw error;
            throw new IllegalStateException(failure.getCause());
        } catch (IllegalAccessException failure) {
            throw new IllegalStateException(failure);
        }
    }

    private <T> T proxy(T service) {
        return proxy(manager, service);
    }

    @SuppressWarnings("unchecked")
    private static <T> T proxy(DataSourceTransactionManager manager, T service) {
        var factory = new ProxyFactory(service);
        factory.setProxyTargetClass(true);
        factory.addAdvice(new TransactionInterceptor(manager, new AnnotationTransactionAttributeSource()));
        return (T) factory.getProxy();
    }

    public static void main(String[] args) throws Exception {
        run(args, "X1", X1Verification::legacyDeletion);
    }

    static void run(String[] args, String phase, DeletionFactory factory) throws Exception {
        require(args.length >= 1 && Set.of("baseline", "candidate").contains(args[0]), "Invalid stage");
        if (args.length == 2 && args[1].equals("--check-bundle")) {
            new X1Verification(args[0], phase, Path.of("."), null, factory);
            System.out.println(phase + "_BUNDLE_OK " + args[0]);
            return;
        }
        String password = System.getenv(phase + "_TEST_PASSWORD");
        require(args.length == 1 && password != null && !password.isBlank(), "Missing fixture environment");
        Path tmp = Path.of("/tmp");
        require(Files.getFileStore(tmp).type().equals("tmpfs") && !Files.isSymbolicLink(tmp), "Expected tmpfs");
        var runner = new X1Verification(args[0], phase, Files.createTempDirectory(tmp, "destination-deletion-"),
                password, factory);
        runner.checkFixture();
        runner.run("single", false, "none", false);
        runner.run("bulk", true, "none", false);
        runner.run("stop-rollback", false, "stop", false);
        runner.run("bulk-late-rollback", true, "late", false);
        runner.run("file-failure", false, "none", true);
        runner.race(false);
        runner.race(true);
        if (phase.equals("X2")) {
            System.out.println("X2_BOOKMARKS users=3 other-types=COURSE,POST bulk-rollback=preserved");
        }
        System.out.println(phase + "_RUN COMPLETE 7");
    }

    private void checkFixture() {
        require("tripbora_x1_fixture".equals(jdbc.queryForObject("SELECT DATABASE()", String.class)),
                "Wrong schema");
        require(jdbc.queryForObject("SELECT id FROM x1_fixture_marker", Integer.class) == 1, "Missing fixture");
        String version = jdbc.queryForObject("SELECT VERSION()", String.class);
        String isolation = jdbc.queryForObject("SELECT @@transaction_isolation", String.class);
        require(version.startsWith("9.2.0") && "REPEATABLE-READ".equals(isolation), "Unexpected MySQL settings");
        require(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE()"
                + " AND engine='InnoDB'", Integer.class) == 17, "Unexpected fixture tables");
        System.out.println(phase + "_DB " + version + " " + isolation);
    }

    private Path file(String directory, int id) {
        return root.resolve(directory).resolve(id + ".jpg");
    }

    private void seed() throws IOException {
        jdbc.update("DELETE FROM courses");
        jdbc.update("DELETE FROM destinations");
        jdbc.update("DELETE FROM bookmarks");
        Files.createDirectories(root.resolve("destinations"));
        Files.createDirectories(root.resolve("comments"));
        Files.writeString(root.resolve("keep.txt"), "untouched");
        for (int id : IDS) {
            jdbc.update("INSERT INTO destinations(id, region_id) VALUES (?, 1)", id);
            jdbc.update("INSERT INTO bookmarks(user_id,target_type,target_id) VALUES (1,'DESTINATION',?), (1,'COURSE',?)", id, id);
            if (phase.equals("X2")) {
                jdbc.update("INSERT INTO bookmarks(user_id,target_type,target_id) VALUES"
                        + " (2,'DESTINATION',?), (3,'DESTINATION',?), (2,'POST',?)", id, id, id);
            }
            jdbc.update("INSERT INTO destination_images(id,destination_id,image_url) VALUES (?,?,?)",
                    id, id, "/uploads/destinations/" + id + ".jpg");
            jdbc.update("INSERT INTO destination_image_sources(destination_image_id) VALUES (?)", id);
            jdbc.update("INSERT INTO destination_comments VALUES (?,?,?)", id, id, id == 2);
            jdbc.update("INSERT INTO destination_comment_images VALUES (?,?,?,1)", id, id, "/uploads/comments/" + id + ".jpg");
            jdbc.update("INSERT INTO comment_likes VALUES (1,?)", id);
            jdbc.update("INSERT INTO destination_translations VALUES (?,?,'ko')", id, id);
            jdbc.update("INSERT INTO destination_translation_sources VALUES (?)", id);
            jdbc.update("INSERT INTO destination_categories VALUES (1,?)", id);
            jdbc.update("INSERT INTO destination_view_daily VALUES (?,'2026-01-01')", id);
            Files.writeString(file("destinations", id), "photo" + id);
            Files.writeString(file("comments", id), "comment" + id);
        }
        jdbc.update("INSERT INTO courses(id) VALUES (10),(20),(30)");
        jdbc.update("INSERT INTO course_destinations VALUES (101,1,10,1),(102,2,10,2),(103,3,10,3),"
                + "(104,4,10,4),(201,1,20,2),(202,2,20,4),(301,1,30,1)");
        jdbc.update("INSERT INTO course_days VALUES (10,10,1)");
        jdbc.update("INSERT INTO course_items(course_day_id,display_order,item_type,destination_id,place_name)"
                + " VALUES (10,1,'PLACE',2,'snapshot'),(10,2,'PLACE',3,'other')");
        verifyState(Set.of(), false, false);
    }

    private void run(String name, boolean bulk, String fault, boolean denyDelete) throws Exception {
        seed();
        var trace = new Trace(fault);
        Path directory = root.resolve("destinations");
        if (denyDelete) {
            Files.setPosixFilePermissions(directory, PosixFilePermissions.fromString("r-x------"));
            require(!Files.isWritable(directory), "Unprivileged file denial required");
        }
        try {
            String outcome = delete(trace, 2L, bulk);
            boolean rollback = !fault.equals("none");
            require(outcome.equals(rollback ? fault + "-rollback" : "commit"), "Unexpected deletion outcome");
            if (fault.equals("stop")) {
                require(trace.statements.contains("updateCourseDestinationVisitOrder=1"), "No earlier STOP update");
            }
            if (fault.equals("late")) {
                require(trace.statements.contains("deleteById=1") && trace.statements.contains("updateCourseDestinationVisitOrder=1"),
                        "First deletion did not finish");
            }
            if (phase.equals("X2")) {
                require(trace.statements.stream().filter("deleteByTarget=3"::equals).count() == (bulk ? 2 : 1),
                        "All owners' bookmarks must be deleted before commit or rollback");
            }
            verifyState(rollback ? Set.of() : bulk ? Set.of(2, 3) : Set.of(2), denyDelete, false);
            result(name, outcome, trace, denyDelete ? "destination-retained" : rollback ? "preserved" : "cleaned");
        } finally {
            if (denyDelete) Files.setPosixFilePermissions(directory, PosixFilePermissions.fromString("rwx------"));
        }
    }

    private String delete(Trace trace, long id, boolean bulk) {
        trace.targets = bulk ? List.of(2, 3) : List.of(Math.toIntExact(id));
        CURRENT.set(trace);
        try {
            if (bulk) {
                require(deletion.bulk().applyAsInt(List.of(2L, 3L, 2L)) == 2, "Bulk duplicate count");
            } else {
                deletion.single().accept(id);
            }
            require(trace.status == TransactionSynchronization.STATUS_COMMITTED && trace.preCommit, "Missing commit");
            return "commit";
        } catch (RuntimeException failure) {
            require(trace.status == TransactionSynchronization.STATUS_ROLLED_BACK, "Missing rollback");
            for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
                if (cause instanceof SQLException sql && sql.getErrorCode() == 1644 && "45000".equals(sql.getSQLState())
                        && sql.getMessage().contains("X1_" + trace.fault.toUpperCase(java.util.Locale.ROOT))) {
                    return trace.fault + "-rollback";
                }
            }
            if (failure instanceof IllegalStateException && trace.statements.contains("updateCourseDestinationVisitOrder=0")
                    && "코스 여행지 순서 정리에 실패했습니다.".equals(failure.getMessage())) {
                return "stale-stop-rollback";
            }
            throw failure;
        } finally {
            CURRENT.remove();
        }
    }

    // 선행 요청을 커밋 직전에 멈추고 후행 삭제가 실제로 대기하는 것을 확인한다.
    private void race(boolean editing) throws Exception {
        seed();
        var first = new Trace("none");
        first.pause = true;
        var second = new Trace("none");
        var pool = Executors.newFixedThreadPool(2);
        try {
            Future<String> lead = pool.submit(() -> editing ? edit(first) : delete(first, 3L, false));
            await(first.ready);
            Future<String> tail = pool.submit(() -> delete(second, 2L, false));
            try {
                await(second.started);
                waitForLock(first, second, tail);
            } finally {
                first.release.countDown();
            }
            require("commit".equals(lead.get(30, TimeUnit.SECONDS)), "Lead did not commit");
            String outcome = tail.get(30, TimeUnit.SECONDS);
            boolean rollback = outcome.equals("stale-stop-rollback");
            require(outcome.equals("commit") || (!editing && rollback), "Unexpected conflict");
            Set<Integer> removed = editing ? Set.of(2) : rollback ? Set.of(3) : Set.of(2, 3);
            verifyState(removed, false, editing);
            result(editing ? "edit-delete" : "delete-delete", "waited-then-" + outcome, second,
                    "lead-" + first.status + "-" + String.join(",", first.statements));
        } finally {
            first.release.countDown();
            pool.shutdownNow();
            require(pool.awaitTermination(40, TimeUnit.SECONDS), "Race workers still running");
        }
    }

    /** 편집의 코스 잠금과 Day 항목 교체 구간을 실제 매퍼로 재현한다. */
    private String edit(Trace trace) {
        CURRENT.set(trace);
        try {
            new TransactionTemplate(manager).executeWithoutResult(status -> {
                require(courses.findActiveCourseForUpdate(10L) != null, "Missing course");
                require(schedule.deleteDayItems(10L) == 2, "Edit did not replace the original day");
                var item = new CourseItem();
                item.setCourseDayId(10L);
                item.setDisplayOrder(1);
                item.setDestinationId(2L);
                item.setCountryId(1L);
                item.setItemType("PLACE");
                item.setPlaceName("edited");
                require(schedule.insertItem(item) == 1, "Edited item missing");
            });
            require(trace.status == TransactionSynchronization.STATUS_COMMITTED, "Edit rollback");
            return "commit";
        } finally {
            CURRENT.remove();
        }
    }

    private void waitForLock(Trace holder, Trace waiter, Future<String> waiting) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            int count = jdbc.queryForObject("""
                    SELECT COUNT(*) FROM performance_schema.data_lock_waits w
                    JOIN performance_schema.threads waiter ON waiter.THREAD_ID = w.REQUESTING_THREAD_ID
                    JOIN performance_schema.threads holder ON holder.THREAD_ID = w.BLOCKING_THREAD_ID
                    WHERE waiter.PROCESSLIST_ID = ? AND holder.PROCESSLIST_ID = ?
                    """, Integer.class, waiter.connectionId, holder.connectionId);
            if (count > 0) return;
            require(!waiting.isDone(), "No contention observed");
            Thread.sleep(40);
        }
        throw new IllegalStateException("Lock wait not observed");
    }

    private void verifyState(Set<Integer> removed, boolean residual, boolean edited) throws IOException {
        List<Integer> kept = IDS.stream().filter(id -> !removed.contains(id)).toList();
        // 합성 데이터의 각 자식 행은 여행지와 동일한 ID를 사용한다. 다른 종류의 북마크도 함께 검사한다.
        for (String projection : List.of("id FROM destinations",
                "id FROM destination_images", "destination_image_id FROM destination_image_sources",
                "id FROM destination_comments", "id FROM destination_comment_images", "comment_id FROM comment_likes",
                "id FROM destination_translations", "destination_translation_id FROM destination_translation_sources",
                "destination_id FROM destination_categories", "destination_id FROM destination_view_daily")) {
            require(jdbc.queryForList("SELECT " + projection + " ORDER BY 1", Integer.class).equals(kept),
                    "Unexpected linked rows: " + projection);
        }
        var expectedBookmarks = new ArrayList<String>();
        for (int id : IDS) {
            expectedBookmarks.add("COURSE/1/" + id);
        }
        int bookmarkUsers = phase.equals("X2") ? 3 : 1;
        for (int user = 1; user <= bookmarkUsers; user++) {
            for (int id : kept) {
                expectedBookmarks.add("DESTINATION/" + user + "/" + id);
            }
        }
        if (phase.equals("X2")) {
            for (int id : IDS) {
                expectedBookmarks.add("POST/2/" + id);
            }
        }
        require(jdbc.queryForList("""
                SELECT CONCAT_WS('/',target_type,user_id,target_id) FROM bookmarks
                ORDER BY target_type,user_id,target_id
                """, String.class).equals(expectedBookmarks), "Bookmark integrity");
        require(jdbc.queryForList("SELECT id FROM courses ORDER BY id", Integer.class).equals(List.of(10, 20, 30)),
                "Course lost");
        List<String> expected = new ArrayList<>();
        for (int course : List.of(10, 20, 30)) {
            List<Integer> stops = switch (course) {
                case 10 -> IDS;
                case 20 -> List.of(2, 4);
                default -> List.of(1);
            };
            int order = 0;
            for (int index = 0; index < stops.size(); index++) {
                int destination = stops.get(index);
                if (!removed.contains(destination)) {
                    expected.add(course + "/" + (course * 10 + index + 1) + "/" + destination + "/" + (++order));
                }
            }
        }
        var actual = jdbc.queryForList("""
                SELECT CONCAT_WS('/',course_id,id,destination_id,visit_order) FROM course_destinations
                ORDER BY course_id,visit_order,id
                """, String.class);
        require(actual.equals(expected), "STOP integrity: " + actual);
        var items = jdbc.queryForList("""
                SELECT CONCAT(course_day_id,'/',display_order,'/',IFNULL(destination_id,'null'),'/',place_name)
                FROM course_items ORDER BY course_day_id,display_order
                """, String.class);
        var snapshots = new ArrayList<String>();
        snapshots.add("10/1/" + (removed.contains(2) ? "null" : "2") + (edited ? "/edited" : "/snapshot"));
        if (!edited) snapshots.add("10/2/" + (removed.contains(3) ? "null" : "3") + "/other");
        require(items.equals(snapshots), "SET NULL or snapshot changed: " + items);
        for (int id : IDS) {
            verifyFile(file("destinations", id), residual || kept.contains(id), "photo" + id);
            verifyFile(file("comments", id), kept.contains(id), "comment" + id);
        }
        verifyFile(root.resolve("keep.txt"), true, "untouched");
    }

    private static void verifyFile(Path path, boolean present, String content) throws IOException {
        require(present ? Files.isRegularFile(path) && Files.readString(path).equals(content) : Files.notExists(path),
                "Unexpected file state: " + path.getFileName());
    }

    private void result(String name, String outcome, Trace trace, String detail) {
        System.out.println(phase + "_RESULT " + name + " integrity=OK outcome=" + outcome + " tx=" + trace.status
                + " beforeCommit=" + trace.preCommit + " detail=" + detail + " sql=" + String.join(",", trace.statements));
    }

    private final class Trace implements TransactionSynchronization {
        private final String fault;
        private final List<String> statements = new ArrayList<>();
        private final CountDownLatch started = new CountDownLatch(1);
        private final CountDownLatch ready = new CountDownLatch(1);
        private final CountDownLatch release = new CountDownLatch(1);
        private Connection connection;
        private long connectionId;
        private int status = STATUS_UNKNOWN;
        private List<Integer> targets = List.of();
        private boolean pause;
        private boolean preCommit;

        Trace(String fault) {
            this.fault = fault;
        }

        void observe(Connection current) throws SQLException {
            require(TransactionSynchronizationManager.isActualTransactionActive() && !current.getAutoCommit(),
                    "Mapper outside transaction");
            if (connection == null) {
                connection = current;
                connectionId = jdbc.queryForObject("SELECT CONNECTION_ID()", Long.class);
                jdbc.update("SET @x1_failure = ?", fault);
                TransactionSynchronizationManager.registerSynchronization(this);
                started.countDown();
            }
            require(current == connection, "Multiple connections in one deletion");
        }

        @Override
        public void beforeCommit(boolean readOnly) {
            require(!readOnly, "Read-only deletion");
            for (int id : targets) {
                require(Files.isRegularFile(file("destinations", id)) && Files.isRegularFile(file("comments", id)),
                        "Files removed before commit");
            }
            preCommit = true;
            if (pause) {
                ready.countDown();
                await(release);
            }
        }

        @Override
        public void afterCompletion(int status) {
            this.status = status;
        }
    }

    @Intercepts({
            @Signature(type = Executor.class, method = "update", args = {MappedStatement.class, Object.class}),
            @Signature(type = Executor.class, method = "query",
                    args = {MappedStatement.class, Object.class, RowBounds.class, ResultHandler.class})
    })
    private static final class SqlTrace implements Interceptor {
        @Override
        public Object intercept(Invocation call) throws Throwable {
            var trace = CURRENT.get();
            require(trace != null, "Untracked mapper call");
            trace.observe(((Executor) call.getTarget()).getTransaction().getConnection());
            String id = ((MappedStatement) call.getArgs()[0]).getId();
            String method = id.substring(id.lastIndexOf('.') + 1);
            try {
                Object result = call.proceed();
                trace.statements.add(method + "=" + (result instanceof List<?> list ? list.size() : result));
                return result;
            } catch (Throwable failure) {
                trace.statements.add(method + "=error");
                throw failure;
            }
        }
    }

    private static void await(CountDownLatch event) {
        try {
            require(event.await(20, TimeUnit.SECONDS), "Timed out waiting for a session");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }
}
