package com.tripbora.controller.travelinfo;

import com.tripbora.config.i18n.SupportedLanguage;
import com.tripbora.dto.TravelInfoDetailDto;
import com.tripbora.dto.FestivalDetailDto;
import com.tripbora.dto.TravelInfoPeriodDto;
import com.tripbora.model.InfoCategory;
import com.tripbora.model.TravelInfoContentType;
import com.tripbora.model.TravelInfoScope;
import com.tripbora.seo.SeoModel;
import com.tripbora.seo.SeoStructuredData;
import com.tripbora.security.CustomUserDetails;
import com.tripbora.service.category.InfoCategoryService;
import com.tripbora.service.category.ReferenceNameLocalizationService;
import com.tripbora.service.travelinfo.TravelInfoSearchKeyword;
import com.tripbora.service.travelinfo.FestivalDetailService;
import com.tripbora.service.travelinfo.TravelInfoService;
import lombok.RequiredArgsConstructor;
import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.util.UriComponents;
import org.springframework.web.util.UriComponentsBuilder;
import org.springframework.web.util.UriUtils;

import java.nio.charset.StandardCharsets;
import java.net.URLEncoder;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@Controller
@RequiredArgsConstructor
public class TravelInfoController {

    private static final int DEFAULT_PAGE_SIZE = 12;
    private static final int MAX_PAGE_SIZE = 48;
    private static final String LIST_PATH = "/travel-info";
    private static final String FRAGMENT_VIEW = "travel-info/fragments/list-async :: response";
    private static final String SORT_LATEST = "latest";
    private static final String SORT_VIEWS = "views";
    /** 축제·행사 기본 정렬. 진행중 → 예정 → 종료 차례로 본다. */
    private static final String SORT_EVENT = "event";
    private static final Set<String> ALLOWED_EVENT_STATUSES =
            Set.of("ongoing", "upcoming", "ended");
    private static final Set<String> ALLOWED_RETURN_QUERY_PARAMETERS = Set.of(
            "keyword", "scope", "contentType", "categoryId", "eventStatus", "sort", "page", "size");

    private final TravelInfoService travelInfoService;
    private final FestivalDetailService festivalDetailService;
    private final InfoCategoryService infoCategoryService;
    private final ReferenceNameLocalizationService referenceNameLocalizationService;
    /** 화면 제목처럼 템플릿 밖에서 만드는 문구만 여기서 읽는다. */
    private final MessageSource messageSource;

    @GetMapping("/travel-info")
    public String list(@RequestParam(required = false) String keyword,
                       @RequestParam(required = false) String scope,
                       @RequestParam(required = false) String contentType,
                       @RequestParam(name = "categoryId", required = false) List<String> categoryIdValues,
                       @RequestParam(required = false) String eventStatus,
                       @RequestParam(required = false) String sort,
                       @RequestParam(defaultValue = "1") int page,
                       @RequestParam(defaultValue = "12") int size,
                       @RequestHeader(value = "X-Requested-With", required = false) String requestedWith,
                       @AuthenticationPrincipal CustomUserDetails userDetails,
                       Model model) {
        var browse = TravelInfoBrowse.read(travelInfoService, keyword, scope, contentType,
                categoryIdValues, eventStatus, sort, page, size, requestedLanguage(),
                userDetails == null ? null : userDetails.getId());
        var safeKeyword = browse.safeKeyword();
        var safeScope = browse.safeScope();
        var safeContentType = browse.safeContentType();
        var safeCategoryIds = browse.safeCategoryIds();
        var safeEventStatus = browse.safeEventStatus();
        var safeSort = browse.safeSort();
        var safePage = browse.safePage();
        var safeSize = browse.safeSize();
        var travelInfoList = browse.travelInfoList();
        var totalCount = browse.totalCount();
        var totalPages = browse.totalPages();
        int pageStart = Math.max(1, safePage - 2);
        int pageEnd = Math.min(totalPages, pageStart + 4);
        pageStart = Math.max(1, pageEnd - 4);

        model.addAttribute("travelInfoList", travelInfoList);
        model.addAttribute("keyword", safeKeyword);
        model.addAttribute("scope", safeScope);
        model.addAttribute("contentType", safeContentType);
        model.addAttribute("categoryIds", safeCategoryIds);
        model.addAttribute("eventStatus", safeEventStatus);
        model.addAttribute("sort", safeSort);
        // 링크에 실을 정렬값. 그 화면의 기본 정렬이면 주소에 남기지 않는다.
        model.addAttribute("sortParam",
                safeSort.equals(defaultSort(safeContentType)) ? null : safeSort);
        model.addAttribute("currentPage", safePage);
        model.addAttribute("pageSize", safeSize);
        model.addAttribute("totalPages", totalPages);
        model.addAttribute("totalCount", totalCount);
        model.addAttribute("pageStart", pageStart);
        model.addAttribute("pageEnd", pageEnd);
        model.addAttribute("listUrl", buildListUrl(
                safeKeyword, safeScope, safeContentType,
                safeCategoryIds, safeEventStatus, safeSort, safePage, safeSize));
        // 카테고리 원본은 그대로 두고, 이번 요청에 보여 줄 이름만 따로 실어 보낸다.
        List<InfoCategory> categories =
                infoCategoryService.getVisibleByContentType(safeContentType);
        model.addAttribute("categories", categories);
        model.addAttribute("categoryNames", referenceNameLocalizationService
                .localizeInfoCategories(categories, requestedLanguage()));

        if ("XMLHttpRequest".equals(requestedWith)) {
            return FRAGMENT_VIEW;
        }

        model.addAttribute("pageTitle", messageSource.getMessage(
                TravelInfoContentType.FESTIVAL == safeContentType
                        ? "travelInfo.list.title.festival"
                        : "travelInfo.list.title.general",
                null, LocaleContextHolder.getLocale()));
        Map<String, Object> canonicalParameters = SeoModel.parameters();
        canonicalParameters.put("contentType",
                TravelInfoContentType.GENERAL == safeContentType ? null : safeContentType.name());
        canonicalParameters.put("scope",
                TravelInfoScope.DOMESTIC == safeScope
                        && TravelInfoContentType.GENERAL == safeContentType ? null : safeScope);
        canonicalParameters.put("categoryId", safeCategoryIds.stream().sorted().toList());
        canonicalParameters.put("eventStatus", safeEventStatus);
        canonicalParameters.put("page", safePage);
        model.addAttribute("seoCanonicalPath",
                SeoModel.canonicalPath(LIST_PATH, canonicalParameters));
        return "travel-info/list";
    }

    @GetMapping("/travel-info/{id:\\d+}")
    public String detail(@PathVariable Long id,
                         @RequestParam(required = false) String returnUrl,
                         @AuthenticationPrincipal CustomUserDetails userDetails,
                         Model model) {
        if (festivalDetailService.isPublicFestival(id)) {
            return festivalRedirect(id, returnUrl);
        }
        TravelInfoDetailDto travelInfo = travelInfoService.getPublicDetail(id);
        travelInfoService.localizePublicDetail(travelInfo, requestedLanguage());
        Long currentUserId = userDetails == null ? null : userDetails.getId();
        travelInfoService.populatePublicDetailBookmark(travelInfo, currentUserId);
        model.addAttribute("travelInfo", travelInfo);
        model.addAttribute("listUrl", validateReturnUrl(returnUrl));
        model.addAttribute("pageTitle", pageTitle(
                "travelInfo.detail.pageTitle.general", travelInfo.getTitle()));
        String seoImage = travelInfoService.getThumbnailUrl(id);
        SeoModel.apply(model,
                pageTitle("travelInfo.detail.pageTitle.general", travelInfo.getTitle()),
                travelInfo.getContent(),
                "/travel-info/" + id,
                seoImage,
                "article");
        SeoStructuredData.article(model, "/travel-info/" + id,
                travelInfo.getTitle(), travelInfo.getContent(), seoImage,
                travelInfo.getCreatedAt(), travelInfo.getUpdatedAt(), null);
        return "travel-info/detail";
    }

    @GetMapping("/festivals/{id:\\d+}")
    public String festivalDetail(@PathVariable Long id,
                                 @RequestParam(required = false) String returnUrl,
                                 @AuthenticationPrincipal CustomUserDetails userDetails,
                                 Model model) {
        FestivalDetailDto festival = festivalDetailService.getPublicDetail(id);
        // 축제·행사도 같은 travel_info_translations 를 쓴다.
        SupportedLanguage requestedLanguage = requestedLanguage();
        travelInfoService.localizePublicDetail(festival.getTravelInfo(), requestedLanguage);
        // 행사 상세정보(장소·주소·시간·요금·주최·주관)는 festival_info_translations 를 쓴다.
        festivalDetailService.localizePublicDetail(festival, requestedLanguage);
        Long currentUserId = userDetails == null ? null : userDetails.getId();
        travelInfoService.populatePublicDetailBookmark(festival.getTravelInfo(), currentUserId);
        model.addAttribute("festival", festival);
        model.addAttribute("listUrl", validateReturnUrl(returnUrl));
        model.addAttribute("pageTitle", pageTitle(
                "travelInfo.detail.pageTitle.festival", festival.getTravelInfo().getTitle()));
        SeoModel.apply(model,
                pageTitle("travelInfo.detail.pageTitle.festival",
                        festival.getTravelInfo().getTitle()),
                festival.getTravelInfo().getContent(),
                "/festivals/" + id,
                festival.getImageUrl(),
                "article");
        TravelInfoPeriodDto primaryPeriod = festival.getPrimaryPeriod();
        SeoStructuredData.event(model, "/festivals/" + id,
                festival.getTravelInfo().getTitle(),
                festival.getTravelInfo().getContent(), festival.getImageUrl(),
                primaryPeriod == null ? null : primaryPeriod.getStartDate(),
                primaryPeriod == null ? null : primaryPeriod.getEndDate(),
                festival.getEventPlace(), festival.getAddress());
        return "festivals/detail";
    }

    /** 브라우저 탭 제목. 제목은 이미 번역된 값이고, 뒤에 붙는 이름만 현재 언어로 고른다. */
    private String pageTitle(String code, String title) {
        return messageSource.getMessage(
                code, new Object[]{title}, LocaleContextHolder.getLocale());
    }

    /** 공개 여행정보 화면이 쓸 언어. 지원하지 않는 locale 이면 한국어로 본다. */
    private SupportedLanguage requestedLanguage() {
        return SupportedLanguage.fromLocale(LocaleContextHolder.getLocale())
                .orElse(SupportedLanguage.KOREAN);
    }

    private String festivalRedirect(Long id, String returnUrl) {
        String festivalPath = "/festivals/" + id;
        if (returnUrl == null || returnUrl.isBlank()) {
            return "redirect:" + festivalPath;
        }
        String safeReturnUrl = URLEncoder.encode(
                validateReturnUrl(returnUrl), StandardCharsets.UTF_8);
        return "redirect:" + festivalPath + "?returnUrl=" + safeReturnUrl;
    }

    static int normalizeSize(int size) {
        if (size < 1) {
            return DEFAULT_PAGE_SIZE;
        }
        return Math.min(size, MAX_PAGE_SIZE);
    }

    static List<Long> parsePositiveLongs(List<String> values) {
        if (values == null || values.isEmpty()) {
            return List.of();
        }

        Set<Long> uniqueIds = new LinkedHashSet<>();
        for (String value : values) {
            if (value == null || value.isBlank()) {
                continue;
            }
            try {
                long parsed = Long.parseLong(value.strip());
                if (parsed > 0) {
                    uniqueIds.add(parsed);
                }
            } catch (NumberFormatException ignored) {
                // Invalid query values are ignored instead of failing the public list request.
            }
        }
        return List.copyOf(uniqueIds);
    }

    private String validateReturnUrl(String returnUrl) {
        if (returnUrl == null || returnUrl.isBlank()
                || returnUrl.indexOf('\\') >= 0
                || returnUrl.chars().anyMatch(Character::isISOControl)) {
            return LIST_PATH;
        }

        try {
            UriComponents uri = UriComponentsBuilder.fromUriString(returnUrl.strip()).build();
            if (uri.getScheme() != null
                    || uri.getHost() != null
                    || uri.getFragment() != null
                    || !LIST_PATH.equals(uri.getPath())) {
                return LIST_PATH;
            }

            MultiValueMap<String, String> query = uri.getQueryParams();
            if (!ALLOWED_RETURN_QUERY_PARAMETERS.containsAll(query.keySet())) {
                return LIST_PATH;
            }

            TravelInfoScope safeScope = parseReturnEnum(query, "scope", TravelInfoScope.class);
            TravelInfoContentType safeContentType = parseReturnEnum(
                    query, "contentType", TravelInfoContentType.class);
            String safeKeyword = parseReturnKeyword(query);
            List<Long> safeCategoryIds = parseReturnCategoryIds(query.get("categoryId"));
            String safeSort = parseReturnSort(query, safeContentType);
            String safeEventStatus = TravelInfoContentType.FESTIVAL == safeContentType
                    ? normalizeEventStatus(singleReturnValue(query, "eventStatus"))
                    : null;
            int safePage = parseReturnPositiveInt(query, "page", 1, Integer.MAX_VALUE);
            int safeSize = parseReturnPositiveInt(
                    query, "size", DEFAULT_PAGE_SIZE, MAX_PAGE_SIZE);
            return buildListUrl(
                    safeKeyword, safeScope, safeContentType,
                    safeCategoryIds, safeEventStatus, safeSort, safePage, safeSize);
        } catch (IllegalArgumentException ignored) {
            return LIST_PATH;
        }
    }

    private String buildListUrl(String keyword,
                                TravelInfoScope scope,
                                TravelInfoContentType contentType,
                                List<Long> categoryIds,
                                String eventStatus,
                                String sort,
                                int page,
                                int size) {
        UriComponentsBuilder builder = UriComponentsBuilder.fromPath(LIST_PATH);
        if (keyword != null) {
            builder.queryParam("keyword", keyword);
        }
        if (scope != null) {
            builder.queryParam("scope", scope.name());
        }
        if (contentType != null) {
            builder.queryParam("contentType", contentType.name());
        }
        if (categoryIds != null) {
            categoryIds.forEach(categoryId -> builder.queryParam("categoryId", categoryId));
        }
        if (eventStatus != null) {
            builder.queryParam("eventStatus", eventStatus);
        }
        // 기본 정렬은 주소에 남기지 않는다. 화면마다 기본값이 다르다.
        if (SORT_VIEWS.equals(sort)) {
            builder.queryParam("sort", SORT_VIEWS);
        }
        if (page > 1) {
            builder.queryParam("page", page);
        }
        if (size != DEFAULT_PAGE_SIZE) {
            builder.queryParam("size", size);
        }
        return builder.build().encode().toUriString();
    }

    private String parseReturnSort(MultiValueMap<String, String> query,
                                   TravelInfoContentType contentType) {
        String defaultSort = defaultSort(contentType);
        String value = singleReturnValue(query, "sort");
        if (value == null || value.isBlank() || defaultSort.equals(value)) {
            return defaultSort;
        }
        if (SORT_VIEWS.equals(value)) {
            return SORT_VIEWS;
        }
        throw new IllegalArgumentException("Invalid return URL sort");
    }

    /**
     * 화면마다 기본 정렬이 다르다. 축제·행사는 행사일순, 일반 여행정보는 최신순이다.
     * 그 화면에 없는 정렬값이 들어오면 기본값으로 되돌린다.
     */
    static String normalizeSort(String sort, TravelInfoContentType contentType) {
        String defaultSort = defaultSort(contentType);
        if (sort == null) {
            return defaultSort;
        }
        return SORT_VIEWS.equals(sort.strip()) ? SORT_VIEWS : defaultSort;
    }

    static String defaultSort(TravelInfoContentType contentType) {
        return TravelInfoContentType.FESTIVAL == contentType ? SORT_EVENT : SORT_LATEST;
    }

    /** 정해 둔 상태만 받는다. 그 밖의 값은 '전체'(조건 없음)로 본다. */
    static String normalizeEventStatus(String eventStatus) {
        if (eventStatus == null) {
            return null;
        }
        String value = eventStatus.strip();
        return ALLOWED_EVENT_STATUSES.contains(value) ? value : null;
    }

    private String parseReturnKeyword(MultiValueMap<String, String> query) {
        String value = singleReturnValue(query, "keyword");
        if (value == null || value.isBlank()) {
            return null;
        }
        String decoded = UriUtils.decode(value, StandardCharsets.UTF_8);
        if (decoded.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Invalid return URL keyword");
        }
        return TravelInfoSearchKeyword.normalize(decoded);
    }

    private <E extends Enum<E>> E parseReturnEnum(MultiValueMap<String, String> query,
                                                   String name,
                                                   Class<E> enumType) {
        String value = singleReturnValue(query, name);
        if (value == null || value.isBlank()) {
            return null;
        }
        E parsed = parseEnum(value, enumType);
        if (parsed == null) {
            throw new IllegalArgumentException("Invalid return URL enum");
        }
        return parsed;
    }

    private List<Long> parseReturnCategoryIds(List<String> values) {
        if (values == null) {
            return List.of();
        }

        Set<Long> uniqueIds = new LinkedHashSet<>();
        for (String value : values) {
            if (value == null || value.isBlank()) {
                throw new IllegalArgumentException("Invalid return URL category");
            }
            long parsed = Long.parseLong(value);
            if (parsed < 1) {
                throw new IllegalArgumentException("Invalid return URL category");
            }
            uniqueIds.add(parsed);
        }
        return List.copyOf(uniqueIds);
    }

    private int parseReturnPositiveInt(MultiValueMap<String, String> query,
                                       String name,
                                       int defaultValue,
                                       int maximum) {
        String value = singleReturnValue(query, name);
        if (value == null || value.isBlank()) {
            return defaultValue;
        }
        long parsed = Long.parseLong(value);
        if (parsed < 1 || parsed > maximum) {
            throw new IllegalArgumentException("Invalid return URL number");
        }
        return (int) parsed;
    }

    private String singleReturnValue(MultiValueMap<String, String> query, String name) {
        List<String> values = query.get(name);
        if (values == null) {
            return null;
        }
        if (values.size() != 1) {
            throw new IllegalArgumentException("Duplicate return URL parameter");
        }
        return values.get(0);
    }

    static <E extends Enum<E>> E parseEnum(String value, Class<E> enumType) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Enum.valueOf(enumType, value.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }
}
