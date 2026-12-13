package com.tripbora.controller.course.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.tripbora.config.WebConfig;
import com.tripbora.config.i18n.SupportedLanguage;
import com.tripbora.dto.CourseCardDto;
import com.tripbora.service.course.CourseCatalogService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.MessageSource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.List;
import java.util.Locale;

/** 공개 코스 조회의 기존 업무 정책을 v1 HTTP 계약으로 연결한다. */
@Slf4j
@RestController
public class PublicCourseCatalogController {
    public static final String API_PREFIX = "/api/v1";
    public static final String PATH = API_PREFIX + "/courses";

    private final CourseCatalogService catalog;
    private final MessageSource messages;
    private final URI publicSite;

    public PublicCourseCatalogController(CourseCatalogService catalog, MessageSource messages,
                                         @Value("${seo.site-base-url:}") String publicSiteBaseUrl) {
        this.catalog = catalog;
        this.messages = messages;
        this.publicSite = parseUri(publicSiteBaseUrl.strip());
    }

    @GetMapping(path = PATH, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CourseCatalogResponse> listPublicCourses(
            @RequestParam MultiValueMap<String, String> parameters, Locale locale) {
        CourseCatalogQuery query = CourseCatalogQuery.parse(parameters);
        var result = catalog.browse(query.kind(), query.countryId(), query.themeId(), query.sort(), query.page());
        var language = SupportedLanguage.fromLocale(locale).orElse(SupportedLanguage.KOREAN);
        var items = result.getCourses().stream().map(card -> summary(card, language.getLocale())).toList();
        var paging = new CourseCatalogResponse.Paging(query.page(), result.getCurrentPage(),
                CourseCatalogService.PAGE_SIZE, result.getTotalCount(), result.getTotalPages());
        var filters = new CourseCatalogResponse.Filters(result.getKind(), publicId(result.getCountryId()),
                publicId(result.getThemeId()), result.getSort());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_LANGUAGE, language.getLanguageTag())
                .body(new CourseCatalogResponse(items, paging, filters));
    }

    private CourseCatalogResponse.CourseSummary summary(CourseCardDto card, Locale locale) {
        var themes = card.getThemes().stream()
                .map(theme -> new CourseCatalogResponse.ThemeSummary(theme.getId().toString(), theme.getCode(), theme.getName()))
                .toList();
        String storedImage = card.getRepresentativeImageUrl();
        boolean publicImage = isPublicImage(storedImage);
        String image = publicImage ? storedImage : CourseCatalogService.FALLBACK_IMAGE_URL;
        return new CourseCatalogResponse.CourseSummary(card.getId().toString(), card.getTitle(), card.getCourseKind(),
                publicAuthorName(card, locale), image, publicImage && card.isImageNoDerivatives(),
                card.getCountryNames(), card.getRegionSummary(), themes, card.getDayCount(),
                card.getDurationLabel(), card.getViews(), card.getDetailUrl());
    }

    private String publicAuthorName(CourseCardDto card, Locale locale) {
        // 기존 코스 카드의 표기와 동일하게 공식 코스 및 탈퇴 작성자의 내부 닉네임을 가린다.
        if ("OFFICIAL".equals(card.getCourseKind())) {
            return "TripBora";
        }
        if (card.isWriterWithdrawn()) {
            return messages.getMessage("member.withdrawn", null, locale);
        }
        return card.getNickname();
    }

    private boolean isPublicImage(String value) {
        URI image = parseUri(value);
        if (image == null || image.getRawQuery() != null || image.getRawFragment() != null) {
            return false;
        }
        String path = image.getRawPath();
        // 브라우저나 서버가 다시 해석할 수 있는 경로 표현은 공개 URL로 내보내지 않는다.
        if (path == null || !path.startsWith("/") || path.endsWith("/") || path.contains("%")
                || path.contains(";") || !path.equals(image.normalize().getRawPath())
                || !WebConfig.isPublicImagePath(path)) {
            return false;
        }
        if (!image.isAbsolute()) {
            return value.startsWith("/") && !value.startsWith("//");
        }
        return publicSite != null && image.getUserInfo() == null && image.getHost() != null
                && ("https".equalsIgnoreCase(image.getScheme()) || "http".equalsIgnoreCase(image.getScheme()))
                && image.getScheme().equalsIgnoreCase(publicSite.getScheme())
                && image.getHost().equalsIgnoreCase(publicSite.getHost()) && port(image) == port(publicSite);
    }

    private static int port(URI url) {
        return url.getPort() != -1 ? url.getPort() : "https".equalsIgnoreCase(url.getScheme()) ? 443 : 80;
    }

    private static URI parseUri(String value) {
        try {
            return value == null || value.isBlank() ? null : URI.create(value);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private static String publicId(Long id) {
        return id == null ? null : id.toString();
    }

    @ExceptionHandler(CourseCatalogQuery.InvalidParameter.class)
    public ResponseEntity<Problem> invalidParameter(CourseCatalogQuery.InvalidParameter error) {
        return problem(HttpStatus.BAD_REQUEST, "잘못된 요청", "INVALID_INPUT",
                List.of(new Violation(error.field, error.code)));
    }

    @ExceptionHandler(RuntimeException.class)
    public ResponseEntity<Problem> internalError(RuntimeException error) {
        if (error instanceof AuthenticationException || error instanceof AccessDeniedException) {
            throw error;
        }
        log.error("공개 코스 목록 조회 실패 ({}).", error.getClass().getSimpleName());
        return problem(HttpStatus.INTERNAL_SERVER_ERROR, "서버 오류", "INTERNAL_ERROR", null);
    }

    private static ResponseEntity<Problem> problem(HttpStatus status, String title, String code, List<Violation> violations) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore())
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(new Problem("about:blank", title, status.value(), code, violations));
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Problem(String type, String title, int status, String code, List<Violation> violations) {}

    public record Violation(String field, String code) {}
}
