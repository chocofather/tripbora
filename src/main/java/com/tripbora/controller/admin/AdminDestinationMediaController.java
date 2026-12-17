package com.tripbora.controller.admin;

import com.fasterxml.jackson.databind.JsonNode;
import com.tripbora.security.DestinationCatalogApiSecurity;
import com.tripbora.service.destination.DestinationImageService;
import com.tripbora.service.destination.DestinationService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Set;

/** 사진 소유권, 출처 정규화, 대표 승계 및 파일 정리는 기존 Service가 처리한다. */
@RestController
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
@RequestMapping(DestinationCatalogApiSecurity.DESTINATIONS + "/{id}/images")
public class AdminDestinationMediaController {
    private final DestinationService destinations;
    private final DestinationImageService images;

    record Metadata(String sourceName, String photographer, String licenseType, String licenseDetail,
                    String sourceUrl, String commonSourceUrl, String workPageUrl) {}
    record BulkSource(JsonNode imageIds, String sourceName, String photographer, String licenseType,
                      String licenseDetail, String commonSourceUrl, Set<String> overwriteFields,
                      JsonNode licenseConfirmed, JsonNode overwriteConfirmed) {}
    record Selection(JsonNode imageIds) {}
    record BulkSourceResult(int appliedImageCount, int skippedFieldCount, List<String> manualReviewImageIds) {}

    @GetMapping
    public List<AdminDestinationViews.Image> list(@PathVariable Long id) {
        if (destinations.findById(id) == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return images.getImages(id).stream().map(AdminDestinationViews.Image::from).toList();
    }

    @PutMapping("/{imageId}/main")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void makeMain(@PathVariable Long id, @PathVariable Long imageId) {
        images.setMainImage(id, imageId);
    }

    @PostMapping("/{imageId}/slide-toggle")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void toggleSlide(@PathVariable Long id, @PathVariable Long imageId) {
        images.toggleSlideImage(id, imageId);
    }

    @PutMapping(value = "/{imageId}/metadata", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void updateMetadata(@PathVariable Long id, @PathVariable Long imageId, @RequestBody Metadata body) {
        images.updateImageMetadataAndPages(id, imageId, body.sourceName(), body.photographer(), body.licenseType(),
                body.licenseDetail(), body.sourceUrl(), body.commonSourceUrl(), body.workPageUrl());
    }

    @PostMapping(value = "/sources/bulk", consumes = MediaType.APPLICATION_JSON_VALUE)
    public BulkSourceResult updateSources(@PathVariable Long id, @RequestBody BulkSource body) {
        var result = images.applyBulkSource(id, AdminDestinationInput.ids(body.imageIds()),
                body.sourceName(), body.photographer(), body.licenseType(),
                body.licenseDetail(), body.commonSourceUrl(), body.overwriteFields(),
                AdminDestinationInput.confirmed(body.licenseConfirmed()),
                AdminDestinationInput.confirmed(body.overwriteConfirmed()));
        return new BulkSourceResult(result.appliedImageCount(), result.skippedFieldCount(),
                result.manualReviewImageIds().stream().map(AdminDestinationViews::id).toList());
    }

    @DeleteMapping("/{imageId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable Long id, @PathVariable Long imageId) {
        images.deleteImage(id, imageId);
    }

    @PostMapping(value = "/bulk-delete", consumes = MediaType.APPLICATION_JSON_VALUE)
    AdminDestinationCatalogController.Deleted deleteBatch(@PathVariable Long id, @RequestBody Selection body) {
        return new AdminDestinationCatalogController.Deleted(images.deleteImages(id, AdminDestinationInput.ids(body.imageIds())));
    }
}
