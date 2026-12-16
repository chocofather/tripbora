package com.tripbora.controller.admin.api;

import org.springframework.http.HttpStatus;
import org.springframework.util.MultiValueMap;
import org.springframework.web.server.ResponseStatusException;

import java.util.Set;
import jakarta.servlet.http.HttpServletRequest;

/** 관리자 조회의 허용 필터와 기존 목록의 페이지 범위를 적용한다. */
record AdminCourseQuery(String keyword, int requestedPage) {
    static void rejectWriteQuery(HttpServletRequest request) {
        if (request.getQueryString() != null && !request.getQueryString().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "쓰기 요청은 쿼리 매개변수를 지원하지 않습니다.");
        }
    }

    static AdminCourseQuery parse(MultiValueMap<String, String> query, Set<String> allowed) {
        query.forEach((key, values) -> {
            if (!allowed.contains(key) || values.size() != 1) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "지원하지 않거나 중복된 검색 조건입니다.");
            }
        });
        String page = query.getFirst("page");
        int number = 1;
        if (page != null) {
            try {
                number = Integer.parseInt(page);
                if (number < 1 || !page.matches("[0-9]+")) throw new NumberFormatException();
            } catch (NumberFormatException invalid) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "페이지는 양의 정수여야 합니다.");
            }
        }
        String keyword = query.getFirst("keyword");
        return new AdminCourseQuery(keyword == null || keyword.isBlank() ? null : keyword.strip(), number);
    }

    Paging paging(long totalItems, int pageSize, int minimumPages) {
        long totalPages = Math.max(minimumPages, totalItems / pageSize + (totalItems % pageSize == 0 ? 0 : 1));
        int page = (int) Math.max(1, Math.min(requestedPage, totalPages));
        return new Paging(page, pageSize, totalItems, totalPages);
    }

    record Paging(int page, int pageSize, long totalItems, long totalPages) {
        long offset() { return (long) (page - 1) * pageSize; }
    }
}
