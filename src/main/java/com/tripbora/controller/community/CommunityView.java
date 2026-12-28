package com.tripbora.controller.community;

import com.tripbora.config.i18n.SupportedLanguage;
import com.tripbora.service.file.PublicImageUrls;
import org.jsoup.Jsoup;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;

import java.net.URI;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Locale;

/** 화면에 이미 공개되는 표시 값과 공개 파일 주소를 응답에 투영한다. */
public final class CommunityView {
    private CommunityView() {}

    public static final CacheControl PRIVATE = CacheControl.noStore().cachePrivate();

    public record Page<T>(T items, int page, int size, long totalCount, int totalPages) {}

    public static String id(Long id) {
        return id == null ? null : id.toString();
    }

    public static Instant time(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }

    public static <T> ResponseEntity<T> ok(T body, Locale locale) {
        var language = SupportedLanguage.fromLocale(locale).orElse(SupportedLanguage.KOREAN);
        return ResponseEntity.ok().cacheControl(PRIVATE)
                .header(HttpHeaders.CONTENT_LANGUAGE, language.getLanguageTag()).body(body);
    }

    public static String image(String value) {
        return PublicImageUrls.publicOrNull(value);
    }

    public static String publicHtml(String sanitized, String detailPath) {
        if (sanitized == null || sanitized.isBlank()) return sanitized;
        var body = Jsoup.parseBodyFragment(sanitized).body();
        body.ownerDocument().outputSettings().prettyPrint(false);
        var images = body.select("img[src]").stream().filter(tag -> image(tag.attr("src")) == null).toList();
        var links = body.select("a[href]").stream().filter(tag -> {
            URI href = parse(tag.attr("href"));
            if (href == null) return true;
            String path = URI.create(detailPath).resolve(href).getPath();
            if (path == null) return false;
            try {
                return PublicImageUrls.isPrivatePath(URI.create(path).normalize().getPath());
            } catch (IllegalArgumentException ignored) {
                return PublicImageUrls.isPrivatePath(path);
            }
        }).toList();
        images.forEach(tag -> tag.removeAttr("src"));
        links.forEach(tag -> tag.removeAttr("href"));
        return images.isEmpty() && links.isEmpty() ? sanitized : body.html();
    }

    private static URI parse(String value) {
        try {
            return value == null || value.isBlank() ? null : URI.create(value);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }
}
