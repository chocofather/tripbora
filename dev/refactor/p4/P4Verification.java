import com.tripbora.model.ContentModeration;
import com.tripbora.model.DestinationComment;
import com.tripbora.model.ModerationStatus;
import com.tripbora.model.ModerationTargetType;
import com.tripbora.repository.comment.CommentLikeMapper;
import com.tripbora.repository.comment.DestinationCommentMapper;
import com.tripbora.repository.destination.DestinationMapper;
import com.tripbora.repository.moderation.ContentModerationMapper;
import com.tripbora.service.comment.CommentLikeService;
import com.tripbora.service.comment.DestinationCommentService;
import com.tripbora.service.destination.DestinationNotFoundException;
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

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/** 사용자 실행용 P4 합성 MySQL 검증. 운영 앱 컨텍스트를 기동하지 않는다. */
public class P4Verification {
    private static final long COMMENT = 10L;
    private static final long MISSING = 99L;
    private static final int TIMEOUT = 25;
    private static final ThreadLocal<Trace> TRACE = new ThreadLocal<>();

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final CommentLikeService likes;
    private final DestinationCommentService comments;
    private final DestinationCommentMapper commentRows;
    private final ContentModerationMapper moderation;
    private final ExecutorService workers = Executors.newFixedThreadPool(2);
    private final boolean expectSameRemoveFix;

    private P4Verification(String stage, boolean expectSameRemoveFix) throws Exception {
        this.expectSameRemoveFix = expectSameRemoveFix;
        String password = System.getenv("P4_TEST_PASSWORD");
        require(password != null && !password.isBlank(), "P4 fixture password is missing");
        var source = new DriverManagerDataSource(
                "jdbc:mysql://p4-mysql:3306/tripbora_p4_fixture"
                        + "?sslMode=DISABLED&allowPublicKeyRetrieval=true"
                        + "&connectTimeout=5000&socketTimeout=35000&sessionVariables=innodb_lock_wait_timeout=20",
                "tripbora_p4_runner", password);
        jdbc = new JdbcTemplate(source);
        require("tripbora_p4_fixture".equals(jdbc.queryForObject("SELECT DATABASE()", String.class)),
                "Wrong P4 database");
        require(number("SELECT COUNT(*) FROM p4_fixture_marker WHERE id = 1") == 1, "Missing P4 marker");
        String version = jdbc.queryForObject("SELECT VERSION()", String.class);
        require(version != null && version.startsWith("9.2.0"), "Unexpected MySQL version");
        require(number("""
                SELECT COUNT(*) FROM information_schema.tables
                WHERE TABLE_SCHEMA = DATABASE() AND ENGINE = 'InnoDB'
                """) == 7, "P4 fixture tables must be InnoDB");
        System.out.println("P4_DB " + version + " " + jdbc.queryForObject("SELECT @@transaction_isolation", String.class));

        var manager = new DataSourceTransactionManager(source);
        transactions = new TransactionTemplate(manager);
        var config = new Configuration();
        config.setMapUnderscoreToCamelCase(true);
        var factory = new SqlSessionFactoryBean();
        factory.setDataSource(source);
        factory.setConfiguration(config);
        factory.setTypeAliasesPackage("com.tripbora.model");
        factory.setMapperLocations(List.of("Destination", "DestinationComment", "CommentLike", "ContentModeration")
                .stream().map(name -> new ClassPathResource("mapper/" + name + "Mapper.xml"))
                .toArray(Resource[]::new));
        factory.setPlugins(new SqlTrace());
        var session = new SqlSessionTemplate(factory.getObject());
        var destinations = session.getMapper(DestinationMapper.class);
        var likeRows = session.getMapper(CommentLikeMapper.class);
        commentRows = session.getMapper(DestinationCommentMapper.class);
        moderation = session.getMapper(ContentModerationMapper.class);

        var constructors = DestinationCommentService.class.getConstructors();
        require(constructors.length == 1 && constructors[0].getParameterCount() == 7, "Unexpected comment service constructor");
        var constructor = constructors[0];
        boolean baseline = constructor.getParameterTypes()[0] == DestinationMapper.class;
        require(baseline == stage.equals("baseline"), "P4 bundle does not match " + stage);
        Object access = baseline ? destinations : constructor.getParameterTypes()[0]
                .getConstructor(DestinationMapper.class).newInstance(destinations);
        var commentService = (DestinationCommentService) constructor.newInstance(
                access, commentRows, null, null, null, null, null);
        CommentLikeService likeService = baseline
                ? CommentLikeService.class.getConstructor(CommentLikeMapper.class, DestinationMapper.class)
                        .newInstance(likeRows, destinations)
                : CommentLikeService.class.getConstructor(CommentLikeMapper.class, DestinationCommentService.class)
                        .newInstance(likeRows, commentService);
        comments = proxy(commentService, manager, DestinationCommentService.class);
        likes = proxy(likeService, manager, CommentLikeService.class);
    }

    private static <T> T proxy(T service, DataSourceTransactionManager manager, Class<T> type) {
        var proxy = new ProxyFactory(service);
        proxy.setProxyTargetClass(true);
        proxy.addAdvice(new TransactionInterceptor(manager, new AnnotationTransactionAttributeSource()));
        return type.cast(proxy.getProxy());
    }

    public static void main(String[] args) throws Exception {
        boolean expectFix = args.length == 2 && args[0].equals("candidate") && args[1].equals("same-remove-fixed");
        require(expectFix || (args.length == 1 && List.of("baseline", "candidate").contains(args[0])),
                "Specify baseline or candidate, with same-remove-fixed only for the candidate");
        var runner = new P4Verification(args[0], expectFix);
        try {
            runner.concurrentLikes("same-add", 2, false, false);
            runner.concurrentLikes("same-remove", 2, true, true);
            runner.concurrentLikes("multi-add", 3, false, false);
            runner.concurrentLikes("multi-remove", 3, true, true);
            runner.concurrentLikes("multi-mixed", 3, false, true);
            runner.rollback(false);
            runner.rollback(true);
            for (boolean hide : new boolean[]{false, true}) {
                for (boolean remove : new boolean[]{false, true}) {
                    runner.raceWithChange(hide, remove, true);
                    runner.raceWithChange(hide, remove, false);
                }
            }
            runner.access();
            System.out.println("P4_RUN COMPLETE 20");
        } finally {
            runner.workers.shutdownNow();
        }
    }

    private void concurrentLikes(String name, long secondUser, boolean firstLiked, boolean secondLiked) throws Exception {
        reset(true);
        if (firstLiked) seedLike(2);
        if (secondLiked && secondUser != 2) seedLike(secondUser);
        boolean sameUser = secondUser == 2;
        Trace first = new Trace(true, !sameUser, false);
        Trace second = new Trace(true, false, false);
        Future<String> a = workers.submit(() -> toggle(first, 2, COMMENT));
        Future<String> b = workers.submit(() -> toggle(second, secondUser, COMMENT));
        String outcomeA;
        try {
            await(first.readDone, "first exists");
            await(second.readDone, "second exists");
            require(first.alreadyLiked == firstLiked && second.alreadyLiked == secondLiked, "Wrong initial snapshots");
            require(first.connectionId != second.connectionId, "Concurrent requests share a session");
            first.allowWrite.countDown();
            if (sameUser) {
                // 후행 요청은 이미 읽은 상태를 사용한다. 선행 커밋 이후 0행 DELETE를 관측한다.
                outcomeA = join(a);
                second.allowWrite.countDown();
            } else {
                await(first.commitReady, "first write completed");
                require(first.counterRows == 1, "First counter write did not affect one row");
                second.allowWrite.countDown();
                waitForLock(first, second, b);
                first.allowCommit.countDown();
                outcomeA = join(a);
            }
        } finally {
            first.release();
            second.release();
        }
        String outcomeB = join(b);
        boolean duplicate = sameUser && !firstLiked;
        boolean stragglingDelete = sameUser && firstLiked;
        boolean secondContract;
        if (duplicate) {
            secondContract = failure(second, outcomeB, 1062, false);
        } else if (stragglingDelete && expectSameRemoveFix) {
            secondContract = staleUnlikeWithoutCounterWrite(second, outcomeB);
        } else {
            secondContract = success(second, outcomeB, secondLiked, stragglingDelete ? 0 : 1);
        }
        boolean contract = success(first, outcomeA, firstLiked) && secondContract;
        report(name, contract, state(COMMENT), first.summary(outcomeA) + " b:" + second.summary(outcomeB));
    }

    private void rollback(boolean remove) {
        reset(true);
        if (remove) seedLike(2);
        State before = state(COMMENT);
        Trace failed = new Trace(false, false, true);
        String failure = toggle(failed, 2, COMMENT);
        State rolledBack = state(COMMENT);
        Trace retry = new Trace(false, false, false);
        String outcome = toggle(retry, 2, COMMENT);
        State after = state(COMMENT);
        boolean contract = failure(failed, failure, 1644, true) && failed.likeRows == 1 && before.equals(rolledBack)
                && success(retry, outcome, remove) && after.rows == (remove ? 0 : 1) && after.integrity().equals("OK");
        report("rollback-" + verb(remove), contract, rolledBack,
                failed.summary(failure) + " retried:" + retry.summary(outcome) + " retryIntegrity=" + after.integrity());
    }

    private void raceWithChange(boolean hide, boolean remove, boolean likeFirst) throws Exception {
        reset(true);
        if (remove) seedLike(2);
        Trace like = new Trace(false, likeFirst, false);
        Trace change = new Trace(false, !likeFirst, false);
        Trace first = likeFirst ? like : change;
        Trace second = likeFirst ? change : like;
        Future<String> lead = workers.submit(() -> likeFirst ? toggle(like, 2, COMMENT) : change(change, hide));
        Future<String> tail;
        try {
            await(first.commitReady, "first transaction at commit");
            tail = workers.submit(() -> likeFirst ? change(change, hide) : toggle(like, 2, COMMENT));
            await(second.entered, "second transaction started");
            waitForLock(first, second, tail);
        } finally {
            first.release();
        }
        String leading = join(lead);
        String trailing = join(tail);
        String likeOutcome = likeFirst ? leading : trailing;
        State state = state(COMMENT);
        boolean contract = success(like, likeOutcome, remove) && "changed".equals(likeFirst ? trailing : leading)
                && change.completion == TransactionSynchronization.STATUS_COMMITTED
                && state.deleted && state.moderated == hide && state.rows == (remove ? 0 : 1)
                && commentRows.findVisibleTranslationSource(COMMENT) == null;
        report((hide ? "hide-" : "delete-") + verb(remove) + (likeFirst ? "-like-first" : "-target-first"),
                contract, state, like.summary(likeOutcome) + " change=committed");
    }

    private void access() {
        reset(true);
        boolean destination = accessible(() -> comments.requireDestinationAccessible(1L, false));
        boolean comment = accessible(() -> comments.requireCommentDestinationAccessible(COMMENT, false));
        boolean source = commentRows.findVisibleTranslationSource(COMMENT) != null;
        report("access-public", destination && comment && source, state(COMMENT),
                "destination=" + destination + " comment=" + comment + " translationSource=" + source);

        reset(false);
        boolean guestDestination = accessible(() -> comments.requireDestinationAccessible(1L, false));
        boolean guestComment = accessible(() -> comments.requireCommentDestinationAccessible(COMMENT, false));
        boolean adminDestination = accessible(() -> comments.requireDestinationAccessible(1L, true));
        boolean adminComment = accessible(() -> comments.requireCommentDestinationAccessible(COMMENT, true));
        Trace hidden = new Trace(false, false, false);
        String hiddenOutcome = toggle(hidden, 2, COMMENT);
        report("access-private", !guestDestination && !guestComment && adminDestination && adminComment
                        && success(hidden, hiddenOutcome, false), state(COMMENT),
                "guestDestination=" + guestDestination + " guestComment=" + guestComment
                        + " adminDestination=" + adminDestination + " adminComment=" + adminComment
                        + " toggle=" + hiddenOutcome + " accessConcern=toggle-no-visibility-check");

        reset(true);
        boolean missing = false;
        for (boolean administrator : new boolean[]{false, true}) {
            missing |= accessible(() -> comments.requireDestinationAccessible(MISSING, administrator));
            missing |= accessible(() -> comments.requireCommentDestinationAccessible(MISSING, administrator));
        }
        Trace absent = new Trace(false, false, false);
        String absentOutcome = toggle(absent, 2, MISSING);
        report("access-missing", !missing && failure(absent, absentOutcome, 1452, false),
                state(MISSING), "readAccepted=" + missing + " toggle=" + absent.summary(absentOutcome));
        for (boolean hide : new boolean[]{false, true}) {
            reset(true);
            change(new Trace(false, false, false), hide);
            boolean ownerDestination = accessible(() -> comments.requireCommentDestinationAccessible(COMMENT, false));
            boolean visibleSource = commentRows.findVisibleTranslationSource(COMMENT) != null;
            Trace trace = new Trace(false, false, false);
            String outcome = toggle(trace, 2, COMMENT);
            report(hide ? "access-moderated" : "access-deleted",
                    ownerDestination && !visibleSource && success(trace, outcome, false), state(COMMENT),
                    "parentAccessible=" + ownerDestination + " translationSource=" + visibleSource
                            + " toggle=" + outcome + " accessConcern=toggle-no-visibility-check");
        }
    }

    private String change(Trace trace, boolean hide) {
        transactions.executeWithoutResult(status -> {
            trace.start(number("SELECT CONNECTION_ID()"));
            if (hide) {
                require(moderation.hideTarget(ModerationTargetType.DESTINATION_COMMENT, COMMENT) == 1, "Hide failed");
                var action = new ContentModeration();
                action.setTargetType(ModerationTargetType.DESTINATION_COMMENT);
                action.setTargetId(COMMENT);
                action.setTargetUserId(1L);
                action.setCreatedBy(4L);
                action.setStatus(ModerationStatus.ACTIVE);
                action.setReason("P4 fixture");
                moderation.insert(action);
            } else {
                var comment = new DestinationComment();
                comment.setId(COMMENT);
                comment.setDeletedAt(new Timestamp(System.currentTimeMillis()));
                commentRows.updateDeleted(comment);
            }
        });
        return "changed";
    }

    private void reset(boolean publicDestination) {
        transactions.executeWithoutResult(status -> {
            jdbc.batchUpdate("DELETE FROM content_moderations", "DELETE FROM comment_likes", "DELETE FROM destination_comments",
                    "DELETE FROM destinations", "DELETE FROM country_categories", "DELETE FROM users",
                    "INSERT INTO users VALUES (1), (2), (3), (4)", "INSERT INTO country_categories VALUES (1, 'fixture')");
            jdbc.update("INSERT INTO destinations VALUES (1, 1, ?)", publicDestination ? 1 : 0);
            jdbc.update("INSERT INTO destination_comments (id, user_id, destination_id, content) VALUES (10, 1, 1, 'fixture')");
        });
    }

    private void seedLike(long user) {
        require("liked".equals(toggle(new Trace(false, false, false), user, COMMENT)), "Fixture like failed");
    }

    private State state(long id) {
        List<Long> users = jdbc.queryForList("SELECT user_id FROM comment_likes WHERE comment_id = ? ORDER BY user_id", Long.class, id);
        List<Integer> counts = jdbc.queryForList("SELECT likes FROM destination_comments WHERE id = ?", Integer.class, id);
        boolean deleted = number("SELECT COUNT(*) FROM destination_comments WHERE id = " + id + " AND deleted = 1") == 1;
        boolean moderated = number("SELECT COUNT(*) FROM content_moderations WHERE target_id = " + id + " AND status = 'ACTIVE'") == 1;
        return new State(users.size(), counts.isEmpty() ? null : counts.get(0), users, deleted, moderated);
    }

    private long number(String sql) {
        return jdbc.queryForObject(sql, Long.class);
    }

    private String toggle(Trace trace, long user, long comment) {
        TRACE.set(trace);
        try {
            return likes.toggleLike(user, comment) ? "liked" : "unliked";
        } catch (RuntimeException exception) {
            for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
                if (cause instanceof SQLException sql) {
                    return "sql-" + sql.getErrorCode() + "-" + sql.getSQLState();
                }
            }
            throw exception;
        } finally {
            TRACE.remove();
        }
    }

    private static boolean accessible(Runnable action) {
        try {
            action.run();
            return true;
        } catch (DestinationNotFoundException expected) {
            return false;
        }
    }

    private void waitForLock(Trace holder, Trace waiter, Future<String> waiting) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
        while (System.nanoTime() < deadline) {
            Long count = jdbc.queryForObject("""
                    SELECT COUNT(*)
                    FROM performance_schema.data_lock_waits w
                    JOIN performance_schema.threads waiter ON waiter.THREAD_ID = w.REQUESTING_THREAD_ID
                    JOIN performance_schema.threads holder ON holder.THREAD_ID = w.BLOCKING_THREAD_ID
                    WHERE waiter.PROCESSLIST_ID = ? AND holder.PROCESSLIST_ID = ?
                    """, Long.class, waiter.connectionId, holder.connectionId);
            if (count != null && count > 0) return;
            require(!waiting.isDone(), "Second request ended before the first committed");
            Thread.sleep(30);
        }
        throw new AssertionError("MySQL did not report the expected lock wait");
    }

    private static boolean success(Trace trace, String result, boolean remove) {
        return success(trace, result, remove, 1);
    }

    private static boolean staleUnlikeWithoutCounterWrite(Trace trace, String result) {
        return result.equals("unliked") && trace.alreadyLiked && trace.likeRows == 0 && trace.counterRows == -1
                && trace.operations.equals(List.of("exists", "delete"))
                && trace.completion == TransactionSynchronization.STATUS_COMMITTED;
    }

    private static boolean success(Trace trace, String result, boolean remove, int likeRows) {
        return result.equals(remove ? "unliked" : "liked") && trace.alreadyLiked == remove
                && trace.operations.equals(List.of("exists", remove ? "delete" : "insert",
                        remove ? "decrementCommentLikeCount" : "incrementCommentLikeCount"))
                && trace.likeRows == likeRows && trace.counterRows == 1
                && trace.completion == TransactionSynchronization.STATUS_COMMITTED;
    }

    private static boolean failure(Trace trace, String result, int code, boolean reachedCounter) {
        String write = trace.alreadyLiked ? "delete" : "insert";
        String counter = trace.alreadyLiked ? "decrementCommentLikeCount" : "incrementCommentLikeCount";
        return result.startsWith("sql-" + code + "-")
                && trace.operations.equals(reachedCounter ? List.of("exists", write, counter) : List.of("exists", write))
                && trace.counterRows == -1 && trace.completion == TransactionSynchronization.STATUS_ROLLED_BACK;
    }

    private static void report(String name, boolean contract, State state, String detail) {
        System.out.printf("P4_RESULT %s contract=%s integrity=%s rows=%d counter=%s users=%s deleted=%s moderated=%s %s%n",
                name, contract ? "OK" : "FAIL", state.integrity(), state.rows, state.counter,
                state.users.toString().replace(" ", ""), state.deleted, state.moderated, detail);
    }

    private static String verb(boolean remove) { return remove ? "remove" : "add"; }

    private record State(int rows, Integer counter, List<Long> users, boolean deleted, boolean moderated) {
        String integrity() { return (counter == null ? rows == 0 : counter == rows && counter >= 0) ? "OK" : "FAIL"; }
    }

    private static String join(Future<String> result) throws Exception {
        try {
            return result.get(TIMEOUT, TimeUnit.SECONDS);
        } catch (ExecutionException exception) {
            if (exception.getCause() instanceof Exception cause) throw cause;
            throw exception;
        }
    }

    private static void await(CountDownLatch latch, String event) {
        try {
            require(latch.await(TIMEOUT, TimeUnit.SECONDS), "Timed out: " + event);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(exception);
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static final class Trace {
        private final boolean pauseRead;
        private final boolean pauseCommit;
        private final boolean breakCounter;
        private final CountDownLatch entered = new CountDownLatch(1);
        private final CountDownLatch readDone = new CountDownLatch(1);
        private final CountDownLatch allowWrite = new CountDownLatch(1);
        private final CountDownLatch commitReady = new CountDownLatch(1);
        private final CountDownLatch allowCommit = new CountDownLatch(1);
        private final List<String> operations = new ArrayList<>();
        private long connectionId;
        private Connection connection;
        private boolean alreadyLiked;
        private int likeRows = -1;
        private int counterRows = -1;
        private int completion = -1;

        Trace(boolean pauseRead, boolean pauseCommit, boolean breakCounter) {
            this.pauseRead = pauseRead;
            this.pauseCommit = pauseCommit;
            this.breakCounter = breakCounter;
        }

        void start(long id) {
            require(TransactionSynchronizationManager.isActualTransactionActive(), "Missing active P4 transaction");
            connectionId = id;
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void beforeCommit(boolean readOnly) {
                    require(!readOnly, "Like writer started a read-only transaction");
                    commitReady.countDown();
                    if (pauseCommit) await(allowCommit, "allow commit");
                }

                @Override
                public void afterCompletion(int status) {
                    completion = status;
                }
            });
            entered.countDown();
        }

        void release() {
            allowWrite.countDown();
            allowCommit.countDown();
        }

        String summary(String outcome) {
            return outcome + "/read=" + alreadyLiked + "/likeRows=" + likeRows + "/counterRows=" + counterRows
                    + "/tx=" + completion + "/sql=" + String.join(",", operations);
        }
    }

    @Intercepts({
            @Signature(type = Executor.class, method = "query",
                    args = {MappedStatement.class, Object.class, RowBounds.class, ResultHandler.class}),
            @Signature(type = Executor.class, method = "update", args = {MappedStatement.class, Object.class})
    })
    private static final class SqlTrace implements Interceptor {
        @Override
        public Object intercept(Invocation invocation) throws Throwable {
            Trace trace = TRACE.get();
            if (trace == null) return invocation.proceed();
            Connection connection = ((Executor) invocation.getTarget()).getTransaction().getConnection();
            if (trace.connection == null) {
                trace.connection = connection;
                try (var query = connection.createStatement(); var rows = query.executeQuery("SELECT CONNECTION_ID()")) {
                    require(rows.next(), "Unable to read MySQL session ID");
                    trace.start(rows.getLong(1));
                }
            }
            require(trace.connection == connection, "Like statements changed JDBC connection");
            String statement = ((MappedStatement) invocation.getArgs()[0]).getId();
            String operation = statement.substring(statement.lastIndexOf('.') + 1);
            trace.operations.add(operation);
            Object result = invocation.proceed();
            switch (operation) {
                case "exists" -> {
                    trace.alreadyLiked = (Boolean) ((List<?>) result).get(0);
                    trace.readDone.countDown();
                    if (trace.pauseRead) await(trace.allowWrite, "release after exists");
                }
                case "insert", "delete" -> {
                    trace.likeRows = (Integer) result;
                    if (trace.breakCounter) {
                        require(trace.likeRows == 1, "Counter failure must follow a successful like write");
                        try (var flag = connection.createStatement()) {
                            flag.execute("SET @p4_fail_counter = 1");
                        }
                    }
                }
                case "incrementCommentLikeCount", "decrementCommentLikeCount" -> trace.counterRows = (Integer) result;
                default -> { }
            }
            return result;
        }
    }
}
