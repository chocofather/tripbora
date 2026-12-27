package com.tripbora.model;

import java.util.List;

/**
 * picker 의 스티커 묶음 한 개. (예: 여행 / 감정 / 음식)
 * 목록과 순서는 DB 카탈로그의 노출 여부와 표시 순서를 따른다.
 */
public record DiaryStickerCategory(String id, String name, List<DiarySticker> stickers) {
}
