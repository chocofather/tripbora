package com.tripbora.identity.contract;

import com.tripbora.model.UserRole;
import com.tripbora.model.UserStatus;
import com.tripbora.repository.user.UserMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** 커뮤니티가 행위자의 현재 역할·계정 상태와 댓글 작성자 표시 정보를 읽는 계약. */
@Service
@RequiredArgsConstructor
public class CommunityActorLookup {
    private final UserMapper users;

    /** 호출자가 정한 검사 시점과 조회 횟수를 유지하도록 현재 계정 행을 한 번 읽는다. */
    public Access findAccess(Long userId) {
        var user = users.findById(userId);
        return user == null ? null : new Access(user.getUserRole(), user.getStatus());
    }

    public CommentAuthor findCommentAuthor(Long userId) {
        var user = users.findById(userId);
        return user == null ? null : new CommentAuthor(
                user.getId(), user.getNickname(), user.getProfileImage(), user.getUserRole(), user.getStatus());
    }

    public record Access(UserRole role, UserStatus status) {}

    public record CommentAuthor(Long id, String nickname, String profileImage, UserRole role, UserStatus status) {}
}
