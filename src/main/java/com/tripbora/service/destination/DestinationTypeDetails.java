package com.tripbora.service.destination;

import com.tripbora.config.i18n.SupportedLanguage;
import com.tripbora.dto.DestinationDetailDto;
import com.tripbora.dto.DestinationForm;
import com.tripbora.model.DestinationType;
import com.tripbora.service.amenity.AmenityService;
import com.tripbora.service.info.AccommodationInfoService;
import com.tripbora.service.info.ActivityInfoService;
import com.tripbora.service.info.AttractionInfoService;
import com.tripbora.service.info.RestaurantInfoService;
import com.tripbora.service.info.ShopInfoService;

import java.util.List;

/**
 * 여행지 유형에 따라 갈라지는 상세정보와 편의시설의 저장·조회를 모은다.
 *
 * <p>유형마다 다른 것은 쓰는 서비스와 폼의 칸뿐이다. 카페는 식당의 상세정보와 편의시설을 함께 쓴다.
 * 언제 부를지는 {@link DestinationService}가 정한다. 상세정보 번역과 편의시설은 {@code *_info} 행을 외래 키로
 * 참조하므로 상세정보를 항상 먼저 저장해야 한다.
 *
 * <p>트랜잭션을 열지 않는다. 받은 서비스가 각자의 선언대로 바깥 트랜잭션에 참여한다.
 */
final class DestinationTypeDetails {
    private final AmenityService amenityService;
    private final AttractionInfoService attractionInfoService;
    private final AccommodationInfoService accommodationInfoService;
    private final RestaurantInfoService restaurantInfoService;
    private final ActivityInfoService activityInfoService;
    private final ShopInfoService shopInfoService;

    DestinationTypeDetails(AmenityService amenityService, AttractionInfoService attractionInfoService,
                           AccommodationInfoService accommodationInfoService,
                           RestaurantInfoService restaurantInfoService, ActivityInfoService activityInfoService,
                           ShopInfoService shopInfoService) {
        this.amenityService = amenityService;
        this.attractionInfoService = attractionInfoService;
        this.accommodationInfoService = accommodationInfoService;
        this.restaurantInfoService = restaurantInfoService;
        this.activityInfoService = activityInfoService;
        this.shopInfoService = shopInfoService;
    }

    /** 새 여행지의 상세정보 행과 번역을 만든다. 상세정보를 보내지 않았으면 둘 다 만들지 않는다. */
    void insertInfo(Long destinationId, DestinationForm form) {
        saveInfo(destinationId, form, true);
    }

    /** 있는 상세정보 행과 번역을 고친다. 상세정보를 보내지 않았으면 둘 다 그대로 둔다. */
    void updateInfo(Long destinationId, DestinationForm form) {
        saveInfo(destinationId, form, false);
    }

    /** 한국어 입력은 원본이자 ko 번역이 되고, 나머지 언어는 슬롯 값으로 저장된다. */
    private void saveInfo(Long destinationId, DestinationForm form, boolean registering) {
        switch (form.getType()) {
            case ATTRACTION -> {
                var info = form.getAttractionInfo();
                if (info == null) return;
                info.setDestinationId(destinationId);
                if (registering) attractionInfoService.save(info);
                else attractionInfoService.update(info);
                attractionInfoService.saveTranslations(destinationId, info, form.getAttractionInfoTranslations());
            }
            case ACCOMMODATION -> {
                var info = form.getAccommodationInfo();
                if (info == null) return;
                info.setDestinationId(destinationId);
                if (registering) accommodationInfoService.save(info);
                else accommodationInfoService.update(info);
                accommodationInfoService.saveTranslations(destinationId, info, form.getAccommodationInfoTranslations());
            }
            case RESTAURANTS, CAFE -> {
                var info = form.getRestaurantInfo();
                if (info == null) return;
                info.setDestinationId(destinationId);
                if (registering) restaurantInfoService.save(info);
                else restaurantInfoService.update(info);
                restaurantInfoService.saveTranslations(destinationId, info, form.getRestaurantInfoTranslations());
            }
            case ACTIVITY -> {
                var info = form.getActivityInfo();
                if (info == null) return;
                info.setDestinationId(destinationId);
                if (registering) activityInfoService.save(info);
                else activityInfoService.update(info);
                activityInfoService.saveTranslations(destinationId, info, form.getActivityInfoTranslations());
            }
            case SHOP -> {
                var info = form.getShopInfo();
                if (info == null) return;
                info.setDestinationId(destinationId);
                if (registering) shopInfoService.save(info);
                else shopInfoService.update(info);
                shopInfoService.saveTranslations(destinationId, info, form.getShopInfoTranslations());
            }
        }
    }

    /** 고른 편의시설만 연결한다. 보내지 않았으면 아무것도 하지 않는다. */
    void insertAmenities(Long destinationId, DestinationForm form) {
        amenityService.insertDestinationAmenities(form.getType(), destinationId, amenityIdsOf(form));
    }

    /** 기존 연결을 고른 편의시설로 바꾼다. 보내지 않았으면 모두 해제한다. */
    void replaceAmenities(Long destinationId, DestinationForm form) {
        amenityService.replaceDestinationAmenities(form.getType(), destinationId, amenityIdsOf(form));
    }

    private static List<Integer> amenityIdsOf(DestinationForm form) {
        return switch (form.getType()) {
            case ATTRACTION -> form.getAttractionAmenityIds();
            case ACCOMMODATION -> form.getAccommodationAmenityIds();
            case RESTAURANTS, CAFE -> form.getRestaurantAmenityIds();
            case ACTIVITY -> form.getActivityAmenityIds();
            case SHOP -> form.getShopAmenityIds();
        };
    }

    /**
     * 유형에 맞는 상세정보와 편의시설만 채운다.
     *
     * @param localized 상세정보를 요청 언어로 읽을지. 관리자 화면은 수정할 원문이 필요해 {@code false}를 쓴다.
     */
    void load(DestinationDetailDto detail, DestinationType type, Long destinationId,
              SupportedLanguage language, boolean localized) {
        switch (type) {
            case ATTRACTION -> {
                detail.setAttractionInfo(localized
                        ? attractionInfoService.findLocalizedByDestinationId(destinationId, language)
                        : attractionInfoService.findByDestinationId(destinationId));
                detail.setAttractionAmenities(amenityService.getDestinationAmenities(type, destinationId, language));
            }
            case ACCOMMODATION -> {
                detail.setAccommodationInfo(localized
                        ? accommodationInfoService.findLocalizedByDestinationId(destinationId, language)
                        : accommodationInfoService.findByDestinationId(destinationId));
                detail.setAccommodationAmenities(amenityService.getDestinationAmenities(type, destinationId, language));
            }
            case RESTAURANTS, CAFE -> {
                detail.setRestaurantInfo(localized
                        ? restaurantInfoService.findLocalizedByDestinationId(destinationId, language)
                        : restaurantInfoService.findByDestinationId(destinationId));
                detail.setRestaurantAmenities(amenityService.getDestinationAmenities(type, destinationId, language));
            }
            case ACTIVITY -> {
                detail.setActivityInfo(localized
                        ? activityInfoService.findLocalizedByDestinationId(destinationId, language)
                        : activityInfoService.findByDestinationId(destinationId));
                detail.setActivityAmenities(amenityService.getDestinationAmenities(type, destinationId, language));
            }
            case SHOP -> {
                detail.setShopInfo(localized
                        ? shopInfoService.findLocalizedByDestinationId(destinationId, language)
                        : shopInfoService.findByDestinationId(destinationId));
                detail.setShopAmenities(amenityService.getDestinationAmenities(type, destinationId, language));
            }
        }
    }
}
