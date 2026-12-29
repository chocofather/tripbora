package com.tripbora.service.file;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** 공개 업로드 폴더를 쓰는 저장소들이 함께 쓰는 경로 검사와 정리. */
final class UploadPaths {

    private UploadPaths() {
    }

    /** {@code target} 이 {@code root} 밖을 가리키면 거부한다. 두 경로는 미리 정규화해 넘긴다. */
    static void ensureContained(Path root, Path target) {
        if (!target.startsWith(root)) {
            throw new IllegalArgumentException("허용된 업로드 경로를 벗어날 수 없습니다.");
        }
    }

    /** 저장에 실패한 뒤의 정리. 지우지 못해도 원래 저장 실패를 우선 전달하도록 넘어간다. */
    static void deleteQuietly(Path path) {
        if (path == null) {
            return;
        }
        try {
            Files.deleteIfExists(path);
        } catch (IOException ignored) {
            // 원래 저장 실패를 우선 전달한다.
        }
    }
}
