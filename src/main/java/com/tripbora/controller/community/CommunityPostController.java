package com.tripbora.controller.community;

import com.tripbora.dto.BoardListDto;
import com.tripbora.dto.PostUpdateRequest;
import com.tripbora.model.PostType;
import com.tripbora.model.UserPost;
import com.tripbora.security.CustomUserDetails;
import com.tripbora.service.board.BoardService;
import com.tripbora.service.post.PostPublicationService;
import com.tripbora.service.post.PostService;
import lombok.RequiredArgsConstructor;
import org.springframework.context.MessageSource;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.net.URI;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import static com.tripbora.controller.community.CommunityView.*;
import static com.tripbora.security.CommunityApiSecurity.*;

/** 게시판과 글쓰기의 기존 조회·소유권·소프트 삭제를 v1에 연결한다. */
@RestController
@RequestMapping(produces = MediaType.APPLICATION_JSON_VALUE)
@RequiredArgsConstructor
public class CommunityPostController {
    private final BoardService board;
    private final PostService posts;
    private final PostPublicationService publication;
    private final CommunityApiInput input;
    private final MessageSource messages;

    record Author(String name, String profileUrl, boolean withdrawn) {}
    record Card(String id, String postType, String title, Author author, String createdAt,
                int views, int commentCount, int bookmarkCount, String url) {}
    record Listing(List<Card> items, int page, int size, long totalCount, int totalPages, List<PostType> postTypes) {}
    record Image(String id, String url) {}
    record Detail(String id, PostType postType, String title, String html, Author author,
                  Instant createdAt, Instant updatedAt, Integer views, List<Image> images,
                  boolean myPost, boolean bookmarked, String titleSourceLanguage, String contentSourceLanguage,
                  boolean translationAvailable, String translationUrl, String url) {}
    record Edit(String id, String title, PostType postType, String content) {}
    record Created(String id) {}

    @GetMapping(POSTS)
    public ResponseEntity<Listing> list(@RequestParam(required = false) String postType,
                                        @RequestParam(defaultValue = "latest") String sort,
                                        @RequestParam(defaultValue = "1") int page,
                                        @RequestParam(defaultValue = "10") int size, Locale locale) {
        int current = Math.max(1, page);
        int limit = Math.min(100, Math.max(1, size));
        var rows = board.getBoardList("post", postType, "all", null, sort, current, limit);
        int count = board.getBoardCount("post", postType, "all", null);
        return ok(new Listing(rows.stream().map(row -> card(row, locale)).toList(), current, limit, count,
                (int) ((count + (long) limit - 1) / limit), Arrays.asList(PostType.values())), locale);
    }

    @GetMapping(POST)
    public ResponseEntity<Detail> detail(@PathVariable String id, @AuthenticationPrincipal CustomUserDetails viewer,
                                         Locale locale) {
        long postId = CommunityApiInput.id(id);
        var row = posts.readPostDetail(postId, viewer == null ? null : viewer.getId());
        String url = "/post/" + id;
        var images = row.getImages() == null ? List.<Image>of() : row.getImages().stream()
                .map(image -> new Image(CommunityView.id(image.getId()), CommunityView.image(image.getImageUrl())))
                .filter(image -> image.url() != null).toList();
        return ok(new Detail(id, row.getPostType(), row.getTitle(), publicHtml(row.getContent(), url),
                author(row.getUserId(), row.getNickname(), row.isWriterWithdrawn(), locale),
                time(row.getCreatedAt()), time(row.getUpdatedAt()), row.getViews(), images, row.isMyPost(),
                row.isBookmarked(), row.getTitleSourceLanguage(), row.getContentSourceLanguage(),
                row.isTranslationAvailable(), row.isTranslationAvailable() ? url + "/translation" : null, url), locale);
    }

    @GetMapping(EDIT)
    public ResponseEntity<Edit> edit(@PathVariable String id, @AuthenticationPrincipal CustomUserDetails member) {
        var row = posts.getPostForEdit(CommunityApiInput.id(id), member.getId());
        return ResponseEntity.ok().cacheControl(PRIVATE)
                .body(new Edit(id, row.getTitle(), row.getPostType(), row.getContent()));
    }

    @PostMapping(value = POSTS, consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Created> create(@RequestBody byte[] body, @AuthenticationPrincipal CustomUserDetails member) {
        return create(body, List.of(), member);
    }

    @PostMapping(value = POSTS, consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<Created> createMultipart(@RequestPart("post") byte[] body,
            @RequestPart(value = "images", required = false) List<MultipartFile> images,
            @AuthenticationPrincipal CustomUserDetails member) {
        return create(body, images == null ? List.of() : images, member);
    }

    @PutMapping(value = POST, consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Void> update(@PathVariable String id, @RequestBody byte[] body,
                                        @AuthenticationPrincipal CustomUserDetails member) {
        posts.updatePost(CommunityApiInput.id(id), member.getId(), input.read(body, PostUpdateRequest.class));
        return ResponseEntity.noContent().cacheControl(PRIVATE).build();
    }

    @DeleteMapping(POST)
    public ResponseEntity<Void> delete(@PathVariable String id, @AuthenticationPrincipal CustomUserDetails member) {
        posts.deletePost(CommunityApiInput.id(id), member.getId());
        return ResponseEntity.noContent().cacheControl(PRIVATE).build();
    }

    private ResponseEntity<Created> create(byte[] body, List<MultipartFile> images, CustomUserDetails member) {
        var form = input.read(body, PostUpdateRequest.class);
        var post = new UserPost();
        post.setUserId(member.getId());
        post.setTitle(form.getTitle());
        post.setPostType(form.getPostType());
        post.setContent(form.getContent());
        String id = CommunityView.id(publication.publish(post, images));
        return ResponseEntity.created(URI.create(POSTS + "/" + id)).cacheControl(PRIVATE).body(new Created(id));
    }

    private Card card(BoardListDto row, Locale locale) {
        return new Card(id(row.getId()), row.getPostType(), row.getTitle(),
                author(row.getUserId(), row.getNickname(), row.isWriterWithdrawn(), locale), row.getCreatedAt(),
                row.getViews(), row.getCommentCount(), row.getBookmarkCount(), "/post/" + row.getId());
    }

    private Author author(Long id, String nickname, boolean withdrawn, Locale locale) {
        if (withdrawn) return new Author(messages.getMessage("member.withdrawn", null, locale), null, true);
        return new Author(nickname, id == null ? null : "/users/" + id, false);
    }
}
