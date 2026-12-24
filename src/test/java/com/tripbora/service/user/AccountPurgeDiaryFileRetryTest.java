package com.tripbora.service.user;

import com.tripbora.model.AccountPurgeTask;
import com.tripbora.model.AccountPurgeTaskStatus;
import com.tripbora.model.AccountPurgeTaskType;
import com.tripbora.repository.user.AccountPurgeMapper;
import com.tripbora.service.file.DiaryPrivatePhotoStorage;
import com.tripbora.service.file.FileUploadService;
import com.tripbora.service.file.ManagedUploadFileDeleter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 파기한 회원의 일기 사진이 실제로 사라질 때까지 작업이 끝나지 않는지 확인한다.
 * 작업자·재시도 정책·파일 저장소는 실제 구현을 쓰고, 작업 행만 메모리에 둔다.
 */
class AccountPurgeDiaryFileRetryTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 1, 0, 10);
    private static final String PHOTO = "diary-pages/11111111-2222-4333-8444-555555555555.jpg";
    private static final String OTHER_MEMBER_PHOTO = "diary-pages/99999999-2222-4333-8444-555555555555.jpg";

    @TempDir
    Path root;

    private final AccountPurgeMapper mapper = mock(AccountPurgeMapper.class);
    private final AccountPurgeTask task = AccountPurgeTask.fileDelete(100L, "/uploads/" + PHOTO);
    private Path privateRoot;
    private Path legacyRoot;
    private AccountPurgeFileTaskWorker worker;

    @BeforeEach
    void setUp() throws IOException {
        privateRoot = root.resolve("diary-private");
        legacyRoot = root.resolve("uploads");
        for (Path storage : List.of(privateRoot, legacyRoot)) {
            write(storage.resolve(PHOTO));
            write(storage.resolve(OTHER_MEMBER_PHOTO));
        }
        task.setId(1L);
        stubTaskRow();
        worker = new AccountPurgeFileTaskWorker(mapper, new AccountPurgeTaskTransactionService(mapper),
                new ManagedUploadFileDeleter(legacyRoot.toString(), new DiaryPrivatePhotoStorage(
                        new FileUploadService(legacyRoot.toString()), legacyRoot.toString(), privateRoot.toString())));
    }

    @Test
    void theTaskCompletesOnlyAfterTheRemainingLegacyCopyIsDeleted() throws IOException {
        Path legacyCopy = legacyRoot.resolve(PHOTO);
        replaceWithFolder(legacyCopy);

        assertThat(worker.processReadyFileDeleteTasks(NOW)).isZero();

        assertThat(privateRoot.resolve(PHOTO)).doesNotExist();
        assertThat(legacyCopy).isDirectory();
        assertThat(task.getStatus()).isEqualTo(AccountPurgeTaskStatus.PENDING);
        assertThat(task.getAttempts()).isEqualTo(1);
        assertThat(task.getNextRetryAt()).isEqualTo(NOW.plusMinutes(5));
        assertThat(task.getLastError()).startsWith("IOException").doesNotContain("diary-pages", root.toString());
        verify(mapper, never()).completeJobIfAllTasksDone(anyLong(), any());

        // 대기 시간이 지나기 전에는 다시 실행하지 않는다.
        assertThat(worker.processReadyFileDeleteTasks(NOW.plusMinutes(1))).isZero();
        assertThat(task.getAttempts()).isEqualTo(1);

        Files.delete(legacyCopy);
        write(legacyCopy);
        assertThat(worker.processReadyFileDeleteTasks(NOW.plusMinutes(5))).isEqualTo(1);

        assertThat(legacyCopy).doesNotExist();
        assertThat(task.getStatus()).isEqualTo(AccountPurgeTaskStatus.COMPLETED);
        verify(mapper).completeJobIfAllTasksDone(100L, NOW.plusMinutes(5));
        assertOtherMemberKept();
    }

    /** 계속 지우지 못하면 완료가 아니라 기존 정책대로 실패로 남아 운영에서 확인할 수 있다. */
    @Test
    void aCopyThatNeverGoesAwayEndsAsFailedInsteadOfCompleted() throws IOException {
        replaceWithFolder(privateRoot.resolve(PHOTO));

        for (int attempt = 1; attempt <= AccountPurgeRetryPolicy.MAX_ATTEMPTS; attempt++) {
            assertThat(task.getStatus()).isEqualTo(AccountPurgeTaskStatus.PENDING);
            assertThat(worker.processReadyFileDeleteTasks(NOW.plusDays(attempt * 2L))).isZero();
            assertThat(task.getAttempts()).isEqualTo(attempt);
        }

        assertThat(task.getStatus()).isEqualTo(AccountPurgeTaskStatus.FAILED);
        assertThat(privateRoot.resolve(PHOTO)).isDirectory();
        assertThat(legacyRoot.resolve(PHOTO)).doesNotExist();
        verify(mapper, never()).completeJobIfAllTasksDone(anyLong(), any());
        assertOtherMemberKept();
    }

    /** 파일은 지웠지만 결과를 기록하지 못한 다음 실행에서도 성공으로 끝난다. */
    @Test
    void aPhotoDeletedBeforeTheResultWasRecordedStillCompletes() throws IOException {
        Files.delete(privateRoot.resolve(PHOTO));
        Files.delete(legacyRoot.resolve(PHOTO));

        assertThat(worker.processReadyFileDeleteTasks(NOW)).isEqualTo(1);

        assertThat(task.getStatus()).isEqualTo(AccountPurgeTaskStatus.COMPLETED);
        assertOtherMemberKept();
    }

    private void assertOtherMemberKept() {
        assertThat(privateRoot.resolve(OTHER_MEMBER_PHOTO)).hasContent("photo");
        assertThat(legacyRoot.resolve(OTHER_MEMBER_PHOTO)).hasContent("photo");
    }

    private static void write(Path file) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, "photo");
    }

    /** 운영체제와 계정 권한에 상관없이 삭제할 수 없는 상태를 만든다. */
    private static void replaceWithFolder(Path file) throws IOException {
        Files.delete(file);
        Files.createDirectory(file);
    }

    /** AccountPurgeMapper.xml의 상태 조건과 갱신 내용을 작업 한 건에 그대로 적용한다. */
    private void stubTaskRow() {
        when(mapper.findReadyTasks(eq(AccountPurgeTaskType.FILE_DELETE), eq(null), any(), anyInt()))
                .thenAnswer(call -> isReady(call.getArgument(2)) ? List.of(task) : List.of());
        when(mapper.claimTask(eq(1L), eq(AccountPurgeTaskType.FILE_DELETE), eq(null), any(), any()))
                .thenAnswer(call -> {
                    if (!isReady(call.getArgument(3))) {
                        return 0;
                    }
                    task.setAttempts(task.getAttempts() + 1);
                    task.setNextRetryAt(call.getArgument(4));
                    return 1;
                });
        when(mapper.findTaskById(1L)).thenReturn(task);
        when(mapper.markTaskCompleted(eq(1L), any())).thenAnswer(call -> {
            task.setStatus(AccountPurgeTaskStatus.COMPLETED);
            return 1;
        });
        when(mapper.markTaskRetry(eq(1L), any(), anyString())).thenAnswer(call -> {
            task.setNextRetryAt(call.getArgument(1));
            task.setLastError(call.getArgument(2));
            return 1;
        });
        when(mapper.markTaskFailed(eq(1L), anyString())).thenAnswer(call -> {
            task.setStatus(AccountPurgeTaskStatus.FAILED);
            return 1;
        });
    }

    private boolean isReady(LocalDateTime currentTime) {
        return task.getStatus() == AccountPurgeTaskStatus.PENDING
                && (task.getNextRetryAt() == null || !task.getNextRetryAt().isAfter(currentTime));
    }
}
