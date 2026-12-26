package com.tripbora.controller.admin;

import com.tripbora.config.CustomLoginSuccessHandler;
import com.tripbora.config.CustomLogoutSuccessHandler;
import com.tripbora.config.SecurityConfig;
import com.tripbora.repository.user.UserMapper;
import com.tripbora.service.amenity.AmenityService;
import com.tripbora.service.category.CategoryService;
import com.tripbora.service.category.CountryCategoryService;
import com.tripbora.service.destinationimport.DestinationSaveOrchestrationService;
import com.tripbora.operations.application.DestinationDeletionService;
import com.tripbora.service.destination.DestinationService;
import com.tripbora.service.info.AccommodationInfoService;
import com.tripbora.service.info.ActivityInfoService;
import com.tripbora.service.info.AttractionInfoService;
import com.tripbora.service.info.RestaurantInfoService;
import com.tripbora.service.info.ShopInfoService;
import com.tripbora.service.kto.KtoSelectedPhotoRequestParser;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static com.tripbora.testsupport.HashedAssets.logicalAssets;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * TourAPI 일괄 가져오기 화면 계약.
 * 후보 조회 → 선택 → 등록 구조가 화면에 그대로 있어야 하고, 기본 필터는 미등록만이다.
 */
@WebMvcTest(AdminDestinationController.class)
@Import(SecurityConfig.class)
class AdminDestinationKtoImportPageRenderingTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean private DestinationService destinationService;
    @MockitoBean DestinationDeletionService deletionService;
    @MockitoBean private CategoryService categoryService;
    @MockitoBean private AmenityService amenityService;
    @MockitoBean private CountryCategoryService countryCategoryService;
    @MockitoBean private KtoSelectedPhotoRequestParser ktoSelectedPhotoRequestParser;
    @MockitoBean private DestinationSaveOrchestrationService destinationSaveOrchestrationService;
    @MockitoBean private RestaurantInfoService restaurantInfoService;
    @MockitoBean private AttractionInfoService attractionInfoService;
    @MockitoBean private AccommodationInfoService accommodationInfoService;
    @MockitoBean private ActivityInfoService activityInfoService;
    @MockitoBean private ShopInfoService shopInfoService;
    @MockitoBean private CustomLoginSuccessHandler customLoginSuccessHandler;
    @MockitoBean private CustomLogoutSuccessHandler customLogoutSuccessHandler;
    @MockitoBean private UserMapper userMapper;

    @Test
    void theImportPageStartsOnTheUnregisteredFilterAndOffersSelectionControls() throws Exception {
        var document = Jsoup.parse(render());

        var filters = document.select("[data-kto-import-filter]");
        // 이름·위치가 같은 기존 여행지가 있는 후보는 '중복 확인' 탭으로 따로 모은다.
        assertThat(filters.eachAttr("data-kto-import-filter"))
                .containsExactly("ALL", "NEW", "POSSIBLE_DUPLICATE", "REGISTERED");
        // 기본값은 미등록만. 등록완료 항목은 숨기지 않고 다른 필터에서 볼 수 있다.
        assertThat(filters.stream().filter(filter -> filter.hasClass("active")).toList())
                .singleElement()
                .satisfies(filter ->
                        assertThat(filter.attr("data-kto-import-filter")).isEqualTo("NEW"));

        // 전체/미등록/중복 확인/등록완료 건수를 각 탭에 표시한다 (TourAPI 원본 총건수가 아니다).
        assertThat(document.select("[data-kto-import-count]").eachAttr("data-kto-import-count"))
                .containsExactly("ALL", "NEW", "POSSIBLE_DUPLICATE", "REGISTERED");

        // 현재 페이지 선택과 전체 선택해제를 따로 둔다 (해외 일괄 등록과 같은 문구)
        assertThat(document.selectFirst("[data-kto-import-select-all]").text()).isEqualTo("현재 페이지 전체선택");
        assertThat(document.selectFirst("[data-kto-import-page-clear]").text()).isEqualTo("현재 페이지 선택해제");
        assertThat(document.selectFirst("[data-kto-import-clear]").text()).isEqualTo("전체 선택해제");
        assertThat(document.select("th.is-check input[type=checkbox][data-kto-import-page-toggle]")).hasSize(1);
        assertThat(document.select("[data-kto-import-page-count]")).isNotEmpty();
        assertThat(document.select("script[src^='/js/admin-bulk-page-selection.js']")).hasSize(1);
        assertThat(document.select("[data-kto-import-selected-count]")).isNotEmpty();
        // 선택 전에는 등록 버튼을 누를 수 없다.
        assertThat(document.selectFirst("[data-kto-import-submit]").hasAttr("disabled")).isTrue();

        // 후보 목록이 표시하는 값
        assertThat(document.select(".admin-kto-import-table thead th").eachText())
                .contains("이미지", "여행지명", "지역", "유형", "contentId", "등록 여부");
    }

    @Test
    void onlyTouristContentTypesAreOfferedAsImportTargets() throws Exception {
        var document = Jsoup.parse(render());

        var options = document.select("[data-kto-import-content-type] option");
        assertThat(options.eachText()).containsExactly("전체", "관광지", "문화시설", "레포츠", "쇼핑");
        // 숙박·음식점·축제/행사는 이번 기능 대상이 아니다.
        assertThat(options.eachAttr("value")).containsExactly("", "12", "14", "28", "38");
    }

    @Test
    void importPageProvidesCsrfTokenForTheRegistrationRequest() throws Exception {
        var document = Jsoup.parse(render());

        assertThat(document.selectFirst("meta[name=_csrf]")).isNotNull();
        assertThat(document.selectFirst("meta[name=_csrf]").attr("content")).isNotBlank();
        assertThat(document.selectFirst("meta[name=_csrf_header]").attr("content"))
                .isEqualTo("X-CSRF-TOKEN");
    }

    /** 여행지 관리 화면에서 이 기능으로 들어갈 수 있어야 한다. */
    @Test
    void theDestinationListLinksToTheImportPage() throws Exception {
        try (InputStream template = getClass()
                .getResourceAsStream("/templates/admin/destinations/list.html")) {
            String listPage = new String(template.readAllBytes(), StandardCharsets.UTF_8);
            assertThat(listPage)
                    .contains("@{/admin/destinations/kto-import}")
                    .contains("국내 일괄 등록");
        }

        Element backLink = Jsoup.parse(render()).selectFirst(".admin-page-actions a");
        assertThat(backLink.attr("href")).isEqualTo("/admin/destinations");
    }

    private String render() throws Exception {
        return logicalAssets(mockMvc.perform(get("/admin/destinations/kto-import")
                        .with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
    }
}
