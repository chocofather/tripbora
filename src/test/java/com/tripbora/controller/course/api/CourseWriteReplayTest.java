package com.tripbora.controller.course.api;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CourseWriteReplayTest {
    private final CourseWriteReplay replay = new CourseWriteReplay();
    private final MockHttpSession session = new MockHttpSession();
    private final CourseWriteReplay.Signature request = new CourseWriteReplay.Signature("POST", null, "hash");

    @Test
    void concurrentDuplicateIsRejectedWhileTheFirstRequestOwnsTheKey() throws Exception {
        var executor = Executors.newSingleThreadExecutor();
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        UUID key = UUID.randomUUID();
        try {
            var result = executor.submit(() -> replay.execute(session, 7L, key, request, () -> {
                entered.countDown();
                try {
                    if (!release.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("test latch timed out");
                } catch (InterruptedException error) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(error);
                }
                return 12L;
            }));
            assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
            assertThatThrownBy(() -> replay.execute(session, 7L, key, request, this::unexpected))
                    .isInstanceOfSatisfying(ResponseStatusException.class,
                            error -> assertThat(error.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
            release.countDown();
            assertThat(result.get(5, TimeUnit.SECONDS)).isEqualTo(12L);
            assertThat(replay.execute(session, 7L, key, request, this::unexpected)).isEqualTo(12L);
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void retentionDoesNotLeakResultsBetweenActorsOrEvictCommittedKeys() {
        UUID key = UUID.randomUUID();
        assertThat(replay.execute(session, 7L, key, request, () -> 1L)).isEqualTo(1L);
        assertThat(replay.execute(session, 9L, key, request, () -> 2L)).isEqualTo(2L);
        for (int i = 2; i < 128; i++) {
            replay.execute(session, 7L, UUID.randomUUID(), request, () -> 10L);
        }
        assertThatThrownBy(() -> replay.execute(session, 7L, UUID.randomUUID(), request, this::unexpected))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        error -> assertThat(error.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS));
        assertThat(replay.execute(session, 7L, key, request, this::unexpected)).isEqualTo(1L);
    }

    private Long unexpected() {
        throw new AssertionError("duplicate action should not execute");
    }
}
