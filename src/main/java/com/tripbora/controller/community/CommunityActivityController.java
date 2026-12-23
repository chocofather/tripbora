package com.tripbora.controller.community;

import com.tripbora.dto.MyPageCommentDto;
import com.tripbora.dto.MyPageCommunityBookmarkDto;
import com.tripbora.security.CustomUserDetails;
import com.tripbora.service.board.BoardService;
import com.tripbora.service.bookmark.MyPageBookmarkService;
import com.tripbora.service.comment.DestinationCommentService;
import com.tripbora.service.comment.GalleryConsentService;
import com.tripbora.service.comment.MyPageCommentService;
import com.tripbora.service.comment.ReviewImageService;
import lombok.RequiredArgsConstructor;
import org.springframework.context.MessageSource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static com.tripbora.controller.community.CommunityView.*;
import static com.tripbora.security.CommunityApiSecurity.*;

/** 마이페이지의 활동과 리뷰 사진은 세션의 본인 것만 내려준다. */
@RestController
@RequestMapping(produces = MediaType.APPLICATION_JSON_VALUE)
@RequiredArgsConstructor
public class CommunityActivityController {
    private final BoardService board;
    private final MyPageCommentService comments;
    private final MyPageBookmarkService bookmarks;
    private final DestinationCommentService destinations;
    private final ReviewImageService reviewImages;
    private final GalleryConsentService consent;
    private final MessageSource messages;

    record Post(String id, String boardType, String postType, String title, int views, String createdAt, String url) {}
    record Comment(String id, String type, String text, boolean reply, LocalDateTime createdAt,
                   String targetId, String targetTitle, String targetUrl) {}
    record Bookmark(String id, String boardType, String postType, String title, String authorName,
                    Long views, LocalDateTime createdAt, LocalDateTime bookmarkedAt, String url) {}
    record Photo(String id, String url, String status, String reason, String commentId,
                 String reviewText, String destinationId, String destinationName) {}
    record Consent(boolean hasAgreement, boolean canWithdraw, boolean withdrawn, String policyVersionId, String version) {}
    record PhotoPage(List<Photo> items, int page, boolean hasNext, Consent legacyGalleryWithdrawal) {}

    @GetMapping(MY_POSTS)
    public ResponseEntity<Page<List<Post>>> posts(@RequestParam(defaultValue = "all") String type,
            @RequestParam(defaultValue = "1") int page, @AuthenticationPrincipal CustomUserDetails member,
            Locale locale) {
        String normalized = type.toLowerCase(Locale.ROOT);
        if (!Set.of("question", "tip", "course").contains(normalized)) normalized = "all";
        var result = board.getMyPostsPage(member.getId(), normalized, page);
        var rows = result.posts().stream().map(row -> new Post(id(row.getId()), row.getBoardType(), row.getPostType(),
                row.getTitle(), row.getViews(), row.getCreatedAt(),
                // 개인 코스의 이동과 편집은 기존 코스 API가 소유한다.
                "post".equals(row.getBoardType()) ? "/post/" + row.getId() : null)).toList();
        return ok(new Page<>(rows, result.currentPage(), BoardService.MY_POSTS_PAGE_SIZE,
                result.totalCount(), result.totalPages()), locale);
    }

    @GetMapping(MY_COMMENTS)
    public ResponseEntity<Page<List<Comment>>> comments(@RequestParam(defaultValue = "all") String type,
            @RequestParam(defaultValue = "1") int page, @AuthenticationPrincipal CustomUserDetails member,
            Locale locale) {
        var result = comments.getMyComments(member.getId(), type, page);
        Map<Long, Boolean> visibleDestinations = new HashMap<>();
        var rows = result.getComments().stream().map(row -> comment(row, visibleDestinations)).toList();
        return ok(new Page<>(rows, result.getCurrentPage(), MyPageCommentService.PAGE_SIZE,
                result.getTotalCount(), result.getTotalPages()), locale);
    }

    @GetMapping(MY_BOOKMARKS)
    public ResponseEntity<Page<List<Bookmark>>> bookmarks(@RequestParam(defaultValue = "all") String type,
            @RequestParam(defaultValue = "1") int page, @AuthenticationPrincipal CustomUserDetails member,
            Locale locale) {
        var result = bookmarks.getBookmarks(member.getId(), "community", "all", type, page);
        var rows = result.getBookmarks().stream().map(MyPageCommunityBookmarkDto.class::cast).map(row ->
                new Bookmark(id(row.getTargetId()), row.getBoardType(), row.getPostType(), row.getTitle(),
                        row.isWriterWithdrawn() ? messages.getMessage("member.withdrawn", null, locale) : row.getNickname(),
                        row.getViews(), row.getCreatedAt(), row.getBookmarkCreatedAt(),
                        ("course".equals(row.getBoardType()) ? "/courses/" : "/post/") + row.getTargetId())).toList();
        return ok(new Page<>(rows, result.getCurrentPage(), MyPageBookmarkService.PAGE_SIZE,
                result.getTotalCount(), result.getTotalPages()), locale);
    }

    @GetMapping(MY_REVIEW_IMAGES)
    public ResponseEntity<PhotoPage> reviewImages(@RequestParam(defaultValue = "0") int page,
            @AuthenticationPrincipal CustomUserDetails member, Locale locale) {
        int currentPage = Math.min(Math.max(page, 0), 100000);
        var rows = reviewImages.myPhotos(member.getId(), currentPage);
        var items = rows.stream().map(row -> new Photo(id(row.getId()), image(row.getImageUrl()),
                row.getGalleryStatus(), row.getReviewReason(), id(row.getCommentId()), row.getContent(),
                id(row.getDestinationId()), row.getDestinationName())).toList();
        var legacy = consent.legacyWithdrawalState(member.getId());
        return ok(new PhotoPage(items, currentPage, rows.size() == 20,
                new Consent(legacy.hasAgreement(), legacy.canWithdraw(), legacy.withdrawn(),
                        id(legacy.policyVersionId()), legacy.version())), locale);
    }

    private Comment comment(MyPageCommentDto row, Map<Long, Boolean> visibleDestinations) {
        String base = switch (row.getCommentType()) {
            case "post" -> "/post/";
            case "course" -> "/courses/";
            case "destination" -> "/destinations/";
            default -> null;
        };
        boolean published = row.isTargetPublished() && row.getTargetId() != null && base != null
                && (!"destination".equals(row.getCommentType())
                || visibleDestinations.computeIfAbsent(row.getTargetId(), this::isPublicDestination));
        return new Comment(id(row.getCommentId()), row.getCommentType(), row.getContentPreview(), row.isReply(),
                row.getCreatedAt(), published ? id(row.getTargetId()) : null,
                published ? row.getTargetTitle() : null,
                published ? base + row.getTargetId() + "?commentId=" + row.getCommentId() : null);
    }

    private boolean isPublicDestination(Long id) {
        try {
            destinations.requireDestinationAccessible(id, false);
            return true;
        } catch (ResponseStatusException error) {
            if (error.getStatusCode() == HttpStatus.NOT_FOUND) return false;
            throw error;
        }
    }
}
