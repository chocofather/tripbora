package com.tripbora.controller.admin;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tripbora.dto.AmenityForm;
import com.tripbora.dto.CategoryForm;
import com.tripbora.dto.CategoryTranslationForm;
import com.tripbora.model.CountryCategory;
import com.tripbora.model.DestinationType;
import com.tripbora.service.amenity.AmenityService;
import com.tripbora.service.category.CategoryService;
import com.tripbora.service.category.CountryCategoryAdminService;
import com.tripbora.service.category.CountryCategoryBulkCreateService;
import com.tripbora.service.category.CountryCategoryService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;
import java.util.List;
import java.util.Map;

import static com.tripbora.controller.admin.AdminDestinationViews.id;
import static com.tripbora.security.DestinationCatalogApiSecurity.*;

/** 카탈로그가 사용하는 공통 지역·분류·편의시설 관리자 경계. */
@RestController
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
public class AdminDestinationReferenceController {
    private final CountryCategoryService regions;
    private final CountryCategoryAdminService regionAdmin;
    private final CountryCategoryBulkCreateService regionBulk;
    private final CategoryService categories;
    private final AmenityService amenities;
    private final ObjectMapper json;

    record RegionRow(String id, String parentId, String name, String nameEn, String code, Integer depth,
                     String iconUrl, Map<String, String> translations) {}
    record RegionPage(List<RegionRow> items, int page, int size, long totalCount, int totalPages) {}
    record ParentOption(String id, String label, boolean codeRequired, String codePrefix) {}
    record ParentGroup(String label, boolean domestic, List<ParentOption> options) {}
    record RegionBatch(String json) {}
    record ReferenceRow(String id, String name, String destinationTypes) {}
    record CategoryEdit(String id, String name, List<DestinationType> destinationTypes,
                        List<CategoryTranslationForm> translations) {}
    record AmenityRow(String id, String code, String name, String iconUrl, String destinationTypes) {}
    record AmenityEdit(String id, String code, String nameKo, String nameEn, String nameJa,
                       String nameZhCn, String nameZhTw, List<DestinationType> destinationTypes, String iconUrl) {}
    record Translation(String languageCode, String name) {}
    record Created(String id) {}

    @GetMapping(REGIONS)
    public RegionPage regions(@RequestParam(defaultValue = "domestic") String type,
                              @RequestParam(defaultValue = "3") int depth,
                              @RequestParam(required = false) Long parentId,
                              @RequestParam(defaultValue = "1") int page) {
        List<CountryCategory> rows;
        if ("domestic".equals(type)) {
            Long parent = parentId == null ? regions.getKoreaRootId() : parentId;
            rows = parent == null ? List.of() : regions.getRegionsByDepthAndParent(depth, parent);
        } else if (parentId != null) {
            rows = regions.getRegionsByDepthAndParent(depth, parentId);
        } else {
            rows = depth == 1 ? regions.getOverseasContinentRegions() : List.of();
        }
        var result = AdminCountryCategoryController.pageOf(rows, page);
        var translations = regionAdmin.translationsByRegion(result);
        return new RegionPage(result.stream().map(row -> region(row, translations)).toList(),
                result.getPageNum(), result.getPageSize(), result.getTotal(), result.getPages());
    }

    @GetMapping(REGIONS + "/parents")
    public List<ParentGroup> parents() {
        return regionAdmin.getParentOptionGroups().stream().map(group ->
                new ParentGroup(group.label(), group.domestic(), group.options().stream().map(option ->
                        new ParentOption(id(option.id()), option.label(), option.codeRequired(), option.codePrefix()))
                        .toList())).toList();
    }

    @GetMapping(REGIONS + "/{id}")
    public RegionRow region(@PathVariable Long id) {
        var row = regions.getById(id);
        if (row == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return region(row, regionAdmin.translationsByRegion(List.of(row)));
    }

    @PostMapping(value = REGIONS, consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Created> createRegion(@RequestBody JsonNode body) {
        return created(REGIONS, regionAdmin.create(AdminDestinationInput.region(json, body)).getId());
    }

    @PostMapping(value = REGIONS + "/bulk", consumes = MediaType.APPLICATION_JSON_VALUE)
    public CountryCategoryBulkCreateService.Result createRegions(@RequestBody RegionBatch body) {
        return regionBulk.create(body.json());
    }

    @PutMapping(value = REGIONS + "/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void updateRegion(@PathVariable Long id, @RequestBody JsonNode body) {
        regionAdmin.update(id, AdminDestinationInput.region(json, body));
    }

    @DeleteMapping(REGIONS + "/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteRegion(@PathVariable Long id) {
        regionAdmin.delete(id);
    }

    @PutMapping(value = REGIONS + "/{id}/icon", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void updateRegionIcon(@PathVariable Long id, @RequestPart("icon") MultipartFile icon) {
        if (regions.getById(id) == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        regions.saveIcon(id, icon);
    }

    @GetMapping(CATEGORIES)
    public List<ReferenceRow> categories() {
        var tags = categories.getCategoryDestinationTypeTags();
        return categories.getAll().stream().map(row ->
                new ReferenceRow(id(row.getId()), row.getName(), tags.get(row.getId()))).toList();
    }

    @GetMapping(CATEGORIES + "/{id}")
    public CategoryEdit category(@PathVariable Long id) {
        var form = categories.getCategoryForm(id);
        return new CategoryEdit(id(id), form.getName(), form.getDestinationTypes(), form.getTranslations());
    }

    @PostMapping(value = CATEGORIES, consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Created> createCategory(@RequestBody CategoryForm form) {
        return created(CATEGORIES, categories.createCategory(form));
    }

    @PutMapping(value = CATEGORIES + "/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void updateCategory(@PathVariable Long id, @RequestBody CategoryForm form) {
        form.setId(id);
        categories.updateCategory(form);
    }

    @DeleteMapping(CATEGORIES + "/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteCategory(@PathVariable Long id) {
        categories.deleteCategory(id);
    }

    @GetMapping(AMENITIES)
    public List<AmenityRow> amenities() {
        var tags = amenities.getAmenityDestinationTypeTags();
        return amenities.getAdminAmenityRows().stream().map(row -> new AmenityRow(id(row.getId()),
                row.getCode(), row.getName(), row.getIconUrl(), tags.get(row.getId()))).toList();
    }

    @GetMapping(AMENITIES + "/{id}")
    public AmenityEdit amenity(@PathVariable Integer id) {
        var form = amenities.getAmenityForm(id);
        return new AmenityEdit(id(id), form.getCode(), form.getNameKo(), form.getNameEn(), form.getNameJa(),
                form.getNameZhCn(), form.getNameZhTw(), form.getDestinationTypes(), amenities.getAmenityIconUrl(id));
    }

    @PostMapping(value = AMENITIES, consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<Created> createAmenity(@RequestPart("amenity") AmenityForm form,
                                                   @RequestPart("icon") MultipartFile icon) {
        form.setIcon(icon);
        return created(AMENITIES, amenities.registerAmenity(form));
    }

    @PutMapping(value = AMENITIES + "/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void updateAmenity(@PathVariable Integer id, @RequestBody AmenityForm form) {
        saveAmenity(id, form, null);
    }

    @PutMapping(value = AMENITIES + "/{id}", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void updateAmenityIcon(@PathVariable Integer id, @RequestPart("amenity") AmenityForm form,
                                   @RequestPart("icon") MultipartFile icon) {
        saveAmenity(id, form, icon);
    }

    @GetMapping(AMENITIES + "/{id}/translations")
    public List<Translation> translations(@PathVariable Integer id) {
        return amenities.getTranslationsByAmenityId(id).stream()
                .map(row -> new Translation(row.getLanguageCode(), row.getName())).toList();
    }

    @PostMapping(value = AMENITIES + "/{id}/translations", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public void createTranslation(@PathVariable Integer id, @RequestBody Translation body) {
        if (body.languageCode() == null || body.languageCode().isBlank()
                || body.name() == null || body.name().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        if (amenities.findTranslation(id, body.languageCode()) != null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT);
        }
        amenities.registerAmenityTranslation(id, body.languageCode(), body.name());
    }

    private void saveAmenity(Integer id, AmenityForm form, MultipartFile icon) {
        form.setId(id);
        form.setIcon(icon);
        amenities.updateAmenity(form);
    }

    private static RegionRow region(CountryCategory row, Map<Long, Map<String, String>> labels) {
        return new RegionRow(id(row.getId()), id(row.getParentId()), row.getRegionName(), row.getNameEn(), row.getCode(),
                row.getDepth(), row.getIconPath(), labels.getOrDefault(row.getId(), Map.of()));
    }

    private static ResponseEntity<Created> created(String collection, Number entityId) {
        return ResponseEntity.created(URI.create(collection + "/" + entityId)).body(new Created(id(entityId)));
    }
}
