package com.tripbora.controller.admin.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.tripbora.dto.AdminAppealDto;
import com.tripbora.dto.AdminUserDetailDto;
import com.tripbora.dto.AdminUserListItemDto;
import com.tripbora.model.AppealStatus;
import com.tripbora.model.SanctionStatus;
import com.tripbora.model.SanctionType;
import com.tripbora.model.UserRole;
import com.tripbora.model.UserSanction;
import com.tripbora.model.UserStatus;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/** 관리자 화면이 사용하는 데이터만 REST 응답에 포함한다. */
final class AdminMemberResponses {
    private AdminMemberResponses() {}

    record Page<T>(List<T> items, AdminListQuery.Paging paging) {}

    @JsonInclude(JsonInclude.Include.ALWAYS)
    record UserItem(String id, String displayName, String email, UserRole role, UserStatus status, Instant createdAt) {
        static UserItem from(AdminUserListItemDto user) {
            return new UserItem(idText(user.getId()), user.getDisplayName(), user.getUserEmail(),
                    user.getUserRole(), user.getStatus(), instant(user.getCreatedAt()));
        }
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    record UserDetail(UserItem user, String nickname, String fullName, String phone, LocalDate birthDate,
                      Instant updatedAt, Instant lastLogin, Instant deletedAt,
                      ActiveSanction activeSanction, List<Sanction> sanctionHistory) {
        static UserDetail from(AdminUserDetailDto user, UserSanction active, List<Sanction> history) {
            var summary = new UserItem(idText(user.getId()), user.getDisplayName(), user.getUserEmail(),
                    user.getUserRole(), user.getStatus(), instant(user.getCreatedAt()));
            return new UserDetail(summary, user.getNickname(), user.getFullName(), user.getUserPhone(),
                    user.getUserBirth(), instant(user.getUpdatedAt()), instant(user.getLastLogin()),
                    instant(user.getDeletedAt()), ActiveSanction.from(active), history);
        }
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Sanction(String id, SanctionType type, SanctionStatus status, String reason, LocalDateTime startsAt,
                    LocalDateTime expiresAt, LocalDateTime releasedAt) {
        static Sanction from(UserSanction sanction) {
            return new Sanction(idText(sanction.getId()), sanction.getType(), sanction.getStatus(),
                    sanction.getReason(), sanction.getStartsAt(), sanction.getExpiresAt(), sanction.getReleasedAt());
        }
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    record ActiveSanction(Sanction sanction, String createdBy, String adminNote) {
        static ActiveSanction from(UserSanction sanction) {
            return sanction == null ? null : new ActiveSanction(Sanction.from(sanction),
                    idText(sanction.getCreatedBy()), sanction.getAdminNote());
        }
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    record AppealItem(String id, AppealStatus status, String userId, String displayName,
                      SanctionType sanctionType, String content, LocalDateTime submittedAt) {
        static AppealItem from(AdminAppealDto appeal) {
            return new AppealItem(idText(appeal.getId()), appeal.getStatus(), idText(appeal.getUserId()),
                    appeal.getDisplayName(), appeal.getSanctionType(), appeal.getContent(), appeal.getSubmittedAt());
        }
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    record AppealDetail(AppealItem appeal, String nickname, String email, String sanctionId,
                        SanctionStatus sanctionStatus, String sanctionReason,
                        LocalDateTime sanctionStartsAt, LocalDateTime sanctionExpiresAt,
                        String adminReply, LocalDateTime handledAt, String handledAdminName) {
        static AppealDetail from(AdminAppealDto appeal) {
            return new AppealDetail(AppealItem.from(appeal), appeal.getNickname(), appeal.getUserEmail(),
                    idText(appeal.getSanctionId()), appeal.getSanctionStatus(), appeal.getSanctionReason(),
                    appeal.getSanctionStartsAt(), appeal.getSanctionExpiresAt(), appeal.getAdminReply(),
                    appeal.getHandledAt(), appeal.getHandledAdminName());
        }
    }

    private static String idText(Long id) {
        return id == null ? null : id.toString();
    }

    private static Instant instant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
