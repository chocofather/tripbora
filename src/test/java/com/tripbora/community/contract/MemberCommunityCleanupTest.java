package com.tripbora.community.contract;

import com.tripbora.repository.bookmark.BookmarkMapper;
import com.tripbora.repository.comment.CommentLikeMapper;
import com.tripbora.repository.comment.DestinationCommentImageMapper;
import com.tripbora.repository.course.CourseCommentMapper;
import com.tripbora.repository.post.PostCommentMapper;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.TransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;

import javax.sql.DataSource;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;

class MemberCommunityCleanupTest {
    private static final Long USER_ID = 7L;
    private final DestinationCommentImageMapper images = mock(DestinationCommentImageMapper.class);
    private final CommentLikeMapper likes = mock(CommentLikeMapper.class);
    private final PostCommentMapper postComments = mock(PostCommentMapper.class);
    private final CourseCommentMapper courseComments = mock(CourseCommentMapper.class);
    private final BookmarkMapper bookmarks = mock(BookmarkMapper.class);
    private final MemberCommunityCleanup cleanup =
            new MemberCommunityCleanup(images, likes, postComments, courseComments, bookmarks);

    /** 좋아요 행을 먼저 지우면 줄일 댓글을 찾을 수 없다. */
    @Test
    void likeCountsAreReducedBeforeTheLikeRowsAreDeleted() {
        cleanup.deletePersonalActivity(USER_ID);

        var order = inOrder(likes, postComments, courseComments, bookmarks);
        order.verify(likes).decrementDestinationLikeCountsByUserId(USER_ID);
        order.verify(likes).deleteAllByUserId(USER_ID);
        order.verify(postComments).deleteAllLikesByUserId(USER_ID);
        order.verify(courseComments).deleteAllLikesByUserId(USER_ID);
        order.verify(bookmarks).deleteAllByUserId(USER_ID);
        order.verifyNoMoreInteractions();
        verifyNoInteractions(images);
    }

    /** 회원이 직접 철회할 때 쓰는 SQL은 업로드 이용조건 사진을 남기므로 파기에 쓰지 않는다. */
    @Test
    void finalWithdrawalUsesItsOwnRevocationStatement() {
        cleanup.revokeReviewImages(USER_ID);

        verify(images).revokeReviewImageConsents(USER_ID);
        verifyNoMoreInteractions(images);
    }

    /** 회원 행을 잠근 파기 트랜잭션 없이는 어떤 정리도 시작하지 않는다. */
    @Test
    void nothingRunsOutsideTheCallersTransaction() {
        var dataSource = mock(DataSource.class);
        var factory = new ProxyFactory(cleanup);
        factory.addAdvice(new TransactionInterceptor(
                (TransactionManager) new DataSourceTransactionManager(dataSource),
                new AnnotationTransactionAttributeSource()));
        var proxy = (MemberCommunityCleanup) factory.getProxy();

        assertThatThrownBy(() -> proxy.revokeReviewImages(USER_ID))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(() -> proxy.deletePersonalActivity(USER_ID))
                .isInstanceOf(IllegalTransactionStateException.class);
        verifyNoInteractions(images, likes, postComments, courseComments, bookmarks, dataSource);
    }
}
