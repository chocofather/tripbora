package com.tripbora.service.comment;

import com.tripbora.model.Destination;
import com.tripbora.model.DestinationComment;
import com.tripbora.repository.comment.DestinationCommentMapper;
import com.tripbora.repository.destination.DestinationMapper;
import com.tripbora.service.destination.DestinationAccessService;
import com.tripbora.service.destination.DestinationNotFoundException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DestinationCommentVisibilityTest {
    @Mock private DestinationMapper destinationMapper;
    @Mock private DestinationCommentMapper commentMapper;
    private DestinationCommentService service;

    @BeforeEach
    void setUp() {
        service = new DestinationCommentService(
                new DestinationAccessService(destinationMapper), commentMapper, null, null, null, null, null);
    }

    @Test
    void hiddenDestinationIsNotAccessibleToAnonymous() {
        givenDestination(false);
        assertThatThrownBy(() -> service.requireDestinationAccessible(10L, false))
                .isInstanceOf(DestinationNotFoundException.class);
        verifyNoInteractions(commentMapper);
    }

    @Test
    void hiddenDestinationIsNotAccessibleToOrdinaryUser() {
        givenDestination(false);
        assertThatThrownBy(() -> service.requireDestinationAccessible(10L, false))
                .isInstanceOf(DestinationNotFoundException.class);
        verifyNoInteractions(commentMapper);
    }

    @Test
    void administratorCanReadHiddenDestinationComments() {
        givenDestination(false);
        assertThatCode(() -> service.requireDestinationAccessible(10L, true)).doesNotThrowAnyException();
    }

    @Test
    void publicDestinationRemainsAccessibleToAnonymous() {
        givenDestination(true);
        assertThatCode(() -> service.requireDestinationAccessible(10L, false)).doesNotThrowAnyException();
    }

    @Test
    void missingDestinationIsNotAccessible() {
        assertThatThrownBy(() -> service.requireDestinationAccessible(10L, false))
                .isInstanceOf(DestinationNotFoundException.class);
    }

    @Test
    void translationChecksTheActualCommentDestination() {
        DestinationComment comment = new DestinationComment();
        comment.setDestinationId(10L);
        when(commentMapper.findById(35L)).thenReturn(comment);
        givenDestination(false);
        assertThatThrownBy(() -> service.requireCommentDestinationAccessible(35L, false))
                .isInstanceOf(DestinationNotFoundException.class);
        var order = inOrder(commentMapper, destinationMapper);
        order.verify(commentMapper).findById(35L);
        order.verify(destinationMapper).findById(10L);
        verifyNoMoreInteractions(commentMapper, destinationMapper);
    }

    private void givenDestination(boolean publicVisible) {
        Destination destination = new Destination();
        destination.setPublicVisible(publicVisible);
        when(destinationMapper.findById(10L)).thenReturn(destination);
    }

}
