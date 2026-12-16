package com.tripbora.controller.admin.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tripbora.controller.course.api.CourseCatalogQuery;
import com.tripbora.controller.course.api.CourseWriteInput;
import com.tripbora.dto.ContentModerationForm;
import com.tripbora.dto.ModeratedContentDto;
import com.tripbora.model.ModerationTargetType;
import com.tripbora.security.CustomUserDetails;
import com.tripbora.service.moderation.ContentModerationService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import static com.tripbora.security.AdminCourseApiSecurity.MODERATIONS;
import static com.tripbora.security.CourseMemberApiSecurity.CACHE_CONTROL;

/** 코스와 코스 댓글의 숨김·복원은 기존 삭제 플래그 및 조치 이력 트랜잭션을 공유한다. */
@RestController
@RequestMapping(path = MODERATIONS, produces = MediaType.APPLICATION_JSON_VALUE)
@PreAuthorize("hasRole('ADMIN')")
public class AdminCourseModerationController {
    private static final int PAGE_SIZE = 20;
    private final ContentModerationService moderation;
    private final ObjectMapper json;

    public AdminCourseModerationController(ContentModerationService moderation, ObjectMapper json) {
        this.moderation = moderation;
        this.json = CourseWriteInput.strictJson(json);
    }

    @GetMapping
    public ResponseEntity<ModerationPage> list(@RequestParam MultiValueMap<String, String> parameters) {
        var query = AdminCourseQuery.parse(parameters, Set.of("targetType", "keyword", "page"));
        var type = targetType(parameters.getOrDefault("targetType", List.of("COURSE")).get(0));
        var paging = query.paging(moderation.countModeratedContents(type, query.keyword()), PAGE_SIZE, 0);
        var items = moderation.getModeratedContents(type, query.keyword(), paging.offset(), PAGE_SIZE)
                .stream().map(ModerationItem::from).toList();
        return ResponseEntity.ok().cacheControl(CACHE_CONTROL).body(new ModerationPage(items, paging));
    }

    @PostMapping("/{targetType}/{targetId}/hide")
    public ResponseEntity<Void> hide(@PathVariable String targetType, @PathVariable String targetId,
                    @RequestBody String body, HttpServletRequest request, @AuthenticationPrincipal CustomUserDetails admin) {
        AdminCourseQuery.rejectWriteQuery(request);
        CourseWriteInput.requireType(request.getContentType(), MediaType.APPLICATION_JSON);
        var command = read(body, Hide.class);
        var form = new ContentModerationForm();
        form.setReason(command.reason());
        form.setAdminNote(command.adminNote());
        moderation.hide(targetType(targetType), CourseCatalogQuery.requiredPublicId(targetId, "targetId"), form, admin.getId());
        return ResponseEntity.noContent().cacheControl(CACHE_CONTROL).build();
    }

    @PostMapping("/{targetType}/{targetId}/restore")
    public ResponseEntity<Void> restore(@PathVariable String targetType, @PathVariable String targetId,
                    @RequestBody String body, HttpServletRequest request, @AuthenticationPrincipal CustomUserDetails admin) {
        AdminCourseQuery.rejectWriteQuery(request);
        CourseWriteInput.requireType(request.getContentType(), MediaType.APPLICATION_JSON);
        var form = new ContentModerationForm();
        form.setReason(read(body, Restore.class).reason());
        moderation.restore(targetType(targetType), CourseCatalogQuery.requiredPublicId(targetId, "targetId"), form, admin.getId());
        return ResponseEntity.noContent().cacheControl(CACHE_CONTROL).build();
    }

    private static ModerationTargetType targetType(String value) {
        return switch (value) {
            case "COURSE" -> ModerationTargetType.COURSE;
            case "COURSE_COMMENT" -> ModerationTargetType.COURSE_COMMENT;
            default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "지원하지 않는 코스 조치 대상입니다.");
        };
    }

    private <T> T read(String body, Class<T> type) {
        try {
            T value = json.readValue(body, type);
            if (value != null) return value;
        } catch (JsonProcessingException ignored) {
            // 입력 본문에 조치 사유와 메모가 담길 수 있으므로 공통 오류 문구를 반환한다.
        }
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "코스 조치 요청의 JSON 객체를 확인해 주세요.");
    }

    private record Hide(String reason, String adminNote) {}
    private record Restore(String reason) {}

    record ModerationPage(List<ModerationItem> items, AdminCourseQuery.Paging paging) {}
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record ModerationItem(String id, ModerationTargetType targetType, String targetId, String parentId,
                          String title, String contentSnippet, String authorId, String authorName,
                          String reason, String adminName, Instant createdAt) {
        static ModerationItem from(ModeratedContentDto row) {
            return new ModerationItem(row.getModerationId().toString(), row.getTargetType(), row.getTargetId().toString(),
                    id(row.getParentId()), row.getTitle(), row.getContentSnippet(), id(row.getAuthorUserId()), row.getAuthorName(),
                    row.getReason(), row.getAdminName(), row.getCreatedAt() == null ? null : row.getCreatedAt().toInstant());
        }

        private static String id(Long id) { return id == null ? null : id.toString(); }
    }
}
