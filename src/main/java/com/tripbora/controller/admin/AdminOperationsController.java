package com.tripbora.controller.admin;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tripbora.operations.application.AdminDashboardService;
import com.tripbora.operations.application.DestinationThumbnailCacheCleanupService;
import com.tripbora.operations.application.DestinationThumbnailCacheCleanupService.CleanupPlan;
import com.tripbora.operations.application.DestinationThumbnailCacheCleanupService.CleanupResult;
import com.tripbora.operations.application.DestinationThumbnailCacheCleanupService.CleanupTarget;
import com.tripbora.operations.application.DestinationThumbnailCacheCleanupService.PlanChangedException;
import com.tripbora.web.StrictApiJson;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import static com.tripbora.controller.admin.AdminDestinationThumbnailCleanupController.CONFIRM_VALUE;
import static com.tripbora.security.AdminOperationsApiSecurity.DASHBOARD;
import static com.tripbora.security.AdminOperationsApiSecurity.EXECUTE;
import static com.tripbora.security.AdminOperationsApiSecurity.THUMBNAILS;
import static com.tripbora.security.CourseMemberApiSecurity.CACHE_CONTROL;

/** 관리자 홈 집계와 직접 확인한 썸네일 정리만 JSON으로 제공한다. */
@Slf4j
@RestController
@PreAuthorize("hasRole('ADMIN')")
public class AdminOperationsController {
    private static final Pattern BYTE_COUNT = Pattern.compile("0|[1-9][0-9]{0,18}");
    private static final Pattern FINGERPRINT = Pattern.compile("[0-9a-f]{64}");

    private final AdminDashboardService dashboard;
    private final DestinationThumbnailCacheCleanupService cleanup;
    private final ObjectMapper json;

    public AdminOperationsController(AdminDashboardService dashboard, DestinationThumbnailCacheCleanupService cleanup,
                                     ObjectMapper json) {
        this.dashboard = dashboard;
        this.cleanup = cleanup;
        this.json = StrictApiJson.from(json);
    }

    @GetMapping(DASHBOARD)
    public ResponseEntity<AdminDashboardService.Summary> dashboard() {
        return ResponseEntity.ok().cacheControl(CACHE_CONTROL).body(dashboard.summary());
    }

    @GetMapping(THUMBNAILS)
    public ResponseEntity<Plan> preview() {
        return ResponseEntity.ok().cacheControl(CACHE_CONTROL).body(Plan.of(cleanup.plan()));
    }

    @PostMapping(path = EXECUTE, consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<?> execute(@RequestBody byte[] body) throws IOException {
        JsonNode input = json.readTree(body);
        if (input == null || !input.isObject() || input.size() != 4) return invalidInput();
        var count = input.path("expectedFileCount");
        var bytes = input.path("expectedTotalBytes");
        var fingerprint = input.path("planFingerprint");
        var confirmation = input.path("confirm");
        if (!count.isIntegralNumber() || !count.canConvertToInt() || count.intValue() < 0
                || !bytes.isTextual() || !BYTE_COUNT.matcher(bytes.textValue()).matches()
                || !fingerprint.isTextual() || !FINGERPRINT.matcher(fingerprint.textValue()).matches()
                || !confirmation.isTextual()) return invalidInput();
        long totalBytes = Long.parseLong(bytes.textValue());
        if (!CONFIRM_VALUE.equals(confirmation.textValue())) {
            return problem(HttpStatus.BAD_REQUEST, "CONFIRMATION_REQUIRED", "정리하려면 확인 값 DELETE를 입력해 주세요.", null);
        }
        var result = cleanup.executeConfirmed(count.intValue(), totalBytes, fingerprint.textValue());
        return ResponseEntity.ok().cacheControl(CACHE_CONTROL).body(Result.of(result));
    }

    @ExceptionHandler({IOException.class, HttpMessageNotReadableException.class, NumberFormatException.class})
    ResponseEntity<Problem> invalidInput() {
        return problem(HttpStatus.BAD_REQUEST, "INVALID_INPUT", "정리 요청의 입력 형식이 올바르지 않습니다.", null);
    }

    @ExceptionHandler(PlanChangedException.class)
    ResponseEntity<Problem> planChanged(PlanChangedException error) {
        return problem(HttpStatus.CONFLICT, "PLAN_CHANGED", "정리 대상이 바뀌었습니다. 정리 계획을 다시 확인해 주세요.",
                Plan.of(error.getCurrentPlan()));
    }

    @ExceptionHandler(RuntimeException.class)
    ResponseEntity<Problem> failed(RuntimeException error) {
        if (error instanceof AccessDeniedException || error instanceof AuthenticationException) throw error;
        log.warn("관리자 운영 요청 실패: failureType={}", error.getClass().getSimpleName());
        return problem(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "요청을 완료하지 못했습니다.", null);
    }

    private static ResponseEntity<Problem> problem(HttpStatus status, String code, String title, Plan currentPlan) {
        return ResponseEntity.status(status).cacheControl(CACHE_CONTROL).contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(new Problem("about:blank", title, status.value(), code, currentPlan));
    }

    record Target(String version, int width, String relativePath, String bytes) {
        static Target of(CleanupTarget target) {
            return new Target(target.version(), target.width(), target.relativePath().replace('\\', '/'), Long.toString(target.bytes()));
        }
    }

    record Plan(int noDerivativeOriginalCount, int fileCount, String totalBytes, String planFingerprint,
                Map<String, Long> countsByVariant, List<Target> targets) {
        static Plan of(CleanupPlan plan) {
            return new Plan(plan.noDerivativeOriginalCount(), plan.fileCount(), Long.toString(plan.totalBytes()),
                    plan.fingerprint(), plan.countsByVariant(), plan.targets().stream().map(Target::of).toList());
        }
    }

    record Result(Plan plan, List<Target> deleted, String deletedBytes, List<String> failed,
                  boolean targetsGone, boolean originalsKept) {
        static Result of(CleanupResult result) {
            return new Result(Plan.of(result.plan()), result.deleted().stream().map(Target::of).toList(),
                    Long.toString(result.deletedBytes()), result.failed().stream().map(path -> path.replace('\\', '/')).toList(),
                    result.targetsGone(), result.originalsKept());
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Problem(String type, String title, int status, String code, Plan currentPlan) {}
}
