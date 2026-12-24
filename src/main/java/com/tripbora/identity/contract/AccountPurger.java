package com.tripbora.identity.contract;

import com.tripbora.model.AccountPurgeJobStatus;
import com.tripbora.service.user.AccountPurgeOptions;

import java.time.LocalDateTime;

/**
 * 유예가 끝난 회원의 최종 파기를 요청하는 계약.
 *
 * <p>배치와 로그인 시점의 판정은 회원 도메인에 있지만, 파기 자체는 일기·커뮤니티까지 다루므로
 * 상위 모듈이 구현한다. 회원 도메인이 상위 모듈을 직접 참조하지 않게 하려고 인터페이스로 둔다.
 */
public interface AccountPurger {

    /**
     * 자동 배치가 쓰는 기본 파기. 회원 한 명을 한 트랜잭션에서 끝낸다.
     *
     * @return 파기를 수행했으면 결과, 대상이 아니면 {@link PurgeOutcome#skipped()}
     */
    PurgeOutcome purgeOne(Long userId, LocalDateTime currentTime);

    /**
     * @param options 파기 절차는 같고 provider 연결 해제 정책만 달라진다
     * @return 파기를 수행했으면 결과, 대상이 아니면 {@link PurgeOutcome#skipped()}
     */
    PurgeOutcome purgeOne(Long userId, LocalDateTime currentTime, AccountPurgeOptions options);

    /** 배치 로그에 쓰는 처리 결과. 민감한 값은 담지 않는다. */
    record PurgeOutcome(
            boolean purged,
            Long purgeJobId,
            int taskCount,
            AccountPurgeJobStatus jobStatus
    ) {
        public static PurgeOutcome skipped() {
            return new PurgeOutcome(false, null, 0, null);
        }
    }
}
