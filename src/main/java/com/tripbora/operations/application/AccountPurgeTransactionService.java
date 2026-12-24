package com.tripbora.operations.application;

import com.tripbora.community.contract.MemberCommunityCleanup;
import com.tripbora.diary.contract.MemberDiaryCleanup;
import com.tripbora.identity.contract.AccountPurger;
import com.tripbora.identity.contract.MemberAccountPurge;
import com.tripbora.model.AccountPurgeJobStatus;
import com.tripbora.service.translation.GoogleTranslationDailyUsageService;
import com.tripbora.service.user.AccountPurgeOptions;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 회원 한 명의 최종 파기를 한 트랜잭션에서 끝낸다.
 *
 * <p>순서가 중요하다. DB row 를 지우고 나면 다시 알아낼 수 없는 파일 경로와 provider 식별값을
 * 먼저 account_purge_tasks 로 옮겨 두고, 그 다음에 개인 데이터를 지운다.
 * 중간에 어디서 실패하든 job/task 생성과 삭제가 함께 롤백되므로, 그 회원은 여전히
 * WITHDRAWAL_PENDING 으로 남아 다음 배치에서 다시 선택된다.
 *
 * <p>회원·커뮤니티·일기·번역 데이터는 각 도메인이 자기 SQL 로 정리하고, 이 서비스는 순서와
 * 트랜잭션만 책임진다. 위임한 명령은 이 트랜잭션 밖에서 실행되지 않는다.
 *
 * <p>파일 삭제와 provider unlink 는 여기서 실행하지 않는다. task 로 기록만 한다.
 */
@Service
@RequiredArgsConstructor
public class AccountPurgeTransactionService implements AccountPurger {

    private final MemberAccountPurge memberAccountPurge;
    private final MemberCommunityCleanup memberCommunityCleanup;
    private final MemberDiaryCleanup memberDiaryCleanup;
    private final GoogleTranslationDailyUsageService googleTranslationDailyUsageService;

    /**
     * {@inheritDoc}
     *
     * <p>같은 클래스 안에서 아래 메서드를 부르면 프록시를 지나지 않으므로
     * 트랜잭션 경계는 여기에도 선언해 둔다.
     */
    @Override
    @Transactional
    public PurgeOutcome purgeOne(Long userId, LocalDateTime currentTime) {
        return purgeOne(userId, currentTime, AccountPurgeOptions.scheduled());
    }

    @Override
    @Transactional
    public PurgeOutcome purgeOne(Long userId, LocalDateTime currentTime,
                                 AccountPurgeOptions options) {
        if (userId == null || currentTime == null) {
            return PurgeOutcome.skipped();
        }
        AccountPurgeOptions purgeOptions =
                options == null ? AccountPurgeOptions.scheduled() : options;

        MemberAccountPurge.Target target = memberAccountPurge.lockTarget(userId, currentTime);
        if (target == null) {
            return PurgeOutcome.skipped();
        }

        // 사진 관리도 같은 users 행을 먼저 잠그므로 심사·재동의와 최종 탈퇴가 직렬화된다.
        memberCommunityCleanup.revokeReviewImages(userId);

        Long purgeJobId = memberAccountPurge.openJob(userId);

        // 1) 지우기 전에 후처리에 필요한 값부터 옮겨 둔다.
        List<String> imageUrls = new ArrayList<>();
        imageUrls.add(target.profileImage());
        imageUrls.addAll(memberDiaryCleanup.findUploadedImageUrls(userId));
        int fileTasks = memberAccountPurge.recordFileDeleteTasks(purgeJobId, userId, imageUrls);
        int unlinkTasks = memberAccountPurge.recordSocialUnlinkTasks(purgeJobId, userId, purgeOptions);
        int taskCount = fileTasks + unlinkTasks;

        // 2) 개인 데이터 삭제. 공개 콘텐츠와 운영 기록은 건드리지 않는다.
        memberCommunityCleanup.deletePersonalActivity(userId);
        memberDiaryCleanup.deleteAll(userId);
        memberAccountPurge.deleteRecoveryTokens(userId);
        googleTranslationDailyUsageService.deleteMemberUsage(userId);
        memberAccountPurge.deleteSocialAccounts(userId);

        // 3) 회원 익명화. 그 사이 파기 대상이 아니게 됐으면 예외가 나 전체를 되돌린다.
        memberAccountPurge.anonymize(userId, currentTime);

        // 4) 후처리가 없으면 DB 처리만으로 끝이다.
        AccountPurgeJobStatus jobStatus =
                memberAccountPurge.finishDatabasePurge(purgeJobId, taskCount, currentTime);
        return new PurgeOutcome(true, purgeJobId, taskCount, jobStatus);
    }
}
