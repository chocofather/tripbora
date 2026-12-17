package com.tripbora.controller.admin;

import com.tripbora.dto.DestinationForm;
import com.tripbora.dto.DestinationDetailDto;
import com.tripbora.service.destination.DestinationService;
import com.tripbora.service.info.RestaurantInfoService;
import com.tripbora.service.info.AttractionInfoService;
import com.tripbora.service.info.AccommodationInfoService;
import com.tripbora.service.info.ActivityInfoService;
import com.tripbora.service.info.ShopInfoService;

/** 관리자 편집에 필요한 기존 번역 슬롯과 유형별 상세 원문을 조회한다. */
final class AdminDestinationEditing {
    private AdminDestinationEditing() {}

    static DestinationForm form(Long id, DestinationDetailDto detailDto, DestinationService destinationService,
                                RestaurantInfoService restaurantInfoService, AttractionInfoService attractionInfoService,
                                AccommodationInfoService accommodationInfoService, ActivityInfoService activityInfoService,
                                ShopInfoService shopInfoService) {
        var translations = destinationService.getTranslationsByDestinationId(id);
        var form = DestinationForm.fromDetailDto(detailDto, translations);
        // 유형별 상세정보의 언어별 값은 저장된 줄이 있으면 각 슬롯으로 되돌린다.
        if (detailDto != null && detailDto.getRestaurantInfo() != null) {
            form.setRestaurantInfoTranslations(restaurantInfoService.getTranslationForms(id));
        }
        if (detailDto != null && detailDto.getAttractionInfo() != null) {
            form.setAttractionInfoTranslations(attractionInfoService.getTranslationForms(id));
        }
        if (detailDto != null && detailDto.getAccommodationInfo() != null) {
            form.setAccommodationInfoTranslations(accommodationInfoService.getTranslationForms(id));
        }
        if (detailDto != null && detailDto.getActivityInfo() != null) {
            form.setActivityInfoTranslations(activityInfoService.getTranslationForms(id));
        }
        if (detailDto != null && detailDto.getShopInfo() != null) {
            form.setShopInfoTranslations(shopInfoService.getTranslationForms(id));
        }

        return form;
    }
}
