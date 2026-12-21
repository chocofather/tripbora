package com.tripbora.web.destination;

import com.tripbora.config.i18n.SupportedLanguage;
import com.tripbora.dto.DestinationDto;
import com.tripbora.model.CountryCategory;
import com.tripbora.model.Destination;
import com.tripbora.service.category.CountryCategoryService;
import com.tripbora.service.category.ReferenceNameLocalizationService;
import com.tripbora.service.destination.DestinationImageService;
import com.tripbora.service.destination.DestinationService;
import com.tripbora.service.file.DestinationCardThumbnailService;
import lombok.RequiredArgsConstructor;
import org.springframework.context.i18n.LocaleContextHolder;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 목록과 REST 카드가 공유하는 지역명·대표 이미지·카테고리 필터 정책. */
@RequiredArgsConstructor
final class DestinationCards {
    private final DestinationService destinationService;
    private final CountryCategoryService countryCategoryService;
    private final ReferenceNameLocalizationService referenceNameLocalizationService;
    private final DestinationImageService destinationImageService;
    private final DestinationCardThumbnailService cardThumbnailService;
    private final DestinationCardQuery cardQuery;

    record Localization(List<DestinationDto> destinations, Map<Long, String> regionDisplayNames,
                        String selectedRegionName) {}

    /**
     * 기존 category 주소는 유지한다. 실제 카테고리가 아니면 전체로 본다.
     */
    Long selectedCategory(String categoryValue, List<Long> regionIds) {
        Long requested = parseCategoryId(categoryValue);
        if (requested == null) {
            return null;
        }
        Map<Long, Integer> counts = destinationService.getCategoryFilterCounts(regionIds, List.of(requested));
        if (!counts.containsKey(requested)) return null;
        var names = referenceNameLocalizationService.localizeCategories(List.of(requested), language());
        return names.get(requested) == null ? null : requested;
    }

    /**
     * 주소의 category 값(하나). 숫자가 아니거나 0 이하면 전체로 본다.
     * 예전 다중 선택 주소(category=3&category=5)는 스프링이 "3,5" 로 이어 주므로 그중 첫 번째 올바른 값만 쓴다.
     */
    private static Long parseCategoryId(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        for (String part : value.split(",")) {
            try {
                long id = Long.parseLong(part.strip());
                if (id > 0) {
                    return id;
                }
            } catch (NumberFormatException ignored) {
                // 잘못된 값은 목록 요청을 실패시키지 않고 무시한다.
            }
        }
        return null;
    }

    Localization localize(
            List<CountryCategory> cities,
            List<CountryCategory> subregions,
            List<Destination> destinations,
            Long selectedRegionId,
            String selectedRegionBaseName,
            Long userId) {
        SupportedLanguage requestedLanguage = language();
        Map<Long, String> baseNames = new LinkedHashMap<>();
        collectRegionBaseNames(baseNames, cities);
        collectRegionBaseNames(baseNames, subregions);
        if (destinations != null) {
            for (Destination destination : destinations) {
                if (destination != null && destination.getRegionId() != null) {
                    baseNames.putIfAbsent(destination.getRegionId(), destination.getRegionName());
                }
            }
        }
        if (selectedRegionId != null) {
            baseNames.putIfAbsent(selectedRegionId, selectedRegionBaseName);
        }
        // 국내 여행지 카드의 광역지역, 해외 여행지 카드의 국가 이름도 같은 요청 언어로 바꾼다.
        Map<Long, CountryCategory> domesticProvinces =
                topRegionsByRegionId(destinations, countryCategoryService.getDomesticRootIds());
        Map<Long, CountryCategory> overseasCountries =
                topRegionsByRegionId(destinations, countryCategoryService.getOverseasRootIds());
        domesticProvinces.values().forEach(province ->
                baseNames.putIfAbsent(province.getId(), province.getRegionName()));
        overseasCountries.values().forEach(country ->
                baseNames.putIfAbsent(country.getId(), country.getRegionName()));

        Map<Long, String> localizedRegionNames =
                referenceNameLocalizationService.localizeCountryCategoryNames(
                        baseNames, requestedLanguage);
        String selectedRegionName = selectedRegionId == null
                ? null
                : localizedDisplayName(localizedRegionNames,
                selectedRegionId, selectedRegionBaseName);
        List<DestinationDto> localizedDestinations =
                cardQuery.convertToLocalizedDtoWithBookmark(
                        destinations, userId, requestedLanguage, localizedRegionNames);
        prefixTopRegions(localizedDestinations, destinations, domesticProvinces, localizedRegionNames);
        prefixTopRegions(localizedDestinations, destinations, overseasCountries, localizedRegionNames);
        // 목록 카드는 원본 대신 카드 크기 썸네일을 쓴다. (메인 추천 카드와 같은 규칙)
        // 카드 사진 칸은 4:3 이다(destination.css 의 aspect-ratio).
        // 공공누리 제3유형(변경금지)은 줄이고 잘라 만든 썸네일 대신 원본을 쓴다.
        destinationImageService.markNoDerivatives(localizedDestinations, DestinationDto::getThumbnailPath,
                DestinationDto::setImageNoDerivatives);
        cardThumbnailService.applyCardImages(localizedDestinations,
                destination -> destination.isImageNoDerivatives() ? null : destination.getThumbnailPath(),
                (destination, image) -> {
                    destination.setCardImageUrl(image.src());
                    destination.setCardImageSrcset(image.srcset());
                    destination.setCardImageCoverScale(image.coverScale(4, 3));
                });
        return new Localization(
                localizedDestinations, localizedRegionNames, selectedRegionName);
    }

    /**
     * 여행지 지역 → 그 지역이 속한, 주어진 루트 바로 아래 지역.
     * 국내 루트면 광역지역(예: 강서구 → 서울), 해외 대륙 루트면 국가(예: 파리 → 프랑스)다.
     * 국내/해외 여부와 계층은 country_categories 부모 관계로만 판단한다(이름으로 추측하지 않는다).
     * 지역 자신이 그 단계(광역지역·국가)이거나 다른 루트 아래 지역이면 담지 않는다.
     */
    private Map<Long, CountryCategory> topRegionsByRegionId(List<Destination> destinations,
                                                            List<Long> rootIds) {
        Map<Long, CountryCategory> topRegions = new LinkedHashMap<>();
        if (destinations == null || destinations.isEmpty() || rootIds == null || rootIds.isEmpty()) {
            return topRegions;
        }
        Set<Long> rootIdSet = new HashSet<>(rootIds);
        Set<Long> checkedRegionIds = new HashSet<>();
        for (Destination destination : destinations) {
            Long regionId = destination == null ? null : destination.getRegionId();
            if (regionId == null || !checkedRegionIds.add(regionId)) {
                continue;
            }
            CountryCategory topRegion = topRegionOf(regionId, rootIdSet);
            if (topRegion != null) {
                topRegions.put(regionId, topRegion);
            }
        }
        return topRegions;
    }

    private CountryCategory topRegionOf(Long regionId, Set<Long> rootIds) {
        Set<Long> visitedIds = new HashSet<>();
        CountryCategory current = countryCategoryService.getById(regionId);
        while (current != null && current.getParentId() != null && visitedIds.add(current.getId())) {
            if (rootIds.contains(current.getParentId())) {
                return regionId.equals(current.getId()) ? null : current;
            }
            current = countryCategoryService.getById(current.getParentId());
        }
        return null;
    }

    /**
     * 여행지 카드 지역을 "상위 지역 + 최하위 지역"으로 바꾼다.
     * 국내는 광역지역(예: 서울 강서구), 해외는 국가(예: 프랑스 파리)를 붙인다.
     * 번역된 두 이름이 같으면(예: 싱가포르) 한 번만 보인다.
     */
    private void prefixTopRegions(List<DestinationDto> localizedDestinations,
                                  List<Destination> destinations,
                                  Map<Long, CountryCategory> topRegions,
                                  Map<Long, String> localizedRegionNames) {
        if (localizedDestinations == null || destinations == null || topRegions.isEmpty()) {
            return;
        }
        Map<Long, Long> regionIdByDestinationId = new HashMap<>();
        for (Destination destination : destinations) {
            if (destination != null && destination.getId() != null && destination.getRegionId() != null) {
                regionIdByDestinationId.put(destination.getId(), destination.getRegionId());
            }
        }
        for (DestinationDto dto : localizedDestinations) {
            CountryCategory topRegion = topRegions.get(regionIdByDestinationId.get(dto.getId()));
            if (topRegion == null || dto.getRegionName() == null || dto.getRegionName().isBlank()) {
                continue;
            }
            String topRegionName = localizedDisplayName(
                    localizedRegionNames, topRegion.getId(), topRegion.getRegionName());
            if (topRegionName == null || topRegionName.isBlank()
                    || topRegionName.strip().equals(dto.getRegionName().strip())) {
                continue;
            }
            dto.setRegionName(topRegionName + " " + dto.getRegionName());
        }
    }

    private void collectRegionBaseNames(Map<Long, String> baseNames,
                                        List<CountryCategory> regions) {
        if (regions == null) {
            return;
        }
        for (CountryCategory region : regions) {
            if (region != null && region.getId() != null) {
                baseNames.putIfAbsent(region.getId(), region.getRegionName());
            }
        }
    }

    private static SupportedLanguage language() {
        return SupportedLanguage.fromLocale(LocaleContextHolder.getLocale()).orElse(SupportedLanguage.KOREAN);
    }

    static String localizedDisplayName(Map<Long, String> localizedNames,
                                        Long id,
                                        String baseName) {
        if (localizedNames != null) {
            String localizedName = localizedNames.get(id);
            if (localizedName != null && !localizedName.isBlank()) {
                return localizedName;
            }
        }
        return baseName;
    }
}
