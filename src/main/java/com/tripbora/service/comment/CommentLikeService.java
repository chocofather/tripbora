package com.tripbora.service.comment;

import com.tripbora.repository.comment.CommentLikeMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class CommentLikeService {
    private final CommentLikeMapper commentLikeMapper;
    private final DestinationCommentService destinationComments;

    // 댓글 좋아요 토글 처리
    @Transactional
    public boolean toggleLike(Long userId, Long commentId) {
        boolean alreadyLiked = commentLikeMapper.exists(userId, commentId);

        if (alreadyLiked) {
            // 다른 취소 요청이 이미 행을 삭제했다면 카운터도 이미 반영됐다.
            if (commentLikeMapper.delete(userId, commentId) == 1) {
                destinationComments.decrementLikeCount(commentId);
            }
            return false;
        } else {
            commentLikeMapper.insert(userId, commentId);
            destinationComments.incrementLikeCount(commentId);
            return true;
        }
    }

}
