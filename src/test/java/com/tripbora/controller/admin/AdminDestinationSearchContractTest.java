package com.tripbora.controller.admin;

import com.tripbora.dto.AdminDestinationDataStatusCounts;
import com.tripbora.operations.application.DestinationDeletionService;
import com.tripbora.service.amenity.AmenityService;
import com.tripbora.service.category.CategoryService;
import com.tripbora.service.destination.DestinationSavePersistenceService;
import com.tripbora.service.destination.DestinationService;
import com.tripbora.service.destinationimport.DestinationSaveOrchestrationService;
import com.tripbora.service.info.AccommodationInfoService;
import com.tripbora.service.info.ActivityInfoService;
import com.tripbora.service.info.AttractionInfoService;
import com.tripbora.service.info.RestaurantInfoService;
import com.tripbora.service.info.ShopInfoService;
import com.tripbora.service.kto.KtoSelectedPhotoRequestParser;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tripbora.support.RegionTreeFixture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.servlet.view.RedirectView;

import java.util.Arrays;
import java.util.List;

import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 관리자 여행지 목록의 검색 조건을 요청 주소부터 조회 인자와 이동 주소까지 확인한다.
 *
 * <p>목록은 조건을 정리해서 쓰고, 삭제 뒤 이동은 받은 조건을 거의 그대로 돌려준다. 둘의 차이를 함께 고정한다.
 */
class AdminDestinationSearchContractTest {

    private static final String LIST = "/admin/destinations";
    private static final String API = "/admin/api/v1/destinations";

    private final DestinationService destinations = mock(DestinationService.class);
    private final DestinationDeletionService deletion = mock(DestinationDeletionService.class);
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        when(destinations.getAdminDestinationDataStatusCounts(any(), any(), any()))
                .thenReturn(new AdminDestinationDataStatusCounts());
        when(destinations.getAdminDestinationDataStatusCounts(any(), any(), any(), any()))
                .thenReturn(new AdminDestinationDataStatusCounts());
        mvc = mvc(RegionTreeFixture.standard());
    }

    /** 가장 좁은 지역으로 조회하고, 지금 범위(scope)에 속하지 않는 지역 조건은 버린다. */
    @ParameterizedTest(name = "[{index}] {0}")
    @CsvSource(delimiter = '|', value = {
            "''                                                      | 7 38 235 236 39 1 8 101 102 9 2 20 120 | ''",
            "scope=domestic                                          | 7 38 235 236 39    | ?scope=domestic",
            "scope=overseas                                          | 1 8 101 102 9 2 20 120 | ?scope=overseas",
            "scope=domestic&regionId=38                              | 38 235 236         | ?scope=domestic&regionId=38",
            "scope=domestic&regionId=38&districtId=235               | 235                | ?scope=domestic&regionId=38&districtId=235",
            // 다른 시/도의 구/군은 조회에 쓰지 않지만 주소에는 남는다.
            "scope=domestic&regionId=39&districtId=235               | 39                 | ?scope=domestic&regionId=39&districtId=235",
            "scope=overseas&continentId=1                            | 1 8 101 102 9      | ?scope=overseas&continentId=1",
            "scope=overseas&continentId=1&countryId=8                | 8 101 102          | ?scope=overseas&continentId=1&countryId=8",
            "scope=overseas&continentId=1&countryId=8&cityId=101     | 101                | ?scope=overseas&continentId=1&countryId=8&cityId=101",
            "scope=domestic&continentId=1&countryId=8&cityId=101     | 7 38 235 236 39    | ?scope=domestic",
            "scope=overseas&regionId=38&districtId=235               | 1 8 101 102 9 2 20 120 | ?scope=overseas",
            "scope=other&regionId=38&cityId=101                      | 7 38 235 236 39 1 8 101 102 9 2 20 120 | ''",
    })
    void theNarrowestRegionOfTheSelectedScopeIsUsed(String query, String regionIds, String address) throws Exception {
        List<Long> expected = Arrays.stream(regionIds.split(" ")).map(Long::valueOf).toList();
        mvc.perform(get(LIST + "?" + query)).andExpect(status().isOk())
                .andExpect(model().attribute("listUrl", LIST + address))
                .andExpect(model().attribute("listQuery", address));
        mvc.perform(get(API + "?" + query)).andExpect(status().isOk());

        verify(destinations, org.mockito.Mockito.times(2))
                .getAdminDestinationPage(expected, null, null, null, "latest", 0, 30);
    }

    /** 열두 조건이 모두 제자리에 전달된다. 같은 자료형이 이어져 있어 순서가 바뀌어도 컴파일은 된다. */
    @Test
    void everyConditionReachesItsOwnPlace() throws Exception {
        String query = "?scope=overseas&destinationType=CAFE&dataStatus=missing_category&continentId=1&countryId=8"
                + "&cityId=101&regionId=38&districtId=235&keyword= 카페 &sort=name&page=2&visibility=hidden";
        when(destinations.countAdminDestinations(List.of(101L), "CAFE", "missing_category", "카페", false)).thenReturn(70);
        String address = LIST + "?visibility=hidden&scope=overseas&destinationType=CAFE&dataStatus=missing_category"
                + "&continentId=1&countryId=8&cityId=101&keyword=%EC%B9%B4%ED%8E%98&sort=name";

        mvc.perform(get(LIST + query)).andExpect(status().isOk())
                .andExpect(model().attribute("continentId", 1L)).andExpect(model().attribute("countryId", 8L))
                .andExpect(model().attribute("cityId", 101L)).andExpect(model().attribute("regionId", nullValue()))
                .andExpect(model().attribute("districtId", nullValue()))
                .andExpect(model().attribute("totalPages", 3)).andExpect(model().attribute("currentPage", 2))
                .andExpect(model().attribute("listUrl", address))
                .andExpect(model().attribute("listQuery", address.substring(LIST.length()) + "&page=2"));
        mvc.perform(get(API + query)).andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(2)).andExpect(jsonPath("$.size").value(30))
                .andExpect(jsonPath("$.totalCount").value(70)).andExpect(jsonPath("$.totalPages").value(3));

        verify(destinations, org.mockito.Mockito.times(2)).getAdminDestinationPage(
                List.of(101L), "CAFE", "missing_category", "카페", "name", 30, 30, false);
    }

    /** 삭제 뒤에는 범위에 맞지 않는 지역도 그대로 돌려주고, 데이터 상태가 있어도 공개 범위를 채우지 않는다. */
    @ParameterizedTest(name = "[{index}] {0}")
    @CsvSource(delimiter = '|', value = {
            "''                                                    | ''",
            "scope=domestic&continentId=1&countryId=8&cityId=101   | ?scope=domestic&continentId=1&countryId=8&cityId=101",
            "scope=overseas&regionId=38&districtId=235             | ?scope=overseas&regionId=38&districtId=235",
            "dataStatus=missing_image                              | ?dataStatus=missing_image",
            "visibility=all&dataStatus=missing_image&page=3        | ?visibility=all&dataStatus=missing_image&page=3",
            "visibility=wrong&scope=wrong&destinationType=wrong&dataStatus=wrong&sort=wrong&page=wrong | ''",
            "sort=latest&page=1                                    | ''",
            "sort=name&page=-4                                     | ?sort=name",
    })
    void deletionReturnsTheConditionsItReceived(String query, String address) throws Exception {
        mvc.perform(post(LIST + "/5/delete?" + query)).andExpect(redirectedUrl(LIST + address));
        mvc.perform(post(LIST + "/bulk-delete?destinationIds=5&" + query)).andExpect(redirectedUrl(LIST + address));

        verify(deletion).deleteById(5L);
        verify(deletion).deleteByIds(List.of(5L));
    }

    /** 잘못된 쪽 번호는 오류가 아니라 1쪽이고, 마지막 쪽을 넘으면 마지막 쪽이다. */
    @ParameterizedTest(name = "[{index}] page={0}")
    @CsvSource({"0, 1, 0", "-4, 1, 0", "x, 1, 0", "'', 1, 0", "' 2 ', 2, 30", "99, 3, 60"})
    void anInvalidPageFallsBackInsteadOfFailing(String page, int shown, long offset) throws Exception {
        when(destinations.countAdminDestinations(any(), any(), any(), any())).thenReturn(70);
        mvc.perform(get(LIST).param("page", page)).andExpect(status().isOk())
                .andExpect(model().attribute("currentPage", shown));
        mvc.perform(get(API).param("page", page)).andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(shown));

        verify(destinations, org.mockito.Mockito.times(2))
                .getAdminDestinationPage(any(), any(), any(), any(), eq("latest"), eq(offset), eq(30));
    }

    /** 숫자가 아닌 지역은 400 이고, 빈 값은 조건 없음이다. */
    @ParameterizedTest
    @ValueSource(strings = {"continentId", "countryId", "cityId", "regionId", "districtId"})
    void aRegionThatIsNotANumberIsRejected(String name) throws Exception {
        for (String path : List.of(LIST, API)) {
            mvc.perform(get(path + "?" + name + "=abc")).andExpect(status().isBadRequest());
        }
        mvc.perform(post(LIST + "/5/delete?" + name + "=abc")).andExpect(status().isBadRequest());
        verifyNoInteractions(destinations, deletion);

        for (String path : List.of(LIST, API)) {
            mvc.perform(get(path + "?" + name + "=")).andExpect(status().isOk());
        }
    }

    /** 같은 이름의 조건이 되풀이되면 문자열은 쉼표로 이어지고 숫자는 첫 값을 쓴다. */
    @Test
    void repeatedConditionsKeepTheExistingConversion() throws Exception {
        mvc.perform(get(LIST + "?scope=domestic&regionId=38&regionId=39&keyword=a&keyword=b")).andExpect(status().isOk())
                .andExpect(model().attribute("keyword", "a,b"))
                .andExpect(model().attribute("regionId", 38L));
    }

    /** 대한민국을 찾지 못하면 국내는 빈 범위로 조회하고 해외는 그대로 조회한다. */
    @Test
    void withoutTheKoreaRootOnlyTheDomesticScopeIsEmpty() throws Exception {
        MockMvc unknownKorea = mvc(RegionTreeFixture.withoutKoreaRoot());
        unknownKorea.perform(get(LIST + "?scope=domestic")).andExpect(status().isOk())
                .andExpect(model().attribute("regions", nullValue()));
        unknownKorea.perform(get(API + "?scope=domestic")).andExpect(status().isOk());

        verify(destinations, org.mockito.Mockito.times(2))
                .getAdminDestinationPage(List.of(), null, null, null, "latest", 0, 30);
    }

    private MockMvc mvc(RegionTreeFixture regions) {
        var service = regions.service();
        var restaurant = mock(RestaurantInfoService.class);
        var attraction = mock(AttractionInfoService.class);
        var accommodation = mock(AccommodationInfoService.class);
        var activity = mock(ActivityInfoService.class);
        var shop = mock(ShopInfoService.class);
        return MockMvcBuilders.standaloneSetup(
                        new AdminDestinationController(destinations, deletion, mock(CategoryService.class),
                                mock(AmenityService.class), service, mock(KtoSelectedPhotoRequestParser.class),
                                mock(DestinationSaveOrchestrationService.class), restaurant, attraction, accommodation,
                                activity, shop),
                        new AdminDestinationCatalogController(destinations, deletion, service,
                                mock(DestinationSavePersistenceService.class), restaurant, attraction, accommodation,
                                activity, shop, new ObjectMapper()))
                // 화면은 그리지 않고 모델만 본다. 이동 응답은 실제 주소를 확인하도록 그대로 처리한다.
                .setViewResolvers((name, locale) -> name.startsWith("redirect:")
                        ? new RedirectView(name.substring("redirect:".length()), true)
                        : (model, request, response) -> { }).build();
    }
}
