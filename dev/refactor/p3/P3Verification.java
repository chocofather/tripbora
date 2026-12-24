import com.tripbora.repository.bookmark.BookmarkMapper;
import com.tripbora.repository.course.CourseMapper;
import com.tripbora.repository.post.PostMapper;
import com.tripbora.repository.travelinfo.TravelInfoMapper;
import com.tripbora.service.bookmark.ContentBookmarkService;
import com.tripbora.service.course.CourseService;
import com.tripbora.service.course.CourseServiceImpl;
import com.tripbora.service.post.PostService;
import com.tripbora.service.post.PostServiceImpl;
import com.tripbora.service.travelinfo.TravelInfoService;
import org.apache.ibatis.executor.Executor;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.plugin.Intercepts;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.plugin.Signature;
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
import org.springframework.web.server.ResponseStatusException;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/** 격리된 P3 전용 MySQL에서만 사용자가 실행하는 검증 러너. */
public class P3Verification {
    private static final long TARGET = 1L;
    private static final long MEMBER = 2L;
    private static final int TIMEOUT_SECONDS = 25;
    private static final ThreadLocal<Trace> TRACE = new ThreadLocal<>();

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final ContentBookmarkService service;
    private final PostMapper posts;
    private final CourseMapper courses;
    private final TravelInfoMapper travelInfo;
    private final BookmarkMapper bookmarks;
    private final ExecutorService workers = Executors.newFixedThreadPool(2);

    private P3Verification() throws Exception {
        String password = System.getenv("P3_TEST_PASSWORD");
        check(password != null && !password.isBlank(), "P3 테스트 전용 암호가 필요합니다.");
        var dataSource = new DriverManagerDataSource(
                "jdbc:mysql://p3-mysql:3306/tripbora_p3_fixture"
                        + "?sslMode=DISABLED&allowPublicKeyRetrieval=true"
                        + "&connectTimeout=5000&socketTimeout=35000&sessionVariables=innodb_lock_wait_timeout=20",
                "tripbora_p3_runner", password);
        jdbc = new JdbcTemplate(dataSource);
        check("tripbora_p3_fixture".equals(jdbc.queryForObject("SELECT DATABASE()", String.class)),
                "P3 전용 스키마가 아닙니다.");
        check(number("SELECT COUNT(*) FROM p3_fixture_marker WHERE id = 1") == 1,
                "P3 전용 초기화 표식이 없습니다.");
        List<String> engines = jdbc.queryForList("""
                SELECT ENGINE FROM information_schema.tables
                WHERE TABLE_SCHEMA = DATABASE()
                  AND TABLE_NAME IN ('users', 'user_posts', 'courses', 'travel_info', 'info_categories', 'bookmarks')
                """, String.class);
        check(engines.size() == 6 && engines.stream().allMatch("InnoDB"::equalsIgnoreCase),
                "P3 fixture 테이블은 모두 InnoDB여야 합니다.");
        System.out.println("P3_DB MySQL " + jdbc.queryForObject("SELECT VERSION()", String.class));

        var manager = new DataSourceTransactionManager(dataSource);
        transaction = new TransactionTemplate(manager);
        var factory = new SqlSessionFactoryBean();
        factory.setDataSource(dataSource);
        factory.setTypeAliasesPackage("com.tripbora.model");
        factory.setMapperLocations(List.of("Bookmark", "Post", "Course", "TravelInfo").stream()
                .map(name -> new ClassPathResource("mapper/" + name + "Mapper.xml"))
                .toArray(Resource[]::new));
        factory.setPlugins(new SqlTrace());
        var session = new SqlSessionTemplate(factory.getObject());
        posts = session.getMapper(PostMapper.class);
        courses = session.getMapper(CourseMapper.class);
        travelInfo = session.getMapper(TravelInfoMapper.class);
        bookmarks = session.getMapper(BookmarkMapper.class);

        var proxy = new ProxyFactory(createBookmarkService());
        proxy.setProxyTargetClass(true);
        proxy.addAdvice(new TransactionInterceptor(manager, new AnnotationTransactionAttributeSource()));
        service = (ContentBookmarkService) proxy.getProxy();
    }

    // 동일 러너를 변경 전 커밋과 P3 작업 트리에서 각각 실행한다.
    private ContentBookmarkService createBookmarkService() throws ReflectiveOperationException {
        try {
            return ContentBookmarkService.class.getConstructor(
                    BookmarkMapper.class, PostService.class, CourseService.class, TravelInfoService.class)
                    .newInstance(bookmarks, new PostServiceImpl(posts, null, null),
                            new CourseServiceImpl(courses, null, null, null, null, null, null, null, null, null),
                            travelInfoService());
        } catch (NoSuchMethodException baseline) {
            return ContentBookmarkService.class.getConstructor(
                    BookmarkMapper.class, PostMapper.class, CourseMapper.class, TravelInfoMapper.class)
                    .newInstance(bookmarks, posts, courses, travelInfo);
        }
    }

    /** P5부터 여행정보 서비스는 북마크 Mapper 대신 커뮤니티가 구현한 계약을 받는다. 두 생성자를 모두 조립한다. */
    private TravelInfoService travelInfoService() throws ReflectiveOperationException {
        var constructor = TravelInfoService.class.getConstructors()[0];
        Object owned = bookmarks;
        if (constructor.getParameterTypes()[2] != BookmarkMapper.class) {
            try {
                owned = Class.forName("com.tripbora.community.application.TravelInfoBookmarkService")
                        .getConstructor(BookmarkMapper.class).newInstance(bookmarks);
            } catch (NoSuchMethodException changed) {
                // 바깥의 P3 이전 조립으로 잘못 넘어가지 않게 한다.
                throw new IllegalStateException(changed);
            }
        }
        return (TravelInfoService) constructor.newInstance(travelInfo, null, owned, null, null, null, null, null, null);
    }

    public static void main(String[] args) throws Exception {
        var verification = new P3Verification();
        try {
            verification.run();
        } finally {
            verification.workers.shutdownNow();
        }
    }

    private void run() throws Exception {
        for (Target target : Target.values()) {
            for (boolean add : new boolean[]{true, false}) {
                duplicateRequest(target, add);
                rollback(target, add);
            }
        }
        var changes = Map.of(
                "post-delete", new Change(Target.POST, () -> check(posts.softDeletePost(TARGET, TARGET) == 1,
                        "게시글 삭제 실패"), false),
                "course-delete", new Change(Target.COURSE, () -> check(courses.softDeleteCourse(TARGET, TARGET) == 1,
                        "코스 삭제 실패"), false),
                "course-hide", new Change(Target.COURSE,
                        () -> changeRow("UPDATE courses SET status = 'HIDDEN' WHERE id = 1"), false),
                "info-delete", new Change(Target.TRAVEL_INFO, () -> {
                    check(travelInfo.findByIdForUpdate(TARGET) != null, "여행정보 잠금 실패");
                    bookmarks.deleteByTarget("TRAVEL_INFO", TARGET);
                    check(travelInfo.deleteTravelInfo(TARGET) == 1, "여행정보 삭제 실패");
                }, true),
                "category-hide", new Change(Target.TRAVEL_INFO,
                        () -> changeRow("UPDATE info_categories SET is_visible = 0 WHERE id = 1"), false));
        for (String name : changes.keySet().stream().sorted().toList()) {
            for (boolean add : new boolean[]{true, false}) {
                raceWithChange(name, changes.get(name), add);
            }
        }
        System.out.println("P3_PASS 32 scenarios");
    }

    private void duplicateRequest(Target target, boolean add) throws Exception {
        prepare(target, add);
        Trace first = new Trace(true, false);
        Trace second = new Trace(false, false);
        race(first, second, () -> bookmark(target, add), () -> bookmark(target, add), false);
        checkWrite(first, target, add);
        checkWrite(second, target, add);
        check(count(target) == (add ? 1 : 0) && views(target) == 7, "중복 요청 행 수 또는 조회수 불일치");
        pass("duplicate", target.name(), add);
    }

    private void rollback(Target target, boolean add) throws Exception {
        prepare(target, add);
        Trace failing = new Trace(false, true);
        try {
            traced(failing, () -> bookmark(target, add));
            throw new AssertionError("커밋 직전 예외가 전파되지 않았습니다.");
        } catch (RollbackProbe expected) {
            check(failing.completion == TransactionSynchronization.STATUS_ROLLED_BACK, "롤백 콜백 누락");
        }
        checkWrite(failing, target, add);
        check(count(target) == (add ? 0 : 1) && views(target) == 7, "롤백 뒤 행 상태 또는 조회수 불일치");
        Trace retry = new Trace(false, false);
        waitFor(workers.submit(() -> traced(retry, () -> bookmark(target, add))));
        checkWrite(retry, target, add);
        check(count(target) == (add ? 1 : 0) && views(target) == 7, "롤백 후 재시도 실패");
        pass("rollback", target.name(), add);
    }

    private void raceWithChange(String name, Change change, boolean add) throws Exception {
        Target target = change.target();
        prepare(target, add);
        Trace firstBookmark = new Trace(true, false);
        Trace secondChange = new Trace(false, false);
        race(firstBookmark, secondChange, () -> bookmark(target, add),
                () -> changeTarget(secondChange, change), false);
        checkWrite(firstBookmark, target, add);
        check(count(target) == (add && !change.cleansBookmarks() ? 1 : 0), "북마크 선행 시 최종 행 수 불일치");
        pass(name + "-bookmark-first", target.name(), add);

        prepare(target, add);
        Trace firstChange = new Trace(true, false);
        Trace secondBookmark = new Trace(false, false);
        race(firstChange, secondBookmark, () -> changeTarget(firstChange, change),
                () -> bookmark(target, add), true);
        check(secondBookmark.statements.equals(List.of(target.lock)), "404 경로에서 쓰기 또는 추가 조회를 실행했습니다.");
        check(count(target) == (!add && !change.cleansBookmarks() ? 1 : 0), "대상 변경 선행 시 최종 행 수 불일치");
        pass(name + "-target-first", target.name(), add);
    }

    private void race(Trace first, Trace second, Runnable firstAction, Runnable secondAction, boolean notFound)
            throws Exception {
        Future<Void> leading = workers.submit(() -> traced(first, firstAction));
        Future<Void> waiting;
        try {
            await(first.beforeCommit, "선행 트랜잭션의 커밋 직전");
            waiting = workers.submit(() -> traced(second, secondAction));
            await(second.entered, "후행 트랜잭션의 SQL 진입");
            waitForLock(first, second, waiting);
        } finally {
            first.release.countDown();
        }
        waitFor(leading);
        check(first.completion == TransactionSynchronization.STATUS_COMMITTED, "선행 커밋 실패");
        try {
            waitFor(waiting);
            check(!notFound, "기존 404가 반환되지 않았습니다.");
        } catch (ResponseStatusException exception) {
            check(notFound && exception.getStatusCode().value() == 404, "예상하지 못한 응답 상태");
        }
    }

    private void waitForLock(Trace first, Trace second, Future<Void> waiting) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
        while (System.nanoTime() < deadline) {
            Long count = jdbc.queryForObject("""
                    SELECT COUNT(*)
                    FROM performance_schema.data_lock_waits waits
                    JOIN performance_schema.threads waiter ON waiter.THREAD_ID = waits.REQUESTING_THREAD_ID
                    JOIN performance_schema.threads holder ON holder.THREAD_ID = waits.BLOCKING_THREAD_ID
                    WHERE waiter.PROCESSLIST_ID = ? AND holder.PROCESSLIST_ID = ?
                    """, Long.class, second.connectionId, first.connectionId);
            if (count != null && count > 0) {
                return;
            }
            check(!waiting.isDone(), "선행 커밋 전에 후행 SQL이 종료됐습니다.");
            Thread.sleep(30);
        }
        throw new AssertionError("MySQL에서 두 세션 사이의 행 잠금 대기를 관찰하지 못했습니다.");
    }

    private void changeTarget(Trace trace, Change change) {
        transaction.executeWithoutResult(status -> {
            trace.connectionId = number("SELECT CONNECTION_ID()");
            trace.entered.countDown();
            change.action().run();
            trace.register();
        });
    }

    private void prepare(Target target, boolean add) {
        transaction.executeWithoutResult(status -> jdbc.batchUpdate(
                "DELETE FROM bookmarks", "DELETE FROM user_posts", "DELETE FROM courses",
                "DELETE FROM travel_info", "DELETE FROM info_categories", "DELETE FROM users",
                "INSERT INTO users (id) VALUES (1), (2)",
                "INSERT INTO user_posts (id, user_id, post_type, views) VALUES (1, 1, 'QUESTION', 7)",
                "INSERT INTO courses (id, user_id, course_kind, status, views) VALUES (1, 1, 'TRAVELER', 'PUBLISHED', 7)",
                "INSERT INTO info_categories (id, is_visible) VALUES (1, 1)",
                "INSERT INTO travel_info (id, user_id, category_id, views) VALUES (1, 1, 1, 7)"));
        if (!add) {
            bookmark(target, true);
        }
    }

    private void bookmark(Target target, boolean add) {
        switch (target) {
            case POST -> { if (add) service.bookmarkPost(TARGET, MEMBER); else service.unbookmarkPost(TARGET, MEMBER); }
            case COURSE -> { if (add) service.bookmarkCourse(TARGET, MEMBER); else service.unbookmarkCourse(TARGET, MEMBER); }
            case TRAVEL_INFO -> {
                if (add) service.bookmarkTravelInfo(TARGET, MEMBER); else service.unbookmarkTravelInfo(TARGET, MEMBER);
            }
        }
    }

    private long count(Target target) {
        return jdbc.queryForObject("""
                SELECT COUNT(*) FROM bookmarks WHERE user_id = ? AND target_type = ? AND target_id = ?
                """, Long.class, MEMBER, target.name(), TARGET);
    }

    private long views(Target target) {
        return number("SELECT views FROM " + target.table + " WHERE id = 1");
    }

    private long number(String sql) {
        return jdbc.queryForObject(sql, Long.class);
    }

    private void changeRow(String sql) {
        check(jdbc.update(sql) == 1, "대상 변경 결과가 한 행이어야 합니다.");
    }

    private static void checkWrite(Trace trace, Target target, boolean add) {
        check(trace.statements.equals(List.of(target.lock, add ? "insertIgnore" : "delete")),
                "잠금·쓰기 SQL 순서 또는 호출 횟수 불일치: " + trace.statements);
    }

    private static Void traced(Trace trace, Runnable action) {
        TRACE.set(trace);
        try {
            action.run();
            return null;
        } finally {
            TRACE.remove();
        }
    }

    private static void pass(String scenario, String target, boolean add) {
        System.out.printf("P3_OK %s %s %s%n", scenario, target, add ? "add" : "remove");
    }

    private static void await(CountDownLatch latch, String milestone) throws InterruptedException {
        check(latch.await(TIMEOUT_SECONDS, TimeUnit.SECONDS), milestone + " 대기 시간 초과");
    }

    private static <T> T waitFor(Future<T> task) throws Exception {
        try {
            return task.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (ExecutionException exception) {
            if (exception.getCause() instanceof Exception cause) {
                throw cause;
            }
            throw exception;
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private enum Target {
        POST("user_posts", "findActivePostForUpdate"),
        COURSE("courses", "findActiveCourseForUpdate"),
        TRAVEL_INFO("travel_info", "findPublicBookmarkTargetForUpdate");

        final String table;
        final String lock;

        Target(String table, String lock) {
            this.table = table;
            this.lock = lock;
        }
    }

    private record Change(Target target, Runnable action, boolean cleansBookmarks) {}

    private static final class Trace {
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch beforeCommit = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final List<String> statements = new ArrayList<>();
        final boolean pause;
        final boolean fail;
        long connectionId;
        int completion = -1;
        Connection mapperConnection;

        Trace(boolean pause, boolean fail) {
            this.pause = pause;
            this.fail = fail;
        }

        void register() {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void beforeCommit(boolean readOnly) {
                    check(!readOnly, "쓰기 트랜잭션이 읽기 전용입니다.");
                    if (pause) {
                        beforeCommit.countDown();
                        try {
                            await(release, "선행 커밋 허용");
                        } catch (InterruptedException exception) {
                            Thread.currentThread().interrupt();
                            throw new IllegalStateException(exception);
                        }
                    }
                    if (fail) {
                        throw new RollbackProbe();
                    }
                }

                @Override
                public void afterCompletion(int status) {
                    completion = status;
                }
            });
        }
    }

    private static final class RollbackProbe extends RuntimeException {}

    @Intercepts({
            @Signature(type = Executor.class, method = "query",
                    args = {MappedStatement.class, Object.class, RowBounds.class, ResultHandler.class}),
            @Signature(type = Executor.class, method = "update", args = {MappedStatement.class, Object.class})
    })
    private static final class SqlTrace implements Interceptor {
        @Override
        public Object intercept(Invocation invocation) throws Throwable {
            Trace trace = TRACE.get();
            if (trace != null) {
                check(TransactionSynchronizationManager.isActualTransactionActive(), "활성 트랜잭션이 없습니다.");
                Connection connection = ((Executor) invocation.getTarget()).getTransaction().getConnection();
                String id = ((MappedStatement) invocation.getArgs()[0]).getId();
                trace.statements.add(id.substring(id.lastIndexOf('.') + 1));
                if (trace.mapperConnection == null) {
                    trace.mapperConnection = connection;
                    if (trace.connectionId == 0) {
                        trace.connectionId = connectionId(connection);
                        trace.entered.countDown();
                    }
                }
                check(trace.mapperConnection == connection, "Mapper가 같은 JDBC 연결을 사용하지 않았습니다.");
            }
            Object result = invocation.proceed();
            if (trace != null && invocation.getMethod().getName().equals("update")) {
                String statement = ((MappedStatement) invocation.getArgs()[0]).getId();
                if (statement.equals(BookmarkMapper.class.getName() + ".insertIgnore")
                        || statement.equals(BookmarkMapper.class.getName() + ".delete")) {
                    trace.register();
                }
            }
            return result;
        }

        private long connectionId(Connection connection) throws SQLException {
            try (var statement = connection.createStatement();
                 var rows = statement.executeQuery("SELECT CONNECTION_ID()")) {
                check(rows.next(), "MySQL 세션 ID를 읽지 못했습니다.");
                return rows.getLong(1);
            }
        }
    }
}
