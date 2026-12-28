package com.tripbora.web.destination;

import com.tripbora.config.i18n.SupportedLanguage;
import com.tripbora.dto.DestinationDetailDto;
import com.tripbora.dto.DestinationDto;
import com.tripbora.model.CountryCategory;
import com.tripbora.model.Destination;
import com.tripbora.model.DestinationImage;
import com.tripbora.seo.SeoModel;
import com.tripbora.seo.SeoStructuredData;
import com.tripbora.seo.SeoTextUtils;
import com.tripbora.security.CustomUserDetails;
import com.tripbora.service.category.CountryCategoryService;
import com.tripbora.service.category.ReferenceNameLocalizationService;
import com.tripbora.service.comment.DestinationCommentService;
import com.tripbora.service.destination.DestinationImageService;
import com.tripbora.service.destination.DestinationService;
import com.tripbora.service.file.DestinationCardThumbnailService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.util.HtmlUtils;
import jakarta.servlet.http.HttpServletRequest; // Spring Boot 3.x
import jakarta.servlet.http.HttpSession;

import java.math.BigDecimal;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Controller
@RequiredArgsConstructor
public class DestinationController {

    /** 여행지 목록 기본 페이지 크기. 목록 카드가 4열이라 12개가 3줄로 떨어진다. */
    private static final String DEFAULT_PAGE_SIZE = "12";

    /** Maps Embed API 기본 확대 수준 */
    private static final int EMBED_MAP_ZOOM = 15;

    /** 해외 지도(Maps Embed API) 키. 환경변수 GOOGLE_MAPS_API_KEY 로만 주입한다. */
    @Value("${GOOGLE_MAPS_API_KEY:}")
    private String googleMapsApiKey;

    private final DestinationService destinationService;
    private final DestinationImageService destinationImageService;
    private final CountryCategoryService countryCategoryService;
    private final DestinationCommentService destinationCommentService;
    private final ReferenceNameLocalizationService referenceNameLocalizationService;
    private final DestinationCardThumbnailService cardThumbnailService;
    private final DestinationGalleryService destinationGalleryService;
    private final DestinationCardQuery cardQuery;

    // 공통 리스트: type=domestic or overseas, region(도시, 국가 등) id
    @GetMapping("/destinations")
    public String destinationList(
            @RequestParam(value = "type", defaultValue = "domestic") String type,
            @RequestParam(value = "region", required = false) Long regionId,
            @RequestParam(value = "page", defaultValue = "1") int page,
            @RequestParam(value = "size", defaultValue = DEFAULT_PAGE_SIZE) int size,
            @RequestParam(value = "sort", defaultValue = "default") String sort,
            @RequestParam(value = "category", required = false) String category,
            @AuthenticationPrincipal CustomUserDetails userDetails,
            HttpServletRequest request,
            Model model) {

        DestinationRegions.Selection selection = regions().select(type, regionId);
        List<CountryCategory> menu = regions().menu(type, regionId);
        // 보여 줄 메뉴가 없을 때 전체 화면만 빈 목록을 쓴다. 지역 조각은 null 을 그대로 내려보낸다.
        List<CountryCategory> cities = menu == null ? List.of() : menu;
        ListedPage listed = addDestinations(ListRequest.of(type, regionId, page, size, sort, category, userDetails),
                cities, selection, model);

        model.addAttribute("cities", cities);
        // 전체 화면은 선택 표시가 따로 없는 지역도 요청한 지역을 그대로 내려보낸다.
        model.addAttribute("selectedCityId", selection.cityId() != null ? selection.cityId() : regionId);
        model.addAttribute("selectedSubregionId", regionId);
        model.addAttribute("totalCount", listed.totalCount());

        Map<String, Object> canonicalParameters = SeoModel.parameters();
        canonicalParameters.put("type", "overseas".equals(type) ? type : null);
        canonicalParameters.put("region", regionId);
        canonicalParameters.put("page", listed.page());
        model.addAttribute("seoCanonicalPath",
                SeoModel.canonicalPath("/destinations", canonicalParameters));

        return "destination/list";

    }



    // 여행지 상세 (국내/해외 구분 없이 동일)
    @GetMapping("/destinations/{id}")
    public String destinationDetail(@PathVariable Long id,
                                    @AuthenticationPrincipal CustomUserDetails userDetails,
                                    HttpSession session,
                                    Model model) {
        Long userId = (userDetails != null) ? userDetails.getId() : null;

        // 1. 여행지 + 타입별 상세 + amenity + 이미지 전부
        // 삭제됐거나 없는 여행지는 정상적인 404 로 응답한다.
        SupportedLanguage requestedLanguage = SupportedLanguage
                .fromLocale(LocaleContextHolder.getLocale())
                .orElse(SupportedLanguage.KOREAN);
        DestinationDetailDto dto = destinationService.getPublicDestinationDetailWithInfo(
                id, requestedLanguage);
        boolean administrator = userDetails != null && userDetails.getAuthorities().stream()
                .anyMatch(authority -> "ROLE_ADMIN".equals(authority.getAuthority()));
        if (dto == null || dto.getDestination() == null
                || (!dto.getDestination().isPublicVisible() && !administrator)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "여행지를 찾을 수 없습니다.");
        }

        // ✅ 조회수 증가: 누적 조회수는 매번, 일별 집계(지금 뜨는 여행지)는 이 세션에서 KST 하루 1회만 센다.
        destinationService.recordDetailView(id,
                today -> DestinationDailyViewSession.markFirstView(session, id, today));

        model.addAttribute("destination", dto.getDestination());
        model.addAttribute("images", dto.getImages());
        // 비공개 여행지의 관리자 미리보기에는 공개 갤러리 API를 사용하지 않는다.
        var galleryPage = dto.getDestination().isPublicVisible()
                ? destinationGalleryService.page(id, "ALL", null)
                : new com.tripbora.dto.DestinationGalleryPage(List.of(), null, null);
        var galleryImages = galleryPage.items();
        model.addAttribute("galleryImages", galleryImages);
        model.addAttribute("galleryNextCursor", galleryPage.nextCursor());
        model.addAttribute("galleryPreviousCursor", galleryPage.previousCursor());
        model.addAttribute("galleryEndpoint", dto.getDestination().isPublicVisible()
                ? "/destinations/" + id + "/gallery" : null);
        model.addAttribute("hasImageAttribution", galleryImages.stream().anyMatch(DestinationImage::isAttributionPresent));

        model.addAttribute("descriptionParagraphs", descriptionParagraphs(dto.getDestination().getDescription()));
        model.addAttribute("wikipediaSource", destinationService.findDisplayedWikipediaSource(
                id, requestedLanguage, dto.getDestination().getDescription()));

        // 2. 타입별 추가 정보
        if (dto.getAccommodationInfo() != null) {
            model.addAttribute("accommodationInfo", dto.getAccommodationInfo());
            model.addAttribute("accommodationAmenities", dto.getAccommodationAmenities());
        }
        if (dto.getRestaurantInfo() != null) {
            model.addAttribute("restaurantInfo", dto.getRestaurantInfo());
            model.addAttribute("restaurantAmenities", dto.getRestaurantAmenities());
        }
        if (dto.getAttractionInfo() != null) {
            model.addAttribute("attractionInfo", dto.getAttractionInfo());
            model.addAttribute("attractionAmenities", dto.getAttractionAmenities());
            String guide = dto.getAttractionInfo().getGuide();
            if (guide != null && !guide.isBlank()) {
                String normalizedGuide = guide.replace("\r\n", "\n").replace('\r', '\n');
                String sanitized = HtmlUtils.htmlEscape(normalizedGuide).replace("\n", "<br>");
                model.addAttribute("attractionGuideWithBr", sanitized);
            } else {
                model.addAttribute("attractionGuideWithBr", "-");
            }
        }
        if (dto.getActivityInfo() != null) {
            model.addAttribute("activityInfo", dto.getActivityInfo());
            model.addAttribute("activityAmenities", dto.getActivityAmenities());
        }
        if (dto.getShopInfo() != null) {
            model.addAttribute("shopInfo", dto.getShopInfo());
            model.addAttribute("shopAmenities", dto.getShopAmenities());
        }

        // 지역/부모지역/카테고리/댓글/비슷한 여행지 등은 기존대로
        CountryCategory region = countryCategoryService.getById(dto.getDestination().getRegionId());
        model.addAttribute("regionId", region.getId());
        // 목록으로 돌아가는 링크(/destinations?type=..&region=..)가 쓰는 값.
        // 비어 있으면 목록이 지역 필터를 적용하지 못한다.
        model.addAttribute("type", resolveRegionType(region));

        CountryCategory parentRegion = null;
        if (region.getParentId() != null) {
            parentRegion = countryCategoryService.getById(region.getParentId());
            model.addAttribute("regionPathId", parentRegion.getId());
        } else {
            model.addAttribute("regionPathId", null);
        }

        // 관리자가 등록한 도시·시/군/구는 code 를 비워 둔다. 그때는 부모(국가·시/도)의 code 로 국가를 정한다.
        String code = region.getCode() != null ? region.getCode()
                : parentRegion != null ? parentRegion.getCode() : null;
        String countryCode = code != null ? code.split("-")[0] : null;
        model.addAttribute("countryCode", countryCode);

        List<CountryCategory> detailRegions = new ArrayList<>();
        detailRegions.add(region);
        if (parentRegion != null) {
            detailRegions.add(parentRegion);
        }
        Map<Long, String> localizedRegionNames =
                referenceNameLocalizationService.localizeCountryCategories(
                        detailRegions, requestedLanguage);
        model.addAttribute("regionName", DestinationCards.localizedDisplayName(
                localizedRegionNames, region.getId(), region.getRegionName()));
        model.addAttribute("regionPath", parentRegion == null ? null : DestinationCards.localizedDisplayName(
                localizedRegionNames, parentRegion.getId(), parentRegion.getRegionName()));

        // 해외 지도는 Maps Embed API iframe 으로 표시한다. 만들 수 없으면 null → 지도 영역만 감춘다.
        model.addAttribute("overseasMapEmbedUrl",
                buildOverseasMapEmbedUrl(countryCode, dto.getDestination()));
        model.addAttribute("overseasMapLinkUrl",
                buildOverseasMapLinkUrl(countryCode, dto.getDestination()));

        List<Long> categoryIds = dto.getCategoryIds() == null ? List.of() : dto.getCategoryIds();
        Map<Long, String> localizedCategoryNames =
                referenceNameLocalizationService.localizeCategories(categoryIds, requestedLanguage);
        // 대표 카테고리 하나만 보여준다. 대표가 없는 기존 데이터는 가장 작은 ID(MIN(category_id))를 쓴다.
        Long mainCategoryId = dto.getMainCategoryId();
        Long categoryId = categoryIds.stream()
                .filter(java.util.Objects::nonNull)
                .sorted(java.util.Comparator.comparing((Long candidate) -> !candidate.equals(mainCategoryId))
                        .thenComparing(java.util.Comparator.naturalOrder()))
                .filter(candidate -> DestinationCards.localizedDisplayName(localizedCategoryNames, candidate, null) != null)
                .findFirst()
                .orElse(null);
        model.addAttribute("categoryName", categoryId == null ? null
                : DestinationCards.localizedDisplayName(localizedCategoryNames, categoryId, null));
        // 배지를 누르면 이 카테고리가 선택된 목록(같은 국내/해외 전체 지역)으로 간다.
        model.addAttribute("categoryId", categoryId);

        int commentCount = destinationCommentService.getCommentCountByDestinationId(id);
        model.addAttribute("commentCount", commentCount);

        List<Destination> similarEntities = destinationService.getSimilarDestinations(id, 4);
        List<DestinationDto> similarDtos = cardQuery.convertToDtoWithBookmark(similarEntities, userId);
        destinationImageService.markNoDerivatives(similarDtos, DestinationDto::getThumbnailPath,
                DestinationDto::setImageNoDerivatives);
        model.addAttribute("similarDestinations", similarDtos);

        String seoImage = dto.getImages() == null ? null : dto.getImages().stream()
                .map(image -> image.getImageUrl())
                .filter(url -> url != null && !url.isBlank())
                .findFirst()
                .orElse(null);
        SeoModel.apply(model,
                dto.getDestination().getName() + " | TripBora",
                SeoTextUtils.firstNonBlank(dto.getDestination().getShortDescription(),
                        dto.getDestination().getDescription()),
                "/destinations/" + id,
                SeoTextUtils.firstNonBlank(dto.getDestination().getThumbnailPath(), seoImage),
                "article");
        SeoStructuredData.place(model, "/destinations/" + id,
                dto.getDestination().getName(),
                SeoTextUtils.firstNonBlank(dto.getDestination().getShortDescription(),
                        dto.getDestination().getDescription()),
                SeoTextUtils.firstNonBlank(dto.getDestination().getThumbnailPath(), seoImage),
                null,
                dto.getDestination().getLatitude(), dto.getDestination().getLongitude());

        return "destination/detail";
    }

    private List<String> descriptionParagraphs(String description) {
        if (description == null || description.isBlank()) {
            return List.of("-");
        }

        List<String> paragraphs = new ArrayList<>();
        StringBuilder paragraph = new StringBuilder();
        String normalized = description.replace("\r\n", "\n").replace('\r', '\n');
        for (String line : normalized.split("\n", -1)) {
            String text = line.strip();
            if (text.isEmpty()) {
                if (!paragraph.isEmpty()) {
                    paragraphs.add(paragraph.toString());
                    paragraph.setLength(0);
                }
                continue;
            }
            if (!paragraph.isEmpty()) {
                paragraph.append(' ');
            }
            paragraph.append(text);
        }
        if (!paragraph.isEmpty()) {
            paragraphs.add(paragraph.toString());
        }
        return paragraphs.isEmpty() ? List.of("-") : paragraphs;
    }

    /**
     * 해외 여행지의 Maps Embed API URL. 아래 중 하나라도 없으면 null 을 반환해
     * 잘못된 iframe 대신 지도 영역을 감추게 한다.
     * - 해외 여행지가 아님(국내는 Kakao 지도 유지)
     * - GOOGLE_MAPS_API_KEY 환경변수 미설정
     * - 좌표 미입력
     */
    private String buildOverseasMapEmbedUrl(String countryCode, Destination destination) {
        if (googleMapsApiKey == null || googleMapsApiKey.isBlank()) {
            return null;
        }
        if (countryCode == null || "KR".equals(countryCode)) {
            return null;
        }
        String key = URLEncoder.encode(googleMapsApiKey, StandardCharsets.UTF_8);
        String position = overseasPosition(countryCode, destination);
        String placeId = trimmedPlaceId(destination);

        // 1) Place ID 가 있으면 place 모드로 해당 장소를 정확히 지정한다. (마커 표시)
        //    텍스트 검색은 다른 장소가 선택될 수 있어 쓰지 않는다.
        if (placeId != null) {
            String url = "https://www.google.com/maps/embed/v1/place"
                    + "?key=" + key
                    + "&q=" + URLEncoder.encode("place_id:" + placeId, StandardCharsets.UTF_8);
            if (position != null) {
                url += "&center=" + URLEncoder.encode(position, StandardCharsets.UTF_8)
                        + "&zoom=" + EMBED_MAP_ZOOM;
            }
            return url;
        }

        // 2) Place ID 가 없으면 장소를 추측하지 않고 좌표 중심 view 모드만 보여준다.
        if (position == null) {
            return null;
        }
        return "https://www.google.com/maps/embed/v1/view"
                + "?key=" + key
                + "&center=" + URLEncoder.encode(position, StandardCharsets.UTF_8)
                + "&zoom=" + EMBED_MAP_ZOOM;
    }

    /** 입력되지 않았거나 공백뿐이면 null. */
    static String trimmedPlaceId(Destination destination) {
        String placeId = destination.getGooglePlaceId();
        if (placeId == null || placeId.isBlank()) {
            return null;
        }
        return placeId.trim();
    }

    /** "Google 지도에서 크게 보기" 링크. API 키 없이도 열 수 있어 좌표만 있으면 만든다. */
    static String buildOverseasMapLinkUrl(String countryCode, Destination destination) {
        String position = overseasPosition(countryCode, destination);
        if (position == null) {
            return null;
        }
        String url = "https://www.google.com/maps/search/?api=1"
                + "&query=" + URLEncoder.encode(position, StandardCharsets.UTF_8);
        // Place ID 가 있으면 같은 장소로 정확히 열리게 한다. (query 는 필수라 좌표를 유지)
        String placeId = trimmedPlaceId(destination);
        if (placeId != null) {
            url += "&query_place_id=" + URLEncoder.encode(placeId, StandardCharsets.UTF_8);
        }
        return url;
    }

    /** 해외 여행지의 "위도,경도" 문자열. 국내이거나 좌표가 없으면 null. */
    static String overseasPosition(String countryCode, Destination destination) {
        if (countryCode == null || "KR".equals(countryCode)) {
            return null;
        }
        BigDecimal latitude = destination.getLatitude();
        BigDecimal longitude = destination.getLongitude();
        if (latitude == null || longitude == null) {
            return null;
        }
        return latitude.toPlainString() + "," + longitude.toPlainString();
    }

    /**
     * 지역이 속한 최상위 루트까지 거슬러 올라가 목록의 type 값(domestic/overseas)을 정한다.
     * 지역 ID 는 하드코딩하지 않고 CountryCategoryService 로 판별한다.
     */
    private String resolveRegionType(CountryCategory region) {
        CountryCategory root = region;
        while (root != null && root.getParentId() != null) {
            root = countryCategoryService.getById(root.getParentId());
        }
        if (root == null) {
            return "domestic";
        }
        return countryCategoryService.getDomesticRootIds().contains(root.getId())
                ? "domestic"
                : "overseas";
    }

    @GetMapping("/destinations/fragment")
    public String regionFragment(
            @RequestParam(value = "type", defaultValue = "domestic") String type,
            @RequestParam(value = "region", required = false) Long regionId,
            @RequestParam(value = "page", defaultValue = "1") int page,
            @RequestParam(value = "size", defaultValue = DEFAULT_PAGE_SIZE) int size,
            @RequestParam(value = "sort", defaultValue = "default") String sort,
            @RequestParam(value = "category", required = false) String category,
            @AuthenticationPrincipal CustomUserDetails userDetails,
            Model model) {

        DestinationRegions.Selection selection = regions().select(type, regionId);
        List<CountryCategory> cities = regions().menu(type, regionId);
        addDestinations(ListRequest.of(type, regionId, page, size, sort, category, userDetails),
                cities, selection, model);

        model.addAttribute("cities", cities);
        model.addAttribute("selectedCityId", selection.cityId());
        model.addAttribute("selectedSubregionId", selection.subregionId());

        // ★ regionFragment를 리턴 (region-bar + 리스트 + subregion 전체)
        return "destination/fragment :: regionFragment";
    }


    @GetMapping("/destinations/list-fragment")
    public String destinationListFragment(
            @RequestParam(value = "type", defaultValue = "domestic") String type,
            @RequestParam(value = "region", required = false) Long regionId,
            @RequestParam(value = "page", defaultValue = "1") int page,
            @RequestParam(value = "size", defaultValue = DEFAULT_PAGE_SIZE) int size,
            @RequestParam(value = "sort", defaultValue = "default") String sort,
            @RequestParam(value = "category", required = false) String category,
            @AuthenticationPrincipal CustomUserDetails userDetails,
            Model model) {

        DestinationRegions.Selection selection = regions().select(type, regionId);
        // 상단 지역 메뉴가 없는 조각이라 메뉴는 조회하지 않는다.
        addDestinations(ListRequest.of(type, regionId, page, size, sort, category, userDetails),
                null, selection, model);

        // 하위 지역이 없으면 이 조각에는 선택을 표시할 자리가 없다.
        model.addAttribute("selectedCityId", selection.subregions() == null ? null : selection.cityId());
        model.addAttribute("selectedSubregionId", selection.subregionId());

        // ★ destinationList만 리턴 (region-bar 없음)
        return "destination/fragment :: destinationList";
    }

    /** 세 목록 응답이 함께 받는 조건. 쪽 크기와 정렬은 허용 범위로 맞춘 값이다. */
    private record ListRequest(String type, Long regionId, int page, int size, String sort, String category,
                               Long userId) {
        static ListRequest of(String type, Long regionId, int page, int size, String sort, String category,
                              CustomUserDetails userDetails) {
            return new ListRequest(type, regionId, page, Math.max(1, Math.min(size, 100)),
                    DestinationPagination.sort(sort), category, userDetails != null ? userDetails.getId() : null);
        }
    }

    /** 조회한 여행지 수와 실제로 보여 준 쪽 번호. */
    private record ListedPage(int totalCount, int page) {}

    /** 여행지를 조회해 세 응답에 공통인 목록·쪽·지역 이름을 모델에 담는다. 지역 선택 표시는 응답마다 달라 호출한 쪽에서 담는다. */
    private ListedPage addDestinations(ListRequest request, List<CountryCategory> cities,
                                       DestinationRegions.Selection selection, Model model) {
        Long regionId = request.regionId();
        int size = request.size();
        List<Long> regionIds = regions().searchRange(request.type(), regionId);
        String regionName = regionId == null ? null : countryCategoryService.getById(regionId).getRegionName();
        List<Long> categoryIds = applyCategoryFilter(request.category(), regionIds, model);
        int totalCount = destinationService.countDestinationsByRegionIds(regionIds, categoryIds);
        int page = DestinationPagination.page(request.page(), totalCount, size);
        List<Destination> rows = destinationService.getDestinationsByRegionIdsPaged(
                regionIds, categoryIds, (page - 1) * size, size, request.sort());

        DestinationCards.Localization localization = cards().localize(
                cities, selection.subregions(), rows, regionId, regionName, request.userId());
        int totalPages = (int) Math.ceil((double) totalCount / size);
        addPagination(model, page, totalPages, regionId);

        model.addAttribute("type", request.type());
        model.addAttribute("subregions", selection.subregions());
        model.addAttribute("destinations", localization.destinations());
        model.addAttribute("regionDisplayNames", localization.regionDisplayNames());
        model.addAttribute("selectedCityName", localization.selectedRegionName());
        model.addAttribute("currentPage", page);
        model.addAttribute("pageSize", size);
        model.addAttribute("totalPages", totalPages);
        // 주소로 바로 연 정렬(새로고침·공유)도 정렬 버튼에 그대로 표시한다.
        model.addAttribute("sort", request.sort());
        return new ListedPage(totalCount, page);
    }

    private DestinationRegions regions() {
        return new DestinationRegions(countryCategoryService);
    }

    private List<Long> applyCategoryFilter(String value, List<Long> regionIds, Model model) {
        Long selected = cards().selectedCategory(value, regionIds);
        model.addAttribute("selectedCategoryId", selected);
        return selected == null ? List.of() : List.of(selected);
    }

    private DestinationCards cards() {
        return new DestinationCards(destinationService, countryCategoryService, referenceNameLocalizationService,
                destinationImageService, cardThumbnailService, cardQuery);
    }

    private static void addPagination(Model model, int page, int totalPages, Long regionId) {
        model.addAttribute("listRegionId", regionId);
        model.addAttribute("paginationWindows", List.of(
                DestinationPagination.numbers(page, totalPages, 7),
                DestinationPagination.numbers(page, totalPages, 3)));
    }
}
