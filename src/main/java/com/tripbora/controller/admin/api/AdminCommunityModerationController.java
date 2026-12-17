package com.tripbora.controller.admin.api;

import com.tripbora.controller.community.CommunityApiInput;
import com.tripbora.controller.community.CommunityView.Page;
import com.tripbora.dto.ContentModerationForm;
import com.tripbora.model.ModerationTargetType;
import com.tripbora.security.CustomUserDetails;
import com.tripbora.service.moderation.ContentModerationService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.List;

import static com.tripbora.controller.community.CommunityView.*;
import static com.tripbora.security.CommunityApiSecurity.MODERATIONS;

/** 게시글과 게시글·여행지 댓글의 숨김·복원에 기존 조치 이력을 사용한다. */
@RestController
@RequestMapping(path = MODERATIONS, produces = MediaType.APPLICATION_JSON_VALUE)
@PreAuthorize("hasRole('ADMIN')")
@RequiredArgsConstructor
public class AdminCommunityModerationController {
    private static final int PAGE_SIZE = 20;
    private final ContentModerationService moderation;
    private final CommunityApiInput input;

    record Item(String id, ModerationTargetType targetType, String targetId, String parentId, String title,
                String contentSnippet, String authorId, String authorName, String reason, String adminName,
                Instant createdAt) {}
    record Hide(String reason, String adminNote) {}
    record Restore(String reason) {}

    @GetMapping
    public ResponseEntity<Page<List<Item>>> list(@RequestParam(defaultValue = "POST") String targetType,
            @RequestParam(defaultValue = "") String keyword, @RequestParam(defaultValue = "1") int page) {
        var type = type(targetType);
        String query = keyword.isBlank() ? null : keyword.strip();
        long total = moderation.countModeratedContents(type, query);
        int pages = (int) Math.min(Integer.MAX_VALUE, Math.ceil((double) total / PAGE_SIZE));
        int current = Math.max(1, Math.min(page, pages));
        var items = moderation.getModeratedContents(type, query, (long) (current - 1) * PAGE_SIZE, PAGE_SIZE)
                .stream().map(row -> new Item(id(row.getModerationId()), row.getTargetType(), id(row.getTargetId()),
                        id(row.getParentId()), row.getTitle(), row.getContentSnippet(), id(row.getAuthorUserId()),
                        row.getAuthorName(), row.getReason(), row.getAdminName(), time(row.getCreatedAt()))).toList();
        return ResponseEntity.ok().cacheControl(PRIVATE).body(new Page<>(items, current, PAGE_SIZE, total, pages));
    }

    @PostMapping(path = "/{targetType}/{targetId}/hide", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Void> hide(@PathVariable String targetType, @PathVariable String targetId,
            @RequestBody byte[] body, @AuthenticationPrincipal CustomUserDetails admin) {
        var command = input.read(body, Hide.class);
        var form = new ContentModerationForm();
        form.setReason(command.reason());
        form.setAdminNote(command.adminNote());
        moderation.hide(type(targetType), CommunityApiInput.id(targetId), form, admin.getId());
        return ResponseEntity.noContent().cacheControl(PRIVATE).build();
    }

    @PostMapping(path = "/{targetType}/{targetId}/restore", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Void> restore(@PathVariable String targetType, @PathVariable String targetId,
            @RequestBody byte[] body, @AuthenticationPrincipal CustomUserDetails admin) {
        var form = new ContentModerationForm();
        form.setReason(input.read(body, Restore.class).reason());
        moderation.restore(type(targetType), CommunityApiInput.id(targetId), form, admin.getId());
        return ResponseEntity.noContent().cacheControl(PRIVATE).build();
    }

    private static ModerationTargetType type(String value) {
        return switch (value) {
            case "POST" -> ModerationTargetType.POST;
            case "POST_COMMENT" -> ModerationTargetType.POST_COMMENT;
            case "DESTINATION_COMMENT" -> ModerationTargetType.DESTINATION_COMMENT;
            default -> throw new IllegalArgumentException("지원하지 않는 커뮤니티 조치 대상입니다.");
        };
    }
}
