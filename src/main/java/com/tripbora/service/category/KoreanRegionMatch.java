package com.tripbora.service.category;

import java.util.List;

/**
 * 주소를 국가부터 가장 깊은 지역까지 맞춘 결과. 맞추지 못하면 경로가 비어 있다.
 *
 * <p>관리자의 관광공사 자동입력 응답에 그대로 실리므로 필드 이름을 바꾸면 화면 스크립트도 함께 바꿔야 한다.
 */
public record KoreanRegionMatch(
        boolean matched,
        List<RegionPathItem> path,
        Long deepestRegionId
) {
    public static KoreanRegionMatch matched(List<RegionPathItem> path) {
        List<RegionPathItem> immutablePath = List.copyOf(path);
        return new KoreanRegionMatch(
                true,
                immutablePath,
                immutablePath.get(immutablePath.size() - 1).id()
        );
    }

    public static KoreanRegionMatch unmatched() {
        return new KoreanRegionMatch(false, List.of(), null);
    }

    public record RegionPathItem(Long id, String regionName) {
    }
}
