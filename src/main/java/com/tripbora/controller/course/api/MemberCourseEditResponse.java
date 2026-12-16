package com.tripbora.controller.course.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.tripbora.dto.CourseDayDto;
import com.tripbora.dto.CourseStopDto;
import com.tripbora.model.CountryCategory;

import java.math.BigDecimal;
import java.util.List;

/** 소유자 편집 화면에 필요한 계약. 계정과 파일 저장소 내부 값은 제외한다. */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record MemberCourseEditResponse(String id, String title, String status, String contentHtml,
                                String countryId, String countryName, String coverImageUrl, List<String> themeIds,
                                List<Day> days, List<Country> countryOptions) {
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Day(String id, int dayNumber, String title, List<Item> items) {
        public static Day from(CourseDayDto day, CoursePublicMedia media) {
            return new Day(textId(day.getId()), day.getDayNumber(), day.getTitle(),
                    day.getItems().stream().map(item -> Item.from(item, media)).toList());
        }
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Item(String destinationId, String itemType, String name, String address, BigDecimal latitude,
                BigDecimal longitude, String regionName, String locationLabel, String countryId, String countryCode,
                String countryName, String thumbnailUrl, boolean imageNoDerivatives, String startTime, String memo) {
        private static Item from(CourseStopDto item, CoursePublicMedia media) {
            String image = item.getImageUrl();
            boolean publicImage = media.isPublicImage(image);
            return new Item(textId(item.getDestinationId()), item.getItemType(), item.getName(), item.getAddress(),
                    item.getLatitude(), item.getLongitude(), item.getRegionName(), item.getLocationLabel(),
                    textId(item.getCountryId()), item.getCountryCode(), item.getCountryName(),
                    publicImage ? image : null, publicImage && item.isImageNoDerivatives(), item.getStartTime(), item.getMemo());
        }
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Country(String id, String name, String code, boolean domestic) {
        public static Country from(CountryCategory country) {
            return new Country(country.getId().toString(), country.getRegionName(), country.getCode(), country.getParentId() == null);
        }
    }

    private static String textId(Long id) {
        return id == null ? null : id.toString();
    }
}
