package com.tripbora.controller.admin;

import org.springframework.web.util.UriComponentsBuilder;

import java.util.Optional;

import static com.tripbora.controller.admin.AdminDestinationController.*;

/**
 * 관리자 여행지 목록의 검색 조건. 요청 값을 그대로 담고, 목록·REST·삭제 뒤 이동이 함께 쓴다.
 *
 * <p>요청 바인딩은 각 Controller 의 {@code @RequestParam} 이 맡는다. 잘못된 숫자의 400 응답과
 * 되풀이된 조건의 변환이 바뀌지 않도록 이 record 로 직접 바인딩하지 않는다.
 */
record AdminDestinationSearch(String scope, String destinationType, String dataStatus, Long continentId,
                              Long countryId, Long cityId, Long regionId, Long districtId, String keyword,
                              String sort, String page, String visibility) {

    /**
     * 알 수 없는 범위·분류·데이터 상태·정렬과 빈 검색어를 기본값으로 바꾼다.
     *
     * <p>지역과 공개 범위는 여기서 고치지 않는다. 목록은 범위에 맞지 않는 지역을 버리고 공개 범위를 채우지만,
     * 삭제 뒤 이동은 받은 값을 그대로 돌려준다.
     */
    AdminDestinationSearch normalized() {
        return new AdminDestinationSearch(
                "domestic".equals(scope) || "overseas".equals(scope) ? scope : null,
                DESTINATION_TYPE_LABELS.containsKey(destinationType) ? destinationType : null,
                ADMIN_DATA_STATUS_LABELS.containsKey(dataStatus) ? dataStatus : null,
                continentId, countryId, cityId, regionId, districtId,
                keyword == null || keyword.isBlank() ? null : keyword.strip(),
                ADMIN_LIST_SORT_LABELS.containsKey(sort) ? sort : DEFAULT_ADMIN_LIST_SORT,
                page, visibility);
    }

    /** 지금 범위에 속한 지역만 남긴다(국내: 시/도·시/군/구, 해외: 대륙·국가·도시). */
    AdminDestinationSearch withRegionsOfScope() {
        boolean domestic = "domestic".equals(scope);
        boolean overseas = "overseas".equals(scope);
        return new AdminDestinationSearch(scope, destinationType, dataStatus,
                overseas ? continentId : null, overseas ? countryId : null, overseas ? cityId : null,
                domestic ? regionId : null, domestic ? districtId : null,
                keyword, sort, page, visibility);
    }

    AdminDestinationSearch withDataStatus(String value) {
        return new AdminDestinationSearch(scope, destinationType, value, continentId, countryId, cityId,
                regionId, districtId, keyword, sort, page, visibility);
    }

    AdminDestinationSearch withVisibility(String value) {
        return new AdminDestinationSearch(scope, destinationType, dataStatus, continentId, countryId, cityId,
                regionId, districtId, keyword, sort, page, value);
    }

    /** 요청한 쪽 번호. 숫자가 아니거나 1보다 작으면 1이다. */
    int requestedPage() {
        if (page == null || page.isBlank()) {
            return 1;
        }
        try {
            return Math.max(Integer.parseInt(page.strip()), 1);
        } catch (NumberFormatException ignored) {
            return 1;
        }
    }

    /**
     * 이 조건의 목록 주소. 기본값(전체·전체 분류·데이터 상태 전체·최신 등록순·1쪽)은 주소에 넣지 않는다.
     *
     * @param targetPage 주소에 넣을 쪽 번호. 조건에 담긴 요청 쪽 번호 대신 쓴다
     */
    String listUrl(int targetPage) {
        return UriComponentsBuilder.fromPath("/admin/destinations")
                .queryParamIfPresent("visibility", Optional.ofNullable(visibility)
                        .filter(value -> "public".equals(value) || "hidden".equals(value) || "all".equals(value)))
                .queryParamIfPresent("scope", Optional.ofNullable(scope))
                .queryParamIfPresent("destinationType", Optional.ofNullable(destinationType))
                .queryParamIfPresent("dataStatus", Optional.ofNullable(dataStatus))
                .queryParamIfPresent("continentId", Optional.ofNullable(continentId))
                .queryParamIfPresent("countryId", Optional.ofNullable(countryId))
                .queryParamIfPresent("cityId", Optional.ofNullable(cityId))
                .queryParamIfPresent("regionId", Optional.ofNullable(regionId))
                .queryParamIfPresent("districtId", Optional.ofNullable(districtId))
                .queryParamIfPresent("keyword", Optional.ofNullable(keyword))
                .queryParamIfPresent("sort", Optional.ofNullable(sort)
                        .filter(value -> !DEFAULT_ADMIN_LIST_SORT.equals(value)))
                .queryParamIfPresent("page", Optional.of(targetPage).filter(value -> value > 1))
                .encode()
                .build()
                .toUriString();
    }
}
