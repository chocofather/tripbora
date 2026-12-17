package com.tripbora.controller.admin;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tripbora.dto.AdminDestinationDataStatusCounts;
import com.tripbora.dto.AdminDestinationListItemDto;
import com.tripbora.dto.DestinationForm;
import com.tripbora.security.CustomUserDetails;
import com.tripbora.security.DestinationCatalogApiSecurity;
import com.tripbora.service.category.CountryCategoryService;
import com.tripbora.service.destination.DestinationSavePersistenceService;
import com.tripbora.service.destination.DestinationService;
import com.tripbora.service.info.AccommodationInfoService;
import com.tripbora.service.info.ActivityInfoService;
import com.tripbora.service.info.AttractionInfoService;
import com.tripbora.service.info.RestaurantInfoService;
import com.tripbora.service.info.ShopInfoService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;
import java.util.List;

import static com.tripbora.controller.admin.AdminDestinationViews.id;

/** 등록·편집·삭제를 기존 관리자 카탈로그의 저장 및 트랜잭션 경계에 연결한다. */
@RestController
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
@RequestMapping(DestinationCatalogApiSecurity.DESTINATIONS)
public class AdminDestinationCatalogController {
    private final DestinationService destinations;
    private final CountryCategoryService regions;
    private final DestinationSavePersistenceService registration;
    private final RestaurantInfoService restaurantInfo;
    private final AttractionInfoService attractionInfo;
    private final AccommodationInfoService accommodationInfo;
    private final ActivityInfoService activityInfo;
    private final ShopInfoService shopInfo;
    private final ObjectMapper json;

    record Row(String id, String name, boolean publicVisible, String type, String regionId, String regionName,
               boolean missingImage, boolean missingMainImage, boolean missingCategory, boolean missingDescription,
               List<String> missingTranslationLanguages) {
        static Row from(AdminDestinationListItemDto row) {
            return new Row(AdminDestinationViews.id(row.getId()), row.getName(), row.isPublicVisible(), row.getType(),
                    AdminDestinationViews.id(row.getRegionId()), row.getRegionName(), row.isMissingImage(),
                    row.isMissingMainImage(), row.isMissingCategory(), row.isMissingDescription(),
                    row.getMissingTranslationLanguages());
        }
    }

    record Page(List<Row> items, int page, int size, int totalCount, int totalPages,
                AdminDestinationDataStatusCounts statusCounts, AdminDestinationDataStatusCounts dataStatusCounts,
                int hiddenCount) {}
    record Created(String id) {}
    record Selection(JsonNode destinationIds) {}
    record Deleted(int deleted) {}

    @GetMapping
    public Page list(@RequestParam(required = false) String scope, @RequestParam(required = false) String destinationType,
              @RequestParam(required = false) String dataStatus, @RequestParam(required = false) Long continentId,
              @RequestParam(required = false) Long countryId, @RequestParam(required = false) Long cityId,
              @RequestParam(required = false) Long regionId, @RequestParam(required = false) Long districtId,
              @RequestParam(required = false) String keyword, @RequestParam(required = false) String sort,
              @RequestParam(required = false) String page, @RequestParam(required = false) String visibility) {
        var result = AdminDestinationListing.find(destinations, regions, scope, destinationType, dataStatus,
                continentId, countryId, cityId, regionId, districtId, keyword, sort, page, visibility);
        return new Page(result.destinationList().stream().map(Row::from).toList(), result.currentPage(),
                AdminDestinationController.ADMIN_LIST_PAGE_SIZE, result.totalCount(), result.totalPages(),
                result.statusCounts(), result.dataStatusCounts(), result.hiddenCount());
    }

    @GetMapping("/{id}")
    public AdminDestinationViews.Edit detail(@PathVariable Long id) {
        var detail = destinations.getDestinationDetailWithInfo(id);
        if (detail == null || detail.getDestination() == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        var form = AdminDestinationEditing.form(id, detail, destinations, restaurantInfo, attractionInfo,
                accommodationInfo, activityInfo, shopInfo);
        return AdminDestinationViews.Edit.from(form, detail,
                destinations.getWikipediaSourcesByDestinationId(id));
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Created> create(@RequestBody JsonNode body,
                                   @AuthenticationPrincipal CustomUserDetails administrator) {
        return register(AdminDestinationInput.destination(json, body), administrator);
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<Created> createWithImages(@RequestPart("destination") JsonNode body,
                                             @RequestPart(value = "images", required = false) MultipartFile[] images,
                                             @AuthenticationPrincipal CustomUserDetails administrator) {
        var form = AdminDestinationInput.destination(json, body);
        form.setImages(images);
        return register(form, administrator);
    }

    private ResponseEntity<Created> register(DestinationForm form, CustomUserDetails administrator) {
        validateBase(form);
        if (hasText(form.getKtoContentId()) || hasText(form.getWikidataQid())
                || hasText(form.getCommonsSelectedPhotosJson())
                || (hasText(form.getKtoSelectedPhotosJson()) && !"[]".equals(form.getKtoSelectedPhotosJson().strip()))
                || (form.getWikipediaRevisionIds() != null && form.getWikipediaRevisionIds().stream().anyMatch(java.util.Objects::nonNull))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "외부 여행지는 기존 가져오기 경로를 이용해 주세요.");
        }
        Long id = registration.registerDestination(form, administrator.getId(), null, List.of());
        return ResponseEntity.created(URI.create(DestinationCatalogApiSecurity.DESTINATIONS + "/" + id))
                .body(new Created(id(id)));
    }

    @PutMapping(value = "/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void update(@PathVariable Long id, @RequestBody JsonNode body) {
        var form = AdminDestinationInput.destination(json, body);
        validateBase(form);
        form.setDestinationId(id);
        destinations.updateDestination(id, form);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable Long id) {
        if (id <= 0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        destinations.deleteById(id);
    }

    @PostMapping(value = "/bulk-delete", consumes = MediaType.APPLICATION_JSON_VALUE)
    public Deleted deleteBatch(@RequestBody Selection selection) {
        return new Deleted(destinations.deleteByIds(AdminDestinationInput.ids(selection.destinationIds())));
    }

    private void validateBase(DestinationForm form) {
        if (form.getType() == null || form.getSeason() == null || form.getRegionId() <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        DestinationService.resolveMainCategoryId(form.getCategoryIds(), form.getMainCategoryId());
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
