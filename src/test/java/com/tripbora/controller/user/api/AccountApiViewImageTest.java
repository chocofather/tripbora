package com.tripbora.controller.user.api;

import com.tripbora.controller.ResponseImageUrlCases;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/** 회원 응답의 이미지 주소 조건을 고정한다. 다른 응답과 달리 정규화하면 달라지는 경로도 거절한다. */
class AccountApiViewImageTest {
    private static final String DEFAULT_PROFILE_IMAGE = "/images/default.png";

    static Stream<String> allowed() {
        return ResponseImageUrlCases.allowedEverywhere().stream();
    }

    static Stream<String> rejected() {
        return Stream.of(ResponseImageUrlCases.rejectedEverywhere(), ResponseImageUrlCases.rejectedOnlyForAccounts())
                .flatMap(List::stream);
    }

    @ParameterizedTest
    @MethodSource("allowed")
    void allowedAddressesAreReturnedUnchanged(String value) {
        assertThat(AccountApiView.image(value)).isEqualTo(value);
        // 프로필 사진은 허용된 주소 중에서도 사이트 안의 경로만 쓴다.
        assertThat(AccountApiView.profileImage(value)).isEqualTo(value.startsWith("/") ? value : DEFAULT_PROFILE_IMAGE);
    }

    @ParameterizedTest
    @MethodSource("rejected")
    void otherAddressesAreLeftOutOfTheResponse(String value) {
        assertThat(AccountApiView.image(value)).isNull();
        assertThat(AccountApiView.profileImage(value)).isEqualTo(DEFAULT_PROFILE_IMAGE);
    }
}
