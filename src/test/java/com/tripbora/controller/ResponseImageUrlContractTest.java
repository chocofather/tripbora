package com.tripbora.controller;

import com.tripbora.controller.community.CommunityView;
import com.tripbora.controller.travelinfo.TravelInfoApiView;
import com.tripbora.web.DestinationCatalogResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/** 커뮤니티·여행정보·여행지 응답이 같은 주소를 허용하고 거절하는지 고정한다. 회원 응답은 AccountApiViewImageTest가 본다. */
class ResponseImageUrlContractTest {

    static Stream<String> allowed() {
        return Stream.of(ResponseImageUrlCases.allowedEverywhere(), ResponseImageUrlCases.rejectedOnlyForAccounts())
                .flatMap(List::stream);
    }

    static Stream<String> rejected() {
        return ResponseImageUrlCases.rejectedEverywhere().stream();
    }

    @ParameterizedTest
    @MethodSource("allowed")
    void allowedAddressesAreReturnedUnchanged(String value) {
        assertThat(CommunityView.image(value)).as("커뮤니티").isEqualTo(value);
        assertThat(TravelInfoApiView.image(value)).as("여행정보").isEqualTo(value);
        assertThat(DestinationCatalogResponse.imageUrl(value)).as("여행지").isEqualTo(value);
    }

    @ParameterizedTest
    @MethodSource("rejected")
    void otherAddressesAreLeftOutOfTheResponse(String value) {
        assertThat(CommunityView.image(value)).as("커뮤니티").isNull();
        assertThat(TravelInfoApiView.image(value)).as("여행정보").isNull();
        assertThat(DestinationCatalogResponse.imageUrl(value)).as("여행지").isNull();
    }

    /** 게시글 본문은 비공개 파일로 가는 링크도 지운다. 이 판정은 이미지 주소 검사와 같은 비공개 경로 기준을 쓴다. */
    @Test
    void communityHtmlDropsPrivateImagesAndLinksOnly() {
        String html = "<img src=\"/uploads/editor/a.jpg\"><img src=\"/uploads/diary-pages/a.jpg\">"
                + "<a href=\"/uploads/posts/a.jpg\">1</a><a href=\"/uploads/diary-pages/a.jpg\">2</a>"
                + "<a href=\"https://cdn.example/diaries/7\">3</a><a href=\"../uploads/diary-covers/a.jpg\">4</a>"
                + "<a href=\"/x/%2e%2e/diaries/7\">5</a><a href=\"https://cdn.example/a\">6</a>"
                + "<a href=\"mailto:a@cdn.example\">7</a>";

        assertThat(CommunityView.publicHtml(html, "/posts/1")).isEqualTo(
                "<img src=\"/uploads/editor/a.jpg\"><img>"
                        + "<a href=\"/uploads/posts/a.jpg\">1</a><a>2</a><a>3</a><a>4</a><a>5</a>"
                        + "<a href=\"https://cdn.example/a\">6</a><a href=\"mailto:a@cdn.example\">7</a>");
    }

    /** 여행정보 본문은 이미지 주소만 거르고 링크는 건드리지 않는다. */
    @Test
    void travelInfoHtmlDropsPrivateImagesButKeepsLinks() {
        String html = "<img src=\"/uploads/travel-info/a.jpg\"><img src=\"/uploads/diary-pages/a.jpg\">"
                + "<a href=\"/diaries/7\">1</a>";

        assertThat(TravelInfoApiView.html(html)).isEqualTo(
                "<img src=\"/uploads/travel-info/a.jpg\"><img><a href=\"/diaries/7\">1</a>");
    }
}
