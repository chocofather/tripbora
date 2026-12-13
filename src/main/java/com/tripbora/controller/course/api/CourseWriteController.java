package com.tripbora.controller.course.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tripbora.security.CustomUserDetails;
import com.tripbora.service.course.CourseService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.net.URI;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import static com.tripbora.security.CourseMemberApiSecurity.CACHE_CONTROL;
import static com.tripbora.security.CourseMemberApiSecurity.COURSE_COLLECTION;
import static com.tripbora.security.CourseMemberApiSecurity.COURSE_RESOURCE;

/** 세션 사용자로 기존 여행자 코스 쓰기 서비스를 호출한다. */
@Slf4j
@RestController
public class CourseWriteController {
    private final CourseService courses;
    private final CourseWriteInput input;
    private final CourseWriteReplay replay = new CourseWriteReplay();

    public CourseWriteController(CourseService courses, ObjectMapper json) {
        this.courses = courses;
        this.input = new CourseWriteInput(json);
    }

    @PostMapping(COURSE_COLLECTION)
    ResponseEntity<Created> create(HttpServletRequest request, @AuthenticationPrincipal CustomUserDetails member) {
        UUID key = key(request);
        var payload = input.read(request, true);
        var form = payload.create();
        var signature = new CourseWriteReplay.Signature(request.getMethod(), null, payload.hash());
        Long id = replay.execute(request.getSession(), member.getId(), key, signature,
                () -> Objects.requireNonNull(courses.createCourse(form, member.getId())));
        return ResponseEntity.created(URI.create(COURSE_COLLECTION + "/" + id)).cacheControl(CACHE_CONTROL)
                .contentType(MediaType.APPLICATION_JSON).body(new Created(id.toString()));
    }

    @PutMapping(COURSE_RESOURCE)
    ResponseEntity<Void> replace(@PathVariable String courseId, HttpServletRequest request,
                                 @AuthenticationPrincipal CustomUserDetails member) {
        long id = CourseCatalogQuery.requiredPublicId(courseId, "courseId");
        UUID key = key(request);
        var payload = input.read(request, false);
        var form = payload.update();
        var signature = new CourseWriteReplay.Signature(request.getMethod(), id, payload.hash());
        replay.execute(request.getSession(), member.getId(), key, signature, () -> {
            courses.updateCourse(id, member.getId(), form);
            return null;
        });
        return ResponseEntity.noContent().cacheControl(CACHE_CONTROL).build();
    }

    @DeleteMapping(COURSE_RESOURCE)
    ResponseEntity<Void> delete(@PathVariable String courseId, HttpServletRequest request,
                                @AuthenticationPrincipal CustomUserDetails member) {
        long id = CourseCatalogQuery.requiredPublicId(courseId, "courseId");
        UUID key = key(request);
        requireEmptyBody(request);
        var signature = new CourseWriteReplay.Signature(request.getMethod(), id, null);
        replay.execute(request.getSession(), member.getId(), key, signature, () -> {
            courses.deleteCourse(id, member.getId());
            return null;
        });
        return ResponseEntity.noContent().cacheControl(CACHE_CONTROL).build();
    }

    private static void requireEmptyBody(HttpServletRequest request) {
        try {
            if (request.getInputStream().read() != -1) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "DELETE 요청에는 본문을 보내지 마세요.");
            }
        } catch (IOException error) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "DELETE 요청을 읽을 수 없습니다.");
        }
    }

    private UUID key(HttpServletRequest request) {
        if (request.getQueryString() != null && !request.getQueryString().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "쓰기 요청은 쿼리 매개변수를 지원하지 않습니다.");
        }
        return CourseWriteReplay.requireKey(Collections.list(request.getHeaders(CourseWriteReplay.KEY_HEADER)));
    }

    @ExceptionHandler(CourseCatalogQuery.InvalidParameter.class)
    ResponseEntity<CourseApiProblem> invalidId(CourseCatalogQuery.InvalidParameter error) {
        return CourseApiProblem.response(CACHE_CONTROL, HttpStatus.BAD_REQUEST, "잘못된 요청", "INVALID_INPUT",
                List.of(new CourseApiProblem.Violation(error.field, error.code)));
    }

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<CourseApiProblem> rejected(ResponseStatusException error) {
        return switch (error.getStatusCode().value()) {
            case 400 -> problem(HttpStatus.BAD_REQUEST,
                    error.getReason() == null ? "잘못된 요청" : error.getReason(), "INVALID_INPUT");
            case 403 -> problem(HttpStatus.FORBIDDEN, "접근 권한이 없습니다.", "FORBIDDEN");
            case 404 -> problem(HttpStatus.NOT_FOUND, "여행 코스를 찾을 수 없습니다.", "NOT_FOUND");
            case 409 -> problem(HttpStatus.CONFLICT, "요청을 다시 실행할 수 없습니다.", "WRITE_REPLAY_CONFLICT");
            case 415 -> problem(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "지원하지 않는 요청 형식입니다.", "UNSUPPORTED_MEDIA_TYPE");
            case 429 -> problem(HttpStatus.TOO_MANY_REQUESTS, "현재 세션의 쓰기 요청 한도에 도달했습니다.", "WRITE_KEY_LIMIT");
            default -> failed(error);
        };
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    ResponseEntity<CourseApiProblem> uploadLimit() {
        return problem(HttpStatus.PAYLOAD_TOO_LARGE, "업로드 용량을 초과했습니다.", "PAYLOAD_TOO_LARGE");
    }

    @ExceptionHandler(RuntimeException.class)
    ResponseEntity<CourseApiProblem> failed(RuntimeException error) {
        if (error instanceof AuthenticationException || error instanceof AccessDeniedException) throw error;
        log.error("코스 쓰기 실패 ({}).", error.getClass().getSimpleName());
        return problem(HttpStatus.INTERNAL_SERVER_ERROR, "서버 오류", "INTERNAL_ERROR");
    }

    private static ResponseEntity<CourseApiProblem> problem(HttpStatus status, String title, String code) {
        return CourseApiProblem.response(CACHE_CONTROL, status, title, code, null);
    }

    record Created(String id) {}
}
