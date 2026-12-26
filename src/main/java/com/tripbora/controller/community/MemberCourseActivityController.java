package com.tripbora.controller.community;

import com.tripbora.config.i18n.SupportedLanguage;
import com.tripbora.course.contract.CourseUrls;
import com.tripbora.dto.MyPageCommentDto;
import com.tripbora.dto.MyPageCommunityBookmarkDto;
import com.tripbora.security.CustomUserDetails;
import com.tripbora.service.board.BoardService;
import com.tripbora.service.bookmark.MyPageBookmarkService;
import com.tripbora.service.comment.MyPageCommentService;
import com.tripbora.web.ApiProblem;
import com.tripbora.web.ApiRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Locale;
import java.util.Set;

import static com.tripbora.security.CourseMemberApiSecurity.CACHE_CONTROL;
import static com.tripbora.security.CourseMemberApiSecurity.MY_BOOKMARKS;
import static com.tripbora.security.CourseMemberApiSecurity.MY_COMMENTS;
import static com.tripbora.security.CourseMemberApiSecurity.MY_COURSES;

/**
 * 회원이 쓴 코스 글, 코스 북마크, 코스 댓글 목록.
 *
 * <p>목록의 원본은 게시글·북마크·댓글이라 커뮤니티가 소유한다. 주소는 코스 API 아래에 있으므로
 * 오류 응답도 커뮤니티 형식이 아니라 회원 코스 API 의 형식을 따른다.
 */
@Slf4j
@RestController
@RequiredArgsConstructor
public class MemberCourseActivityController {
    private static final String COURSE_TYPE = "course";
    private static final String PAGE = "page";

    private final BoardService board;
    private final MyPageBookmarkService bookmarks;
    private final MyPageCommentService comments;
    private final MessageSource messages;

    @GetMapping(path = MY_COURSES, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<MemberCourseActivityResponse<MemberCourseActivityResponse.Course>> myCourses(
            @RequestParam MultiValueMap<String, String> parameters, @AuthenticationPrincipal CustomUserDetails member,
            Locale locale) {
        var result = board.getMyPostsPage(member.getId(), COURSE_TYPE, page(parameters));
        var items = result.posts().stream().map(post -> new MemberCourseActivityResponse.Course(post.getId().toString(),
                post.getTitle(), post.getCreatedAt(), post.getViews(), post.getCommentCount(),
                post.getThemes().stream().map(theme -> new MemberCourseActivityResponse.Theme(
                        theme.getId().toString(), theme.getCode(), theme.getName())).toList(),
                CourseUrls.detail(post.getId()))).toList();
        return ok(activity(items, result.currentPage(), BoardService.MY_POSTS_PAGE_SIZE,
                result.totalCount(), result.totalPages()), language(locale));
    }

    @GetMapping(path = MY_BOOKMARKS, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<MemberCourseActivityResponse<MemberCourseActivityResponse.Bookmark>> myBookmarks(
            @RequestParam MultiValueMap<String, String> parameters, @AuthenticationPrincipal CustomUserDetails member,
            Locale locale) {
        var result = bookmarks.getBookmarks(member.getId(), "community", "all", COURSE_TYPE, page(parameters));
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
        var result = comments.getMyComments(member.getId(), COURSE_TYPE, page(parameters));
        var items = result.getComments().stream().map(MemberCourseActivityController::comment).toList();
        return ok(activity(items, result.getCurrentPage(), MyPageCommentService.PAGE_SIZE,
                result.getTotalCount(), result.getTotalPages()), language(locale));
    }

    private static MemberCourseActivityResponse.Comment comment(MyPageCommentDto comment) {
        String commentId = comment.getCommentId().toString();
        boolean published = comment.isTargetPublished();
        Long courseId = comment.getTargetId();
        return new MemberCourseActivityResponse.Comment(commentId, comment.getContentPreview(), comment.getCreatedAt(),
                comment.isReply(), published && courseId != null ? courseId.toString() : null,
                published ? comment.getTargetTitle() : null,
                published ? CourseUrls.detail(courseId) + "?commentId=" + commentId : null);
    }

    private static int page(MultiValueMap<String, String> parameters) {
        ApiRequest.requireSingleValues(parameters, Set.of(PAGE));
        return (int) ApiRequest.positiveDecimal(parameters.getOrDefault(PAGE, List.of("1")).get(0),
                Integer.MAX_VALUE, PAGE);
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

    @ExceptionHandler(ApiRequest.InvalidParameter.class)
    ResponseEntity<ApiProblem> invalidParameter(ApiRequest.InvalidParameter exception) {
        return ApiProblem.response(CACHE_CONTROL, HttpStatus.BAD_REQUEST, "잘못된 요청", "INVALID_INPUT",
                List.of(new ApiProblem.Violation(exception.field(), exception.code())));
    }

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<ApiProblem> courseAccess(ResponseStatusException exception) {
        if (exception.getStatusCode().equals(HttpStatus.NOT_FOUND)) {
            return ApiProblem.response(CACHE_CONTROL, HttpStatus.NOT_FOUND, "여행 코스를 찾을 수 없습니다.", "NOT_FOUND", null);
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
        log.error("회원 코스 활동 조회 실패 ({}).", exception.getClass().getSimpleName());
        return ApiProblem.response(CACHE_CONTROL, HttpStatus.INTERNAL_SERVER_ERROR, "서버 오류", "INTERNAL_ERROR", null);
    }
}
