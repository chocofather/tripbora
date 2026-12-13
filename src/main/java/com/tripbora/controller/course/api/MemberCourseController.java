package com.tripbora.controller.course.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.tripbora.config.i18n.SupportedLanguage;
import com.tripbora.dto.CourseEditDto;
import com.tripbora.dto.CourseStopDto;
import com.tripbora.dto.MyPageCommentDto;
import com.tripbora.dto.MyPageCommunityBookmarkDto;
import com.tripbora.security.CustomUserDetails;
import com.tripbora.service.board.BoardService;
import com.tripbora.service.bookmark.MyPageBookmarkService;
import com.tripbora.service.comment.MyPageCommentService;
import com.tripbora.service.course.CourseService;
import com.tripbora.web.CourseUrls;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.MessageSource;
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
import static com.tripbora.security.CourseMemberApiSecurity.MY_BOOKMARKS;
import static com.tripbora.security.CourseMemberApiSecurity.MY_COMMENTS;
import static com.tripbora.security.CourseMemberApiSecurity.MY_COURSES;
import static com.tripbora.security.CourseMemberApiSecurity.PLAN_PREVIEW;
import static com.tripbora.security.CourseMemberApiSecurity.VIEWER;

/** 인증 세션의 회원으로 읽기 서비스를 호출하고 화면에 필요한 응답만 반환한다. */
@Slf4j
@RestController
public class MemberCourseController {
    private static final String COURSE_TYPE = "course";

    private final CourseService courses;
    private final BoardService board;
    private final MyPageBookmarkService bookmarks;
    private final MyPageCommentService comments;
    private final MessageSource messages;
    private final CoursePublicMedia media;

    public MemberCourseController(CourseService courses, BoardService board, MyPageBookmarkService bookmarks,
                                  MyPageCommentService comments, MessageSource messages,
                                  @Value("${seo.site-base-url:}") String publicSiteBaseUrl) {
        this.courses = courses;
        this.board = board;
        this.bookmarks = bookmarks;
        this.comments = comments;
        this.messages = messages;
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

    @GetMapping(path = MY_COURSES, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<MemberCourseActivityResponse<MemberCourseActivityResponse.Course>> myCourses(
            @RequestParam MultiValueMap<String, String> parameters, @AuthenticationPrincipal CustomUserDetails member,
            Locale locale) {
        var result = board.getMyPostsPage(member.getId(), COURSE_TYPE, CourseCatalogQuery.memberPage(parameters));
        var items = result.posts().stream().map(post -> new MemberCourseActivityResponse.Course(post.getId().toString(),
                post.getTitle(), post.getCreatedAt(), post.getViews(), post.getCommentCount(),
                post.getThemes().stream().map(theme -> new CourseCatalogResponse.ThemeSummary(
                        theme.getId().toString(), theme.getCode(), theme.getName())).toList(),
                CourseUrls.detail(post.getId()))).toList();
        return ok(activity(items, result.currentPage(), BoardService.MY_POSTS_PAGE_SIZE,
                result.totalCount(), result.totalPages()), language(locale));
    }

    @GetMapping(path = MY_BOOKMARKS, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<MemberCourseActivityResponse<MemberCourseActivityResponse.Bookmark>> myBookmarks(
            @RequestParam MultiValueMap<String, String> parameters, @AuthenticationPrincipal CustomUserDetails member,
            Locale locale) {
        var result = bookmarks.getBookmarks(member.getId(), "community", "all", COURSE_TYPE,
                CourseCatalogQuery.memberPage(parameters));
        var language = language(locale);
        var items = result.getBookmarks().stream().map(MyPageCommunityBookmarkDto.class::cast)
                .map(bookmark -> new MemberCourseActivityResponse.Bookmark(
                        bookmark.getTargetId().toString(), bookmark.getTitle(),
                        bookmark.isWriterWithdrawn() ? messages.getMessage("member.withdrawn", null, language.getLocale())
                                : bookmark.getNickname(),
                        bookmark.getCreatedAt(), bookmark.getViews(), CourseUrls.detail(bookmark.getTargetId()))).toList();
        return ok(activity(items, result.getCurrentPage(), MyPageBookmarkService.PAGE_SIZE,
                result.getTotalCount(), result.getTotalPages()), language);
    }

    @GetMapping(path = MY_COMMENTS, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<MemberCourseActivityResponse<MemberCourseActivityResponse.Comment>> myComments(
            @RequestParam MultiValueMap<String, String> parameters, @AuthenticationPrincipal CustomUserDetails member,
            Locale locale) {
        var result = comments.getMyComments(member.getId(), COURSE_TYPE, CourseCatalogQuery.memberPage(parameters));
        var items = result.getComments().stream().map(MemberCourseController::comment).toList();
        return ok(activity(items, result.getCurrentPage(), MyPageCommentService.PAGE_SIZE,
                result.getTotalCount(), result.getTotalPages()), language(locale));
    }

    private MemberCourseEditResponse editResponse(CourseEditDto course, SupportedLanguage language) {
        var days = course.getDays().stream().map(day -> new MemberCourseEditResponse.Day(id(day.getId()), day.getDayNumber(),
                day.getTitle(), day.getItems().stream().map(this::editItem).toList())).toList();
        var countryOptions = courses.getCourseCountries(language).stream()
                .map(country -> new MemberCourseEditResponse.Country(country.getId().toString(), country.getRegionName(),
                        country.getCode(), country.getParentId() == null)).toList();
        String cover = course.getCoverImageUrl();
        return new MemberCourseEditResponse(course.getId().toString(), course.getTitle(), course.getStatus(),
                course.getContent(),
                id(course.getCountryId()), course.getCountryName(), media.isPublicImage(cover) ? cover : null,
                course.getThemeIds().stream().map(Object::toString).toList(), days, countryOptions);
    }

    private MemberCourseEditResponse.Item editItem(CourseStopDto item) {
        String image = item.getImageUrl();
        boolean publicImage = media.isPublicImage(image);
        return new MemberCourseEditResponse.Item(id(item.getDestinationId()), item.getItemType(),
                item.getName(), item.getAddress(), item.getLatitude(), item.getLongitude(), item.getRegionName(),
                item.getLocationLabel(), id(item.getCountryId()), item.getCountryCode(), item.getCountryName(),
                publicImage ? image : null, publicImage && item.isImageNoDerivatives(), item.getStartTime(), item.getMemo());
    }

    private static MemberCourseActivityResponse.Comment comment(MyPageCommentDto comment) {
        String commentId = comment.getCommentId().toString();
        boolean published = comment.isTargetPublished();
        return new MemberCourseActivityResponse.Comment(commentId, comment.getContentPreview(), comment.getCreatedAt(),
                comment.isReply(), published ? id(comment.getTargetId()) : null, published ? comment.getTargetTitle() : null,
                published ? CourseUrls.detail(comment.getTargetId()) + "?commentId=" + commentId : null);
    }

    private static long courseId(String value, MultiValueMap<String, String> parameters) {
        CourseCatalogQuery.rejectQueryParameters(parameters);
        return CourseCatalogQuery.requiredPublicId(value, "courseId");
    }

    private static String id(Long value) {
        return value == null ? null : value.toString();
    }

    private static SupportedLanguage language(Locale locale) {
        return SupportedLanguage.fromLocale(locale).orElse(SupportedLanguage.KOREAN);
    }

    private static <T> MemberCourseActivityResponse<T> activity(List<T> items, int page, int pageSize,
                                                               int totalItems, int totalPages) {
        return new MemberCourseActivityResponse<>(items, new MemberCourseActivityResponse.Paging(
                page, pageSize, totalItems, totalPages));
    }

    private static <T> ResponseEntity<T> ok(T body, SupportedLanguage language) {
        return ResponseEntity.ok().cacheControl(CACHE_CONTROL)
                .header(HttpHeaders.CONTENT_LANGUAGE, language.getLanguageTag()).body(body);
    }

    @ExceptionHandler(CourseCatalogQuery.InvalidParameter.class)
    ResponseEntity<CourseApiProblem> invalidParameter(CourseCatalogQuery.InvalidParameter exception) {
        return CourseApiProblem.response(CACHE_CONTROL, HttpStatus.BAD_REQUEST, "잘못된 요청", "INVALID_INPUT",
                List.of(new CourseApiProblem.Violation(exception.field, exception.code)));
    }

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<CourseApiProblem> courseAccess(ResponseStatusException exception) {
        if (exception.getStatusCode().equals(HttpStatus.NOT_FOUND)) {
            return missingCourse();
        }
        if (exception.getStatusCode().equals(HttpStatus.FORBIDDEN)) {
            return CourseApiProblem.response(CACHE_CONTROL, HttpStatus.FORBIDDEN, "접근 권한이 없습니다.", "FORBIDDEN", null);
        }
        return internalError(exception);
    }

    @ExceptionHandler(RuntimeException.class)
    ResponseEntity<CourseApiProblem> internalError(RuntimeException exception) {
        if (exception instanceof AuthenticationException || exception instanceof AccessDeniedException) {
            throw exception;
        }
        log.error("회원 코스 조회 실패 ({}).", exception.getClass().getSimpleName());
        return CourseApiProblem.response(CACHE_CONTROL, HttpStatus.INTERNAL_SERVER_ERROR, "서버 오류", "INTERNAL_ERROR", null);
    }

    private static ResponseEntity<CourseApiProblem> missingCourse() {
        return CourseApiProblem.response(CACHE_CONTROL, HttpStatus.NOT_FOUND, "여행 코스를 찾을 수 없습니다.", "NOT_FOUND", null);
    }

    private record ViewerResponse(boolean bookmarked, boolean owned) {}

    @JsonInclude(JsonInclude.Include.ALWAYS)
    private record PlanPreview(String title, String regionLabel, int dayCount, String durationLabel) {}
}
