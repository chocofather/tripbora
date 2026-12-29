package com.tripbora.service.file;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/** 업로드와 저장된 파일이 함께 쓰는 앞머리 판별. */
class StoredImageFormatTest {

    /** 형식마다 판별에 꼭 필요한 앞머리. 마지막 한 바이트까지 있어야 그 형식으로 본다. */
    private static final Map<StoredImageFormat, byte[]> SIGNATURES = Map.of(
            StoredImageFormat.JPEG, new byte[]{(byte) 0xff, (byte) 0xd8, (byte) 0xff},
            StoredImageFormat.PNG, new byte[]{(byte) 0x89, 'P', 'N', 'G', 0x0d, 0x0a, 0x1a, 0x0a},
            StoredImageFormat.GIF, new byte[]{'G', 'I', 'F', '8', '9', 'a'},
            StoredImageFormat.WEBP, new byte[]{'R', 'I', 'F', 'F', 0, 0, 0, 0, 'W', 'E', 'B', 'P'});

    @TempDir
    Path directory;

    @Test
    void uploadsAndStoredFilesAreDetectedTheSameWay() throws IOException {
        for (var entry : SIGNATURES.entrySet()) {
            byte[] signature = entry.getValue();

            assertThat(detectBothWays(signature)).contains(entry.getKey());
            assertThat(detectBothWays(Arrays.copyOf(signature, signature.length - 1)))
                    .as("%s 앞머리가 한 바이트 모자람", entry.getKey()).isEmpty();
        }
        assertThat(detectBothWays("GIF87a".getBytes(StandardCharsets.US_ASCII))).contains(StoredImageFormat.GIF);
        assertThat(detectBothWays("<svg></svg>".getBytes(StandardCharsets.US_ASCII))).isEmpty();
        assertThat(detectBothWays(new byte[0])).isEmpty();
    }

    /** 버퍼에 값이 남아 있어도 실제로 읽은 길이까지만 본다. 빈 스트림을 읽으면 길이가 -1 이다. */
    @Test
    void onlyTheBytesThatWereActuallyReadCount() {
        byte[] png = SIGNATURES.get(StoredImageFormat.PNG);

        assertThat(StoredImageFormat.detect(png, png.length)).contains(StoredImageFormat.PNG);
        assertThat(StoredImageFormat.detect(png, png.length - 1)).isEmpty();
        assertThat(StoredImageFormat.detect(png, -1)).isEmpty();
    }

    private Optional<StoredImageFormat> detectBothWays(byte[] content) throws IOException {
        Optional<StoredImageFormat> upload = StoredImageFormat.detect(content, content.length);
        assertThat(StoredImageFormat.detect(Files.write(directory.resolve("stored"), content))).isEqualTo(upload);
        return upload;
    }
}
