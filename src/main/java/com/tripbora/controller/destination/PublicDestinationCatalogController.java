package com.tripbora.controller.destination;

import com.tripbora.config.i18n.SupportedLanguage;
import com.tripbora.model.CountryCategory;
import com.tripbora.model.Destination;
import com.tripbora.security.CustomUserDetails;
import com.tripbora.service.category.CountryCategoryService;
import com.tripbora.service.category.ReferenceNameLocalizationService;
import com.tripbora.service.comment.DestinationCommentService;
import com.tripbora.service.destination.DestinationGalleryService;
import com.tripbora.service.destination.DestinationImageService;
import com.tripbora.service.destination.DestinationService;
import com.tripbora.service.file.DestinationCardThumbnailService;
import jakarta.servlet.http.HttpSession;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

import static com.tripbora.controller.destination.DestinationCatalogResponse.*;

/** 여행지 공개 조회의 v1 경계. 비공개 미리보기는 기존 관리자 화면에서 처리한다. */
@RestController
@RequiredArgsConstructor
@RequestMapping(produces = MediaType.APPLICATION_JSON_VALUE)
public class PublicDestinationCatalogController {
    public static final String PATH = "/api/v1/destinations";
    public static final String RESOURCE = PATH + "/{id}";
    public static final String FILTERS = PATH + "/filters";
    public static final String GALLERY = RESOURCE + "/gallery";

    private final DestinationService destinations;
    private final CountryCategoryService regions;
    private final ReferenceNameLocalizationService names;
    private final DestinationGalleryService gallery;
    private final DestinationImageService images;
    private final DestinationCardThumbnailService thumbnails;
    private final DestinationCommentService comments;

    @GetMapping(PATH)
    public ResponseEntity<Page> list(@RequestParam(defaultValue = "domestic") String type,
                                     @RequestParam(required = false) Long region,
                                     @RequestParam(required = false) String category,
                                     @RequestParam(defaultValue = "default") String sort,
                                     @RequestParam(defaultValue = "1") int page,
                                     @RequestParam(defaultValue = "12") int size,
                                     @AuthenticationPrincipal CustomUserDetails user, Locale locale) {
        List<Long> regionIds = scope(type, region);
        var cards = new DestinationCards(destinations, regions, names, images, thumbnails);
        Long categoryId = cards.selectedCategory(category, regionIds);
        List<Long> categoryIds = categoryId == null ? List.of() : List.of(categoryId);
        sort = DestinationPagination.sort(sort);
        size = Math.max(1, Math.min(size, 100));
        int count = regionIds.isEmpty() ? 0 : destinations.countDestinationsByRegionIds(regionIds, categoryIds);
        page = DestinationPagination.page(page, count, size);
        var rows = count == 0 ? List.<Destination>of()
                : destinations.getDestinationsByRegionIdsPaged(regionIds, categoryIds, (page - 1) * size, size, sort);
        var localized = cards.localize(List.of(), List.of(), rows, null, null, userId(user));
        int totalPages = (int) ((count + (long) size - 1) / size);
        return ok(new Page(localized.destinations().stream().map(Card::from).toList(),
                page, size, totalPages, count, type, id(region), id(categoryId), sort), language(locale));
    }

    @GetMapping(FILTERS)
    public ResponseEntity<Filters> filters(@RequestParam(defaultValue = "domestic") String type,
                                           @RequestParam(required = false) Long region, Locale locale) {
        List<Long> regionIds = scope(type, region);
        SupportedLanguage language = language(locale);
        var counts = destinations.getCategoryFilterCounts(regionIds, List.of());
        var labels = names.localizeCategories(counts.keySet(), language);
        var categories = counts.entrySet().stream().filter(row -> labels.get(row.getKey()) != null)
                .map(row -> new Category(id(row.getKey()), labels.get(row.getKey()), row.getValue())).toList();
        List<CountryCategory> children;
        if (region != null) {
            children = regions.getRegionsByParentId(region);
        } else if ("overseas".equals(type)) {
            children = regions.getOverseasRootIds().stream().map(regions::getById).filter(Objects::nonNull).toList();
        } else {
            Long korea = regions.getKoreaRootId();
            children = korea == null ? List.of() : regions.getRegionsByParentId(korea);
        }
        var visibleChildren = children.stream().filter(child -> Integer.valueOf(1).equals(child.getIsVisible())).toList();
        return ok(new Filters(localizeRegions(visibleChildren, language), categories), language);
    }

    @GetMapping(RESOURCE)
    public ResponseEntity<Detail> detail(@PathVariable Long id,
                                         @AuthenticationPrincipal CustomUserDetails user,
                                         HttpSession session, Locale locale) {
        if (id <= 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        var language = language(locale);
        var dto = destinations.getPublicDestinationDetailWithInfo(id, language);
        if (dto == null || dto.getDestination() == null || !dto.getDestination().isPublicVisible()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        Destination destination = dto.getDestination();
        destinations.recordDetailView(id, today -> DestinationDailyViewSession.markFirstView(session, id, today));

        var path = regions.getRegionPath(destination.getRegionId());
        String countryCode = path.stream().filter(row -> Integer.valueOf(2).equals(row.getDepth())
                        || "KR".equals(row.getCode()))
                .map(CountryCategory::getCode).filter(Objects::nonNull).findFirst().orElse(null);
        var location = new MapLocation(destination.getLatitude(), destination.getLongitude(),
                DestinationController.trimmedPlaceId(destination), countryCode,
                DestinationController.buildOverseasMapLinkUrl(countryCode, destination));
        var categoryIds = dto.getCategoryIds() == null ? List.<Long>of() : dto.getCategoryIds();
        var localizedNames = names.localizeCategories(categoryIds, language);
        var categories = categoryIds.stream().filter(key -> key != null && localizedNames.get(key) != null)
                .sorted(Comparator.comparing((Long key) -> !key.equals(dto.getMainCategoryId()))
                        .thenComparing(Comparator.naturalOrder()))
                .map(key -> new Category(id(key), localizedNames.get(key), null)).toList();
        var source = destinations.findDisplayedWikipediaSource(id, language, destination.getDescription());
        var representativeImages = dto.getImages() == null ? List.<Image>of()
                : dto.getImages().stream().map(Image::from).toList();
        var similar = destinations.convertToDtoWithBookmark(destinations.getSimilarDestinations(id, 4), userId(user));
        images.markNoDerivatives(similar, com.tripbora.dto.DestinationDto::getThumbnailPath,
                com.tripbora.dto.DestinationDto::setImageNoDerivatives);
        String detailUrl = "/destinations/" + id;
        return ok(new Detail(id(id), destination.getName(), destination.getShortDescription(),
                destination.getDescription(), destination.getType(), destination.getSeason(),
                imageUrl(destination.getThumbnailPath()), localizeRegions(path, language), categories,
                categories.isEmpty() ? null : categories.get(0).id(), location, Details.from(dto),
                WikipediaSource.from(source), representativeImages, PATH + "/" + id + "/gallery",
                comments.getCommentCountByDestinationId(id), "/comments/list?destinationId=" + id,
                similar.stream().map(Card::from).toList(), detailUrl), language);
    }

    @GetMapping(GALLERY)
    public ResponseEntity<Gallery> gallery(@PathVariable Long id, @RequestParam(defaultValue = "ALL") String filter,
                                           @RequestParam(required = false) String cursor, Locale locale) {
        var page = gallery.page(id, filter, cursor);
        return ok(new Gallery(page.items().stream().map(Image::from).toList(), page.nextCursor(),
                page.previousCursor()), language(locale));
    }

    private List<Long> scope(String type, Long region) {
        if (!"domestic".equals(type) && !"overseas".equals(type)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        if (region != null) {
            if (region <= 0 || regions.getById(region) == null) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND);
            }
            return regions.getAllRegionIdsUnder(region);
        }
        var roots = "overseas".equals(type) ? regions.getOverseasRootIds() : regions.getDomesticRootIds();
        return roots.stream().flatMap(root -> regions.getAllRegionIdsUnder(root).stream()).toList();
    }

    private List<Region> localizeRegions(List<CountryCategory> rows, SupportedLanguage language) {
        var labels = names.localizeCountryCategories(rows, language);
        return rows.stream().map(row -> new Region(id(row.getId()), id(row.getParentId()),
                DestinationCards.localizedDisplayName(labels, row.getId(), row.getRegionName()),
                row.getCode(), row.getDepth(), imageUrl(row.getIconPath()))).toList();
    }

    private static Long userId(CustomUserDetails user) {
        return user == null ? null : user.getId();
    }

    private static SupportedLanguage language(Locale locale) {
        return SupportedLanguage.fromLocale(locale).orElse(SupportedLanguage.KOREAN);
    }

    private static <T> ResponseEntity<T> ok(T body, SupportedLanguage language) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore().cachePrivate())
                .header(HttpHeaders.CONTENT_LANGUAGE, language.getLanguageTag()).body(body);
    }
}
