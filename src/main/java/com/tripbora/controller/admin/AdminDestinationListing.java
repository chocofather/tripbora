package com.tripbora.controller.admin;

import com.tripbora.dto.AdminDestinationDataStatusCounts;
import com.tripbora.dto.AdminDestinationListItemDto;
import com.tripbora.model.CountryCategory;
import com.tripbora.service.category.CountryCategoryService;
import com.tripbora.service.destination.DestinationService;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

import static com.tripbora.controller.admin.AdminDestinationController.*;

/** 관리자 목록의 검색·가시성·지역·데이터 상태 조건을 MVC와 REST에서 공유한다. */
final class AdminDestinationListing {
    private AdminDestinationListing() {}

    record Result(String type, Long continentId, Long countryId, Long cityId, Long regionId,
                   Long districtId, String searchKeyword, String selectedDestinationType, String selectedSort,
                   String selectedDataStatus, String selectedVisibility, Long koreaId, CountryCategory selectedDistrict,
                   int totalCount, int totalPages, int currentPage, long offset, List<AdminDestinationListItemDto> destinationList,
                   AdminDestinationDataStatusCounts statusCounts, AdminDestinationDataStatusCounts dataStatusCounts, int hiddenCount) {}

    static Result find(DestinationService destinationService, CountryCategoryService countryCategoryService,
                       String scope, String destinationType, String dataStatus, Long continentId, Long countryId,
                       Long cityId, Long regionId, Long districtId, String keyword, String sort,
                       String page, String visibility) {
        // 공백만 입력한 검색어는 검색 조건 없음으로 본다.
        String searchKeyword = (keyword == null || keyword.isBlank()) ? null : keyword.strip();
        // 알 수 없는 값은 조건 없음(전체 범위·전체 분류·최신 등록순)으로 본다.
        String type = "domestic".equals(scope) || "overseas".equals(scope) ? scope : null;
        String selectedDestinationType = DESTINATION_TYPE_LABELS.containsKey(destinationType) ? destinationType : null;
        String selectedSort = ADMIN_LIST_SORT_LABELS.containsKey(sort) ? sort : DEFAULT_ADMIN_LIST_SORT;
        String selectedDataStatus = ADMIN_DATA_STATUS_LABELS.containsKey(dataStatus) ? dataStatus : null;
        // 명시적인 전체(all)와 미지정을 구분한다. 데이터 상태 조회의 기본 대상은 공개 여행지다.
        String selectedVisibility = "public".equals(visibility) || "hidden".equals(visibility)
                || "all".equals(visibility) ? visibility : (selectedDataStatus == null ? null : "public");
        Boolean publicVisible = "public".equals(selectedVisibility) ? Boolean.TRUE
                : "hidden".equals(selectedVisibility) ? Boolean.FALSE : null;
        // 지역 조건은 지금 범위에 속한 것만 쓴다(국내: 시/도·시/군/구, 해외: 대륙·국가·도시).
        if (!"domestic".equals(type)) {
            regionId = null;
            districtId = null;
        }
        if (!"overseas".equals(type)) {
            continentId = null;
            countryId = null;
            cityId = null;
        }

        List<Long> regionIds;
        Long koreaId = countryCategoryService.getKoreaRootId();
        CountryCategory selectedDistrict = null;

        // 국내 하위 지역은 선택한 시/도의 실제 자식일 때만 사용한다.
        if ("domestic".equals(type) && regionId != null && districtId != null) {
            CountryCategory district = countryCategoryService.getById(districtId);
            if (district != null && Objects.equals(district.getParentId(), regionId)) {
                selectedDistrict = district;
            }
        }

        // 1. 최하위 선택 우선
        if (selectedDistrict != null) {
            regionIds = countryCategoryService.getAllRegionIdsUnder(selectedDistrict.getId());
        } else if (regionId != null) {
            regionIds = countryCategoryService.getAllRegionIdsUnder(regionId);
        } else if (cityId != null) {
            regionIds = countryCategoryService.getAllRegionIdsUnder(cityId);
        } else if (countryId != null) {
            regionIds = countryCategoryService.getAllRegionIdsUnder(countryId);
        } else if (continentId != null) {
            regionIds = countryCategoryService.getAllRegionIdsUnder(continentId);
        } else if ("domestic".equals(type)) {
            regionIds = koreaId != null ? countryCategoryService.getAllRegionIdsUnder(koreaId) : Collections.emptyList();
        } else if ("overseas".equals(type)) {
            regionIds = new ArrayList<>();
            for (Long id : countryCategoryService.getOverseasRootIds()) {
                regionIds.addAll(countryCategoryService.getAllRegionIdsUnder(id));
            }
        } else {
            // 전체 리스트 (국내 + 해외)
            regionIds = new ArrayList<>();
            if (koreaId != null) {
                regionIds.addAll(countryCategoryService.getAllRegionIdsUnder(koreaId));
            }
            for (Long id : countryCategoryService.getOverseasRootIds()) {
                regionIds.addAll(countryCategoryService.getAllRegionIdsUnder(id));
            }
        }

        int totalCount = publicVisible == null
                ? destinationService.countAdminDestinations(regionIds, selectedDestinationType, selectedDataStatus, searchKeyword)
                : destinationService.countAdminDestinations(regionIds, selectedDestinationType, selectedDataStatus, searchKeyword, publicVisible);
        int totalPages = (int) ((totalCount + (long) ADMIN_LIST_PAGE_SIZE - 1) / ADMIN_LIST_PAGE_SIZE);
        int currentPage = totalPages == 0 ? 1 : Math.min(parsePage(page), totalPages);
        long offset = (long) (currentPage - 1) * ADMIN_LIST_PAGE_SIZE;
        var destinationList = publicVisible == null
                ? destinationService.getAdminDestinationPage(regionIds, selectedDestinationType, selectedDataStatus,
                        searchKeyword, selectedSort, offset, ADMIN_LIST_PAGE_SIZE)
                : destinationService.getAdminDestinationPage(regionIds, selectedDestinationType, selectedDataStatus,
                        searchKeyword, selectedSort, offset, ADMIN_LIST_PAGE_SIZE, publicVisible);
        AdminDestinationDataStatusCounts statusCounts = publicVisible == null
                ? destinationService.getAdminDestinationDataStatusCounts(regionIds, selectedDestinationType, searchKeyword)
                : destinationService.getAdminDestinationDataStatusCounts(regionIds, selectedDestinationType, searchKeyword, publicVisible);
        // 기본 전체 목록에서도 데이터 상태 배지는 클릭 후 조회할 공개 범위로 집계한다.
        AdminDestinationDataStatusCounts dataStatusCounts = selectedVisibility == null
                ? destinationService.getAdminDestinationDataStatusCounts(regionIds, selectedDestinationType, searchKeyword, true)
                : statusCounts;
        int hiddenCount = selectedDataStatus == null ? statusCounts.getHidden()
                : Boolean.FALSE.equals(publicVisible) ? totalCount
                : destinationService.countAdminDestinations(regionIds, selectedDestinationType, selectedDataStatus, searchKeyword, false);
        return new Result(type, continentId, countryId, cityId, regionId, districtId, searchKeyword,
                selectedDestinationType, selectedSort, selectedDataStatus, selectedVisibility, koreaId,
                selectedDistrict, totalCount, totalPages, currentPage, offset, destinationList, statusCounts,
                dataStatusCounts, hiddenCount);
    }
}
