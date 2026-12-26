package com.tripbora.controller.community;

import com.tripbora.config.i18n.SupportedLanguage;
import com.tripbora.service.file.PublicImagePaths;
import org.jsoup.Jsoup;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;

import java.net.URI;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Arrays;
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
        URI uri = parse(value);
        if (uri == null) return null;
        String path = uri.getPath();
        if (path == null || path.startsWith("//") || path.indexOf('\\') >= 0 || path.contains("%")
                || path.contains(";") || Arrays.stream(path.split("/")).anyMatch(p -> p.equals(".") || p.equals(".."))) {
            return null;
        }
        if (!uri.isAbsolute()) {
            return uri.getRawAuthority() == null && PublicImagePaths.isPublic(path) ? value : null;
        }
        return uri.getHost() != null && uri.getUserInfo() == null
                && ("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
                && !privatePath(path) ? value : null;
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
                return privatePath(URI.create(path).normalize().getPath());
            } catch (IllegalArgumentException ignored) {
                return privatePath(path);
            }
        }).toList();
        images.forEach(tag -> tag.removeAttr("src"));
        links.forEach(tag -> tag.removeAttr("href"));
        return images.isEmpty() && links.isEmpty() ? sanitized : body.html();
    }

    private static boolean privatePath(String path) {
        return path.startsWith("/diaries/") || (path.startsWith("/uploads/") && !PublicImagePaths.isPublic(path));
    }

    private static URI parse(String value) {
        try {
            return value == null || value.isBlank() ? null : URI.create(value);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }
}
