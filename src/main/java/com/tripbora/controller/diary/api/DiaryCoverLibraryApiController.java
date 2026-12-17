package com.tripbora.controller.diary.api;

import com.tripbora.dto.DiaryCoverLibraryPhotoSelection;
import com.tripbora.dto.DiaryCoverLibraryRegistrationRequest;
import com.tripbora.dto.DiaryCoverLibraryReportForm;
import com.tripbora.dto.DiaryCoverLibrarySort;
import com.tripbora.model.DiaryCoverLibraryElement;
import com.tripbora.model.DiaryCoverLibraryItem;
import com.tripbora.model.DiaryCoverLibraryItemStatus;
import com.tripbora.model.DiaryCoverLibraryPhotoShareMode;
import com.tripbora.model.DiaryCoverPhotoStyle;
import com.tripbora.security.CustomUserDetails;
import com.tripbora.service.diary.*;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.List;

import static com.tripbora.controller.diary.api.DiaryApiInput.id;
import static com.tripbora.controller.diary.api.DiaryView.*;
import static com.tripbora.security.DiaryApiSecurity.LIBRARY;

/** 라이브러리 목록은 다운로드와 공유 상태를 포함하며 사진은 활성 자산 URL로만 제공한다. */
@RestController
@RequiredArgsConstructor
@RequestMapping(path = LIBRARY, produces = MediaType.APPLICATION_JSON_VALUE)
public class DiaryCoverLibraryApiController {
    private final DiaryCoverLibraryQueryService library;
    private final DiaryCoverLibraryRegistrationService registration;
    private final DiaryCoverLibraryDownloadService downloads;
    private final DiaryCoverLibraryManagementService management;
    private final DiaryCoverLibraryReportService reports;
    private final DiaryApiInput input;

    record SnapshotElement(Element element, DiaryCoverLibraryPhotoShareMode photoMode, String reportablePhotoId) {}
    record Item(String id, String title, String description, String creatorName, boolean mine,
                String baseCoverStyle, String backgroundColor, DiaryCoverLibraryItemStatus status,
                Long downloadCount, Integer snapshotVersion, List<SnapshotElement> elements) {}
    record Listing(List<Item> items, DiaryCoverLibrarySort sort, int page, int pageSize, int totalPages, int totalCount) {}
    record Share(String designId, String title, String description, List<PhotoChoice> photos) {}
    record PhotoChoice(String elementId, DiaryCoverLibraryPhotoShareMode mode, boolean rightsConfirmed) {}
    record Download(String designId, long downloadCount) {}
    record Report(String photoAssetId, String reasonCode, String description) {}

    @GetMapping
    public ResponseEntity<Listing> list(@RequestParam(required = false) String sort,
            @RequestParam(defaultValue = "1") int page, @AuthenticationPrincipal CustomUserDetails member) {
        var rows = library.getPublishedPage(DiaryCoverLibrarySort.of(sort), page);
        var items = rows.items().stream().map(row -> item(row, rows.elementsByItem().getOrDefault(row.getId(), List.of()),
                member.getId())).toList();
        return ok(new Listing(items, rows.sort(), rows.currentPage(), rows.pageSize(), rows.totalPages(), rows.totalCount()));
    }

    @GetMapping("/mine")
    public ResponseEntity<List<Item>> mine(@AuthenticationPrincipal CustomUserDetails member) {
        var rows = library.getMine(member.getId());
        return ok(rows.items().stream().map(row -> item(row, rows.elementsByItem().getOrDefault(row.getId(), List.of()),
                member.getId())).toList());
    }

    @GetMapping("/{itemId}")
    public ResponseEntity<Item> detail(@PathVariable String itemId, @AuthenticationPrincipal CustomUserDetails member) {
        var row = library.getPublishedDetail(id(itemId));
        return ok(item(row.item(), row.elements(), member.getId()));
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Created> share(@RequestBody byte[] body, @AuthenticationPrincipal CustomUserDetails member) {
        var command = input.read(body, Share.class);
        var selections = new LinkedHashMap<Long, DiaryCoverLibraryPhotoSelection>();
        if (command.photos() != null) {
            for (var photo : command.photos()) {
                if (photo == null || photo.mode() == null || selections.putIfAbsent(id(photo.elementId()),
                        new DiaryCoverLibraryPhotoSelection(photo.mode(), photo.rightsConfirmed())) != null) {
                    throw new IllegalArgumentException("사진 공유 선택을 확인해 주세요.");
                }
            }
        }
        var row = registration.register(member.getId(), new DiaryCoverLibraryRegistrationRequest(id(command.designId()),
                command.title(), command.description(), selections));
        return created(LIBRARY, row.getId());
    }

    @PostMapping("/{itemId}/download")
    public ResponseEntity<Download> download(@PathVariable String itemId, @AuthenticationPrincipal CustomUserDetails member) {
        var result = downloads.download(member.getId(), id(itemId));
        return ok(new Download(key(result.design().getId()), result.downloadCount()));
    }

    @PostMapping("/{itemId}/withdraw")
    public ResponseEntity<Void> withdraw(@PathVariable String itemId, @AuthenticationPrincipal CustomUserDetails member) {
        management.withdraw(member.getId(), id(itemId));
        return done();
    }

    @PostMapping("/{itemId}/republish")
    public ResponseEntity<Void> republish(@PathVariable String itemId, @AuthenticationPrincipal CustomUserDetails member) {
        management.republish(member.getId(), id(itemId));
        return done();
    }

    @DeleteMapping("/{itemId}")
    public ResponseEntity<Void> delete(@PathVariable String itemId, @AuthenticationPrincipal CustomUserDetails member) {
        management.delete(member.getId(), id(itemId));
        return done();
    }

    @PostMapping(path = "/{itemId}/reports", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Void> report(@PathVariable String itemId, @RequestBody byte[] body,
            @AuthenticationPrincipal CustomUserDetails member) {
        var command = input.read(body, Report.class);
        var form = new DiaryCoverLibraryReportForm();
        form.setPhotoAssetId(command.photoAssetId() == null ? null : id(command.photoAssetId()));
        form.setReasonCode(command.reasonCode());
        form.setDescription(command.description());
        reports.submitReport(member.getId(), id(itemId), form);
        return done();
    }

    private static Item item(DiaryCoverLibraryItem row, List<DiaryCoverLibraryElement> elements, Long viewer) {
        return new Item(key(row.getId()), row.getTitle(), row.getDescription(), row.getCreatorDisplayName(),
                viewer.equals(row.getCreatorUserId()), row.getBaseCoverStyle(), row.getBackgroundColor(), row.getStatus(),
                row.getDownloadCount(), row.getSnapshotVersion(), elements.stream().map(element -> new SnapshotElement(
                        new Element(key(element.getId()), element.getElementType(), element.getTextContent(),
                                elementUrl(element.getElementType(), element.getViewUrl()), element.getStyleType(), element.getColorType(),
                                DiaryCoverPhotoStyle.of(element.getPhotoStyle()).getCode(), element.getTextFont(),
                                element.getTextColor(), element.getStickerKind(), element.getPositionX(),
                                element.getPositionY(), element.getWidth(), element.getHeight(), element.getRotation(),
                                element.getZIndex()), element.getPhotoShareMode(),
                        element.getPhotoShareMode() == DiaryCoverLibraryPhotoShareMode.INCLUDED && element.getViewUrl() != null
                                ? key(element.getPhotoAssetId()) : null)).toList());
    }
}
