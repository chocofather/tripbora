package com.tripbora.course.contract;

import com.tripbora.dto.CourseDetailDto;

/** 여행 일정이 코스를 복사할 때 쓰는 읽기 전용 계약이다. 호출자의 트랜잭션이 있으면 그 안에서 읽는다. */
public interface CoursePlanTemplates {
    /**
     * 게시 중이고 삭제되지 않은 코스를 일정 순서대로 읽는다. 조회수나 원본 코스를 변경하지 않는다.
     *
     * @throws org.springframework.web.server.ResponseStatusException 가져올 수 없는 코스면 404
     */
    CourseDetailDto getCourseForPlan(Long courseId);
}
