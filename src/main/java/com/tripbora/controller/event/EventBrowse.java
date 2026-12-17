package com.tripbora.controller.event;

import com.tripbora.config.i18n.SupportedLanguage;
import com.tripbora.model.Event;
import com.tripbora.service.event.EventLocalizationService;
import com.tripbora.service.event.EventService;

import java.util.List;

import static com.tripbora.controller.event.EventController.normalizeSize;
import static com.tripbora.controller.event.EventController.normalizeStatus;

/** 공개 이벤트의 상태 탭과 페이지·번역을 같은 규칙으로 조회한다. */
final class EventBrowse {
    private EventBrowse() {}

    record Page(List<Event> events, String selectedStatus, int safePage, int safeSize, long totalCount, int totalPages) {}

    static Page read(EventService eventService, EventLocalizationService eventLocalizationService,
                     String status, int page, int size, SupportedLanguage language) {
        String selectedStatus = normalizeStatus(status);
        int safeSize = normalizeSize(size);
        long totalCount = eventService.countEventsByStatus(selectedStatus);
        int totalPages = totalCount == 0
                ? 0
                : (int) Math.ceil((double) totalCount / safeSize);
        int safePage = Math.max(page, 1);
        if (totalPages > 0) {
            safePage = Math.min(safePage, totalPages);
        }
        long offset = (long) (safePage - 1) * safeSize;

        // 상태·정렬·페이징은 그대로 두고, 화면에 찍을 값만 요청 언어로 바꾼다.
        // 번역은 이 한 페이지 분량을 한 번에 읽는다. (카드마다 조회하지 않는다)
        List<Event> events = eventLocalizationService.localizeAll(
                eventService.getEventsByStatus(selectedStatus, offset, safeSize),
                language);
        return new Page(events, selectedStatus, safePage, safeSize, totalCount, totalPages);
    }
}
