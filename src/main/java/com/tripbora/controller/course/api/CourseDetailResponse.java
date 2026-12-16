package com.tripbora.controller.course.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.tripbora.dto.CourseDetailDto;
import com.tripbora.dto.CourseStopDto;
import com.tripbora.service.course.CourseCatalogService;
import com.tripbora.web.CourseUrls;

import java.time.Instant;
import java.util.List;

/** 기존 상세 렌더링에 필요한 공개 정보와 일정 표시값을 명시한다. */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record CourseDetailResponse(String id, String title, String kind, String authorDisplayName,
                            String summary, String contentHtml, String representativeImageUrl,
                            List<String> countryNames, String regionSummary, List<CourseCatalogResponse.ThemeSummary> themes,
                            int dayCount, String durationLabel, int views, Instant createdAt, Instant updatedAt,
                            String detailUrl, String translationUrl, List<Day> days) {
    public static CourseDetailResponse from(CourseDetailDto course, String author, CoursePublicMedia media) {
        boolean official = "OFFICIAL".equals(course.getCourseKind());
        String detailUrl = CourseUrls.detail(course.getId());
        String image = course.getRepresentativeImageUrl();
        var days = course.getDays().stream().map(day -> new Day(day.getDayNumber(), day.getTitle(),
                day.getItems().stream().map(item -> stop(item, media)).toList())).toList();
        return new CourseDetailResponse(course.getId() == null ? null : course.getId().toString(),
                course.getTitle(), course.getCourseKind(), author,
                official ? course.getSummary() : null, official ? null : media.filterContent(course.getContent(), detailUrl),
                media.isPublicImage(image) && !CourseCatalogService.FALLBACK_IMAGE_URL.equals(image) ? image : null,
                course.getCountryNames(), course.getRegionSummary(), course.getThemes().stream()
                        .map(CourseCatalogResponse.ThemeSummary::from).toList(),
                course.getDayCount(), course.getDurationLabel(), course.getViews(),
                course.getCreatedAt() == null ? null : course.getCreatedAt().toInstant(),
                course.getUpdatedAt() == null ? null : course.getUpdatedAt().toInstant(),
                detailUrl, course.isTranslationAvailable() ? CourseUrls.translation(course.getId()) : null, days);
    }

    private static Stop stop(CourseStopDto stop, CoursePublicMedia media) {
        String destinationId = stop.getDestinationId() == null ? null : stop.getDestinationId().toString();
        boolean publicImage = destinationId != null && media.isPublicImage(stop.getImageUrl());
        String image = publicImage ? stop.getImageUrl()
                : destinationId == null ? null : CourseCatalogService.FALLBACK_IMAGE_URL;
        return new Stop(destinationId, destinationId == null ? null : "/destinations/" + destinationId,
                stop.getItemType(), stop.getVisitOrder(), stop.getName(), stop.getStartTime(),
                stop.getMemo(), stop.getShortDescription(), stop.getLocationLabel(), image,
                publicImage && stop.isImageNoDerivatives(), stop.getGoogleMapsUrl());
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Day(int dayNumber, String title, List<Stop> items) {}

    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Stop(String destinationId, String destinationUrl, String itemType, int visitOrder, String name,
                String startTime, String memo, String shortDescription, String locationLabel, String imageUrl,
                boolean imageNoDerivatives, String googleMapsUrl) {}
}
