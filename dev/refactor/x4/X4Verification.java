import com.tripbora.model.SocialProvider;
import com.tripbora.repository.user.UserMapper;
import com.tripbora.service.user.AccountPurgeBatchService;
import com.tripbora.service.user.WithdrawalGraceService;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;

/**
 * X3의 파기 시나리오를 그대로 다시 실행하고, 유예 만료 접근·배치·일기 사진 삭제 실패를 실제 진입점에서 이어서 확인한다.
 *
 * <p>기준본은 파기 서비스를 옮기기 전, 적용본은 옮긴 뒤이며 두 번들의 저장 결과와 SQL이 같아야 한다.
 */
public class X4Verification extends X3Verification {
    /** 유예 판정이 트랜잭션 밖에서 읽는 회원 상태와 파기 예정 시각. */
    private static final List<String> GRACE_CHECK = List.of("select:users", "select:users");
    private static final String UNLINK_TASK = "insert:account_purge_tasks";
    private static final int COMMITTED = 0;
    private static final int ROLLED_BACK = 1;

    private final WithdrawalGraceService grace;
    private final AccountPurgeBatchService batch;

    private X4Verification(String stage, String password, Path root) throws Exception {
        super("X4", stage, password, root);
        UserMapper users = session.getMapper(UserMapper.class);
        ZoneId zone = ZoneId.systemDefault();
        // 두 번들에서 파기 서비스를 받는 타입이 다르므로 생성자를 이름 없이 찾는다. 시각만 고정하고 나머지는 운영과 같다.
        var constructor = Stream.of(WithdrawalGraceService.class.getDeclaredConstructors())
                .filter(candidate -> candidate.getParameterCount() == 3).findFirst().orElseThrow();
        constructor.setAccessible(true);
        grace = (WithdrawalGraceService) constructor.newInstance(users, purge.service(),
                Clock.fixed(NOW.atZone(zone).toInstant(), zone));
        batch = (AccountPurgeBatchService) constructor(AccountPurgeBatchService.class).newInstance(users, purge.service());
    }

    public static void main(String[] args) throws Exception {
        launch("X4", args, X4Verification::new);
    }

    /** 옮기기 전에는 파기 서비스가 회원 Mapper를 직접, 옮긴 뒤에는 회원 도메인의 계약을 받는다. */
    @Override
    boolean matches(String stage, List<String> dependencies) {
        return dependencies.contains("UserMapper") == stage.equals("baseline")
                && dependencies.contains("MemberAccountPurge") == stage.equals("candidate");
    }

    @Override
    List<Scenario> scenarios() {
        return Stream.concat(super.scenarios().stream(), Stream.of(
                new Scenario("grace-access", 5, "in-grace=kept expired=purged reauthenticated-kakao=no-unlink active=untouched "
                        + "again=not-pending", this::graceAccess),
                new Scenario("grace-rollback", 2, "failure=rolled-back access=ended still-due=yes retry=ok", this::graceRollback),
                new Scenario("batch-isolation", 2, "failed-member=rolled-back others=purged next-run=ok", this::batchIsolation),
                new Scenario("diary-file-retry", 4, "failure=retried legacy-copy=deleted backoff=5m job=completed",
                        this::diaryFileRetry),
                new Scenario("diary-file-exhausted", 12, "attempts=10 backoff=policy task=failed job=db-done",
                        this::diaryFileExhausted))).toList();
    }

    private void graceAccess() throws Exception {
        long waiting = member(NOW.plusSeconds(1));
        long active = member(null);
        State before = state();
        requireUntouched(before, waiting, "IN_GRACE", GRACE_CHECK);
        requireUntouched(before, active, "NOT_PENDING", List.of("select:users"));

        // 예정 시각과 정확히 같은 순간부터 만료다.
        Full expired = full(NOW);
        before = state();
        Trace trace = request(() -> grace.resolveAccess(expired.id(), null));
        trace.committed("GRACE_ENDED");
        require(trace.names().equals(join(GRACE_CHECK, FULL_ORDER)), "Purge order differs: " + trace.names());
        requireChanges(before, FULL_CHANGES);
        requireErased(expired.id());
        requireTombstone(expired.id(), NOW);
        requireUntouched(state(), expired.id(), "NOT_PENDING", List.of("select:users"));

        // 카카오로 다시 인증한 직후라면 연결 해제 작업만 만들지 않는다.
        Full reauthenticated = full(DUE);
        before = state();
        trace = request(() -> grace.resolveAccess(reauthenticated.id(), SocialProvider.KAKAO));
        trace.committed("GRACE_ENDED");
        var order = new ArrayList<>(FULL_ORDER);
        order.remove(order.lastIndexOf(UNLINK_TASK));
        require(trace.names().equals(join(GRACE_CHECK, order)), "Reauthenticated purge order differs: " + trace.names());
        var changes = new TreeMap<>(FULL_CHANGES);
        changes.put("+account_purge_tasks", 5);
        requireChanges(before, changes);
        requireErased(reauthenticated.id());
        require(number("SELECT COUNT(*) FROM account_purge_tasks t JOIN account_purge_jobs j ON j.id = t.purge_job_id "
                + "WHERE j.user_id = ? AND t.task_type = 'SOCIAL_UNLINK'", reauthenticated.id()) == 0, "Unlink task was recorded");
    }

    private void requireUntouched(State before, long member, String outcome, List<String> reads) throws IOException {
        Trace trace = request(() -> grace.resolveAccess(member, null));
        require(trace.outcome.equals(outcome) && trace.completions.isEmpty() && trace.names().equals(reads),
                "Access check differs: " + trace.summary());
        require(state().equals(before), "Access check changed data");
    }

    /** 접근 판정은 파기 실패를 삼키지만 데이터는 모두 되돌아가고, 다음 접근이 처음부터 다시 파기한다. */
    private void graceRollback() throws Exception {
        Full member = full(DUE);
        Trace trace = failed("DIARY", member.id(), "GRACE_ENDED", () -> grace.resolveAccess(member.id(), null));
        require(trace.names().equals(join(GRACE_CHECK, FULL_ORDER.subList(0, FULL_ORDER.indexOf("delete:diaries") + 1))),
                "Failed access purge differs: " + trace.names());
        requireStillDue(member.id());
        State before = state();
        request(() -> grace.resolveAccess(member.id(), null)).committed("GRACE_ENDED");
        requireChanges(before, FULL_CHANGES);
        requireTombstone(member.id(), NOW);
    }

    private void batchIsolation() throws Exception {
        long first = member(DUE.minusDays(2));
        Full second = full(DUE.minusDays(1));
        long third = member(DUE);
        require(session.getMapper(UserMapper.class).findDueWithdrawalUserIds(NOW, 100).equals(List.of(first, second.id(), third)),
                "Unexpected members are due");
        State before = state();
        Trace trace = faulty("DIARY", second.id(), () -> batch.purgeDueAccounts(NOW));
        require(trace.outcome.equals("2") && trace.completions.equals(List.of(COMMITTED, ROLLED_BACK, COMMITTED)),
                "Batch transactions differ: " + trace.outcome + " " + trace.completions);
        requireChanges(before, Map.of("~users", 2, "+account_purge_jobs", 2, "+account_purge_tasks", 2));
        requireTombstone(first, NOW);
        requireTombstone(third, NOW);
        requireStillDue(second.id());

        before = state();
        request(() -> batch.purgeDueAccounts(NOW)).committed("1");
        requireChanges(before, FULL_CHANGES);
        requireErased(second.id());
    }

    /** 비공개 사진만 지우지 못하면 예전 공개 사본은 지우되 작업은 완료로 남기지 않는다. */
    private void diaryFileRetry() throws Exception {
        Photo photo = purgedWithBlockedPhoto();
        Path legacy = root.resolve("public").resolve(relative(photo.key));
        write(legacy, "legacy copy");

        require(cleanUp(NOW).outcome.equals("4") && Files.notExists(legacy), "Partial cleanup differs");
        requireTask(photo, "PENDING", 1, NOW.plusMinutes(5));
        Trace early = cleanUp(NOW.plusMinutes(5).minusSeconds(1));
        require(early.outcome.equals("0") && early.names().size() == 1, "Retried before the backoff");
        requireTask(photo, "PENDING", 1, NOW.plusMinutes(5));

        Files.delete(photo.blocked.resolve("blocker"));
        Files.delete(photo.blocked);
        write(photo.blocked, "restored");
        require(cleanUp(NOW.plusMinutes(5)).outcome.equals("1") && Files.notExists(photo.blocked), "Retry did not delete the photo");
        requireTask(photo, "COMPLETED", 2, null);
        requireJob(photo.job, "COMPLETED");
    }

    /** 정해진 간격으로 열 번 실패하면 자동 재시도를 멈추고, 파기 작업은 완료가 아닌 상태로 남는다. */
    private void diaryFileExhausted() throws Exception {
        Photo photo = purgedWithBlockedPhoto();
        LocalDateTime at = NOW;
        var backoffs = List.of(Duration.ofMinutes(5), Duration.ofMinutes(30), Duration.ofHours(2), Duration.ofHours(12),
                Duration.ofHours(24));
        for (int attempt = 1; attempt <= 10; attempt++) {
            LocalDateTime current = at;
            require(cleanUp(current).outcome.equals(attempt == 1 ? "4" : "0"), "Attempt differs: " + attempt);
            at = at.plus(backoffs.get(Math.min(attempt, backoffs.size()) - 1));
            requireTask(photo, attempt < 10 ? "PENDING" : "FAILED", attempt, attempt < 10 ? at : null);
            requireJob(photo.job, "DB_DONE");
        }
        require(cleanUp(at.plusDays(1)).names().size() == 1, "An exhausted task was processed again");
        requireTask(photo, "FAILED", 10, null);
        requireJob(photo.job, "DB_DONE");
    }

    /** 카카오 연결이 없는 회원을 파기한 뒤, 일기 사진 자리를 비어 있지 않은 폴더로 바꿔 실제 삭제 실패를 만든다. */
    private Photo purgedWithBlockedPhoto() throws Exception {
        // 앞 시나리오가 남긴 작업을 먼저 비워 이번 회원의 작업만 센다.
        while (files.processReadyFileDeleteTasks(NOW) > 0) continue;
        require(number("SELECT COUNT(*) FROM account_purge_tasks WHERE task_type = 'FILE_DELETE' AND status = 'PENDING'") == 0,
                "Earlier file tasks remain");
        Full member = full(DUE);
        jdbc.update("DELETE FROM social_accounts WHERE user_id = ? AND provider = 'KAKAO'", member.id());
        String key = uploaded(member.id(), "diary-pages");
        request(() -> purge.purgeOne(member.id(), NOW)).committed("DB_DONE:5");
        Path blocked = root.resolve("diary").resolve(relative(key));
        Files.delete(blocked);
        write(blocked.resolve("blocker"), "blocker");
        return new Photo(number("SELECT id FROM account_purge_jobs WHERE user_id = ?", member.id()), key, blocked);
    }

    private Trace cleanUp(LocalDateTime at) {
        return request(() -> files.processReadyFileDeleteTasks(at));
    }

    /** 실패 사유에는 예외 종류만 남고 저장 경로는 들어가지 않는다. */
    private void requireTask(Photo photo, String status, int attempts, LocalDateTime nextRetry) {
        require(number("""
                SELECT COUNT(*) FROM account_purge_tasks WHERE purge_job_id = ? AND target_value = ? AND status = ?
                  AND attempts = ? AND next_retry_at <=> ? AND (completed_at IS NULL) = (status <> 'COMPLETED')
                  AND IF(status = 'COMPLETED', last_error IS NULL,
                      last_error LIKE 'IOException: %' AND last_error NOT LIKE '%/%')
                """, photo.job, photo.key, status, attempts, nextRetry) == 1,
                "Diary file task differs: expected " + status + " attempts=" + attempts);
    }

    private static List<String> join(List<String> first, List<String> second) {
        return Stream.concat(first.stream(), second.stream()).toList();
    }

    private record Photo(long job, String key, Path blocked) {}
}
