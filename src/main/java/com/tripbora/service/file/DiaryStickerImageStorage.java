package com.tripbora.service.file;

import com.tripbora.model.DiaryStickerType;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

import static com.tripbora.service.file.UploadPaths.ensureContained;

/** 관리자가 올리는 다이어리 스티커 이미지. 정적 리소스가 아닌 공용 업로드 저장소에 유형별로 보관한다. */
@Service
public class DiaryStickerImageStorage {

    private static final long DIARY_STICKER_MAX_SIZE = 5L * 1024 * 1024;
    private static final String DIARY_STICKER_DIRECTORY = "diary-stickers";
    private static final String DIARY_STICKER_URL_PREFIX = "/uploads/diary-stickers/";
    private static final Pattern MANAGED_DIARY_STICKER_PATH = Pattern.compile(
            "^(?:normal|masking-tape)/[0-9a-f-]+\\.(?:png|webp)$",
            Pattern.CASE_INSENSITIVE);

    private final String uploadDir;

    public DiaryStickerImageStorage(@Value("${custom.upload-path}") String uploadDir) {
        this.uploadDir = uploadDir;
    }

    /** @return 저장한 스티커의 웹 URL (예: /uploads/diary-stickers/normal/uuid.png) */
    public String saveDiaryStickerImage(MultipartFile file, DiaryStickerType type) {
        if (type == null) {
            throw new IllegalArgumentException("스티커 유형을 선택해 주세요.");
        }
        DiaryStickerImageFormat format = validateDiaryStickerImage(file);
        Path directory = createDiaryStickerDirectory(type.directoryName());
        String savedName = UUID.randomUUID() + "." + format.extension;
        Path destination = directory.resolve(savedName).normalize();
        ensureContained(directory, destination);
        try (InputStream input = file.getInputStream()) {
            Files.copy(input, destination);
        } catch (IOException exception) {
            UploadPaths.deleteQuietly(destination);
            throw new RuntimeException("스티커 이미지 저장에 실패했습니다.", exception);
        }
        return DIARY_STICKER_URL_PREFIX + type.directoryName() + "/" + savedName;
    }

    /** 등록 트랜잭션 실패 시 이번에 만든 파일만 되돌리는 용도다. 일반 숨김에서는 호출하지 않는다. */
    public boolean deleteDiaryStickerImage(String imageUrl) {
        if (imageUrl == null || !imageUrl.startsWith(DIARY_STICKER_URL_PREFIX)) {
            return false;
        }
        String relative = imageUrl.substring(DIARY_STICKER_URL_PREFIX.length());
        if (!MANAGED_DIARY_STICKER_PATH.matcher(relative).matches()) {
            return false;
        }
        Path root = Paths.get(uploadDir).toAbsolutePath().normalize();
        Path target = root.resolve(DIARY_STICKER_DIRECTORY).resolve(relative).normalize();
        ensureContained(root.resolve(DIARY_STICKER_DIRECTORY).normalize(), target);
        try {
            return Files.deleteIfExists(target);
        } catch (IOException exception) {
            throw new RuntimeException("스티커 이미지 정리에 실패했습니다.", exception);
        }
    }

    private DiaryStickerImageFormat validateDiaryStickerImage(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("PNG 또는 WebP 이미지를 선택해 주세요.");
        }
        if (file.getSize() > DIARY_STICKER_MAX_SIZE) {
            throw new IllegalArgumentException("스티커 이미지는 5MB 이하만 업로드할 수 있습니다.");
        }
        String originalName = file.getOriginalFilename();
        if (originalName == null || originalName.isBlank()
                || originalName.contains("/") || originalName.contains("\\")
                || originalName.contains("..")) {
            throw new IllegalArgumentException("올바르지 않은 스티커 파일명입니다.");
        }
        int dot = originalName.lastIndexOf('.');
        if (dot <= 0 || dot == originalName.length() - 1) {
            throw new IllegalArgumentException("PNG 또는 WebP 이미지만 업로드할 수 있습니다.");
        }
        String extension = originalName.substring(dot + 1).toLowerCase(Locale.ROOT);
        DiaryStickerImageFormat detected = detectDiaryStickerFormat(file);
        validateDiaryStickerPayload(file, detected);
        String contentType = file.getContentType();
        boolean matches = switch (detected) {
            case PNG -> "png".equals(extension) && "image/png".equalsIgnoreCase(contentType);
            case WEBP -> "webp".equals(extension) && "image/webp".equalsIgnoreCase(contentType);
        };
        if (!matches) {
            throw new IllegalArgumentException("파일 확장자, MIME 형식과 실제 이미지 형식이 일치하지 않습니다.");
        }
        return detected;
    }

    private DiaryStickerImageFormat detectDiaryStickerFormat(MultipartFile file) {
        byte[] header = new byte[StoredImageFormat.HEADER_LENGTH];
        int length;
        try (InputStream input = file.getInputStream()) {
            length = input.read(header);
        } catch (IOException exception) {
            throw new RuntimeException("스티커 이미지를 확인할 수 없습니다.", exception);
        }
        return switch (StoredImageFormat.detect(header, length).orElseThrow(this::invalidDiaryStickerImage)) {
            case PNG -> DiaryStickerImageFormat.PNG;
            case WEBP -> DiaryStickerImageFormat.WEBP;
            case JPEG, GIF -> throw invalidDiaryStickerImage();
        };
    }

    /** 앞머리만 그럴듯한 파일을 막는다. PNG 는 실제로 펼치고, WebP 는 구조를 끝까지 따라가 본다. */
    private void validateDiaryStickerPayload(MultipartFile file, DiaryStickerImageFormat format) {
        if (format == DiaryStickerImageFormat.PNG) {
            try (InputStream input = file.getInputStream()) {
                BufferedImage image = ImageIO.read(input);
                if (image == null || image.getWidth() <= 0 || image.getHeight() <= 0) {
                    throw invalidDiaryStickerImage();
                }
                return;
            } catch (IOException exception) {
                throw invalidDiaryStickerImage();
            }
        }

        try {
            if (!WebpStructure.isValid(file.getBytes())) {
                throw invalidDiaryStickerImage();
            }
        } catch (IOException exception) {
            throw invalidDiaryStickerImage();
        }
    }

    private IllegalArgumentException invalidDiaryStickerImage() {
        return new IllegalArgumentException("실제 PNG 또는 WebP 이미지 파일만 업로드할 수 있습니다.");
    }

    private Path createDiaryStickerDirectory(String typeDirectory) {
        Path root = Paths.get(uploadDir).toAbsolutePath().normalize();
        Path directory = root.resolve(DIARY_STICKER_DIRECTORY).resolve(typeDirectory).normalize();
        ensureContained(root, directory);
        try {
            Files.createDirectories(directory);
            return directory;
        } catch (IOException exception) {
            throw new RuntimeException("스티커 저장 경로를 준비할 수 없습니다.", exception);
        }
    }

    private enum DiaryStickerImageFormat {
        PNG("png"),
        WEBP("webp");

        private final String extension;

        DiaryStickerImageFormat(String extension) {
            this.extension = extension;
        }
    }
}
