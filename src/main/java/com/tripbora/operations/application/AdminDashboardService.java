package com.tripbora.operations.application;

import com.tripbora.model.UserStatus;
import com.tripbora.service.comment.ReviewPhotoAdminService;
import com.tripbora.service.user.AdminAppealService;
import com.tripbora.service.user.AdminUserService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** 관리자 홈과 REST에서 같은 회원 및 대기열 집계 값을 제공한다. */
@Service
@RequiredArgsConstructor
public class AdminDashboardService {
    private final AdminUserService users;
    private final AdminAppealService appeals;
    private final ReviewPhotoAdminService reviewPhotos;

    public Summary summary() {
        return new Summary(users.countUsers(null, null), users.countUsers(null, UserStatus.ACTIVE),
                users.countUsers(null, UserStatus.RESTRICTED), appeals.countPendingAppeals(), reviewPhotos.countPending());
    }

    public record Summary(long totalUserCount, long activeUserCount, long restrictedUserCount,
                          long pendingAppealCount, long pendingReviewPhotoCount) {}
}
