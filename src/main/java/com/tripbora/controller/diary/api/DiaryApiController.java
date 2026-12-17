package com.tripbora.controller.diary.api;

import com.tripbora.dto.DiaryListItemDto;
import com.tripbora.dto.DiarySort;
import com.tripbora.model.Diary;
import com.tripbora.model.DiaryCover;
import com.tripbora.model.DiaryCoverElement;
import com.tripbora.model.DiaryCoverMaterial;
import com.tripbora.model.DiaryCoverPhotoStyle;
import com.tripbora.model.DiaryCoverStyle;
import com.tripbora.model.DiaryNotebookType;
import com.tripbora.model.DiaryPage;
import com.tripbora.model.DiaryPhotoUrls;
import com.tripbora.security.CustomUserDetails;
import com.tripbora.service.diary.*;
import com.tripbora.service.holiday.HolidayService;
import com.tripbora.service.holiday.SpecialDays;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static com.tripbora.controller.diary.api.DiaryApiInput.id;
import static com.tripbora.controller.diary.api.DiaryView.*;
import static com.tripbora.security.DiaryApiSecurity.DIARIES;

@RestController
@RequiredArgsConstructor
@RequestMapping(path = DIARIES, produces = MediaType.APPLICATION_JSON_VALUE)
public class DiaryApiController {
    private final DiaryService diaries;
    private final DiaryPageService pages;
    private final DiaryElementService elements;
    private final DiaryCoverService covers;
    private final DiaryWriteService writes;
    private final DiaryPinSession pins;
    private final DiaryStickerCatalog stickers;
    private final DiaryNoteCatalog notes;
    private final DiaryLabelFontCatalog fonts;
    private final HolidayService holidays;
    private final DiaryApiInput input;

    record Card(String id, String title, LocalDate startDate, LocalDate endDate, String coverStyle,
                String coverUrl, int pageCount, boolean pinEnabled, boolean locked, Cover cover) {}
    record Listing(List<Card> items, String keyword, DiarySort sort, int page, int pageSize, int totalCount, int totalPages) {}
    record Detail(Book diary, Cover cover, List<PageIndex> pages) {}
    record PageIndex(String id, LocalDate date, Integer order) {}
    record PageDetail(Page page, List<Element> elements) {}
    record Calendar(String month, List<List<Day>> weeks, Map<LocalDate, SpecialDays> specialDays) {}
    record Day(LocalDate date, boolean inCurrentMonth, boolean today, List<CalendarEntry> diaries) {}
    record CalendarEntry(String id, String title, LocalDate startDate, LocalDate endDate, boolean pinEnabled) {}
    record PhotoUpload(List<Element> items, Integer failureStatus) {}
    record EditorOption(String code, String label, String cssClass) {}

    enum CoverSelection { PRESET, CUSTOM }

    record Settings(String title, LocalDate startDate, LocalDate endDate, String coverStyle, String notebookType,
                    CoverSelection coverSelectionType, String customCoverDesignId) {
        Diary toDiary() {
            var diary = new Diary();
            diary.setTitle(title);
            diary.setStartDate(startDate);
            diary.setEndDate(endDate);
            diary.setCoverStyle(coverStyle);
            diary.setNotebookType(notebookType);
            return diary;
        }

        Long designId() {
            if (customCoverDesignId == null) return null;
            if (coverSelectionType != CoverSelection.CUSTOM) throw new IllegalArgumentException();
            return id(customCoverDesignId);
        }
    }

    record Paper(LocalDate date, String backgroundType, String paperColor, Integer order) {
        DiaryPage toPage() {
            var page = new DiaryPage();
            page.setPageDate(date);
            page.setBackgroundType(backgroundType);
            page.setPaperColor(paperColor);
            page.setPageOrder(order);
            return page;
        }
    }

    @GetMapping
    public ResponseEntity<Listing> list(@RequestParam(name = "q", required = false) String keyword,
            @RequestParam(required = false) String sort, @RequestParam(defaultValue = "1") int page,
            @AuthenticationPrincipal CustomUserDetails member, HttpServletRequest request) {
        var rows = diaries.getMyDiaryPage(member.getId(), keyword, DiarySort.of(sort), page);
        var session = request.getSession(false);
        var visibleIds = rows.items().stream().filter(row -> !row.isPinEnabled() || pins.isUnlocked(session, row.getId()))
                .map(DiaryListItemDto::getId).toList();
        Map<Long, DiaryCover> byDiary = visibleIds.isEmpty() ? Map.of() : covers.findCoversByDiary(visibleIds, member.getId());
        var byCover = byDiary.isEmpty() ? Map.<Long, List<DiaryCoverElement>>of()
                : covers.findElementsByCover(byDiary.values());
        var result = rows.items().stream().map(row -> {
            boolean locked = row.isPinEnabled() && !pins.isUnlocked(session, row.getId());
            var cover = byDiary.get(row.getId());
            return new Card(key(row.getId()), row.getTitle(), row.getStartDate(), row.getEndDate(), row.getCoverStyle(),
                    locked ? null : row.getCoverViewUrl(), row.getPageCount(), row.isPinEnabled(), locked,
                    cover == null ? null : cover(cover, byCover.getOrDefault(cover.getId(), List.of())));
        }).toList();
        return ok(new Listing(result, rows.keyword(), rows.sort(), rows.currentPage(), rows.pageSize(), rows.totalCount(), rows.totalPages()));
    }

    @GetMapping("/calendar")
    public ResponseEntity<Calendar> calendar(@RequestParam(required = false) YearMonth month,
            @AuthenticationPrincipal CustomUserDetails member) {
        if (month != null && (month.getYear() < 1000 || month.getYear() > 9999)) throw new IllegalArgumentException();
        var result = diaries.getMyDiaryCalendar(member.getId(), month == null ? YearMonth.now() : month);
        return ok(new Calendar(result.monthValue(), result.weeks().stream().map(week -> week.stream()
                .map(day -> new Day(day.date(), day.inCurrentMonth(), day.today(), day.diaries().stream()
                        .map(diary -> new CalendarEntry(key(diary.getId()), diary.getTitle(), diary.getStartDate(),
                                diary.getEndDate(), diary.isPinEnabled())).toList())).toList()).toList(),
                holidays.findSpecialDays(result.month())));
    }

    @GetMapping("/editor-resources")
    public ResponseEntity<Map<String, Object>> resources() {
        var coverStyles = Arrays.stream(DiaryCoverStyle.values())
                .map(style -> new EditorOption(style.getCode(), style.getLabel(), style.getCssClass())).toList();
        var materials = Arrays.stream(DiaryCoverMaterial.values())
                .map(style -> new EditorOption(style.getCode(), style.getLabel(), style.getCssClass())).toList();
        var notebookTypes = Arrays.stream(DiaryNotebookType.values())
                .map(style -> new EditorOption(style.getCode(), style.getLabel(), style.getCssClass())).toList();
        var photoStyles = Arrays.stream(DiaryCoverPhotoStyle.values())
                .map(style -> new EditorOption(style.getCode(), style.getLabel(), style.getCssClass())).toList();
        return ok(Map.of("coverStyles", coverStyles, "coverMaterials", materials, "notebookTypes", notebookTypes,
                "photoStyles", photoStyles, "stickerCategories", stickers.getCategories(),
                "stickerRepeats", stickers.getRepeatsByImageUrl(), "noteStyles", notes.getStyles(),
                "noteColors", notes.getColors(), "labelFonts", fonts.getFonts()));
    }

    @GetMapping("/{diaryId}")
    public ResponseEntity<Detail> detail(@PathVariable String diaryId, @AuthenticationPrincipal CustomUserDetails member) {
        long id = id(diaryId);
        var diary = diaries.getMyDiary(id, member.getId());
        return ok(new Detail(book(diary), covers.findMyCover(id, member.getId())
                .map(cover -> cover(cover, covers.getElements(id, member.getId()))).orElse(null),
                pages.getPages(id, member.getId()).stream()
                        .map(page -> new PageIndex(key(page.getId()), page.getPageDate(), page.getPageOrder())).toList()));
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Created> create(@RequestBody byte[] body, @AuthenticationPrincipal CustomUserDetails member) {
        return create(body, null, member);
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<Created> createMultipart(@RequestPart("diary") byte[] body,
            @RequestPart(required = false) MultipartFile coverImage, @AuthenticationPrincipal CustomUserDetails member) {
        return create(body, coverImage, member);
    }

    @PutMapping(path = "/{diaryId}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Void> update(@PathVariable String diaryId, @RequestBody byte[] body,
            @AuthenticationPrincipal CustomUserDetails member) {
        return update(diaryId, body, null, member);
    }

    @PutMapping(path = "/{diaryId}", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<Void> updateMultipart(@PathVariable String diaryId, @RequestPart("diary") byte[] body,
            @RequestPart(required = false) MultipartFile coverImage, @AuthenticationPrincipal CustomUserDetails member) {
        return update(diaryId, body, coverImage, member);
    }

    @DeleteMapping("/{diaryId}")
    public ResponseEntity<Void> delete(@PathVariable String diaryId, @AuthenticationPrincipal CustomUserDetails member) {
        writes.deleteDiary(id(diaryId), member.getId());
        return done();
    }

    @GetMapping("/{diaryId}/pages/{pageId}")
    public ResponseEntity<PageDetail> pageDetail(@PathVariable String diaryId, @PathVariable String pageId,
            @AuthenticationPrincipal CustomUserDetails member) {
        long id = id(diaryId), page = id(pageId);
        return ok(new PageDetail(page(pages.getPage(id, page, member.getId())), elements.getElements(id, page, member.getId())
                .stream().map(DiaryView::element).toList()));
    }

    @PostMapping(path = "/{diaryId}/pages", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Created> createPage(@PathVariable String diaryId, @RequestBody byte[] body,
            @AuthenticationPrincipal CustomUserDetails member) {
        var command = input.read(body, Paper.class);
        if (command.order() != null) throw new IllegalArgumentException();
        var page = pages.append(id(diaryId), member.getId(), command.toPage());
        return created(DIARIES + "/" + diaryId + "/pages", page.getId());
    }

    @PutMapping(path = "/{diaryId}/pages/{pageId}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Page> updatePage(@PathVariable String diaryId, @PathVariable String pageId,
            @RequestBody byte[] body, @AuthenticationPrincipal CustomUserDetails member) {
        long id = id(diaryId), page = id(pageId);
        var changed = input.read(body, Paper.class).toPage();
        if (changed.getPageOrder() == null) {
            changed.setPageOrder(pages.getPage(id, page, member.getId()).getPageOrder());
        }
        return ok(page(pages.update(id, page, member.getId(), changed)));
    }

    @DeleteMapping("/{diaryId}/pages/{pageId}")
    public ResponseEntity<Void> deletePage(@PathVariable String diaryId, @PathVariable String pageId,
            @AuthenticationPrincipal CustomUserDetails member) {
        writes.deletePage(id(diaryId), id(pageId), member.getId());
        return done();
    }

    @PostMapping(path = "/{diaryId}/pages/{pageId}/photos", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<PhotoUpload> addPhotos(@PathVariable String diaryId, @PathVariable String pageId,
            @RequestParam("image") List<MultipartFile> images, @RequestParam(required = false) String photoStyle,
            @AuthenticationPrincipal CustomUserDetails member) {
        long id = id(diaryId), page = id(pageId);
        pages.getPage(id, page, member.getId());
        var upload = writes.addPhotos(id, page, member.getId(), images, photoStyle);
        if (upload.error() != null && upload.elements().isEmpty()) throw upload.error();
        var items = upload.elements().stream().map(element -> {
            element.setViewUrl(DiaryPhotoUrls.pageElementPhoto(id, page, element.getId()));
            return element(element);
        }).toList();
        return ok(new PhotoUpload(items,
                upload.error() == null ? null : upload.error().getStatusCode().value()));
    }

    private ResponseEntity<Created> create(byte[] body, MultipartFile image, CustomUserDetails member) {
        var command = input.read(body, Settings.class);
        var row = writes.create(member.getId(), command.toDiary(), image, selection(command, false), command.designId());
        return created(DIARIES, row.getId());
    }

    private ResponseEntity<Void> update(String diaryId, byte[] body, MultipartFile image, CustomUserDetails member) {
        long id = id(diaryId);
        var existing = diaries.getMyDiary(id, member.getId());
        var command = input.read(body, Settings.class);
        writes.update(id, member.getId(), existing, command.toDiary(), image, selection(command, true), command.designId());
        return done();
    }

    private static String selection(Settings command, boolean keepOnUpdate) {
        return command.coverSelectionType() == null ? (keepOnUpdate ? "CUSTOM" : null) : command.coverSelectionType().name();
    }
}
