package com.tripbora.controller.admin.api;

import com.tripbora.controller.diary.api.DiaryApiErrors;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** 일기 관리자 API 의 오류. 형식과 우선순위는 일기 API 와 같고, 대상 컨트롤러는 운영 쪽에서 정한다. */
@Order(Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice(assignableTypes = AdminDiaryApiController.class)
class AdminDiaryApiErrors extends DiaryApiErrors {
}
