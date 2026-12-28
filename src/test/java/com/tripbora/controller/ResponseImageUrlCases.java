package com.tripbora.controller;

import java.util.Arrays;
import java.util.List;

/**
 * API 응답에 내보낼 이미지 주소의 허용·거절 사례.
 *
 * <p>검사 코드가 네 곳에 복사돼 있던 Phase 07-2 이전의 실제 결과다. 정책을 새로 정한 목록이 아니므로
 * 검사 구현을 바꿀 때 이 목록을 함께 고쳐 통과시키지 않는다.
 */
public final class ResponseImageUrlCases {

    private ResponseImageUrlCases() {}

    /** 네 응답이 모두 받은 값 그대로 내보내는 주소. */
    public static List<String> allowedEverywhere() {
        return List.of(
                // 사이트 안의 공개 경로
                "/images/default.png", "/images/", "/thumbnails/destinations/7.jpg", "/uploads/destinations/a.jpg",
                "/uploads/profiles/a.jpg", "/uploads/course/cover/a.jpg", "/uploads/diary-stickers/normal/a.png",
                "/images/a.png?v=1#top", "/images/a%20b.png", "/images/한글.png", "/images/...png", "/images/a:b.png",
                "/images/%2Fa.png", "///images/a.png",
                // 외부 이미지
                "https://cdn.example/a.jpg", "http://cdn.example/a.jpg", "HTTPS://cdn.example/a.jpg",
                "https://cdn.example:8443/a.jpg?w=300", "https://cdn.example", "https://[::1]/a.jpg",
                "https://cdn.example/uploads/destinations/a.jpg",
                // 비공개 폴더와 이름만 비슷한 외부 경로
                "https://cdn.example/uploads", "https://cdn.example/diaries", "https://cdn.example/Uploads/diary-pages/a.jpg",
                "https://cdn.example/a/uploads/diary-pages/a.jpg");
    }

    /** 네 응답이 모두 내보내지 않는 주소. */
    public static List<String> rejectedEverywhere() {
        return Arrays.asList(
                null, "", " ", "\t",
                // 공개 목록에 없는 사이트 경로
                "/uploads/diary-pages/a.jpg", "/uploads/diary-covers/a.jpg", "/uploads/diary-cover-elements/a.jpg",
                "/uploads/diary-cover-designs/a.jpg", "/uploads/travel-plan-chat/a.jpg", "/uploads/course/content/a.jpg",
                "/uploads/events", "/uploads/Events/a.jpg", "/diaries/7/photos/1", "/css/a.css", "/",
                "images/a.png", "?src=/images/a.png", "#/images/a.png",
                // 다른 사이트 주소에 붙은 비공개 경로
                "https://cdn.example/uploads/diary-pages/a.jpg", "https://cdn.example/uploads/", "https://cdn.example/diaries/7",
                "HTTPS://cdn.example/uploads/diary-pages/a.jpg", "https://cdn.example/uploads/diary%2Dpages/a.jpg",
                // 브라우저나 서버가 다르게 해석할 수 있는 경로
                "/images/../uploads/diary-pages/a.jpg", "/images/./a.png", "/images/..", "/images/%2e%2e/a.png",
                "/images/%2E/a.png", "/images/%252e%252e/a.png", "/images/100%25.png", "/images/a;v=1.png",
                "/images/a%3Bv.png", "/images/a%5Cb.png", "/images\\a.png", "https://cdn.example/a/../b.jpg",
                "https://cdn.example/a%25b.jpg", "https://cdn.example/a;b.jpg", "https://cdn.example//a.jpg",
                // 호스트를 숨기거나 바꾸는 주소
                "//cdn.example/images/a.png", "//cdn.example:80/images/a.png", "//user@cdn.example/images/a.png",
                "////images/a.png", "https://user@cdn.example/a.jpg", "https://user:pw@cdn.example/a.jpg",
                "https:///images/a.png", "https:/images/a.png", "https:images/a.png", "https://my_host/a.jpg",
                // 웹 이미지가 아닌 주소와 잘못된 문법
                "ftp://cdn.example/a.jpg", "file:///images/a.png", "javascript:alert(1)", "data:image/png;base64,AAAA",
                "blob:https://cdn.example/a", "/images/a b.png", " /images/a.png", "/images/a.png\n", "/images/%zz.png",
                "https://", "https://cdn.example/a|b.jpg");
    }

    /** 회원 응답만 거절하는 주소. 경로를 정규화하면 연속 슬래시가 사라져 받은 값과 달라진다. */
    public static List<String> rejectedOnlyForAccounts() {
        return List.of(
                "/images//a.png", "/uploads/profiles//a.jpg", "/images/a.png//", "https://cdn.example/a//b.jpg",
                "https://cdn.example/a//uploads/diary-pages/a.jpg");
    }
}
