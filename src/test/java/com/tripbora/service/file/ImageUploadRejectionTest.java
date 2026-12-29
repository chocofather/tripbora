package com.tripbora.service.file;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 일반 이미지·여행정보 썸네일·프로필 사진은 앞머리 판별을 함께 쓰지만, 거절할 때의 예외 종류와 문구는 저마다 다르다.
 * 화면과 API 응답이 그 차이에 기대므로 여기에서 고정한다. (스티커와 편의시설 아이콘은 각자의 테스트에 있다)
 */
class ImageUploadRejectionTest {

    private static final byte[] GIF89 = {'G', 'I', 'F', '8', '9', 'a', 1, 0, 1, 0, 0, 0, 0, ';'};
    private static final byte[] GIF87 = {'G', 'I', 'F', '8', '7', 'a', 1, 0, 1, 0, 0, 0, 0, ';'};

    /** 형식을 말해 주는 앞머리에서 마지막 한 바이트가 모자란 파일. */
    private static final Map<String, byte[]> TRUNCATED = Map.of(
            "jpg", new byte[]{(byte) 0xff, (byte) 0xd8},
            "png", new byte[]{(byte) 0x89, 'P', 'N', 'G', 0x0d, 0x0a, 0x1a},
            "webp", new byte[]{'R', 'I', 'F', 'F', 4, 0, 0, 0, 'W', 'E', 'B'});

    @TempDir
    Path uploadRoot;

    @Test
    void generalImagesAreRejectedWithTheirOwnException() throws IOException {
        assertRejects(this::saveGeneral, UnsupportedImageFormatException.class,
                "JPG, PNG, WEBP 이미지 파일만 업로드할 수 있습니다.");
        assertThatThrownBy(() -> saveGeneral(unreadable()))
                .isExactlyInstanceOf(UnsupportedImageFormatException.class)
                .hasMessage("JPG, PNG, WEBP 이미지 파일만 업로드할 수 있습니다.")
                .hasNoCause();
        assertNothingStored();
    }

    @Test
    void travelInfoThumbnailsAreRejectedWithTheirOwnException() throws IOException {
        assertRejects(this::saveThumbnail, IllegalArgumentException.class,
                "실제 JPG, PNG 또는 WebP 이미지 파일만 업로드할 수 있습니다.");
        assertThatThrownBy(() -> saveThumbnail(unreadable()))
                .isExactlyInstanceOf(RuntimeException.class)
                .hasMessage("썸네일 파일을 확인할 수 없습니다.")
                .hasCauseInstanceOf(IOException.class);
        assertNothingStored();
    }

    @Test
    void profileImagesAreRejectedWithTheirOwnException() throws IOException {
        assertRejects(this::saveProfile, IllegalArgumentException.class,
                "실제 JPG, PNG 또는 WEBP 이미지 파일만 업로드할 수 있습니다.");
        assertThatThrownBy(() -> saveProfile(unreadable()))
                .isExactlyInstanceOf(IllegalArgumentException.class)
                .hasMessage("프로필 이미지 파일을 확인할 수 없습니다.")
                .hasCauseInstanceOf(IOException.class);
        assertNothingStored();
    }

    /** GIF 는 이름과 MIME 을 받는 형식으로 꾸며도, 앞머리가 덜 온 파일은 이름이 맞아도 거절한다. */
    private void assertRejects(Function<MultipartFile, String> save, Class<?> exception, String message) {
        for (byte[] gif : List.of(GIF89, GIF87)) {
            for (MultipartFile file : List.of(file("a.gif", "image/gif", gif), file("a.png", "image/png", gif),
                    file("a.jpg", "image/jpeg", gif), file("a.webp", "image/webp", gif))) {
                assertThatThrownBy(() -> save.apply(file)).as(file.getOriginalFilename())
                        .isExactlyInstanceOf(exception).hasMessage(message);
            }
        }
        TRUNCATED.forEach((extension, header) -> {
            String contentType = "image/" + ("jpg".equals(extension) ? "jpeg" : extension);
            assertThatThrownBy(() -> save.apply(file("a." + extension, contentType, header))).as(extension)
                    .isExactlyInstanceOf(exception).hasMessage(message);
        });
    }

    private void assertNothingStored() throws IOException {
        try (var files = Files.walk(uploadRoot)) {
            assertThat(files.filter(Files::isRegularFile)).isEmpty();
        }
    }

    private String saveGeneral(MultipartFile file) {
        return new FileUploadService(uploadRoot.toString()).saveFile(file, "editor");
    }

    private String saveThumbnail(MultipartFile file) {
        return new FileUploadService(uploadRoot.toString()).saveTravelInfoThumbnail(file);
    }

    private String saveProfile(MultipartFile file) {
        return new ProfileImageStorageService(uploadRoot.toString()).saveProfileImage(file);
    }

    private static MultipartFile unreadable() {
        return new InterruptedUpload("a.png", "image/png", new byte[32], 1, 0);
    }

    private static MultipartFile file(String originalName, String contentType, byte[] content) {
        return new MockMultipartFile("image", originalName, contentType, content);
    }
}
