package com.tripbora.service.user;

import com.tripbora.identity.contract.AccountPurger;
import com.tripbora.model.AccountPurgeJobStatus;
import com.tripbora.repository.user.UserMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AccountPurgeBatchServiceTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 9, 11, 3, 0);

    @Mock private UserMapper userMapper;
    @Mock private AccountPurger accountPurger;

    private AccountPurgeBatchService service;

    @BeforeEach
    void setUp() {
        service = new AccountPurgeBatchService(userMapper, accountPurger);
    }

    /** 전체 대상을 한 번에 읽지 않는다. */
    @Test
    void theBatchAsksForAtMostOnePageOfDueAccounts() {
        when(userMapper.findDueWithdrawalUserIds(NOW, AccountPurgeBatchService.BATCH_SIZE))
                .thenReturn(List.of());

        service.purgeDueAccounts(NOW);

        verify(userMapper).findDueWithdrawalUserIds(NOW, 100);
    }

    @Test
    void everyDueAccountIsPurgedInItsOwnCall() {
        when(userMapper.findDueWithdrawalUserIds(eq(NOW), org.mockito.ArgumentMatchers.anyInt()))
                .thenReturn(List.of(1L, 2L, 3L));
        when(accountPurger.purgeOne(org.mockito.ArgumentMatchers.anyLong(), eq(NOW)))
                .thenReturn(purged());

        assertThat(service.purgeDueAccounts(NOW)).isEqualTo(3);

        verify(accountPurger).purgeOne(1L, NOW);
        verify(accountPurger).purgeOne(2L, NOW);
        verify(accountPurger).purgeOne(3L, NOW);
    }

    /** 한 회원의 실패가 다음 회원 처리를 멈추면 안 된다. */
    @Test
    void oneFailingAccountDoesNotStopTheRest() {
        when(userMapper.findDueWithdrawalUserIds(eq(NOW), org.mockito.ArgumentMatchers.anyInt()))
                .thenReturn(List.of(1L, 2L, 3L));
        when(accountPurger.purgeOne(1L, NOW)).thenReturn(purged());
        when(accountPurger.purgeOne(2L, NOW))
                .thenThrow(new IllegalStateException("boom"));
        when(accountPurger.purgeOne(3L, NOW)).thenReturn(purged());

        assertThat(service.purgeDueAccounts(NOW)).isEqualTo(2);

        verify(accountPurger).purgeOne(3L, NOW);
    }

    /** 복구된 회원은 no-op 으로 돌아오고 파기 건수에 들어가지 않는다. */
    @Test
    void skippedAccountsAreNotCountedAsPurged() {
        when(userMapper.findDueWithdrawalUserIds(eq(NOW), org.mockito.ArgumentMatchers.anyInt()))
                .thenReturn(List.of(1L, 2L));
        when(accountPurger.purgeOne(1L, NOW))
                .thenReturn(AccountPurger.PurgeOutcome.skipped());
        when(accountPurger.purgeOne(2L, NOW)).thenReturn(purged());

        assertThat(service.purgeDueAccounts(NOW)).isEqualTo(1);
    }

    @Test
    void anEmptyDueListDoesNoWork() {
        when(userMapper.findDueWithdrawalUserIds(eq(NOW), org.mockito.ArgumentMatchers.anyInt()))
                .thenReturn(List.of());

        assertThat(service.purgeDueAccounts(NOW)).isZero();

        org.mockito.Mockito.verifyNoInteractions(accountPurger);
    }

    /** 배치 자체는 트랜잭션을 열지 않는다. 경계는 회원별 purgeOne 이 갖는다. */
    @Test
    void theBatchLoopIsNotTransactional() throws Exception {
        assertThat(AccountPurgeBatchService.class.getAnnotation(
                org.springframework.transaction.annotation.Transactional.class)).isNull();
        assertThat(AccountPurgeBatchService.class
                .getMethod("purgeDueAccounts", LocalDateTime.class)
                .getAnnotation(org.springframework.transaction.annotation.Transactional.class))
                .isNull();
    }

    private AccountPurger.PurgeOutcome purged() {
        return new AccountPurger.PurgeOutcome(
                true, 100L, 0, AccountPurgeJobStatus.COMPLETED);
    }
}
