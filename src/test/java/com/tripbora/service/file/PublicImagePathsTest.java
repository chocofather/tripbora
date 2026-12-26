package com.tripbora.service.file;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/** API 응답이 내보내도 되는 이미지 경로와 개인 사진의 경계를 확인한다. */
class PublicImagePathsTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "/images/default.png", "/thumbnails/destinations/7.jpg",
            "/uploads/events/posters/a.jpg", "/uploads/destinations/a.jpg", "/uploads/travel-info/content/a.webp",
            "/uploads/posts/a.jpg", "/uploads/editor/a.jpg", "/uploads/comments/a.jpg",
            "/uploads/post-comments/a.jpg", "/uploads/course-comments/a.jpg", "/uploads/course/cover/a.jpg",
            "/uploads/profiles/a.jpg", "/uploads/diary-stickers/normal/a.png", "/uploads/icons/amenities/a.svg"
    })
    void publicImagesMayBeShown(String path) {
        assertThat(PublicImagePaths.isPublic(path)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "/uploads/diary-covers/a.jpg", "/uploads/diary-pages/a.jpg", "/uploads/diary-cover-elements/a.jpg",
            "/uploads/diary-cover-designs/a.jpg", "/uploads/course/content/a.jpg", "/uploads/course/a.jpg",
            "/uploads/travel-plan-chat/a.jpg", "/uploads/a.jpg", "/uploads/events", "/uploads/events-private/a.jpg",
            "/uploads/Events/a.jpg", "/thumbnails/a.jpg", "/diaries/7/photos/1", "images/default.png", "/css/a.css", ""
    })
    void otherPathsStayPrivate(String path) {
        assertThat(PublicImagePaths.isPublic(path)).isFalse();
    }
}
