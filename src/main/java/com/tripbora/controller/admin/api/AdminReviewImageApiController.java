package com.tripbora.controller.admin.api;

import com.tripbora.controller.community.CommunityApiInput;
import com.tripbora.dto.ReviewDestinationAdminDto;
import com.tripbora.dto.ReviewImageAdminDto;
import com.tripbora.security.CustomUserDetails;
import com.tripbora.service.comment.ReviewImageService;
import com.tripbora.service.comment.ReviewPhotoAdminService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.tripbora.controller.community.CommunityView.*;
import static com.tripbora.security.CommunityApiSecurity.REVIEW_IMAGES;

/** 사진 심사의 목록과 HTML 폼 작업을 기존 심사 서비스에 연결한다. */
@RestController
@RequestMapping(path = REVIEW_IMAGES, produces = MediaType.APPLICATION_JSON_VALUE)
@PreAuthorize("hasRole('ADMIN')")
@RequiredArgsConstructor
public class AdminReviewImageApiController {
    private static final Set<String> STATUSES = Set.of("NONE", "PENDING", "APPROVED", "REJECTED", "REVOKED");
    private final ReviewPhotoAdminService queue;
    private final ReviewImageService images;
    private final CommunityApiInput input;

    record Photo(String id, String url, String status, String reviewReason, String authorId, String authorName,
                 String commentId, String reviewText, String destinationId, String destinationName,
                 LocalDateTime createdAt, boolean approvable, boolean rejectable, boolean revocable,
                 String eligibilityMessage) {}
    record Group(Photo review, List<Photo> photos) {}
    record Queue(List<Group> groups, Map<String, Long> counts, int page, boolean hasNext) {}
    record Destination(String id, String name, String region, String categories, long total, long pending,
                       long approved, long rejected, long revoked, long none, long reviewCount, long userCount) {}
    record Destinations(List<Destination> items, int page, boolean hasNext) {}
    record Review(String action, String reason) {}
    record Batch(List<String> ids, String action, String reason) {
        List<Long> photoIds() {
            if (ids == null || ids.isEmpty() || ids.size() > 100) throw new IllegalArgumentException();
            return ids.stream().map(CommunityApiInput::id).toList();
        }
    }

    @GetMapping
    public ResponseEntity<Queue> list(@RequestParam(defaultValue = "PENDING") String status,
            @RequestParam(defaultValue = "") String q, @RequestParam(defaultValue = "0") int page) {
        if (!STATUSES.contains(status)) throw new IllegalArgumentException();
        int current = Math.max(0, page);
        var result = queue.list(status, search(q), current);
        var groups = result.groups().stream().map(group -> new Group(photo(group.getReview()),
                group.getPhotos().stream().map(AdminReviewImageApiController::photo).toList())).toList();
        return ResponseEntity.ok().cacheControl(PRIVATE).body(new Queue(groups, result.counts(), current, result.hasNext()));
    }

    @GetMapping("/destinations")
    public ResponseEntity<Destinations> destinations(@RequestParam(defaultValue = "") String q,
            @RequestParam(defaultValue = "pending") String sort, @RequestParam(defaultValue = "0") int page) {
        if (!Set.of("pending", "latest").contains(sort)) throw new IllegalArgumentException();
        int current = Math.max(0, page);
        var result = queue.destinations(search(q), sort, current);
        var items = result.destinations().stream().map(AdminReviewImageApiController::destination).toList();
        return ResponseEntity.ok().cacheControl(PRIVATE).body(new Destinations(items, current, result.hasNext()));
    }

    @GetMapping("/destinations/{destinationId}")
    public ResponseEntity<Destination> destination(@PathVariable String destinationId) {
        return ResponseEntity.ok().cacheControl(PRIVATE)
                .body(destination(queue.summary(CommunityApiInput.id(destinationId))));
    }

    @PostMapping(path = "/{imageId}/review", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Void> review(@PathVariable String imageId, @RequestBody byte[] body,
            @AuthenticationPrincipal CustomUserDetails admin) {
        var command = input.read(body, Review.class);
        images.review(CommunityApiInput.id(imageId), admin.getId(), command.action(), command.reason());
        return ResponseEntity.noContent().cacheControl(PRIVATE).build();
    }

    @PostMapping(path = "/batch", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ReviewPhotoAdminService.Result> batch(@RequestBody byte[] body,
            @AuthenticationPrincipal CustomUserDetails admin) {
        var command = input.read(body, Batch.class);
        return ResponseEntity.ok().cacheControl(PRIVATE)
                .body(queue.batch(command.photoIds(), admin.getId(), command.action(), command.reason()));
    }

    @PostMapping(path = "/destinations/{destinationId}/batch", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ReviewPhotoAdminService.Result> destinationBatch(@PathVariable String destinationId,
            @RequestBody byte[] body, @AuthenticationPrincipal CustomUserDetails admin) {
        var command = input.read(body, Batch.class);
        return ResponseEntity.ok().cacheControl(PRIVATE).body(queue.batchForDestination(
                CommunityApiInput.id(destinationId), command.photoIds(), admin.getId(), command.action(), command.reason()));
    }

    private static String search(String q) {
        if (q.length() > 100) throw new IllegalArgumentException();
        return q.strip();
    }

    private static Photo photo(ReviewImageAdminDto row) {
        return new Photo(id(row.getId()), image(row.getImageUrl()), row.getGalleryStatus(), row.getReviewReason(),
                id(row.getUserId()), row.getNickname(), id(row.getCommentId()), row.getContent(),
                id(row.getDestinationId()), row.getDestinationName(), row.getCreatedAt(), row.isApprovable(),
                row.isRejectable(), row.isRevocable(), row.getEligibilityMessage());
    }

    private static Destination destination(ReviewDestinationAdminDto row) {
        return new Destination(id(row.getDestinationId()), row.getDestinationName(), row.getRegionName(),
                row.getCategoryNames(), row.getTotal(), row.getPending(), row.getApproved(), row.getRejected(),
                row.getRevoked(), row.getNone(), row.getReviewCount(), row.getUserCount());
    }
}
