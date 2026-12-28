package com.tripbora.controller.admin;

import com.github.pagehelper.PageInfo;
import com.tripbora.model.CountryCategory;
import com.tripbora.service.category.CountryCategoryAdminService;
import com.tripbora.service.category.CountryCategoryBulkCreateService;
import com.tripbora.support.RegionTreeFixture;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.ui.ExtendedModelMap;
import org.springframework.ui.Model;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/** 관리자 지역 화면이 대한민국을 기준으로 국내와 해외를 나누는 규칙. */
class AdminRegionListKoreaRootTest {

    @Test
    void theDomesticListStartsAtTheProvincesOfKorea() {
        assertThat(ids(list(RegionTreeFixture.standard(), "domestic", 3, null))).containsExactly(38L, 39L);
    }

    @Test
    void aSelectedProvinceShowsItsOwnDistricts() {
        assertThat(ids(list(RegionTreeFixture.standard(), "domestic", 4, 38L))).containsExactly(235L, 236L);
    }

    @Test
    void theContinentListLeavesKoreaOut() {
        assertThat(ids(list(RegionTreeFixture.standard(), "overseas", 1, null))).containsExactly(1L, 2L);
    }

    /** 구/군은 부모가 시/도라 지금도 overseas 로 돌아간다. 알려진 기존 동작이며 여기서 바꾸지 않는다. */
    @ParameterizedTest
    @CsvSource({
            "38,  /admin/region-categories?type=domestic&depth=3&parentId=7",
            "235, /admin/region-categories?type=overseas&depth=4&parentId=38",
            "101, /admin/region-categories?type=overseas&depth=3&parentId=8",
            "7,   /admin/region-categories?type=overseas&depth=1",
    })
    void anIconUploadReturnsToTheExistingList(long id, String address) {
        assertThat(uploadIcon(RegionTreeFixture.standard(), id)).isEqualTo("redirect:" + address);
    }

    /** 대한민국의 ID 가 7 이 아니어도 같은 기준으로 나눈다. */
    @Test
    void theActualKoreaIdIsUsed() {
        assertThat(ids(list(RegionTreeFixture.withKoreaId(700L), "domestic", 3, null))).containsExactly(38L, 39L);
        assertThat(ids(list(RegionTreeFixture.withKoreaId(700L), "overseas", 1, null))).containsExactly(1L, 2L);
        assertThat(uploadIcon(RegionTreeFixture.withKoreaId(700L), 38L))
                .isEqualTo("redirect:/admin/region-categories?type=domestic&depth=3&parentId=700");
    }

    /**
     * 부모를 null 로 조회하면 그 단계의 모든 지역이 나온다. 대한민국을 찾지 못해도
     * 국내 목록에 후쿠오카 같은 해외 도시가 섞이면 안 된다.
     */
    @ParameterizedTest
    @ValueSource(ints = {1, 2, 3, 4})
    void withoutTheKoreaRootTheDomesticListIsEmptyInsteadOfEveryRegion(int depth) {
        RegionTreeFixture regions = RegionTreeFixture.withoutKoreaRoot();
        assertThat(ids(list(regions, "domestic", depth, null))).isEmpty();
        verify(regions.mapper(), never()).findByDepth(depth, null);
    }

    @Test
    void withoutTheKoreaRootASelectedParentStillWorks() {
        assertThat(ids(list(RegionTreeFixture.withoutKoreaRoot(), "domestic", 4, 38L))).containsExactly(235L, 236L);
        assertThat(ids(list(RegionTreeFixture.withoutKoreaRoot(), "overseas", 2, 1L))).containsExactly(8L, 9L);
    }

    /** 제외할 ID 를 모르면 아무것도 빼지 않는다. 관리자 REST 의 지역 목록과 같은 결과다. */
    @Test
    void withoutTheKoreaRootNothingIsLeftOutOfTheContinents() {
        assertThat(ids(list(RegionTreeFixture.withoutKoreaRoot(), "overseas", 1, null))).containsExactly(1L, 2L, 7L);
    }

    @Test
    void withoutTheKoreaRootAnIconUploadReturnsToTheOverseasList() {
        assertThat(uploadIcon(RegionTreeFixture.withoutKoreaRoot(), 38L))
                .isEqualTo("redirect:/admin/region-categories?type=overseas&depth=3&parentId=7");
        assertThat(uploadIcon(RegionTreeFixture.withoutKoreaRoot(), 1L))
                .isEqualTo("redirect:/admin/region-categories?type=overseas&depth=1");
    }

    private static Model list(RegionTreeFixture regions, String type, int depth, Long parentId) {
        Model model = new ExtendedModelMap();
        assertThat(controller(regions).list(type, depth, parentId, 1, model)).isEqualTo("admin/region/category-list");
        return model;
    }

    private static String uploadIcon(RegionTreeFixture regions, long id) {
        return controller(regions).uploadIcon(id, new MockMultipartFile("icon", new byte[0]), new ExtendedModelMap());
    }

    private static AdminCountryCategoryController controller(RegionTreeFixture regions) {
        return new AdminCountryCategoryController(regions.service(), mock(CountryCategoryAdminService.class),
                mock(CountryCategoryBulkCreateService.class));
    }

    @SuppressWarnings("unchecked")
    private static List<Long> ids(Model model) {
        return ((PageInfo<CountryCategory>) model.getAttribute("pageInfo")).getList().stream()
                .map(CountryCategory::getId).toList();
    }
}
