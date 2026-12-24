package com.tripbora.identity.contract;

import com.tripbora.model.AccountPurgeJob;
import com.tripbora.model.AccountPurgeJobStatus;
import com.tripbora.model.AccountPurgeTask;
import com.tripbora.model.SocialAccount;
import com.tripbora.model.SocialProvider;
import com.tripbora.model.User;
import com.tripbora.model.UserStatus;
import com.tripbora.repository.user.AccountPurgeMapper;
import com.tripbora.repository.user.AccountRecoveryTokenMapper;
import com.tripbora.repository.user.SocialAccountMapper;
import com.tripbora.repository.user.UserMapper;
import com.tripbora.service.user.AccountAnonymizationService;
import com.tripbora.service.user.AccountPurgeFileTargets;
import com.tripbora.service.user.AccountPurgeOptions;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 최종 탈퇴 파기에서 회원 도메인이 맡는 단계. 회원 행, 파기 작업, 복구 토큰, 소셜 연결을 다룬다.
 *
 * <p>각 단계의 순서와 트랜잭션은 파기를 조율하는 쪽이 정한다. {@link #lockTarget}으로 회원 행을
 * 잠근 트랜잭션에만 참여하며, 트랜잭션 없이 부르면 실패한다.
 */
@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class MemberAccountPurge {

    private static final Logger log = LoggerFactory.getLogger(MemberAccountPurge.class);

    /** 서버 배치만으로 연결 해제를 시도할 수 있는 provider. 나머지는 우리 DB 연결만 끊는다. */
    private static final SocialProvider UNLINKABLE_PROVIDER = SocialProvider.KAKAO;

    private final UserMapper userMapper;
    private final AccountPurgeMapper accountPurgeMapper;
    private final AccountAnonymizationService accountAnonymizationService;
    private final AccountRecoveryTokenMapper accountRecoveryTokenMapper;
    private final SocialAccountMapper socialAccountMapper;

    /**
     * 회원 행을 잠그고 파기 조건을 다시 확인한다.
     *
     * <p>복구(AccountRecoveryService)와 같은 users 행을 두고 경쟁한다.
     * 복구가 먼저 ACTIVE 로 되돌렸다면 null 이고, 이때는 아무것도 하지 않아야 한다.
     */
    public Target lockTarget(Long userId, LocalDateTime currentTime) {
        User target = userMapper.findPurgeTargetByIdForUpdate(userId, currentTime);
        return target == null ? null : new Target(target.getProfileImage());
    }

    /**
     * 회원당 job 은 하나뿐이다(user_id UNIQUE).
     * 정상 흐름에서는 새로 만들지만, 앞선 시도가 남긴 job 이 있으면 그것을 이어 쓰고
     * 그때 쌓였던 task 는 지우고 다시 모은다. 같은 파일을 두 번 지우려 하지 않기 위해서다.
     *
     * @return 파기 작업의 id
     */
    public Long openJob(Long userId) {
        AccountPurgeJob existing = accountPurgeMapper.findJobByUserIdForUpdate(userId);
        if (existing != null) {
            log.warn("Reusing an existing account purge job: userId={}, purgeJobId={}, status={}",
                    userId, existing.getId(), existing.getStatus());
            accountPurgeMapper.deleteTasksByJobId(existing.getId());
            return existing.getId();
        }

        AccountPurgeJob job = new AccountPurgeJob();
        job.setUserId(userId);
        job.setStatus(AccountPurgeJobStatus.PENDING);
        accountPurgeMapper.insertJob(job);
        if (job.getId() == null) {
            throw new IllegalStateException("파기 작업을 만들지 못했습니다. userId=" + userId);
        }
        return job.getId();
    }

    /**
     * 회원 파일의 경로를 task 로 남긴다. 경로를 가진 행을 지우기 전에 불러야 한다.
     * 허용 업로드 폴더가 아닌 값(스티커 같은 정적 리소스 포함)은 아예 task 로 만들지 않는다.
     *
     * @return 만든 task 수
     */
    public int recordFileDeleteTasks(Long purgeJobId, Long userId, List<String> candidates) {
        // 같은 파일이 여러 번 참조돼도 job 안에서는 한 번만 남긴다.
        Set<String> deletable = new LinkedHashSet<>();
        int rejected = 0;
        for (String candidate : candidates) {
            String normalized = AccountPurgeFileTargets.normalizeDeletable(candidate);
            if (normalized == null) {
                if (candidate != null && !candidate.isBlank()) {
                    rejected++;
                }
                continue;
            }
            deletable.add(normalized);
        }
        if (rejected > 0) {
            // 경로 자체는 남기지 않는다. 개수만으로 충분히 추적할 수 있다.
            log.info("Skipped non-managed file references while planning purge: userId={}, count={}",
                    userId, rejected);
        }

        for (String targetValue : deletable) {
            accountPurgeMapper.insertTask(AccountPurgeTask.fileDelete(purgeJobId, targetValue));
        }
        return deletable.size();
    }

    /**
     * 서버 배치만으로 연결 해제를 시도할 수 있는 provider 만 task 로 남긴다.
     * 나머지 provider 는 우리 DB 의 social_accounts 행만 지운다.
     *
     * <p>방금 그 provider 로 본인 인증을 하고 곧바로 새로 가입할 참이면
     * 그 provider 의 연결까지 끊으면 안 되므로 task 를 만들지 않는다.
     *
     * @return 만든 task 수
     */
    public int recordSocialUnlinkTasks(Long purgeJobId, Long userId, AccountPurgeOptions options) {
        List<SocialAccount> accounts = socialAccountMapper.findAllByUserId(userId);
        if (accounts == null || accounts.isEmpty()) {
            return 0;
        }

        int created = 0;
        for (SocialAccount account : accounts) {
            if (account == null || account.getProvider() != UNLINKABLE_PROVIDER) {
                continue;
            }
            if (options.suppressesUnlinkFor(account.getProvider())) {
                log.info("Social unlink task skipped for the provider used to re-authenticate:"
                        + " userId={}, provider={}", userId, account.getProvider());
                continue;
            }
            String providerUserId = account.getProviderUserId() == null
                    ? null : account.getProviderUserId().strip();
            if (providerUserId == null || providerUserId.isEmpty()) {
                // 식별값이 없으면 나중에 실행할 수 없는 task 가 되므로 만들지 않는다.
                log.warn("Social unlink task skipped for a blank provider user id: userId={}, provider={}",
                        userId, account.getProvider());
                continue;
            }
            accountPurgeMapper.insertTask(AccountPurgeTask.socialUnlink(
                    purgeJobId, account.getProvider(), providerUserId));
            created++;
        }
        return created;
    }

    public void deleteRecoveryTokens(Long userId) {
        accountRecoveryTokenMapper.deleteAllByUserId(userId);
    }

    /** 연결 해제 대상을 {@link #recordSocialUnlinkTasks}로 옮긴 뒤에 부른다. */
    public void deleteSocialAccounts(Long userId) {
        socialAccountMapper.deleteAllByUserId(userId);
    }

    /** 회원 행을 익명화한다. WHERE 가 파기 대상 조건을 다시 확인하므로 0 이면 예외로 중단한다. */
    public void anonymize(Long userId, LocalDateTime currentTime) {
        int finalized = userMapper.finalizeWithdrawal(
                userId,
                accountAnonymizationService.anonymizedEmail(userId),
                accountAnonymizationService.anonymizedNickname(),
                UserStatus.DEACTIVATED,
                currentTime,
                currentTime);
        if (finalized != 1) {
            throw new IllegalStateException("최종 탈퇴 처리를 완료하지 못했습니다. userId=" + userId);
        }
    }

    /** DB 파기를 마친 job 의 상태를 기록한다. 후처리 task 가 없으면 여기서 끝난다. */
    public AccountPurgeJobStatus finishDatabasePurge(Long purgeJobId, int taskCount, LocalDateTime currentTime) {
        if (taskCount == 0) {
            accountPurgeMapper.markJobCompleted(purgeJobId, currentTime, currentTime);
            return AccountPurgeJobStatus.COMPLETED;
        }
        accountPurgeMapper.markJobDbDone(purgeJobId, currentTime);
        return AccountPurgeJobStatus.DB_DONE;
    }

    /** 잠근 회원에게서 후처리에 필요한 값. 익명화하면 사라지므로 먼저 받아 둔다. */
    public record Target(String profileImage) {}
}
