package com.tripbora.controller.admin.api;

import com.tripbora.controller.diary.api.DiaryApiInput;
import com.tripbora.dto.*;
import com.tripbora.model.*;
import com.tripbora.security.CustomUserDetails;
import com.tripbora.service.diary.DiaryCoverLibraryModerationService;
import com.tripbora.service.diary.DiaryStickerAdminService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.time.Instant;
import java.util.List;

import static com.tripbora.controller.diary.api.DiaryApiInput.id;
import static com.tripbora.controller.diary.api.DiaryView.*;
import static com.tripbora.security.DiaryApiSecurity.ADMIN;

/** 표지 라이브러리의 신고·복구와 스티커 카탈로그를 기존 관리자 서비스에 위임한다. */
@RestController
@RequiredArgsConstructor
@RequestMapping(path = ADMIN, produces = MediaType.APPLICATION_JSON_VALUE)
@PreAuthorize("hasRole('ADMIN')")
public class AdminDiaryApiController {
    private final DiaryCoverLibraryModerationService moderation;
    private final DiaryStickerAdminService stickers;
    private final DiaryApiInput input;

    record ReportRow(String id, String itemId, int snapshotVersion, String photoAssetId, String title,
                     String creatorName, DiaryCoverLibraryReportReason reason, String reporterName,
                     DiaryCoverLibraryReportStatus status, Instant createdAt) {}
    record Reports(List<ReportRow> items, DiaryCoverLibraryReportStatusFilter filter, int page, int pageSize,
                   int totalPages, int totalCount) {}
    record Photo(String id, DiaryCoverLibraryPhotoAssetStatus status, String uploaderName, Instant rightsConfirmedAt,
                 String rightsTermsVersion, String blockedReason) {}
    record Report(ReportRow summary, String description, DiaryCoverLibraryResolutionAction resolution,
                  Instant processedAt, String adminNote, DiaryCoverLibraryItemStatus itemStatus,
                  String baseCoverStyle, String backgroundColor, List<Element> elements, Photo photo) {}
    record Decision(String decision, String photoAssetId, String reason, String adminNote) {}
    record Restore(String reason, String adminNote) {}
    record Restored(String reportId) {}
    record Sticker(String id, String name, String categoryId, String catalogKey, String url, DiaryStickerType stickerType,
                   DiaryStickerAccessTier accessTier, boolean visible, Integer displayOrder, String repeatLeftUrl,
                   String repeatCenterUrl, String repeatRightUrl) {}
    record Category(String id, String code, String name, boolean visible, Integer displayOrder) {}
    record StickerInput(String name, String categoryId, DiaryStickerType stickerType, DiaryStickerAccessTier accessTier,
                        Boolean visible, Integer displayOrder) {
        DiaryStickerForm toForm(MultipartFile image) {
            var form = new DiaryStickerForm();
            form.setName(name);
            if (categoryId != null) form.setCategoryId(id(categoryId));
            if (stickerType != null) form.setStickerType(stickerType);
            if (accessTier != null) form.setAccessTier(accessTier);
            if (visible != null) form.setVisible(visible);
            if (displayOrder != null) form.setDisplayOrder(displayOrder);
            form.setImage(image);
            return form;
        }
    }

    @GetMapping("/cover-library/reports")
    public ResponseEntity<Reports> reports(@RequestParam(required = false) String status,
            @RequestParam(defaultValue = "1") int page, @AuthenticationPrincipal CustomUserDetails admin) {
        var rows = moderation.getReports(admin.getId(), DiaryCoverLibraryReportStatusFilter.of(status), page);
        var items = rows.items().stream().map(row -> new ReportRow(key(row.getReportId()), key(row.getLibraryItemId()),
                row.getReportedSnapshotVersion(), key(row.getPhotoAssetId()), row.getLibraryTitle(), row.getCreatorDisplayName(),
                row.getReasonCode(), row.getReporterDisplayName(), row.getStatus(), time(row.getCreatedAt()))).toList();
        return ok(new Reports(items, rows.filter(), rows.currentPage(), rows.pageSize(), rows.totalPages(), rows.totalCount()));
    }

    @GetMapping("/cover-library/reports/{reportId}")
    public ResponseEntity<Report> report(@PathVariable String reportId, @AuthenticationPrincipal CustomUserDetails admin) {
        var detail = moderation.getReportDetail(admin.getId(), id(reportId));
        var report = detail.report();
        var item = detail.item();
        var row = new ReportRow(key(report.getId()), key(report.getLibraryItemId()), report.getReportedSnapshotVersion(),
                key(report.getPhotoAssetId()), item.getTitle(), item.getCreatorDisplayName(), report.getReasonCode(),
                detail.reporterDisplayName(), report.getStatus(), time(report.getCreatedAt()));
        var asset = detail.targetPhotoAsset();
        var photo = asset == null ? null : new Photo(key(asset.getId()), asset.getStatus(), asset.getOriginalUploaderDisplayName(),
                time(asset.getRightsConfirmedAt()), asset.getRightsTermsVersion(), asset.getBlockedReason());
        return ok(new Report(row, report.getDescription(), report.getResolutionAction(), time(report.getProcessedAt()),
                report.getAdminNote(), item.getStatus(), item.getBaseCoverStyle(), item.getBackgroundColor(),
                detail.elements().stream().map(AdminDiaryApiController::snapshot).toList(), photo));
    }

    @PostMapping(path = "/cover-library/reports/{reportId}/process", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Void> process(@PathVariable String reportId, @RequestBody byte[] body,
            @AuthenticationPrincipal CustomUserDetails admin) {
        var command = input.read(body, Decision.class);
        var form = new DiaryCoverLibraryModerationForm();
        form.setDecision(command.decision());
        form.setPhotoAssetId(command.photoAssetId() == null ? null : id(command.photoAssetId()));
        form.setReason(command.reason());
        form.setAdminNote(command.adminNote());
        moderation.process(admin.getId(), id(reportId), form);
        return done();
    }

    @PostMapping(path = "/cover-library/items/{itemId}/restore", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Restored> restoreItem(@PathVariable String itemId, @RequestBody byte[] body,
            @AuthenticationPrincipal CustomUserDetails admin) {
        return ok(new Restored(key(moderation.restoreItem(admin.getId(), id(itemId), restoreForm(body)))));
    }

    @PostMapping(path = "/cover-library/photo-assets/{assetId}/restore", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Restored> restorePhoto(@PathVariable String assetId, @RequestBody byte[] body,
            @AuthenticationPrincipal CustomUserDetails admin) {
        return ok(new Restored(key(moderation.restorePhoto(admin.getId(), id(assetId), restoreForm(body)))));
    }

    @GetMapping("/stickers")
    public ResponseEntity<List<Sticker>> stickers(@RequestParam(required = false) String categoryId,
            @RequestParam(required = false) DiaryStickerType stickerType,
            @RequestParam(required = false) DiaryStickerAccessTier accessTier,
            @RequestParam(required = false) Boolean visible) {
        var filter = new DiaryStickerFilter();
        filter.setCategoryId(categoryId == null ? null : id(categoryId));
        filter.setStickerType(stickerType);
        filter.setAccessTier(accessTier);
        filter.setVisible(visible);
        return ok(stickers.getStickers(filter).stream().map(AdminDiaryApiController::sticker).toList());
    }

    @GetMapping("/stickers/{stickerId}")
    public ResponseEntity<Sticker> sticker(@PathVariable String stickerId) {
        return ok(sticker(stickers.getSticker(id(stickerId))));
    }

    @PostMapping(path = "/stickers", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<Void> createSticker(@RequestPart("sticker") byte[] body, @RequestPart MultipartFile image) {
        stickers.create(input.read(body, StickerInput.class).toForm(image));
        return done();
    }

    @PutMapping(path = "/stickers/{stickerId}", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<Void> updateSticker(@PathVariable String stickerId, @RequestPart("sticker") byte[] body,
            @RequestPart(required = false) MultipartFile image) {
        stickers.update(id(stickerId), input.read(body, StickerInput.class).toForm(image));
        return done();
    }

    @PostMapping("/stickers/{stickerId}/hide")
    public ResponseEntity<Void> hideSticker(@PathVariable String stickerId) {
        stickers.hide(id(stickerId));
        return done();
    }

    @GetMapping("/sticker-categories")
    public ResponseEntity<List<Category>> categories() {
        return ok(stickers.getCategories().stream().map(row -> new Category(key(row.getId()), row.getCode(), row.getName(),
                row.isVisible(), row.getDisplayOrder())).toList());
    }

    @PostMapping(path = "/sticker-categories", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Void> createCategory(@RequestBody byte[] body) {
        stickers.createCategory(input.read(body, DiaryStickerCategoryForm.class));
        return done();
    }

    @PutMapping(path = "/sticker-categories/{categoryId}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Void> updateCategory(@PathVariable String categoryId, @RequestBody byte[] body) {
        stickers.updateCategory(id(categoryId), input.read(body, DiaryStickerCategoryForm.class));
        return done();
    }

    private DiaryCoverLibraryRestoreForm restoreForm(byte[] body) {
        var command = input.read(body, Restore.class);
        var form = new DiaryCoverLibraryRestoreForm();
        form.setReason(command.reason());
        form.setAdminNote(command.adminNote());
        return form;
    }

    private static Sticker sticker(DiaryStickerCatalogItem row) {
        return new Sticker(key(row.getId()), row.getName(), key(row.getCategoryId()), row.getCatalogKey(), row.getImageUrl(),
                row.getStickerType(), row.getAccessTier(), row.isVisible(), row.getDisplayOrder(), row.getRepeatLeftUrl(),
                row.getRepeatCenterUrl(), row.getRepeatRightUrl());
    }

    private static Element snapshot(DiaryCoverLibraryElement row) {
        return new Element(key(row.getId()), row.getElementType(), row.getTextContent(),
                elementUrl(row.getElementType(), row.getImageUrl()),
                row.getStyleType(), row.getColorType(), DiaryCoverPhotoStyle.of(row.getPhotoStyle()).getCode(),
                row.getTextFont(), row.getTextColor(), row.getStickerKind(), row.getPositionX(), row.getPositionY(),
                row.getWidth(), row.getHeight(), row.getRotation(), row.getZIndex());
    }

    private static Instant time(java.sql.Timestamp value) {
        return value == null ? null : value.toInstant();
    }
}
