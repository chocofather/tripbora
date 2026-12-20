package com.tripbora.web;

import com.tripbora.config.i18n.SupportedLanguage;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;

import java.util.Locale;

/** 공개 콘텐츠 API가 공유하는 언어, 식별자 및 캐시 응답 규칙. */
public final class PublicContentResponse {
    private PublicContentResponse() {}

    public static SupportedLanguage language(Locale locale) {
        return SupportedLanguage.fromLocale(locale).orElse(SupportedLanguage.KOREAN);
    }

    public static <T> ResponseEntity<T> ok(T body, SupportedLanguage language) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore().cachePrivate())
                .header(HttpHeaders.CONTENT_LANGUAGE, language.getLanguageTag()).body(body);
    }

    public static String id(Long value) {
        return value == null ? null : value.toString();
    }
}
