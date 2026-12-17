package com.tripbora.controller.admin;

import com.tripbora.controller.destination.DestinationCatalogResponse;
import com.tripbora.dto.*;
import com.tripbora.model.DestinationImage;
import com.tripbora.model.DestinationTranslationSource;
import com.tripbora.model.DestinationType;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** 관리자 API에도 화면에 필요한 편집 값과 출처 정보만 제공한다. */
final class AdminDestinationViews {
    private AdminDestinationViews() {}

    static String id(Number value) {
        return value == null ? null : value.toString();
    }

    private static List<String> ids(List<? extends Number> values) {
        return values == null ? List.of() : values.stream().map(AdminDestinationViews::id).toList();
    }

    record Edit(String id, boolean publicVisible, String sourceType, String externalContentId,
                BigDecimal latitude, BigDecimal longitude, String googlePlaceId, String season, String regionId,
                DestinationType type, List<String> categoryIds, String mainCategoryId,
                List<DestinationTranslationForm> translations,
                DestinationCatalogResponse.Details typeDetails,
                List<RestaurantInfoTranslationForm> restaurantInfoTranslations,
                List<AttractionInfoTranslationForm> attractionInfoTranslations,
                List<AccommodationInfoTranslationForm> accommodationInfoTranslations,
                List<ActivityInfoTranslationForm> activityInfoTranslations,
                List<ShopInfoTranslationForm> shopInfoTranslations,
                List<String> restaurantAmenityIds, List<String> attractionAmenityIds,
                List<String> accommodationAmenityIds, List<String> activityAmenityIds, List<String> shopAmenityIds,
                Map<String, Source> wikipediaSources) {
        static Edit from(DestinationForm form, DestinationDetailDto detail, Map<String, DestinationTranslationSource> sources) {
            var destination = detail.getDestination();
            return new Edit(AdminDestinationViews.id(destination.getId()), destination.isPublicVisible(),
                    destination.getSourceType(), destination.getExternalContentId(), form.getLatitude(), form.getLongitude(),
                    form.getGooglePlaceId(), form.getSeason(), AdminDestinationViews.id(form.getRegionId()), form.getType(),
                    ids(form.getCategoryIds()), AdminDestinationViews.id(form.getMainCategoryId()), form.getTranslations(),
                    DestinationCatalogResponse.Details.from(detail), form.getRestaurantInfoTranslations(),
                    form.getAttractionInfoTranslations(), form.getAccommodationInfoTranslations(),
                    form.getActivityInfoTranslations(), form.getShopInfoTranslations(), ids(form.getRestaurantAmenityIds()),
                    ids(form.getAttractionAmenityIds()), ids(form.getAccommodationAmenityIds()),
                    ids(form.getActivityAmenityIds()), ids(form.getShopAmenityIds()),
                    sources.entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey,
                            entry -> Source.from(entry.getValue()))));
        }
    }

    record Source(String revisionId, String title, String url, String licenseName, String licenseUrl,
                  String attribution, boolean modified) {
        static Source from(DestinationTranslationSource value) {
            return new Source(id(value.getSourceRevisionId()), value.getSourceTitle(), value.getSourceUrl(),
                    value.getLicenseName(), value.getLicenseUrl(), value.getAttributionText(), value.isContentModified());
        }
    }

    record Image(String id, String url, boolean main, boolean slide, Integer orderIndex, int x, int y,
                 String sourceType, String sourceName, String externalContentId, String sourceTitle,
                 String photographer, String licenseType, String licenseDetail, String licenseDisplay,
                 String sourceUrl, String commonSourceUrl, String workPageUrl, String sourceImageUrl,
                 String licenseName, String licenseUrl, String customAttribution, String sourceStatus,
                 String sourceSummary, boolean noDerivatives) {
        static Image from(DestinationImage value) {
            return new Image(AdminDestinationViews.id(value.getId()), value.getImageUrl(),
                    Boolean.TRUE.equals(value.getIsMain()), Boolean.TRUE.equals(value.getIsSlide()),
                    value.getOrderIndex(), value.getCardPositionX(), value.getCardPositionY(), value.getSourceType(),
                    value.getSourceName(), value.getExternalContentId(), value.getSourceTitle(), value.getPhotographer(),
                    value.getLicenseType(), value.getLicenseDetail(), value.getLicenseDisplay(), value.getSourceUrl(),
                    value.getCommonSourceUrl(), value.getWorkPageUrl(), value.getSourceImageUrl(), value.getLicenseName(),
                    value.getSafeLicenseUrl(), value.getCustomAttribution(), value.getSourceStatus(),
                    value.getSourceSummary(), value.isNoDerivatives());
        }
    }
}
