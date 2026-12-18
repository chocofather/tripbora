package com.tripbora.controller.admin;

import com.tripbora.model.DestinationImage;
import com.tripbora.service.destination.DestinationCommonsImageManagementService;
import com.tripbora.service.destination.DestinationPixabayImageManagementService;

import java.util.List;

/** 최초 이미지 관리 화면이 사용하는 외부 사진 선택값. */
record AdminExternalImageOptions(boolean overseasDestination, String commonsSearchQuery, String wikidataQid,
                                 List<String> registeredCommonsFiles, boolean pixabayConfigured,
                                 String pixabaySearchQuery, int pixabaySelectionLimit) {
    static AdminExternalImageOptions load(Long id, List<DestinationImage> images,
                                          DestinationCommonsImageManagementService commons,
                                          DestinationPixabayImageManagementService pixabay) {
        boolean overseas = commons.isOverseasDestination(id);
        boolean pixabayConfigured = pixabay.isConfigured();
        return new AdminExternalImageOptions(overseas, overseas ? commons.defaultSearchQuery(id) : "",
                commons.findWikidataQid(id), commons.registeredCommonsFileNames(images), pixabayConfigured,
                pixabayConfigured ? pixabay.defaultSearchQuery(id) : "", DestinationPixabayImageManagementService.MAX_SELECTION);
    }
}
