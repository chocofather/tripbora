package com.tripbora.course.contract;

import java.util.List;

/** 여행지 삭제 트랜잭션에서 코스 연결 행의 CASCADE 전후에 사용하는 계약이다. */
public interface DestinationCourseStops {
    /** 연결 행이 사라지기 전에 영향받는 코스를 찾는다. */
    List<Long> getCourseIdsContainingDestination(Long destinationId);

    /** 남은 STOP의 표시 순서를 유지하면서 방문 순번을 1부터 연속되게 복구한다. */
    void resequenceStops(List<Long> courseIds);
}
