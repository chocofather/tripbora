package com.tripbora.controller.user.api;

import com.tripbora.dto.BoardListDto;
import com.tripbora.dto.MyPageCommunityBookmarkDto;
import com.tripbora.dto.MyPageDestinationBookmarkDto;
import com.tripbora.dto.MyPageTravelInfoBookmarkDto;
import com.tripbora.dto.ProfileUpdateForm;
import com.tripbora.security.CustomUserDetails;
import com.tripbora.service.board.BoardService;
import com.tripbora.service.bookmark.MyPageBookmarkService;
import com.tripbora.service.user.MyPageService;
import com.tripbora.service.user.PublicProfileService;
import lombok.RequiredArgsConstructor;
import org.springframework.context.MessageSource;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import static com.tripbora.controller.user.api.AccountApiInput.id;
import static com.tripbora.controller.user.api.AccountApiView.*;
import static com.tripbora.security.AccountApiSecurity.*;

/** 공개 프로필과 본인 전용 마이페이지 조회를 각각의 기존 서비스에 위임한다. */
@RestController
@RequiredArgsConstructor
@RequestMapping(produces = MediaType.APPLICATION_JSON_VALUE)
public class MemberProfileApiController {
    private static final Set<String> PROFILE_CONTENT_TYPES = Set.of("all", "question", "tip", "course");
    private final MyPageService myPage;
    private final PublicProfileService publicProfiles;
    private final BoardService board;
    private final MyPageBookmarkService bookmarks;
    private final MessageSource messages;
    private final AccountApiInput input;

    record PrivateProfile(String nickname, String email, String profileImage) {}
    record PublicProfile(String id, String nickname, String profileImage) {}
    record PublicContent(String id, String kind, String postType, String title, String createdAt, int views,
                         int commentCount, int bookmarkCount, String url) {}
    record PublicProfilePage(PublicProfile profile, List<PublicContent> contents, String type, int page,
                             int pageSize, int totalCount, int totalPages) {}
    record Nickname(String nickname) {}
    record Bookmark(String id, String kind, String title, String region, String scope, String contentType,
                    String categoryId, String categoryName, String authorName, String thumbnailUrl,
                    boolean imageNoDerivatives, LocalDateTime createdAt, LocalDateTime bookmarkedAt, Long views,
                    String url) {}
    record BookmarkPage(List<Bookmark> items, String section, String scope, String type, int page, int pageSize,
                        int totalCount, int totalPages) {}

    @GetMapping(PROFILE)
    public ResponseEntity<PrivateProfile> profile(@AuthenticationPrincipal CustomUserDetails member, Locale locale) {
        var row = myPage.getProfile(member.getId());
        return ok(new PrivateProfile(row.getNickname(), row.getUserEmail(), profileImage(row.getProfileImage())), locale);
    }

    @PutMapping(path = PROFILE, consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Void> updateProfile(@RequestBody byte[] body, @AuthenticationPrincipal CustomUserDetails member) {
        return updateProfile(body, null, member);
    }

    @PutMapping(path = PROFILE, consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<Void> updateProfileMultipart(@RequestPart("profile") byte[] body,
            @RequestPart(value = "profileImageFile", required = false) MultipartFile image,
            @AuthenticationPrincipal CustomUserDetails member) {
        return updateProfile(body, image, member);
    }

    @GetMapping(PUBLIC_PROFILE)
    public ResponseEntity<PublicProfilePage> publicProfile(@PathVariable String userId,
            @RequestParam(defaultValue = "all") String type, @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size, Locale locale) {
        long id = id(userId);
        var row = publicProfiles.getPublicProfile(id);
        String normalized = type.toLowerCase(Locale.ROOT);
        String safeType = PROFILE_CONTENT_TYPES.contains(normalized) ? normalized : "all";
        int safePage = Math.max(page, 1);
        int limit = size <= 0 ? 10 : Math.min(size, 50);
        var items = board.getPublicBoardListByUserId(id, safeType, safePage, limit).stream()
                .map(MemberProfileApiController::publicContent).toList();
        int total = board.getPublicBoardCountByUserId(id, safeType);
        return ok(new PublicProfilePage(new PublicProfile(key(row.getId()), row.getNickname(), profileImage(row.getProfileImage())),
                items, safeType, safePage, limit, total, (int) ((total + (long) limit - 1) / limit)), locale);
    }

    @GetMapping(BOOKMARKS)
    public ResponseEntity<BookmarkPage> bookmarks(@RequestParam(defaultValue = "destination") String section,
            @RequestParam(defaultValue = "all") String scope, @RequestParam(defaultValue = "all") String type,
            @RequestParam(defaultValue = "1") int page, @AuthenticationPrincipal CustomUserDetails member, Locale locale) {
        var rows = bookmarks.getBookmarks(member.getId(), section, scope, type, page);
        bookmarks.localizeTravelInfoBookmarks(rows.getBookmarks(), language(locale));
        var items = rows.getBookmarks().stream().map(row -> bookmark(row, locale)).toList();
        return ok(new BookmarkPage(items, rows.getSection(), rows.getScope(), rows.getType(), rows.getCurrentPage(),
                MyPageBookmarkService.PAGE_SIZE, rows.getTotalCount(), rows.getTotalPages()), locale);
    }

    private ResponseEntity<Void> updateProfile(byte[] body, MultipartFile image, CustomUserDetails member) {
        var form = new ProfileUpdateForm();
        form.setNickname(input.read(body, Nickname.class).nickname());
        form.setProfileImageFile(image);
        myPage.updateProfile(member.getId(), form);
        return done();
    }

    private static PublicContent publicContent(BoardListDto row) {
        return new PublicContent(key(row.getId()), row.getBoardType(), row.getPostType(), row.getTitle(), row.getCreatedAt(),
                row.getViews(), row.getCommentCount(), row.getBookmarkCount(),
                contentPath(row.getBoardType()) + row.getId());
    }

    private Bookmark bookmark(Object row, Locale locale) {
        if (row instanceof MyPageDestinationBookmarkDto destination) {
            return new Bookmark(key(destination.getTargetId()), "destination", destination.getName(), destination.getRegionName(),
                    null, null, null, null, null, image(destination.getThumbnailUrl()),
                    destination.isImageNoDerivatives(), null, destination.getBookmarkCreatedAt(), null,
                    "/destinations/" + destination.getTargetId());
        }
        if (row instanceof MyPageTravelInfoBookmarkDto info) {
            return new Bookmark(key(info.getTargetId()), "travel-info", info.getTitle(), null, info.getScope(),
                    info.getContentType(), key(info.getCategoryId()), info.getCategoryName(), null, image(info.getThumbnailUrl()),
                    false, info.getCreatedAt(), info.getBookmarkCreatedAt(), null, "/travel-info/" + info.getTargetId());
        }
        var content = (MyPageCommunityBookmarkDto) row;
        String author = content.isWriterWithdrawn() ? messages.getMessage("member.withdrawn", null, locale) : content.getNickname();
        return new Bookmark(key(content.getTargetId()), content.getBoardType(), content.getTitle(), null, null,
                content.getPostType(), null, null, author, null, false, content.getCreatedAt(),
                content.getBookmarkCreatedAt(), content.getViews(),
                contentPath(content.getBoardType()) + content.getTargetId());
    }

    private static String contentPath(String kind) {
        return "course".equals(kind) ? "/courses/" : "/post/";
    }
}
