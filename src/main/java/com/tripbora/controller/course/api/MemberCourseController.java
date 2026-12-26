package com.tripbora.controller.course.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.tripbora.config.i18n.SupportedLanguage;
import com.tripbora.dto.CourseEditDto;
import com.tripbora.security.CustomUserDetails;
import com.tripbora.service.course.CourseService;
import com.tripbora.web.ApiProblem;
import com.tripbora.web.ApiRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Locale;

import static com.tripbora.security.CourseMemberApiSecurity.CACHE_CONTROL;
import static com.tripbora.security.CourseMemberApiSecurity.EDIT;
import static com.tripbora.security.CourseMemberApiSecurity.PLAN_PREVIEW;
import static com.tripbora.security.CourseMemberApiSecurity.VIEWER;

/** 인증 세션의 회원으로 코스 하나를 읽고 화면에 필요한 응답만 반환한다. 내 활동 목록은 커뮤니티가 맡는다. */
@Slf4j
@RestController
public class MemberCourseController {
    private final CourseService courses;
    private final CoursePublicMedia media;

    public MemberCourseController(CourseService courses, @Value("${seo.site-base-url:}") String publicSiteBaseUrl) {
        this.courses = courses;
        this.media = new CoursePublicMedia(publicSiteBaseUrl);
    }

    @GetMapping(path = EDIT, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<MemberCourseEditResponse> edit(@PathVariable String courseId,
            @RequestParam MultiValueMap<String, String> parameters,
            @AuthenticationPrincipal CustomUserDetails member, Locale locale) {
        long id = courseId(courseId, parameters);
        var language = language(locale);
        return ok(editResponse(courses.getCourseForEdit(id, member.getId(), language), language), language);
    }

    @GetMapping(path = VIEWER, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<?> viewer(@PathVariable String courseId, @RequestParam MultiValueMap<String, String> parameters,
            @AuthenticationPrincipal CustomUserDetails member, Locale locale) {
        long id = courseId(courseId, parameters);
        var state = courses.findViewerState(id, member.getId());
        if (state.isEmpty()) {
            return missingCourse();
        }
        var viewer = state.get();
        return ok(new ViewerResponse(viewer.bookmarked(), viewer.owned()), language(locale));
    }

    @GetMapping(path = PLAN_PREVIEW, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<PlanPreview> planPreview(@PathVariable String courseId,
            @RequestParam MultiValueMap<String, String> parameters, Locale locale) {
        var course = courses.getCourseForPlan(courseId(courseId, parameters));
        return ok(new PlanPreview(course.getTitle(), course.getCountryLabel(), course.getDayCount(),
                course.getDurationLabel()), language(locale));
    }

    private MemberCourseEditResponse editResponse(CourseEditDto course, SupportedLanguage language) {
        var days = course.getDays().stream().map(day -> MemberCourseEditResponse.Day.from(day, media)).toList();
        var countryOptions = courses.getCourseCountries(language).stream()
                .map(MemberCourseEditResponse.Country::from).toList();
        String cover = course.getCoverImageUrl();
        return new MemberCourseEditResponse(course.getId().toString(), course.getTitle(), course.getStatus(),
                course.getContent(),
                id(course.getCountryId()), course.getCountryName(), media.isPublicImage(cover) ? cover : null,
                course.getThemeIds().stream().map(Object::toString).toList(), days, countryOptions);
    }

    private static long courseId(String value, MultiValueMap<String, String> parameters) {
        ApiRequest.rejectQueryParameters(parameters);
        return ApiRequest.requiredPublicId(value, "courseId");
    }

    private static String id(Long value) {
        return value == null ? null : value.toString();
    }

    private static SupportedLanguage language(Locale locale) {
        return SupportedLanguage.fromLocale(locale).orElse(SupportedLanguage.KOREAN);
    }

    private static <T> ResponseEntity<T> ok(T body, SupportedLanguage language) {
        return ResponseEntity.ok().cacheControl(CACHE_CONTROL)
                .header(HttpHeaders.CONTENT_LANGUAGE, language.getLanguageTag()).body(body);
    }

    @ExceptionHandler(ApiRequest.InvalidParameter.class)
    ResponseEntity<ApiProblem> invalidParameter(ApiRequest.InvalidParameter exception) {
        return ApiProblem.response(CACHE_CONTROL, HttpStatus.BAD_REQUEST, "잘못된 요청", "INVALID_INPUT",
                List.of(new ApiProblem.Violation(exception.field(), exception.code())));
    }

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<ApiProblem> courseAccess(ResponseStatusException exception) {
        if (exception.getStatusCode().equals(HttpStatus.NOT_FOUND)) {
            return missingCourse();
        }
        if (exception.getStatusCode().equals(HttpStatus.FORBIDDEN)) {
            return ApiProblem.response(CACHE_CONTROL, HttpStatus.FORBIDDEN, "접근 권한이 없습니다.", "FORBIDDEN", null);
        }
        return internalError(exception);
    }

    @ExceptionHandler(RuntimeException.class)
    ResponseEntity<ApiProblem> internalError(RuntimeException exception) {
        if (exception instanceof AuthenticationException || exception instanceof AccessDeniedException) {
            throw exception;
        }
        log.error("회원 코스 조회 실패 ({}).", exception.getClass().getSimpleName());
        return ApiProblem.response(CACHE_CONTROL, HttpStatus.INTERNAL_SERVER_ERROR, "서버 오류", "INTERNAL_ERROR", null);
    }

    private static ResponseEntity<ApiProblem> missingCourse() {
        return ApiProblem.response(CACHE_CONTROL, HttpStatus.NOT_FOUND, "여행 코스를 찾을 수 없습니다.", "NOT_FOUND", null);
    }

    private record ViewerResponse(boolean bookmarked, boolean owned) {}

    @JsonInclude(JsonInclude.Include.ALWAYS)
    private record PlanPreview(String title, String regionLabel, int dayCount, String durationLabel) {}
}
