package com.tripbora.identity.contract;

import com.tripbora.model.AccountPurgeJobStatus;
import com.tripbora.model.User;
import com.tripbora.model.UserStatus;
import com.tripbora.repository.user.AccountPurgeMapper;
import com.tripbora.repository.user.AccountRecoveryTokenMapper;
import com.tripbora.repository.user.SocialAccountMapper;
import com.tripbora.repository.user.UserMapper;
import com.tripbora.service.user.AccountAnonymizationService;
import com.tripbora.service.user.AccountPurgeOptions;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.TransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;

import javax.sql.DataSource;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/** 단계별 상세 동작은 AccountPurgeTransactionServiceTest가 확인하고, 여기서는 계약 자체의 약속만 본다. */
class MemberAccountPurgeTest {
    private static final Long USER_ID = 7L;
    private static final Long JOB_ID = 100L;
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 9, 11, 3, 0);

    private final UserMapper userMapper = mock(UserMapper.class);
    private final AccountPurgeMapper purgeMapper = mock(AccountPurgeMapper.class);
    private final AccountRecoveryTokenMapper tokenMapper = mock(AccountRecoveryTokenMapper.class);
    private final SocialAccountMapper socialMapper = mock(SocialAccountMapper.class);
    private final MemberAccountPurge purge = new MemberAccountPurge(
            userMapper, purgeMapper, new AccountAnonymizationService(), tokenMapper, socialMapper);

    @Test
    void theLockedTargetCarriesTheProfileImageAndAnIneligibleMemberIsNull() {
        var user = new User();
        user.setProfileImage("/uploads/profiles/p.jpg");
        when(userMapper.findPurgeTargetByIdForUpdate(USER_ID, NOW)).thenReturn(user, (User) null);

        assertThat(purge.lockTarget(USER_ID, NOW).profileImage()).isEqualTo("/uploads/profiles/p.jpg");
        assertThat(purge.lockTarget(USER_ID, NOW)).isNull();
    }

    /** 0행이면 호출한 트랜잭션이 되돌아가도록 반드시 예외로 알린다. */
    @Test
    void anonymizingAMemberThatIsNoLongerEligibleFails() {
        when(userMapper.finalizeWithdrawal(eq(USER_ID), any(), any(), eq(UserStatus.DEACTIVATED), eq(NOW), eq(NOW)))
                .thenReturn(1, 0);

        purge.anonymize(USER_ID, NOW);
        assertThatThrownBy(() -> purge.anonymize(USER_ID, NOW))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("최종 탈퇴 처리를 완료하지 못했습니다. userId=" + USER_ID);
    }

    @Test
    void theJobIsCompletedOnlyWhenNoFollowUpTaskRemains() {
        assertThat(purge.finishDatabasePurge(JOB_ID, 0, NOW)).isEqualTo(AccountPurgeJobStatus.COMPLETED);
        verify(purgeMapper).markJobCompleted(JOB_ID, NOW, NOW);
        verifyNoMoreInteractions(purgeMapper);

        assertThat(purge.finishDatabasePurge(JOB_ID, 1, NOW)).isEqualTo(AccountPurgeJobStatus.DB_DONE);
        verify(purgeMapper).markJobDbDone(JOB_ID, NOW);
        verifyNoMoreInteractions(purgeMapper);
    }

    /** 파기 트랜잭션 없이는 어느 단계도 시작하지 않는다. */
    @Test
    void nothingRunsOutsideTheCallersTransaction() {
        var dataSource = mock(DataSource.class);
        var factory = new ProxyFactory(purge);
        factory.addAdvice(new TransactionInterceptor(
                (TransactionManager) new DataSourceTransactionManager(dataSource),
                new AnnotationTransactionAttributeSource()));
        var proxy = (MemberAccountPurge) factory.getProxy();

        for (ThrowingCallable step : List.<ThrowingCallable>of(
                () -> proxy.lockTarget(USER_ID, NOW),
                () -> proxy.openJob(USER_ID),
                () -> proxy.recordFileDeleteTasks(JOB_ID, USER_ID, List.of("/uploads/profiles/p.jpg")),
                () -> proxy.recordSocialUnlinkTasks(JOB_ID, USER_ID, AccountPurgeOptions.scheduled()),
                () -> proxy.deleteRecoveryTokens(USER_ID),
                () -> proxy.deleteSocialAccounts(USER_ID),
                () -> proxy.anonymize(USER_ID, NOW),
                () -> proxy.finishDatabasePurge(JOB_ID, 0, NOW))) {
            assertThatThrownBy(step).isInstanceOf(IllegalTransactionStateException.class);
        }
        verifyNoInteractions(userMapper, purgeMapper, tokenMapper, socialMapper, dataSource);
    }
}
