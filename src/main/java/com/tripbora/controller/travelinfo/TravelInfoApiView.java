package com.tripbora.controller.travelinfo;

import com.tripbora.config.WebConfig;
import com.tripbora.config.i18n.SupportedLanguage;
import com.tripbora.dto.TravelInfoDetailDto;
import com.tripbora.dto.TravelInfoListItemDto;
import com.tripbora.dto.TravelInfoPeriodDto;
import com.tripbora.model.TravelInfoContentFormat;
import com.tripbora.model.TravelInfoContentType;
import com.tripbora.model.TravelInfoScope;
import com.tripbora.service.travelinfo.structured.StructuredContent;
import org.jsoup.Jsoup;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;

import java.net.URI;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;

/** 저장 모델의 작성자와 원본 JSON을 제외한 공개 표시 계약. */
public final class TravelInfoApiView {
    private TravelInfoApiView() {}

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

    public static String image(String value) {
        if (value == null || value.isBlank()) return null;
        try {
            URI uri = URI.create(value);
            String path = uri.getPath();
            if (path == null || path.startsWith("//") || path.indexOf('\\') >= 0
                    || path.contains("%") || path.contains(";") || uri.getUserInfo() != null
                    || java.util.Arrays.stream(path.split("/")).anyMatch(part -> part.equals(".") || part.equals(".."))) {
                return null;
            }
            boolean publicPath = WebConfig.isPublicImagePath(path);
            if (!uri.isAbsolute()) {
                return uri.getRawAuthority() == null && publicPath ? value : null;
            }
            boolean http = "http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme());
            boolean privatePath = path.startsWith("/diaries/") || (path.startsWith("/uploads/") && !publicPath);
            return http && uri.getHost() != null && !privatePath ? value : null;
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    /** 기존 정화 정책을 거친 HTML에 공개 이미지 경계를 적용한다. */
    public static String html(String sanitized) {
        if (sanitized == null || sanitized.isBlank()) return sanitized;
        var body = Jsoup.parseBodyFragment(sanitized).body();
        body.ownerDocument().outputSettings().prettyPrint(false);
        var privateImages = body.select("img[src]").stream().filter(tag -> image(tag.attr("src")) == null).toList();
        privateImages.forEach(tag -> tag.removeAttr("src"));
        return privateImages.isEmpty() ? sanitized : body.html();
    }

    record Category(String id, String name, TravelInfoContentType contentType) {}
    record Page(List<Card> items, int page, int size, long totalCount, int totalPages, String keyword,
                TravelInfoScope scope, TravelInfoContentType contentType, List<String> categoryIds,
                String eventStatus, String sort, List<Category> categories) {}
    record Card(String id, String title, TravelInfoScope scope, TravelInfoContentType contentType,
                String categoryId, String categoryName, String thumbnailUrl, int views, Instant createdAt,
                LocalDate startDate, LocalDate endDate, String eventStatus, boolean bookmarked, String url) {
        static Card from(TravelInfoListItemDto dto) {
            return new Card(TravelInfoApiView.id(dto.getId()), dto.getTitle(), dto.getScope(), dto.getContentType(),
                    TravelInfoApiView.id(dto.getCategoryId()), dto.getCategoryName(), image(dto.getThumbnailUrl()),
                    dto.getViews(), dto.getCreatedAt() == null ? null : dto.getCreatedAt().toInstant(),
                    dto.getStartDate(), dto.getEndDate(), dto.getEventStatus(), dto.isBookmarked(),
                    TravelInfoApiView.url(dto.getContentType(), dto.getId()));
        }
    }

    record Detail(String id, String title, TravelInfoScope scope, TravelInfoContentType contentType,
                  String categoryId, String categoryName, TravelInfoContentFormat contentFormat, String html,
                  StructuredContent structuredContent, Integer views, Instant createdAt, Instant updatedAt,
                  String thumbnailUrl, List<TravelInfoPeriodDto> periods, boolean bookmarked, String url) {
        static Detail from(TravelInfoDetailDto dto, String thumbnail) {
            return new Detail(TravelInfoApiView.id(dto.getId()), dto.getTitle(), dto.getScope(), dto.getContentType(),
                    TravelInfoApiView.id(dto.getCategoryId()), dto.getCategoryName(),
                    dto.getContentFormat() == null ? TravelInfoContentFormat.QUILL : dto.getContentFormat(),
                    TravelInfoApiView.html(dto.getContent()), dto.getStructuredContent(), dto.getViews(),
                    dto.getCreatedAt() == null ? null : dto.getCreatedAt().toInstant(),
                    dto.getUpdatedAt() == null ? null : dto.getUpdatedAt().toInstant(), image(thumbnail),
                    dto.getPeriods(), dto.isBookmarked(), TravelInfoApiView.url(dto.getContentType(), dto.getId()));
        }
    }

    private static String url(TravelInfoContentType type, Long id) {
        return (type == TravelInfoContentType.FESTIVAL ? "/festivals/" : "/travel-info/") + id;
    }
}
