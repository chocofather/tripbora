package com.tripbora.community.contract;

import com.tripbora.repository.bookmark.BookmarkMapper;
import com.tripbora.repository.comment.CommentLikeMapper;
import com.tripbora.repository.comment.DestinationCommentImageMapper;
import com.tripbora.repository.course.CourseCommentMapper;
import com.tripbora.repository.post.PostCommentMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 최종 탈퇴 파기에서 회원의 커뮤니티 활동을 정리하는 계약.
 *
 * <p>회원 행을 잠근 파기 트랜잭션에만 참여한다. 작성한 글과 댓글, 리뷰 사진과 동의 증명은
 * 공개 콘텐츠와 보존 기록이므로 삭제하지 않는다.
 */
@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class MemberCommunityCleanup {
    private final DestinationCommentImageMapper commentImageMapper;
    private final CommentLikeMapper commentLikeMapper;
    private final PostCommentMapper postCommentMapper;
    private final CourseCommentMapper courseCommentMapper;
    private final BookmarkMapper bookmarkMapper;

    /** 업로드 이용조건으로 등록한 사진까지 갤러리 활용을 철회한다. 회원이 직접 철회할 때와 대상이 다르다. */
    public void revokeReviewImages(Long userId) {
        commentImageMapper.revokeReviewImageConsents(userId);
    }

    /** 좋아요 행으로 대상 댓글을 찾으므로 저장된 좋아요 수를 먼저 줄이고 행을 지운다. */
    public void deletePersonalActivity(Long userId) {
        commentLikeMapper.decrementDestinationLikeCountsByUserId(userId);
        commentLikeMapper.deleteAllByUserId(userId);
        postCommentMapper.deleteAllLikesByUserId(userId);
        courseCommentMapper.deleteAllLikesByUserId(userId);
        bookmarkMapper.deleteAllByUserId(userId);
    }
}
