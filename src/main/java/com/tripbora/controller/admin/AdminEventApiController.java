package com.tripbora.controller.admin;

import com.tripbora.controller.travelinfo.TravelInfoApiView;
import com.tripbora.dto.EventForm;
import com.tripbora.model.Event;
import com.tripbora.model.EventType;
import com.tripbora.security.CustomUserDetails;
import com.tripbora.service.event.EventService;
import com.tripbora.service.post.PostContentSanitizer;
import com.tripbora.web.PublicContentResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.multipart.MultipartHttpServletRequest;

import java.net.URI;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.tripbora.security.TravelInfoApiSecurity.EVENTS;

/** 기존 이벤트 편집 규칙으로 원문·번역·언어별 포스터를 저장한다. */
@RestController
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
@RequestMapping(EVENTS)
public class AdminEventApiController {
    private static final Map<String, String> TRANSLATED_POSTERS = Map.of(
            "posterEn", "en", "posterJa", "ja", "posterZhCn", "zh-CN", "posterZhTw", "zh-TW");

    private final EventService events;
    private final PostContentSanitizer sanitizer;
    private final AdminTravelInfoInput input;

    record Created(String id) {}
    record Row(String id, String title, EventType eventType, boolean slide,
               LocalDate startDate, LocalDate endDate, String imageUrl, String posterUrl) {
        static Row from(Event row) {
            return new Row(PublicContentResponse.id(row.getId()), row.getTitle(), row.getEventType(),
                    Boolean.TRUE.equals(row.getSlide()), row.getStartDate(), row.getEndDate(),
                    TravelInfoApiView.image(row.getEventImg()), TravelInfoApiView.image(row.getPosterImg()));
        }
    }

    record Translation(String languageCode, String title, String description, String posterUrl) {}
    record Detail(Row event, String description, List<Translation> translations) {}

    @GetMapping
    public List<Row> list() {
        return events.selectAllEvents().stream().map(Row::from).toList();
    }

    @GetMapping("/{id}")
    public Detail detail(@PathVariable Long id) {
        var event = events.getAdminEvent(id);
        var posters = events.getTranslationPosterImages(id);
        var translations = events.getTranslationForms(id).stream().map(slot -> new Translation(
                slot.getLanguageCode(), slot.getTitle(), sanitizer.sanitize(slot.getDescription()),
                TravelInfoApiView.image(posters.get(slot.getLanguageCode())))).toList();
        return new Detail(Row.from(event), sanitizer.sanitize(event.getDescription()), translations);
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Created> create(@RequestBody byte[] body, @AuthenticationPrincipal CustomUserDetails admin) {
        return created(events.create(form(body), admin.getId()));
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<Created> createWithImages(@RequestPart("event") byte[] body, MultipartHttpServletRequest request,
                                                    @AuthenticationPrincipal CustomUserDetails admin) {
        return created(events.create(formWithImages(body, request), admin.getId()));
    }

    @PutMapping(value = "/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void update(@PathVariable Long id, @RequestBody byte[] body) {
        events.update(id, form(body));
    }

    @PutMapping(value = "/{id}", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void updateWithImages(@PathVariable Long id, @RequestPart("event") byte[] body, MultipartHttpServletRequest request) {
        events.update(id, formWithImages(body, request));
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable Long id) {
        events.deleteEventById(id);
    }

    private EventForm form(byte[] body) {
        return input.read(body, EventForm.class);
    }

    private EventForm formWithImages(byte[] body, MultipartHttpServletRequest request) {
        var form = form(body);
        form.setImageFile(request.getFile("image"));
        form.setPosterFile(request.getFile("poster"));
        var posters = new LinkedHashMap<String, MultipartFile>();
        TRANSLATED_POSTERS.forEach((part, language) -> {
            var file = request.getFile(part);
            if (file != null) posters.put(language, file);
        });
        input.eventPosters(form, posters);
        return form;
    }

    private static ResponseEntity<Created> created(Long id) {
        return ResponseEntity.created(URI.create(EVENTS + "/" + id)).body(new Created(PublicContentResponse.id(id)));
    }
}
