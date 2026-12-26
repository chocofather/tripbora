package com.tripbora.controller.user.api;

import com.tripbora.config.i18n.SupportedLanguage;
import com.tripbora.service.file.PublicImagePaths;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;

import java.net.URI;
import java.util.Locale;

import static com.tripbora.security.CourseMemberApiSecurity.CACHE_CONTROL;

final class AccountApiView {
    private AccountApiView() {}

    static String key(Long id) {
        return id == null ? null : id.toString();
    }

    static SupportedLanguage language(Locale locale) {
        return SupportedLanguage.fromLocale(locale).orElse(SupportedLanguage.KOREAN);
    }

    static <T> ResponseEntity<T> ok(T body, Locale locale) {
        return ResponseEntity.ok().cacheControl(CACHE_CONTROL)
                .header(HttpHeaders.CONTENT_LANGUAGE, language(locale).getLanguageTag()).body(body);
    }

    static ResponseEntity<Void> done() {
        return ResponseEntity.noContent().cacheControl(CACHE_CONTROL).build();
    }

    /** 내보낼 사진 주소는 현재 공개 경로와 안전한 외부 이미지로 제한한다. */
    static String image(String value) {
        if (value == null || value.isBlank()) return null;
        try {
            var uri = URI.create(value);
            var path = uri.getPath();
            if (path == null || path.startsWith("//") || path.contains("\\") || path.contains("%")
                    || path.contains(";") || !uri.normalize().getPath().equals(path)
                    || java.util.Arrays.stream(path.split("/")).anyMatch(part -> part.equals(".") || part.equals(".."))) return null;
            if (!uri.isAbsolute()) return uri.getRawAuthority() == null && PublicImagePaths.isPublic(path) ? value : null;
            return uri.getHost() != null && uri.getUserInfo() == null
                    && ("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
                    && !path.startsWith("/diaries/") && (!path.startsWith("/uploads/") || PublicImagePaths.isPublic(path))
                    ? value : null;
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    static String profileImage(String value) {
        String publicUrl = image(value);
        return publicUrl != null && publicUrl.startsWith("/") ? publicUrl : "/images/default.png";
    }
}
