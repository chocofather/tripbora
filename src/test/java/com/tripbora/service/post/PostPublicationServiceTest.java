package com.tripbora.service.post;

import com.tripbora.model.UserPost;
import com.tripbora.service.file.FileUploadService;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.*;

class PostPublicationServiceTest {
    private final PostService posts = mock(PostService.class);
    private final FileUploadService files = mock(FileUploadService.class);
    private final PostPublicationService publication = new PostPublicationService(posts, files);
    private final UserPost post = new UserPost();
    private final MockMultipartFile photo = new MockMultipartFile("images", new byte[]{1});
    private static final String SAVED = "/uploads/posts/photo.jpg";

    @Test
    void cleanupRunsOnRollbackAfterPostSaveFails() {
        when(files.saveFile(photo, "posts")).thenReturn(SAVED);
        when(posts.createPost(same(post), anyList())).thenThrow(new IllegalStateException("insert failed"));
        TransactionSynchronizationManager.initSynchronization();
        try {
            assertThatThrownBy(() -> publication.publish(post, List.of(photo)))
                    .isInstanceOf(IllegalStateException.class);
            verify(files, never()).deleteSavedFile(SAVED, "posts");
            TransactionSynchronizationManager.getSynchronizations().forEach(callback ->
                    callback.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));
            verify(files).deleteSavedFile(SAVED, "posts");
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void commitKeepsLinkedFile() {
        when(files.saveFile(photo, "posts")).thenReturn(SAVED);
        when(posts.createPost(same(post), anyList())).thenReturn(7L);
        TransactionSynchronizationManager.initSynchronization();
        try {
            publication.publish(post, List.of(photo));
            TransactionSynchronizationManager.getSynchronizations().forEach(callback ->
                    callback.afterCompletion(TransactionSynchronization.STATUS_COMMITTED));
            verify(files, never()).deleteSavedFile(SAVED, "posts");
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }
}
