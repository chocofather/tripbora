package com.tripbora.controller.admin;

import com.tripbora.controller.travelinfo.TravelInfoApiErrors;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** 여행정보·행사 관리자 API 의 오류. 형식은 공개 API 와 같고, 대상 컨트롤러는 운영 쪽에서 정한다. */
@RestControllerAdvice(assignableTypes = {AdminTravelInfoApiController.class, AdminEventApiController.class})
class AdminTravelInfoApiErrors extends TravelInfoApiErrors {
}
