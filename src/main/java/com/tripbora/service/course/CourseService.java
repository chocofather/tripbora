package com.tripbora.service.course;

import com.tripbora.config.i18n.SupportedLanguage;
import com.tripbora.course.contract.DestinationCourseStops;
import com.tripbora.dto.CourseDetailDto;
import com.tripbora.dto.CourseCreateRequest;
import com.tripbora.dto.CourseEditDto;
import com.tripbora.dto.CourseUpdateRequest;
import com.tripbora.dto.HomePopularCourseDto;
import com.tripbora.dto.CourseThemeDto;

import java.util.List;
import java.util.Optional;

public interface CourseService extends DestinationCourseStops {
    /** 공개 코스의 일정 복사 전용 조회. 조회수나 원본 코스를 변경하지 않는다. */
    CourseDetailDto getCourseForPlan(Long courseId);
    List<CourseThemeDto> getCourseThemes();
    List<com.tripbora.model.CountryCategory> getCourseCountries(SupportedLanguage requestedLanguage);

    /** STOP 이름은 요청 언어로 바꿔 담는다. 코스 제목·소개·작성자는 원문 그대로 둔다. */
    CourseDetailDto getCourseDetail(Long courseId, Long currentUserId,
                                    SupportedLanguage requestedLanguage);

    /** 게시·미삭제 코스의 공개 상세 정보만 읽는다. 조회수와 회원별 상태는 건드리지 않는다. */
    Optional<CourseDetailDto> findPublicCourseDetail(Long courseId, SupportedLanguage requestedLanguage);

    /** 공개 코스의 로그인 회원 상태만 조회한다. 조회수와 저장 상태를 변경하지 않는다. */
    Optional<ViewerState> findViewerState(Long courseId, Long userId);

    record ViewerState(boolean bookmarked, boolean owned) {}

    /** 호출자의 북마크 쓰기 트랜잭션에서 활성 공개 코스를 잠근다. */
    void requireBookmarkableCourseForUpdate(Long courseId);

    CourseEditDto getCourseForEdit(Long courseId, Long userId,
                                   SupportedLanguage requestedLanguage);

    List<HomePopularCourseDto> getPopularCoursesForHome(SupportedLanguage requestedLanguage);

    Long createCourse(CourseCreateRequest request, Long userId);

    void updateCourse(Long courseId, Long userId, CourseUpdateRequest request);

    void deleteCourse(Long courseId, Long userId);

    CourseEditDto prepareFormForRetry(String title, String content, Long countryId,
                                     List<com.tripbora.dto.CourseDayForm> days);

}
