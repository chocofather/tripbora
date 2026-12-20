package com.tripbora.controller.event;

import com.tripbora.controller.travelinfo.TravelInfoApiView;
import com.tripbora.model.Event;
import com.tripbora.model.EventType;
import com.tripbora.service.event.EventLocalizationService;
import com.tripbora.service.event.EventService;
import com.tripbora.service.post.PostContentSanitizer;
import com.tripbora.web.PublicContentResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.util.List;
import java.util.Locale;

/** 사이트 이벤트의 기간별 목록과 현지화한 본문·포스터 조회를 제공한다. */
@RestController
@RequiredArgsConstructor
public class PublicEventApiController {
    public static final String EVENTS = "/api/v1/events";
    public static final String EVENT = EVENTS + "/{id}";

    private final EventService events;
    private final EventLocalizationService translations;
    private final PostContentSanitizer sanitizer;

    record Card(String id, String title, String imageUrl, EventType eventType,
                LocalDate startDate, LocalDate endDate, String url) {
        static Card from(Event event) {
            return new Card(event.getId().toString(), event.getTitle(), TravelInfoApiView.image(event.getEventImg()),
                    event.getEventType(), event.getStartDate(), event.getEndDate(), "/events/" + event.getId());
        }
    }

    record Page(List<Card> items, String status, int page, int size, long totalCount, int totalPages) {}
    record Detail(Card event, String html, String posterUrl) {}

    @GetMapping(EVENTS)
    public ResponseEntity<Page> list(@RequestParam(required = false) String status,
                                     @RequestParam(defaultValue = "1") int page,
                                     @RequestParam(defaultValue = "9") int size, Locale locale) {
        var language = PublicContentResponse.language(locale);
        var result = EventBrowse.read(events, translations, status, page, size, language);
        return PublicContentResponse.ok(new Page(result.events().stream().map(Card::from).toList(),
                result.selectedStatus(), result.safePage(), result.safeSize(), result.totalCount(), result.totalPages()),
                language);
    }

    @GetMapping(EVENT)
    public ResponseEntity<Detail> detail(@PathVariable Long id, Locale locale) {
        Event original = id > 0 ? events.getEventDetail(id) : null;
        if (original == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        var language = PublicContentResponse.language(locale);
        Event display = translations.localize(original, language);
        return PublicContentResponse.ok(new Detail(Card.from(display),
                TravelInfoApiView.html(sanitizer.sanitize(display.getDescription())),
                TravelInfoApiView.image(display.getPosterImg())), language);
    }
}
