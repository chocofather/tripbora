package com.tripbora.operations.application;

import com.tripbora.community.contract.DestinationCommentFiles;
import com.tripbora.course.contract.DestinationCourseStops;
import com.tripbora.model.Destination;
import com.tripbora.model.DestinationImage;
import com.tripbora.repository.bookmark.BookmarkMapper;
import com.tripbora.repository.destination.DestinationMapper;
import com.tripbora.service.destination.DestinationBookmarkService;
import com.tripbora.service.destination.DestinationImageService;
import com.tripbora.service.destination.DestinationService;
import com.tripbora.service.file.FileUploadService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.aop.support.AopUtils;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** DB 연결 없이 Spring 트랜잭션 프록시와 실제 파일 정리 콜백의 실행 시점을 확인한다. */
class DestinationDeletionTransactionTest {
    @TempDir Path uploadRoot;
    private final DestinationMapper mapper = mock(DestinationMapper.class);
    private final BookmarkMapper bookmarkMapper = mock(BookmarkMapper.class);
    private final RecordingTransactionManager transactions = new RecordingTransactionManager();
    private final List<Long> bookmarkDeletes = new ArrayList<>();

    @Test
    void singleDeletionKeepsTheFileUntilTheTransactionCommits() throws IOException {
        Path file = managedImage(1);
        try (var context = context()) {
            var deletion = context.getBean(DestinationDeletionService.class);
            assertThat(AopUtils.isAopProxy(deletion)).isTrue();
            deletion.deleteById(1L);
        }
        assertThat(transactions.events).containsExactly("begin", "commit");
        assertThat(bookmarkDeletes).containsExactly(1L);
        assertThat(file).doesNotExist();
    }

    @Test
    void laterFailureRollsBackTheTransactionAndKeepsBothFiles() throws IOException {
        Path first = managedImage(1);
        Path second = managedImage(2);
        when(mapper.findById(anyLong())).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
            return new Destination();
        });
        doAnswer(invocation -> {
            assertThat(first).exists();
            assertThat(second).exists();
            throw new IllegalStateException("later destination failed");
        }).when(mapper).deleteById(2L);

        try (var context = context()) {
            var deletion = context.getBean(DestinationDeletionService.class);
            assertThat(AopUtils.isAopProxy(deletion)).isTrue();
            assertThatThrownBy(() -> deletion.deleteByIds(List.of(1L, 2L, 1L)))
                    .isInstanceOf(IllegalStateException.class).hasMessage("later destination failed");
        }
        assertThat(transactions.events).containsExactly("begin", "rollback");
        assertThat(bookmarkDeletes).containsExactly(1L, 2L);
        assertThat(first).exists();
        assertThat(second).exists();
    }

    private Path managedImage(int id) throws IOException {
        String filename = id + ".jpg";
        Path file = Files.createDirectories(uploadRoot.resolve("destinations")).resolve(filename);
        Files.writeString(file, "synthetic");
        var image = new DestinationImage();
        image.setImageUrl("/uploads/destinations/" + filename);
        when(mapper.findImagesByDestinationId((long) id)).thenReturn(List.of(image));
        transactions.files.add(file);
        return file;
    }

    private AnnotationConfigApplicationContext context() {
        when(bookmarkMapper.deleteByTarget(eq("DESTINATION"), anyLong())).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
            assertThat(transactions.events).containsExactly("begin");
            bookmarkDeletes.add(invocation.getArgument(1));
            return 1;
        });
        var images = new DestinationImageService(mapper, new FileUploadService(uploadRoot.toString()));
        var catalog = new DestinationService(mapper, images, null, null, null, null, null, null, null);
        var context = new AnnotationConfigApplicationContext();
        context.register(TransactionConfiguration.class);
        context.registerBean("transactionManager", RecordingTransactionManager.class, () -> transactions);
        context.registerBean(DestinationDeletionService.class, () -> new DestinationDeletionService(
                catalog, new DestinationBookmarkService(bookmarkMapper), images,
                mock(DestinationCommentFiles.class), mock(DestinationCourseStops.class)));
        context.refresh();
        return context;
    }

    @Configuration(proxyBeanMethods = false)
    @EnableTransactionManagement
    static class TransactionConfiguration {
    }

    private static class RecordingTransactionManager extends AbstractPlatformTransactionManager {
        private final List<Path> files = new ArrayList<>();
        private final List<String> events = new ArrayList<>();

        @Override protected Object doGetTransaction() { return new Object(); }

        @Override protected void doBegin(Object transaction, TransactionDefinition definition) {
            assertThat(definition.getPropagationBehavior()).isEqualTo(TransactionDefinition.PROPAGATION_REQUIRED);
            events.add("begin");
        }

        @Override protected void doCommit(DefaultTransactionStatus status) {
            files.forEach(file -> assertThat(file).exists());
            events.add("commit");
        }

        @Override protected void doRollback(DefaultTransactionStatus status) {
            files.forEach(file -> assertThat(file).exists());
            events.add("rollback");
        }
    }
}
