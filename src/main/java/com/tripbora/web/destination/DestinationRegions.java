package com.tripbora.web.destination;

import com.tripbora.model.CountryCategory;
import com.tripbora.service.category.CountryCategoryService;
import lombok.RequiredArgsConstructor;

import java.util.List;

/**
 * 여행지 목록의 지역 선택 규칙. 전체 화면, 지역 조각, 목록 조각이 함께 쓴다.
 *
 * <p>국내는 대한민국 → 시/도(3단계) → 구/군(4단계), 해외는 대륙(1단계) → 국가(2단계) → 도시(3단계)다.
 * 지역 메뉴는 {@code domestic} 만 국내로 보고, 여행지 조회 범위는 {@code overseas} 만 해외로 본다.
 * 알 수 없는 type 에서 둘이 어긋나는 것은 기존 동작이라 그대로 둔다.
 */
@RequiredArgsConstructor
final class DestinationRegions {
    private static final Selection NOTHING_SELECTED = new Selection(null, null, null);

    private final CountryCategoryService countryCategoryService;

    /**
     * 고른 지역에 따라 달라지는 표시 값.
     *
     * @param cityId      상단 지역 메뉴에서 선택된 지역
     * @param subregions  그 아래에 보여 줄 하위 지역. 보여 주지 않으면 null
     * @param subregionId 하위 지역에서 선택된 지역
     */
    record Selection(Long cityId, List<CountryCategory> subregions, Long subregionId) {}

    Selection select(String type, Long regionId) {
        if (regionId == null) {
            return NOTHING_SELECTED;
        }
        CountryCategory region = countryCategoryService.getById(regionId);
        int depth = region.getDepth();
        if (isDomesticMenu(type)) {
            if (depth == 3) {
                return new Selection(regionId, countryCategoryService.getSubregions(regionId, 4), null);
            }
            if (depth == 4) {
                Long provinceId = parentIdOf(region);
                return new Selection(provinceId, countryCategoryService.getSubregions(provinceId, 4), regionId);
            }
            return NOTHING_SELECTED;
        }
        if (depth == 1) {
            return new Selection(regionId, null, null);
        }
        if (depth == 2) {
            List<CountryCategory> childCities = countryCategoryService.getSubregions(regionId, 3);
            return new Selection(regionId, childCities.isEmpty() ? null : childCities, null);
        }
        if (depth == 3) {
            // 도시를 고르면 같은 국가의 도시들을 하위 지역으로 보여 주고 고른 도시를 표시한다.
            return new Selection(regionId, countryCategoryService.getSubregions(parentIdOf(region), 3), regionId);
        }
        return NOTHING_SELECTED;
    }

    /** 상단 지역 메뉴. 해외에서 1~3단계가 아닌 지역을 고르면 보여 줄 메뉴가 없어 null 이다. */
    List<CountryCategory> menu(String type, Long regionId) {
        if (isDomesticMenu(type)) {
            Long koreaId = countryCategoryService.getKoreaRootId();
            return koreaId == null ? List.of() : countryCategoryService.getSubregions(koreaId, 3);
        }
        if (regionId == null) {
            return countryCategoryService.getOverseasRootIds().stream()
                    .map(countryCategoryService::getById)
                    .toList();
        }
        CountryCategory region = countryCategoryService.getById(regionId);
        return switch (region.getDepth()) {
            case 1 -> countryCategoryService.getSubregions(regionId, 2);
            case 2 -> countryCategoryService.getSubregions(region.getParentId(), 2);
            case 3 -> countryCategoryService.getSubregions(parentIdOf(region), 3);
            default -> null;
        };
    }

    /** 여행지를 조회할 지역. 고른 지역이 없으면 국내 또는 해외 전체다. */
    List<Long> searchRange(String type, Long regionId) {
        if (regionId != null) {
            return countryCategoryService.getAllRegionIdsUnder(regionId);
        }
        List<Long> rootIds = "overseas".equals(type)
                ? countryCategoryService.getOverseasRootIds()
                : countryCategoryService.getDomesticRootIds();
        return rootIds.stream()
                .flatMap(id -> countryCategoryService.getAllRegionIdsUnder(id).stream())
                .toList();
    }

    private static boolean isDomesticMenu(String type) {
        return "domestic".equals(type);
    }

    private Long parentIdOf(CountryCategory region) {
        return countryCategoryService.getById(region.getParentId()).getId();
    }
}
