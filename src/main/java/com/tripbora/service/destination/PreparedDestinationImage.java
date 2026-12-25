package com.tripbora.service.destination;

import com.tripbora.model.DestinationImageCommonsSource;

/**
 * 공급자가 검증과 내려받기를 끝내 DB 저장만 남은 여행지 사진 한 장. Commons와 Pixabay가 함께 쓴다.
 * source 는 destination_image_sources 한 행이며, destinationImageId 는 이미지 INSERT 후 채운다.
 */
public record PreparedDestinationImage(String localImageUrl, boolean main, DestinationImageCommonsSource source) {
}
