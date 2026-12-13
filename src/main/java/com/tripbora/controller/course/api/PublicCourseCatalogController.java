package com.tripbora.controller.course.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.tripbora.config.i18n.SupportedLanguage;
import com.tripbora.dto.CourseCardDto;
import com.tripbora.dto.CourseDetailDto;
import com.tripbora.dto.CourseStopDto;
import com.tripbora.dto.CourseThemeDto;
import com.tripbora.service.course.CourseCatalogService;
import com.tripbora.service.course.CourseService;
import com.tripbora.web.CourseUrls;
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
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Locale;

/** 공개 코스 조회의 기존 업무 정책을 v1 HTTP 계약으로 연결한다. */
@Slf4j
@RestController
public class PublicCourseCatalogController {
    public static final String API_PREFIX = "/api/v1";
    public static final String PATH = API_PREFIX + CourseUrls.LIST;
    public static final String DETAIL_PATH = PATH + "/{courseId}";
    public static final String FILTERS_PATH = PATH + "/filters";

    private final CourseCatalogService catalog;
    private final CourseService courses;
    private final MessageSource messages;
    private final CoursePublicMedia media;

    public PublicCourseCatalogController(CourseCatalogService catalog, CourseService courses, MessageSource messages,
                                         @Value("${seo.site-base-url:}") String publicSiteBaseUrl) {
        this.catalog = catalog;
        this.courses = courses;
        this.messages = messages;
        this.media = new CoursePublicMedia(publicSiteBaseUrl);
    }

    @GetMapping(path = PATH, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CourseCatalogResponse> listPublicCourses(
            @RequestParam MultiValueMap<String, String> parameters, Locale locale) {
        CourseCatalogQuery query = CourseCatalogQuery.parse(parameters);
        var result = catalog.browse(query.kind(), query.countryId(), query.themeId(), query.sort(), query.page());
        var language = language(locale);
        var items = result.getCourses().stream().map(card -> summary(card, language.getLocale())).toList();
        var paging = new CourseCatalogResponse.Paging(query.page(), result.getCurrentPage(),
                CourseCatalogService.PAGE_SIZE, result.getTotalCount(), result.getTotalPages());
        var filters = new CourseCatalogResponse.Filters(result.getKind(), publicId(result.getCountryId()),
                publicId(result.getThemeId()), result.getSort());
        return ok(new CourseCatalogResponse(items, paging, filters), language);
    }

    @GetMapping(path = DETAIL_PATH, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<?> getPublicCourseDetail(@PathVariable String courseId,
            @RequestParam MultiValueMap<String, String> parameters, Locale locale) {
        CourseCatalogQuery.rejectQueryParameters(parameters);
        long id = CourseCatalogQuery.requiredPublicId(courseId, "courseId");
        var language = language(locale);
        var detail = courses.findPublicCourseDetail(id, language);
        if (detail.isEmpty()) {
            return problem(HttpStatus.NOT_FOUND, "여행 코스를 찾을 수 없습니다.", "NOT_FOUND", null);
        }
        return ok(detail(detail.get(), language.getLocale()), language);
    }

    @GetMapping(path = FILTERS_PATH, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CourseFilterOptionsResponse> listPublicCourseFilterOptions(
            @RequestParam MultiValueMap<String, String> parameters, Locale locale) {
        CourseCatalogQuery.rejectQueryParameters(parameters);
        var language = language(locale);
        var countries = courses.getCourseCountries(language).stream()
                .map(country -> new CourseFilterOptionsResponse.Country(publicId(country.getId()), country.getRegionName()))
                .toList();
        return ok(new CourseFilterOptionsResponse(countries, themes(courses.getCourseThemes())), language);
    }

    private CourseDetailResponse detail(CourseDetailDto course, Locale locale) {
        boolean official = "OFFICIAL".equals(course.getCourseKind());
        String detailUrl = CourseUrls.detail(course.getId());
        String image = course.getRepresentativeImageUrl();
        var days = course.getDays().stream()
                .map(day -> new CourseDetailResponse.Day(day.getDayNumber(), day.getTitle(),
                        day.getItems().stream().map(this::stop).toList()))
                .toList();
        return new CourseDetailResponse(publicId(course.getId()), course.getTitle(), course.getCourseKind(),
                publicAuthorName(course.getCourseKind(), course.getNickname(), course.isWriterWithdrawn(), locale),
                official ? course.getSummary() : null, official ? null : media.filterContent(course.getContent(), detailUrl),
                media.isPublicImage(image) && !CourseCatalogService.FALLBACK_IMAGE_URL.equals(image) ? image : null,
                course.getCountryNames(), course.getRegionSummary(), themes(course.getThemes()), course.getDayCount(),
                course.getDurationLabel(), course.getViews(), instant(course.getCreatedAt()), instant(course.getUpdatedAt()),
                detailUrl, course.isTranslationAvailable() ? CourseUrls.translation(course.getId()) : null, days);
    }

    private CourseDetailResponse.Stop stop(CourseStopDto stop) {
        String destinationId = publicId(stop.getDestinationId());
        boolean publicImage = destinationId != null && media.isPublicImage(stop.getImageUrl());
        String image = publicImage ? stop.getImageUrl()
                : destinationId == null ? null : CourseCatalogService.FALLBACK_IMAGE_URL;
        return new CourseDetailResponse.Stop(destinationId, destinationId == null ? null : "/destinations/" + destinationId,
                stop.getItemType(), stop.getVisitOrder(), stop.getName(), stop.getStartTime(),
                stop.getMemo(), stop.getShortDescription(), stop.getLocationLabel(), image,
                publicImage && stop.isImageNoDerivatives(), stop.getGoogleMapsUrl());
    }

    private CourseCatalogResponse.CourseSummary summary(CourseCardDto card, Locale locale) {
        String storedImage = card.getRepresentativeImageUrl();
        boolean publicImage = media.isPublicImage(storedImage);
        String image = publicImage ? storedImage : CourseCatalogService.FALLBACK_IMAGE_URL;
        return new CourseCatalogResponse.CourseSummary(card.getId().toString(), card.getTitle(), card.getCourseKind(),
                publicAuthorName(card.getCourseKind(), card.getNickname(), card.isWriterWithdrawn(), locale),
                image, publicImage && card.isImageNoDerivatives(),
                card.getCountryNames(), card.getRegionSummary(), themes(card.getThemes()), card.getDayCount(),
                card.getDurationLabel(), card.getViews(), card.getDetailUrl());
    }

    private String publicAuthorName(String kind, String nickname, boolean withdrawn, Locale locale) {
        if ("OFFICIAL".equals(kind)) {
            return "TripBora";
        }
        return withdrawn ? messages.getMessage("member.withdrawn", null, locale) : nickname;
    }

    private static List<CourseCatalogResponse.ThemeSummary> themes(List<CourseThemeDto> themes) {
        return themes.stream()
                .map(theme -> new CourseCatalogResponse.ThemeSummary(publicId(theme.getId()), theme.getCode(), theme.getName()))
                .toList();
    }

    private static Instant instant(Timestamp value) {
        return value == null ? null : value.toInstant();
    }

    private static SupportedLanguage language(Locale locale) {
        return SupportedLanguage.fromLocale(locale).orElse(SupportedLanguage.KOREAN);
    }

    private static <T> ResponseEntity<T> ok(T body, SupportedLanguage language) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_LANGUAGE, language.getLanguageTag())
                .body(body);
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
        log.error("공개 코스 조회 실패 ({}).", error.getClass().getSimpleName());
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
