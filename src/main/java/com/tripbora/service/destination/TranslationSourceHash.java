package com.tripbora.service.destination;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * 번역 설명이 출처 원문에서 바뀌었는지 비교할 때 쓰는 해시.
 *
 * <p>{@code destination_translation_sources.original_content_sha256}에 저장된 값과 비교하므로
 * 정규화 규칙을 바꾸면 이미 저장된 번역이 모두 수정된 것으로 보인다.
 */
public final class TranslationSourceHash {
    private TranslationSourceHash() {
    }

    /** 화면이 줄바꿈을 CRLF로 보내도 같은 내용이면 같은 값이 나오게 LF로 맞춘 뒤 계산한다. */
    public static byte[] sha256(String text) {
        try {
            String normalized = text.replace("\r\n", "\n").replace('\r', '\n');
            return MessageDigest.getInstance("SHA-256").digest(normalized.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256을 사용할 수 없습니다.", exception);
        }
    }
}
