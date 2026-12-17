package com.tripbora.controller.travelinfo;

import com.tripbora.config.i18n.SupportedLanguage;
import com.tripbora.dto.TravelInfoListItemDto;
import com.tripbora.model.TravelInfoContentType;
import com.tripbora.model.TravelInfoScope;
import com.tripbora.service.travelinfo.TravelInfoSearchKeyword;
import com.tripbora.service.travelinfo.TravelInfoService;

import java.util.List;

import static com.tripbora.controller.travelinfo.TravelInfoController.*;

/** 기존 목록의 국내 기본값과 가이드·축제 검색 및 페이지 규칙을 공유한다. */
final class TravelInfoBrowse {
    private TravelInfoBrowse() {}

    record Page(String safeKeyword, TravelInfoScope safeScope, TravelInfoContentType safeContentType,
                List<Long> safeCategoryIds, String safeEventStatus, String safeSort, int safePage, int safeSize,
                List<TravelInfoListItemDto> travelInfoList, long totalCount, int totalPages) {}

    static Page read(TravelInfoService travelInfoService, String keyword, String scope, String contentType,
                     List<String> categoryIdValues, String eventStatus, String sort, int page, int size,
                     SupportedLanguage language, Long currentUserId) {
        String safeKeyword = TravelInfoSearchKeyword.normalize(keyword);
        // 여행정보와 축제·행사는 각각 독립된 화면이다. 유형을 비워 두면 일반 여행정보로 본다.
        TravelInfoContentType parsedContentType = parseEnum(contentType, TravelInfoContentType.class);
        TravelInfoContentType safeContentType =
                parsedContentType == null ? TravelInfoContentType.GENERAL : parsedContentType;
        // 여행가이드는 지역에 매이지 않으므로 scope 가 와도 쓰지 않는다.
        TravelInfoScope safeScope = TravelInfoContentType.GUIDE == safeContentType
                ? null
                : parseEnum(scope, TravelInfoScope.class);
        if (safeScope == null && TravelInfoContentType.GENERAL == safeContentType) {
            // 일반 여행정보에는 '전체'가 없으므로 국내부터 보여 준다.
            safeScope = TravelInfoScope.DOMESTIC;
        }
        List<Long> safeCategoryIds = parsePositiveLongs(categoryIdValues);
        // 행사 상태는 축제·행사 화면에만 있다. 일반 여행정보에서는 값이 와도 쓰지 않는다.
        String safeEventStatus = TravelInfoContentType.FESTIVAL == safeContentType
                ? normalizeEventStatus(eventStatus)
                : null;
        String safeSort = normalizeSort(sort, safeContentType);
        int safePage = Math.max(page, 1);
        int safeSize = normalizeSize(size);
        long offset = (long) (safePage - 1) * safeSize;

        List<TravelInfoListItemDto> travelInfoList = travelInfoService.getPublicList(
                safeScope, safeContentType, safeCategoryIds, safeKeyword,
                safeEventStatus, safeSort, offset, safeSize);
        // 검색·정렬·페이징은 원문 기준 그대로 두고, 보여 줄 제목만 현재 언어로 바꾼다.
        travelInfoService.localizePublicList(travelInfoList, language);
        travelInfoService.populatePublicListBookmarks(travelInfoList, currentUserId);
        long totalCount = travelInfoService.countPublicList(
                safeScope, safeContentType, safeCategoryIds, safeKeyword, safeEventStatus);
        int totalPages = totalCount == 0
                ? 0
                : (int) Math.ceil((double) totalCount / safeSize);
        return new Page(safeKeyword, safeScope, safeContentType, safeCategoryIds, safeEventStatus, safeSort,
                safePage, safeSize, travelInfoList, totalCount, totalPages);
    }
}
