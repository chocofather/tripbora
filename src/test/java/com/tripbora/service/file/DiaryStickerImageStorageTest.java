package com.tripbora.service.file;

import com.tripbora.model.DiaryStickerType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DiaryStickerImageStorageTest {

    private static final byte[] VALID_WEBP = java.util.Base64.getDecoder().decode(
            "UklGRiIAAABXRUJQVlA4IBYAAAAwAQCdASoBAAEAAUAmJaQAA3AA/v89");

    @Test
    void pngStickerIsStoredUnderTheUploadDirectoryForItsType(@TempDir Path uploadRoot)
            throws Exception {
        byte[] png = java.util.Base64.getDecoder().decode(
                "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=");
        DiaryStickerImageStorage service = new DiaryStickerImageStorage(uploadRoot.toString());

        String url = service.saveDiaryStickerImage(new MockMultipartFile(
                "image", "star.png", "image/png", png), DiaryStickerType.NORMAL);

        assertThat(url).startsWith("/uploads/diary-stickers/normal/").endsWith(".png");
        assertThat(uploadRoot.resolve(url.substring("/uploads/".length()))).isRegularFile();
    }

    @Test
    void anImageSignatureWithoutDecodableImageDataIsRejected(@TempDir Path uploadRoot) {
        DiaryStickerImageStorage service = new DiaryStickerImageStorage(uploadRoot.toString());
        byte[] headerOnly = new byte[]{(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10};

        assertThatThrownBy(() -> service.saveDiaryStickerImage(new MockMultipartFile(
                "image", "broken.png", "image/png", headerOnly), DiaryStickerType.NORMAL))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("실제 PNG 또는 WebP");
        assertThat(Files.exists(uploadRoot.resolve("diary-stickers"))).isFalse();
    }

    @Test
    void jpegStickerIsRejectedEvenWhenItsMimeAndExtensionMatch(@TempDir Path uploadRoot) {
        DiaryStickerImageStorage service = new DiaryStickerImageStorage(uploadRoot.toString());
        byte[] jpeg = new byte[]{(byte) 0xff, (byte) 0xd8, (byte) 0xff, (byte) 0xd9};

        assertThatThrownBy(() -> service.saveDiaryStickerImage(new MockMultipartFile(
                "image", "photo.jpg", "image/jpeg", jpeg), DiaryStickerType.NORMAL))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("PNG 또는 WebP");
    }

    @Test
    void structurallyValidWebpStickerIsStored(@TempDir Path uploadRoot) throws Exception {
        DiaryStickerImageStorage service = new DiaryStickerImageStorage(uploadRoot.toString());

        String url = service.saveDiaryStickerImage(new MockMultipartFile(
                "image", "tape.webp", "image/webp", VALID_WEBP),
                DiaryStickerType.MASKING_TAPE);

        assertThat(url).startsWith("/uploads/diary-stickers/masking-tape/").endsWith(".webp");
        assertThat(uploadRoot.resolve(url.substring("/uploads/".length()))).isRegularFile();
    }

    @Test
    void webpContainerWithoutDecodableFrameIsRejected(@TempDir Path uploadRoot) {
        DiaryStickerImageStorage service = new DiaryStickerImageStorage(uploadRoot.toString());
        byte[] headerOnly = java.util.Base64.getDecoder().decode(
                "UklGRhYAAABXRUJQVlA4WAoAAAAAAAAAAAAAAAAA");

        assertThatThrownBy(() -> service.saveDiaryStickerImage(new MockMultipartFile(
                "image", "broken.webp", "image/webp", headerOnly),
                DiaryStickerType.NORMAL))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("실제 PNG 또는 WebP");
        assertThat(Files.exists(uploadRoot.resolve("diary-stickers"))).isFalse();
    }

    /** 올린 바이트를 그대로 두고 이름만 서버가 정한다. */
    @Test
    void theUploadedBytesAreKeptUnderAServerMadeName(@TempDir Path uploadRoot) throws Exception {
        DiaryStickerImageStorage service = new DiaryStickerImageStorage(uploadRoot.toString());

        String url = service.saveDiaryStickerImage(file("STAR.PNG", "IMAGE/PNG", PNG), DiaryStickerType.NORMAL);

        assertThat(url).matches("^/uploads/diary-stickers/normal/[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}\\.png$");
        assertThat(uploadRoot.resolve(url.substring("/uploads/".length()))).hasBinaryContent(PNG);
    }

    /** 거절은 모두 일반 IllegalArgumentException 이다. 문구가 관리자 화면에 그대로 나온다. */
    @Test
    void everyRejectionKeepsItsOwnMessage(@TempDir Path uploadRoot) {
        DiaryStickerImageStorage service = new DiaryStickerImageStorage(uploadRoot.toString());
        byte[] gif = {'G', 'I', 'F', '8', '9', 'a', 1, 0, 1, 0, 0, 0, 0, ';'};

        assertRejected(service, file("a.png", "image/png", PNG), null, "스티커 유형을 선택해 주세요.");
        assertRejected(service, null, DiaryStickerType.NORMAL, "PNG 또는 WebP 이미지를 선택해 주세요.");
        assertRejected(service, file("a.png", "image/png", new byte[0]), DiaryStickerType.NORMAL,
                "PNG 또는 WebP 이미지를 선택해 주세요.");
        assertRejected(service, file("a.png", "image/png", new byte[5 * 1024 * 1024 + 1]), DiaryStickerType.NORMAL,
                "스티커 이미지는 5MB 이하만 업로드할 수 있습니다.");
        for (String name : new String[]{"", "../a.png", "a/b.png", "a\\b.png", "a..png"}) {
            assertRejected(service, file(name, "image/png", PNG), DiaryStickerType.NORMAL, "올바르지 않은 스티커 파일명입니다.");
        }
        for (String name : new String[]{"a", ".png", "a."}) {
            assertRejected(service, file(name, "image/png", PNG), DiaryStickerType.NORMAL,
                    "PNG 또는 WebP 이미지만 업로드할 수 있습니다.");
        }
        for (String[] mismatch : new String[][]{{"a.webp", "image/png"}, {"a.png", "image/webp"}, {"a.jpg", "image/jpeg"}}) {
            assertRejected(service, file(mismatch[0], mismatch[1], PNG), DiaryStickerType.NORMAL,
                    "파일 확장자, MIME 형식과 실제 이미지 형식이 일치하지 않습니다.");
        }
        assertRejected(service, file("a.gif", "image/gif", gif), DiaryStickerType.NORMAL,
                "실제 PNG 또는 WebP 이미지 파일만 업로드할 수 있습니다.");
        assertRejected(service, file("a.png", "image/png", gif), DiaryStickerType.NORMAL,
                "실제 PNG 또는 WebP 이미지 파일만 업로드할 수 있습니다.");
        assertThat(Files.exists(uploadRoot.resolve("diary-stickers"))).isFalse();
    }

    @Test
    void anUploadThatCannotBeReadIsAServerError(@TempDir Path uploadRoot) {
        DiaryStickerImageStorage service = new DiaryStickerImageStorage(uploadRoot.toString());

        assertThatThrownBy(() -> service.saveDiaryStickerImage(
                new InterruptedUpload("a.png", "image/png", PNG, 1, 0), DiaryStickerType.NORMAL))
                .isExactlyInstanceOf(RuntimeException.class)
                .hasMessage("스티커 이미지를 확인할 수 없습니다.")
                .hasCauseInstanceOf(java.io.IOException.class);
    }

    /** 판별과 해독을 마친 뒤 저장하다 끊기면, 쓰다 만 파일을 남기지 않는다. */
    @Test
    void aBrokenSaveLeavesNoPartialFile(@TempDir Path uploadRoot) throws Exception {
        DiaryStickerImageStorage service = new DiaryStickerImageStorage(uploadRoot.toString());
        InterruptedUpload upload = new InterruptedUpload("a.png", "image/png", PNG, 3, 20);

        assertThatThrownBy(() -> service.saveDiaryStickerImage(upload, DiaryStickerType.NORMAL))
                .isExactlyInstanceOf(RuntimeException.class)
                .hasMessage("스티커 이미지 저장에 실패했습니다.")
                .hasCauseInstanceOf(java.io.IOException.class);
        assertThat(upload.reads()).isEqualTo(3);
        assertThat(uploadRoot.resolve("diary-stickers/normal")).isEmptyDirectory();
    }

    /** 되돌리기는 이 저장소가 만든 스티커만 지운다. 기본 제공 스티커와 다른 폴더의 주소는 건드리지 않는다. */
    @Test
    void deleteTouchesOnlyStickersThisStorageMade(@TempDir Path uploadRoot) throws Exception {
        DiaryStickerImageStorage service = new DiaryStickerImageStorage(uploadRoot.toString());
        String url = service.saveDiaryStickerImage(file("a.png", "image/png", PNG), DiaryStickerType.MASKING_TAPE);
        Path stored = uploadRoot.resolve(url.substring("/uploads/".length()));
        Path outside = Files.write(uploadRoot.resolve("a-1.png"), PNG);

        for (String other : new String[]{null, "", "/images/diary/stickers/normal/a-1.png", "/uploads/editor/a-1.png",
                "/uploads/diary-stickers/a-1.png", "/uploads/diary-stickers/other/a-1.png",
                "/uploads/diary-stickers/normal/../../a-1.png", "/uploads/diary-stickers/normal/a-1.jpg"}) {
            assertThat(service.deleteDiaryStickerImage(other)).as(other).isFalse();
        }
        assertThat(outside).isRegularFile();
        assertThat(stored).isRegularFile();

        assertThat(service.deleteDiaryStickerImage(url)).isTrue();
        assertThat(stored).doesNotExist();
        assertThat(service.deleteDiaryStickerImage(url)).isFalse();
    }

    private static final byte[] PNG = java.util.Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=");

    private static MockMultipartFile file(String name, String contentType, byte[] content) {
        return new MockMultipartFile("image", name, contentType, content);
    }

    private static void assertRejected(DiaryStickerImageStorage service, MockMultipartFile file,
                                       DiaryStickerType type, String message) {
        assertThatThrownBy(() -> service.saveDiaryStickerImage(file, type)).as(message)
                .isExactlyInstanceOf(IllegalArgumentException.class)
                .hasMessage(message);
    }
}
