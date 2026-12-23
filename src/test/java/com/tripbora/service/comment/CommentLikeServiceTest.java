package com.tripbora.service.comment;

import com.tripbora.repository.comment.CommentLikeMapper;
import com.tripbora.repository.comment.DestinationCommentMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CommentLikeServiceTest {
    private static final Long USER_ID = 7L;
    private static final Long COMMENT_ID = 35L;

    @Mock private CommentLikeMapper likes;
    @Mock private DestinationCommentMapper comments;
    @InjectMocks private DestinationCommentService destinationComments;
    private CommentLikeService service;

    @BeforeEach
    void setUp() {
        service = new CommentLikeService(likes, destinationComments);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void checksLikeThenChangesRowAndCounterInOrder(boolean alreadyLiked) {
        when(likes.exists(USER_ID, COMMENT_ID)).thenReturn(alreadyLiked);
        if (alreadyLiked) {
            when(likes.delete(USER_ID, COMMENT_ID)).thenReturn(1);
        }

        assertThat(service.toggleLike(USER_ID, COMMENT_ID)).isEqualTo(!alreadyLiked);

        verifyToggleOrder(alreadyLiked);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void propagatesCounterFailureAfterChangingLikeRow(boolean alreadyLiked) throws Exception {
        var failure = new DataAccessResourceFailureException("counter update failed");
        when(likes.exists(USER_ID, COMMENT_ID)).thenReturn(alreadyLiked);
        if (alreadyLiked) {
            when(likes.delete(USER_ID, COMMENT_ID)).thenReturn(1);
            doThrow(failure).when(comments).decrementCommentLikeCount(COMMENT_ID);
        } else {
            doThrow(failure).when(comments).incrementCommentLikeCount(COMMENT_ID);
        }

        assertThatThrownBy(() -> service.toggleLike(USER_ID, COMMENT_ID)).isSameAs(failure);
        verifyToggleOrder(alreadyLiked);
        var method = CommentLikeService.class.getMethod("toggleLike", Long.class, Long.class);
        var transaction = new AnnotationTransactionAttributeSource()
                .getTransactionAttribute(method, CommentLikeService.class);
        assertThat(transaction).isNotNull();
        assertThat(transaction.getPropagationBehavior()).isEqualTo(TransactionDefinition.PROPAGATION_REQUIRED);
        assertThat(transaction.getIsolationLevel()).isEqualTo(TransactionDefinition.ISOLATION_DEFAULT);
        assertThat(transaction.rollbackOn(failure)).isTrue();
    }

    @Test
    void doesNotUpdateCounterWhenLikeInsertFails() {
        var failure = new DataAccessResourceFailureException("like insert failed");
        doThrow(failure).when(likes).insert(USER_ID, COMMENT_ID);

        assertThatThrownBy(() -> service.toggleLike(USER_ID, COMMENT_ID)).isSameAs(failure);
        verifyNoInteractions(comments);
    }

    @Test
    void staleUnlikeReturnsUnlikedWithoutDecrementingAgain() {
        when(likes.exists(USER_ID, COMMENT_ID)).thenReturn(true);
        when(likes.delete(USER_ID, COMMENT_ID)).thenReturn(1, 0);

        assertThat(service.toggleLike(USER_ID, COMMENT_ID)).isFalse();
        assertThat(service.toggleLike(USER_ID, COMMENT_ID)).isFalse();

        var order = inOrder(likes, comments);
        order.verify(likes).exists(USER_ID, COMMENT_ID);
        order.verify(likes).delete(USER_ID, COMMENT_ID);
        order.verify(comments).decrementCommentLikeCount(COMMENT_ID);
        order.verify(likes).exists(USER_ID, COMMENT_ID);
        order.verify(likes).delete(USER_ID, COMMENT_ID);
        verifyNoMoreInteractions(likes, comments);
    }

    @Test
    void propagatesLikeDeleteFailureWithoutDecrementingCounter() {
        var failure = new DataAccessResourceFailureException("like delete failed");
        when(likes.exists(USER_ID, COMMENT_ID)).thenReturn(true);
        when(likes.delete(USER_ID, COMMENT_ID)).thenThrow(failure);

        assertThatThrownBy(() -> service.toggleLike(USER_ID, COMMENT_ID)).isSameAs(failure);
        verifyNoInteractions(comments);
    }

    private void verifyToggleOrder(boolean alreadyLiked) {
        var order = inOrder(likes, comments);
        order.verify(likes).exists(USER_ID, COMMENT_ID);
        if (alreadyLiked) {
            order.verify(likes).delete(USER_ID, COMMENT_ID);
            order.verify(comments).decrementCommentLikeCount(COMMENT_ID);
        } else {
            order.verify(likes).insert(USER_ID, COMMENT_ID);
            order.verify(comments).incrementCommentLikeCount(COMMENT_ID);
        }
        verifyNoMoreInteractions(likes, comments);
    }
}
