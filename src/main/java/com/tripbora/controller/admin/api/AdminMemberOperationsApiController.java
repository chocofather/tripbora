package com.tripbora.controller.admin.api;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tripbora.controller.course.api.CourseCatalogQuery;
import com.tripbora.controller.course.api.CourseWriteInput;
import com.tripbora.dto.SanctionReleaseForm;
import com.tripbora.dto.UserSanctionForm;
import com.tripbora.model.AppealStatus;
import com.tripbora.model.SanctionType;
import com.tripbora.model.UserStatus;
import com.tripbora.security.CustomUserDetails;
import com.tripbora.service.user.AdminAppealService;
import com.tripbora.service.user.AdminUserService;
import com.tripbora.service.user.UserSanctionService;
import com.tripbora.web.StrictApiJson;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Set;

import static com.tripbora.controller.admin.api.AdminMemberResponses.*;
import static com.tripbora.security.AdminMemberApiSecurity.APPEALS;
import static com.tripbora.security.AdminMemberApiSecurity.USERS;
import static com.tripbora.security.CourseMemberApiSecurity.CACHE_CONTROL;

/** 기존 관리자 화면과 동일한 조회 및 제재·이의제기 트랜잭션을 REST에 연결한다. */
@RestController
@PreAuthorize("hasRole('ADMIN')")
public class AdminMemberOperationsApiController {
    private static final int PAGE_SIZE = 20;
    private static final Set<String> LIST_FILTERS = Set.of("keyword", "status", "page");

    private final AdminUserService users;
    private final UserSanctionService sanctions;
    private final AdminAppealService appeals;
    private final ObjectMapper json;

    public AdminMemberOperationsApiController(AdminUserService users, UserSanctionService sanctions,
                                              AdminAppealService appeals, ObjectMapper json) {
        this.users = users;
        this.sanctions = sanctions;
        this.appeals = appeals;
        this.json = StrictApiJson.from(json).enable(DeserializationFeature.FAIL_ON_NUMBERS_FOR_ENUMS);
    }

    @GetMapping(path = USERS, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Page<UserItem>> listUsers(@RequestParam MultiValueMap<String, String> parameters) {
        var query = AdminListQuery.parse(parameters, LIST_FILTERS);
        var status = status(parameters.getFirst("status"), UserStatus.class);
        var paging = query.paging(users.countUsers(query.keyword(), status), PAGE_SIZE, 0);
        var items = users.getUsers(query.keyword(), status, paging.offset(), PAGE_SIZE)
                .stream().map(UserItem::from).toList();
        return readResponse(new Page<>(items, paging));
    }

    @GetMapping(path = USERS + "/{userId}", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<UserDetail> user(@PathVariable String userId) {
        long id = CourseCatalogQuery.requiredPublicId(userId, "userId");
        var user = users.getUser(id);
        var active = sanctions.getActiveSanction(id);
        var history = sanctions.getSanctionHistory(id).stream().map(Sanction::from).toList();
        return readResponse(UserDetail.from(user, active, history));
    }

    @PostMapping(USERS + "/{userId}/restrict")
    public ResponseEntity<Void> restrict(@PathVariable String userId, @RequestBody byte[] body,
                                        HttpServletRequest request, @AuthenticationPrincipal CustomUserDetails admin) {
        var input = command(request, body, Restrict.class);
        var form = new UserSanctionForm();
        form.setType(input.type());
        form.setReason(input.reason());
        form.setAdminNote(input.adminNote());
        form.setExpiresAt(localDateTime(input.expiresAt()));
        sanctions.restrict(CourseCatalogQuery.requiredPublicId(userId, "userId"), form, admin.getId());
        return noContent();
    }

    @PostMapping(USERS + "/{userId}/release")
    public ResponseEntity<Void> release(@PathVariable String userId, @RequestBody byte[] body,
                                       HttpServletRequest request, @AuthenticationPrincipal CustomUserDetails admin) {
        var form = new SanctionReleaseForm();
        form.setReleaseReason(command(request, body, Release.class).releaseReason());
        sanctions.release(CourseCatalogQuery.requiredPublicId(userId, "userId"), form, admin.getId());
        return noContent();
    }

    @GetMapping(path = APPEALS, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Page<AppealItem>> listAppeals(@RequestParam MultiValueMap<String, String> parameters) {
        var query = AdminListQuery.parse(parameters, LIST_FILTERS);
        var status = status(parameters.getFirst("status"), AppealStatus.class);
        if (status == AppealStatus.DRAFT) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "작성 중인 이의제기는 목록에서 조회할 수 없습니다.");
        }
        var paging = query.paging(appeals.countAppeals(status, query.keyword()), PAGE_SIZE, 0);
        var items = appeals.getAppeals(status, query.keyword(), paging.offset(), PAGE_SIZE)
                .stream().map(AppealItem::from).toList();
        return readResponse(new Page<>(items, paging));
    }

    @GetMapping(path = APPEALS + "/{appealId}", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<AppealDetail> appeal(@PathVariable String appealId) {
        return readResponse(AppealDetail.from(appeals.getAppeal(CourseCatalogQuery.requiredPublicId(appealId, "appealId"))));
    }

    @PostMapping(APPEALS + "/{appealId}/approve")
    public ResponseEntity<Void> approve(@PathVariable String appealId, @RequestBody byte[] body,
                                       HttpServletRequest request, @AuthenticationPrincipal CustomUserDetails admin) {
        var input = command(request, body, AppealReply.class);
        appeals.approve(CourseCatalogQuery.requiredPublicId(appealId, "appealId"), input.adminReply(), admin.getId());
        return noContent();
    }

    @PostMapping(APPEALS + "/{appealId}/reject")
    public ResponseEntity<Void> reject(@PathVariable String appealId, @RequestBody byte[] body,
                                      HttpServletRequest request, @AuthenticationPrincipal CustomUserDetails admin) {
        var input = command(request, body, AppealReply.class);
        appeals.reject(CourseCatalogQuery.requiredPublicId(appealId, "appealId"), input.adminReply(), admin.getId());
        return noContent();
    }

    private <T> T command(HttpServletRequest request, byte[] body, Class<T> type) {
        AdminListQuery.rejectWriteQuery(request);
        CourseWriteInput.requireType(request.getContentType(), MediaType.APPLICATION_JSON);
        try {
            T value = json.readValue(body, type);
            if (value != null) return value;
        } catch (IOException ignored) {
            // 신청·조치 사유가 담긴 본문과 파서 예외는 응답에 포함하지 않는다.
        }
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "JSON 요청 본문을 확인해 주세요.");
    }

    private static LocalDateTime localDateTime(String value) {
        if (value == null) return null;
        try {
            return LocalDateTime.parse(value);
        } catch (DateTimeParseException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "종료일시는 시간대 없는 ISO 지역 일시여야 합니다.");
        }
    }

    private static <E extends Enum<E>> E status(String value, Class<E> type) {
        if (value == null || value.equals("ALL")) return null;
        try {
            return Enum.valueOf(type, value);
        } catch (IllegalArgumentException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "지원하지 않는 상태 필터입니다.");
        }
    }

    private static <T> ResponseEntity<T> readResponse(T value) {
        return ResponseEntity.ok().cacheControl(CACHE_CONTROL).body(value);
    }

    private static ResponseEntity<Void> noContent() {
        return ResponseEntity.noContent().cacheControl(CACHE_CONTROL).build();
    }

    private record Restrict(SanctionType type, String reason, String adminNote, String expiresAt) {}
    private record Release(String releaseReason) {}
    private record AppealReply(String adminReply) {}
}
