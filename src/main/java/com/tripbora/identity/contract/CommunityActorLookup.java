package com.tripbora.identity.contract;

import com.tripbora.model.UserRole;
import com.tripbora.model.UserStatus;
import com.tripbora.repository.user.UserMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** 커뮤니티와 일기에서 사용하는 회원의 접근 판정 및 표시용 조회 계약. */
@Service
@RequiredArgsConstructor
public class CommunityActorLookup {
    private final UserMapper users;

    /** 호출자가 정한 검사 시점과 조회 횟수를 유지하도록 현재 계정 행을 한 번 읽는다. */
    public Access findAccess(Long userId) {
        var user = users.findById(userId);
        return user == null ? null : new Access(user.getUserRole(), user.getStatus());
    }

    /** 표지 등록과 신고 상세에 필요한 식별자와 닉네임을 기존 계정 행에서 읽는다. */
    public DisplayMember findDisplayMember(Long userId) {
        var user = users.findById(userId);
        return user == null ? null : new DisplayMember(user.getId(), user.getNickname());
    }

    public CommentAuthor findCommentAuthor(Long userId) {
        var user = users.findById(userId);
        return user == null ? null : new CommentAuthor(
                user.getId(), user.getNickname(), user.getProfileImage(), user.getUserRole(), user.getStatus());
    }

    public record Access(UserRole role, UserStatus status) {}

    public record DisplayMember(Long id, String nickname) {}

    public record CommentAuthor(Long id, String nickname, String profileImage, UserRole role, UserStatus status) {}
}
