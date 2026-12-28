package com.tripbora.controller.user.api;

import com.tripbora.config.i18n.SupportedLanguage;
import com.tripbora.service.file.PublicImageUrls;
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

    /**
     * 내보낼 사진 주소는 현재 공개 경로와 안전한 외부 이미지로 제한한다.
     *
     * <p>회원 응답은 공통 검사에 더해 {@code /images//a.png}처럼 정규화하면 달라지는 경로도 거절한다.
     * 다른 응답은 이런 주소를 내보내고 있어 이 조건을 공통 검사로 옮기면 그 응답이 바뀐다.
     */
    static String image(String value) {
        String allowed = PublicImageUrls.publicOrNull(value);
        return allowed != null && hasNormalizedPath(URI.create(allowed)) ? allowed : null;
    }

    private static boolean hasNormalizedPath(URI uri) {
        return uri.normalize().getPath().equals(uri.getPath());
    }

    static String profileImage(String value) {
        String publicUrl = image(value);
        return publicUrl != null && publicUrl.startsWith("/") ? publicUrl : "/images/default.png";
    }
}
