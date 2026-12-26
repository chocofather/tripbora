package com.tripbora.controller.admin.api;

import com.tripbora.controller.community.CommunityApiErrors;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** 커뮤니티 관리자 API 의 오류. 형식은 커뮤니티 API 와 같고, 대상 컨트롤러는 운영 쪽에서 정한다. */
@RestControllerAdvice(assignableTypes = {AdminCommunityModerationController.class, AdminReviewImageApiController.class})
class AdminCommunityApiErrors extends CommunityApiErrors {
}
