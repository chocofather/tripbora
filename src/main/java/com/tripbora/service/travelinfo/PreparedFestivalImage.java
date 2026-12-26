package com.tripbora.service.travelinfo;

/**
 * 공급자가 이용 조건 확인과 내려받기를 끝내 DB 저장만 남은 축제 사진 한 장.
 * 출처 구분과 외부 콘텐츠 번호는 사진이 딸린 축제의 값을 쓴다.
 *
 * @param licenseType info_images.license_type 에 그대로 저장할 값
 */
public record PreparedFestivalImage(
        String localImageUrl,
        String sourceImageUrl,
        String sourceName,
        String sourceTitle,
        String licenseType,
        boolean main,
        int orderIndex,
        boolean thumbnail
) {
}
