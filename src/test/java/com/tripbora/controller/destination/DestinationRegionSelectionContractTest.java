package com.tripbora.controller.destination;

import com.tripbora.config.i18n.SupportedLanguage;
import com.tripbora.model.CountryCategory;
import com.tripbora.service.category.ReferenceNameLocalizationService;
import com.tripbora.service.comment.DestinationCommentService;
import com.tripbora.service.destination.DestinationImageService;
import com.tripbora.service.destination.DestinationService;
import com.tripbora.service.destination.DestinationThumbnailLicenseService;
import com.tripbora.service.file.DestinationCardThumbnailService;
import com.tripbora.support.RegionTreeFixture;
import com.tripbora.web.destination.DestinationCardQuery;
import com.tripbora.web.destination.DestinationController;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.ui.ExtendedModelMap;
import org.springframework.ui.Model;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

import static com.tripbora.support.RegionTreeFixture.SEOUL;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 전체 화면, 지역 조각, 목록 조각이 같은 지역에서 내려보내는 값을 나란히 고정한다.
 *
 * <p>셋은 거의 같지만 일부러 다른 곳이 있다. 하나로 합칠 때 그 차이가 사라지지 않게 한다.
 */
class DestinationRegionSelectionContractTest {

    private final DestinationService destinations = mock(DestinationService.class);

    @BeforeEach
    void setUp() {
        LocaleContextHolder.setLocale(SupportedLanguage.KOREAN.getLocale());
    }

    @AfterEach
    void clearLocale() {
        LocaleContextHolder.resetLocaleContext();
    }

    /** region 이 0 이면 지역을 고르지 않은 요청, cities·subregions 의 '-' 는 null, '' 는 빈 목록이다. */
    @ParameterizedTest(name = "{0} {1}")
    @CsvSource({
            // type, region, 상단 지역, 하위 지역, 전체 화면의 도시, 조각의 도시, 목록 조각의 도시, 조각의 하위 지역 선택
            "domestic, 0,   38 39,  -,       ,    ,    ,   ",
            "domestic, 38,  38 39,  235 236, 38,  38,  38,  ",
            "domestic, 39,  38 39,  '',      39,  39,  39,  ",
            "domestic, 235, 38 39,  235 236, 38,  38,  38,  235",
            "domestic, 7,   38 39,  -,       7,   ,    ,    ",
            "domestic, 8,   38 39,  -,       8,   ,    ,    ",
            "overseas, 0,   1 2,    -,       ,    ,    ,    ",
            "overseas, 1,   8 9,    -,       1,   1,   ,    ",
            "overseas, 8,   8 9,    101 102, 8,   8,   8,   ",
            "overseas, 9,   8 9,    -,       9,   9,   ,    ",
            "overseas, 101, 101 102, 101 102, 101, 101, 101, 101",
            // 알 수 없는 type 은 지역 선택만 해외로 본다.
            "unknown,  0,   1 2,    -,       ,    ,    ,    ",
            "unknown,  8,   8 9,    101 102, 8,   8,   8,   ",
    })
    void theThreeEndpointsKeepTheirOwnSelectionRules(String type, long region, String cities, String subregions,
                                                     Long fullCity, Long fragmentCity, Long listCity,
                                                     Long fragmentSubregion) {
        Long regionId = region == 0 ? null : region;
        Model full = full(RegionTreeFixture.standard(), type, regionId);
        Model fragment = fragment(RegionTreeFixture.standard(), type, regionId);
        Model list = listFragment(RegionTreeFixture.standard(), type, regionId);

        assertThat(ids(full, "cities")).isEqualTo(cities);
        assertThat(ids(fragment, "cities")).isEqualTo(cities);
        assertThat(list.containsAttribute("cities")).isFalse();
        for (Model model : List.of(full, fragment, list)) {
            assertThat(ids(model, "subregions")).isEqualTo(subregions);
            assertThat(model.getAttribute("type")).isEqualTo(type);
            assertThat(model.getAttribute("listRegionId")).isEqualTo(regionId);
        }
        assertThat(full.getAttribute("selectedCityId")).isEqualTo(fullCity);
        assertThat(fragment.getAttribute("selectedCityId")).isEqualTo(fragmentCity);
        assertThat(list.getAttribute("selectedCityId")).isEqualTo(listCity);
        // 전체 화면은 단계와 관계없이 요청한 지역을 그대로 내려보낸다.
        assertThat(full.getAttribute("selectedSubregionId")).isEqualTo(regionId);
        assertThat(fragment.getAttribute("selectedSubregionId")).isEqualTo(fragmentSubregion);
        assertThat(list.getAttribute("selectedSubregionId")).isEqualTo(fragmentSubregion);
    }

    /** 국내 구/군 번호를 해외로 연 경우. 전체 화면은 빈 목록, 지역 조각은 null 이라는 기존 차이가 있다. */
    @Test
    void aDistrictOpenedAsOverseasKeepsTheExistingDifference() {
        Model full = full(RegionTreeFixture.standard(), "overseas", 235L);
        Model fragment = fragment(RegionTreeFixture.standard(), "overseas", 235L);

        assertThat(full.getAttribute("cities")).isEqualTo(List.of());
        assertThat(full.getAttribute("selectedCityId")).isEqualTo(235L);
        assertThat(fragment.getAttribute("cities")).isNull();
        assertThat(fragment.getAttribute("selectedCityId")).isNull();
    }

    /** 지역 없이 연 목록은 type 이 overseas 일 때만 해외이고, 나머지는 모두 국내 여행지를 조회한다. */
    @ParameterizedTest
    @CsvSource({"domestic, 7 38 235 236 39", "unknown, 7 38 235 236 39", "overseas, 1 8 101 102 9 2 20 120"})
    void onlyTheOverseasTypeListsOverseasDestinations(String type, String regionIds) {
        List<Long> expected = Arrays.stream(regionIds.split(" ")).map(Long::valueOf).toList();
        full(RegionTreeFixture.standard(), type, null);
        fragment(RegionTreeFixture.standard(), type, null);
        listFragment(RegionTreeFixture.standard(), type, null);

        verify(destinations, org.mockito.Mockito.times(3)).countDestinationsByRegionIds(expected, List.of());
        verify(destinations, org.mockito.Mockito.times(3))
                .getDestinationsByRegionIdsPaged(expected, List.of(), 0, 12, "default");
    }

    /** 전체 화면만 내려보내는 값과, 쪽 번호를 바로잡은 뒤에 만드는 대표 주소. */
    @Test
    void onlyTheFullPageCarriesTheTotalAndTheCanonicalAddress() {
        when(destinations.countDestinationsByRegionIds(any(), any())).thenReturn(25);
        Model full = new ExtendedModelMap();
        controller(RegionTreeFixture.standard()).destinationList("domestic", SEOUL, 9, 12, "views", null, null,
                mock(HttpServletRequest.class), full);
        Model fragment = fragment(RegionTreeFixture.standard(), "domestic", SEOUL);
        Model list = listFragment(RegionTreeFixture.standard(), "domestic", SEOUL);

        assertThat(full.getAttribute("totalCount")).isEqualTo(25);
        assertThat(full.getAttribute("currentPage")).isEqualTo(3);
        assertThat(full.getAttribute("seoCanonicalPath")).isEqualTo("/destinations?region=38&page=3");
        verify(destinations).getDestinationsByRegionIdsPaged(List.of(38L, 235L, 236L), List.of(), 24, 12, "views");
        for (Model model : List.of(fragment, list)) {
            assertThat(model.containsAttribute("totalCount")).isFalse();
            assertThat(model.containsAttribute("seoCanonicalPath")).isFalse();
        }
    }

    /** 목록 조각은 화면에 없는 상단 지역을 조회하지 않는다. */
    @ParameterizedTest
    @ValueSource(strings = {"domestic", "overseas"})
    void theListFragmentDoesNotLoadTheRegionBar(String type) {
        RegionTreeFixture regions = RegionTreeFixture.standard();
        listFragment(regions, type, "domestic".equals(type) ? 235L : 101L);

        verify(regions.mapper(), never()).selectByParentIdAndDepth(anyLong(), eq("domestic".equals(type) ? 3 : 2));
    }

    /** 대한민국의 ID 가 7 이 아니어도 같은 지역을 보여 준다. */
    @ParameterizedTest
    @ValueSource(longs = {0, 38, 235})
    void theDomesticMenuFollowsTheActualKoreaId(long region) {
        Long regionId = region == 0 ? null : region;

        assertThat(ids(full(RegionTreeFixture.withKoreaId(700L), "domestic", regionId), "cities")).isEqualTo("38 39");
        assertThat(ids(fragment(RegionTreeFixture.withKoreaId(700L), "domestic", regionId), "cities")).isEqualTo("38 39");
    }

    /** 대한민국을 찾지 못하면 국내 지역 메뉴만 비운다. 고른 지역의 하위 지역과 여행지 조회는 그대로다. */
    @ParameterizedTest
    @CsvSource({"0, -, ", "38, 235 236, 38", "235, 235 236, 38"})
    void withoutTheKoreaRootOnlyTheDomesticMenuIsEmpty(long region, String subregions, Long cityId) {
        Long regionId = region == 0 ? null : region;
        RegionTreeFixture regions = RegionTreeFixture.withoutKoreaRoot();
        Model full = full(regions, "domestic", regionId);
        Model fragment = fragment(regions, "domestic", regionId);
        Model list = listFragment(regions, "domestic", regionId);

        assertThat(full.getAttribute("cities")).isEqualTo(List.of());
        assertThat(fragment.getAttribute("cities")).isEqualTo(List.of());
        for (Model model : List.of(full, fragment, list)) {
            assertThat(ids(model, "subregions")).isEqualTo(subregions);
            assertThat(model.getAttribute("selectedCityId")).isEqualTo(cityId);
        }
        // 부모를 null 로 조회하지 않는다.
        verify(regions.mapper(), never()).selectByParentIdAndDepth(org.mockito.ArgumentMatchers.isNull(), anyInt());
        List<Long> range = regionId == null ? List.of() : regionId == 38L ? List.of(38L, 235L, 236L) : List.of(235L);
        verify(destinations, org.mockito.Mockito.times(3)).countDestinationsByRegionIds(range, List.of());
    }

    @Test
    void withoutTheKoreaRootTheOverseasMenuStillWorks() {
        assertThat(ids(full(RegionTreeFixture.withoutKoreaRoot(), "overseas", 8L), "cities")).isEqualTo("8 9");
        assertThat(ids(fragment(RegionTreeFixture.withoutKoreaRoot(), "overseas", 101L), "cities")).isEqualTo("101 102");
    }

    private Model full(RegionTreeFixture regions, String type, Long region) {
        Model model = new ExtendedModelMap();
        assertThat(controller(regions).destinationList(type, region, 1, 12, "default", null, null,
                mock(HttpServletRequest.class), model)).isEqualTo("destination/list");
        return model;
    }

    private Model fragment(RegionTreeFixture regions, String type, Long region) {
        Model model = new ExtendedModelMap();
        assertThat(controller(regions).regionFragment(type, region, 1, 12, "default", null, null, model))
                .isEqualTo("destination/fragment :: regionFragment");
        return model;
    }

    private Model listFragment(RegionTreeFixture regions, String type, Long region) {
        Model model = new ExtendedModelMap();
        assertThat(controller(regions).destinationListFragment(type, region, 1, 12, "default", null, null, model))
                .isEqualTo("destination/fragment :: destinationList");
        return model;
    }

    private DestinationController controller(RegionTreeFixture regions) {
        when(destinations.getDestinationsByRegionIdsPaged(any(), any(), anyInt(), anyInt(), anyString()))
                .thenReturn(List.of());
        DestinationImageService images = mock(DestinationImageService.class);
        return new DestinationController(destinations, images, regions.service(),
                mock(DestinationCommentService.class), mock(ReferenceNameLocalizationService.class),
                new DestinationCardThumbnailService("build/tmp/no-uploads", new DestinationThumbnailLicenseService(images)),
                DestinationGalleryTestSupport.empty(), mock(DestinationCardQuery.class));
    }

    @SuppressWarnings("unchecked")
    private static String ids(Model model, String name) {
        List<CountryCategory> regions = (List<CountryCategory>) model.getAttribute(name);
        return regions == null ? "-" : regions.stream().map(region -> String.valueOf(region.getId()))
                .collect(Collectors.joining(" "));
    }
}
