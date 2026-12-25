package com.tripbora.controller.admin;

import com.tripbora.model.AmenityTranslation;
import com.tripbora.security.CustomUserDetails;
import com.tripbora.service.amenity.AmenityService;
import com.tripbora.service.category.CategoryService;
import com.tripbora.service.category.CountryCategoryService;
import com.tripbora.service.destinationimport.DestinationSaveOrchestrationService;
import com.tripbora.service.destination.DuplicateWikidataDestinationException;
import com.tripbora.service.wikidata.CommonsPhotoDownloadException;
import com.tripbora.service.wikidata.CommonsPhotoSelectionException;
import com.tripbora.service.info.AccommodationInfoService;
import com.tripbora.service.info.ShopInfoService;
import com.tripbora.service.info.ActivityInfoService;
import com.tripbora.service.info.AttractionInfoService;
import com.tripbora.service.info.RestaurantInfoService;
import com.tripbora.operations.application.DestinationDeletionService;
import com.tripbora.service.destination.DestinationService;
import com.tripbora.service.file.UnsupportedImageFormatException;
import com.tripbora.service.kto.KtoSelectedPhotoRequestParser;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.Validation;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.core.MethodParameter;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.SpringValidatorAdapter;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 신규 여행지 등록에서 JPEG/PNG 가 아닌 파일을 올렸을 때의 UX 계약.
 * Whitelabel 400 대신 등록 폼을 다시 보여주고 폼 안에서 이유를 알려준다.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AdminDestinationInvalidImageUxTest {

    @Mock
    private DestinationService destinationService;
    @Mock private DestinationDeletionService deletionService;
    @Mock
    private CategoryService categoryService;
    @Mock
    private AmenityService amenityService;
    @Mock
    private CountryCategoryService countryCategoryService;
    @Mock
    private DestinationSaveOrchestrationService destinationSaveOrchestrationService;
    @Mock
    private RestaurantInfoService restaurantInfoService;
    @Mock
    private AttractionInfoService attractionInfoService;
    @Mock
    private AccommodationInfoService accommodationInfoService;
    @Mock
    private ActivityInfoService activityInfoService;
    @Mock
    private ShopInfoService shopInfoService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        AdminDestinationController controller = new AdminDestinationController(
                destinationService,
                deletionService,
                categoryService,
                amenityService,
                countryCategoryService,
                new KtoSelectedPhotoRequestParser(
                        new ObjectMapper(),
                        Validation.buildDefaultValidatorFactory().getValidator()),
                destinationSaveOrchestrationService,
                restaurantInfoService,
                attractionInfoService,
                accommodationInfoService,
                activityInfoService,
                shopInfoService);
        CustomUserDetails admin = mock(CustomUserDetails.class);
        lenient().when(admin.getId()).thenReturn(7L);
        when(categoryService.getAll()).thenReturn(List.of());
        when(amenityService.getAllAmenityTranslations("ko"))
                .thenReturn(List.<AmenityTranslation>of());
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setValidator(new SpringValidatorAdapter(
                        Validation.buildDefaultValidatorFactory().getValidator()))
                .setCustomArgumentResolvers(principalResolver(admin))
                .build();
    }

    @Test
    void invalidDirectUploadRedrawsTheCreateFormWithTheReason() throws Exception {
        doThrow(new UnsupportedImageFormatException(
                "JPEG 또는 PNG 이미지 파일만 업로드할 수 있습니다."))
                .when(destinationSaveOrchestrationService)
                .registerDestination(any(), any(), any());

        var result = mockMvc.perform(multipart("/admin/destinations")
                        .file(new MockMultipartFile("images", "fake.jpg", "image/jpeg",
                                "이건 이미지가 아닙니다.".getBytes(StandardCharsets.UTF_8)))
                        .param("regionId", "31")
                        .param("season", "SPRING")
                        .param("type", "ATTRACTION")
                        .param("ktoSelectedPhotosJson", "[]"))
                .andExpect(status().isBadRequest())
                .andReturn();

        assertThat(result.getResolvedException()).isNull();
        assertThat(result.getModelAndView()).isNotNull();
        assertThat(result.getModelAndView().getViewName()).isEqualTo("admin/destinations/create");
        assertThat(result.getModelAndView().getModel().get("imageError"))
                .isEqualTo("JPEG 또는 PNG 이미지 파일만 업로드할 수 있습니다.");
        // 등록 폼 재렌더링에 필요한 모델과 입력값이 복구된다
        assertThat(result.getModelAndView().getModel()).containsKeys(
                "destinationForm", "categories", "attractionAmenities", "shopAmenities");
    }

    @Test
    void validUploadKeepsTheExistingRegistrationRedirect() throws Exception {
        mockMvc.perform(multipart("/admin/destinations")
                        .param("regionId", "31")
                        .param("season", "SPRING")
                        .param("type", "ATTRACTION")
                        .param("ktoSelectedPhotosJson", "[]"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/admin/destinations"));
    }

    @Test
    void duplicateWikidataShowsEditLinkTarget() throws Exception {
        doThrow(new DuplicateWikidataDestinationException("Q243"))
                .when(destinationSaveOrchestrationService).registerDestination(any(), any(), any());
        when(destinationService.findWikidataDestinationId("Q243")).thenReturn(42L);

        var result = mockMvc.perform(multipart("/admin/destinations")
                        .param("wikidataQid", "Q243")
                        .param("regionId", "31").param("season", "SPRING")
                        .param("type", "ATTRACTION").param("ktoSelectedPhotosJson", "[]"))
                .andExpect(status().isConflict()).andReturn();

        assertThat(result.getModelAndView().getModel().get("existingWikidataDestinationId"))
                .isEqualTo(42L);
        assertThat(result.getModelAndView().getModel().get("registrationError"))
                .isEqualTo("이미 등록된 Wikidata 여행지입니다.");
    }

    @Test
    void wikidataSourceFailureShowsRollbackMessage() throws Exception {
        doThrow(new IllegalStateException("source insert failed"))
                .when(destinationSaveOrchestrationService).registerDestination(any(), any(), any());

        var result = mockMvc.perform(multipart("/admin/destinations")
                        .param("wikidataQid", "Q243")
                        .param("regionId", "31").param("season", "SPRING")
                        .param("type", "ATTRACTION").param("ktoSelectedPhotosJson", "[]"))
                .andExpect(status().isInternalServerError()).andReturn();

        assertThat(result.getModelAndView().getModel().get("registrationError").toString())
                .contains("저장에 실패했습니다");
    }

    @Test
    void blockedCommonsLicenseKeepsTheFormWithTheReasonAndCommonsDownloadFailureIs502() throws Exception {
        doThrow(new CommonsPhotoSelectionException("다음 Commons 사진은 자동 저장할 수 없습니다. Old.jpg: 퍼블릭 도메인"))
                .doThrow(new CommonsPhotoDownloadException("Commons 사진을 내려받지 못했습니다: A.jpg", null))
                .when(destinationSaveOrchestrationService).registerDestination(any(), any(), any());

        var blocked = mockMvc.perform(multipart("/admin/destinations")
                        .param("wikidataQid", "Q243")
                        .param("commonsSelectedPhotosJson", "{\"qid\":\"Q243\",\"photos\":[{\"fileName\":\"Old.jpg\"}]}")
                        .param("regionId", "31").param("season", "SPRING")
                        .param("type", "ATTRACTION").param("ktoSelectedPhotosJson", "[]"))
                .andExpect(status().isBadRequest()).andReturn();
        assertThat(blocked.getModelAndView().getViewName()).isEqualTo("admin/destinations/create");
        assertThat(blocked.getModelAndView().getModel().get("registrationError").toString())
                .contains("Old.jpg: 퍼블릭 도메인");

        var failed = mockMvc.perform(multipart("/admin/destinations")
                        .param("wikidataQid", "Q243")
                        .param("regionId", "31").param("season", "SPRING")
                        .param("type", "ATTRACTION").param("ktoSelectedPhotosJson", "[]"))
                .andExpect(status().isBadGateway()).andReturn();
        assertThat(failed.getModelAndView().getModel().get("registrationError").toString())
                .contains("내려받지 못했습니다");
    }

    @Test
    void concurrentUniqueCollisionAlsoShowsExistingDestination() throws Exception {
        doThrow(new DuplicateKeyException("uq_destinations_source_content"))
                .when(destinationSaveOrchestrationService).registerDestination(any(), any(), any());
        when(destinationService.findWikidataDestinationId("Q243")).thenReturn(42L);

        var result = mockMvc.perform(multipart("/admin/destinations")
                        .param("wikidataQid", "Q243")
                        .param("regionId", "31").param("season", "SPRING")
                        .param("type", "ATTRACTION").param("ktoSelectedPhotosJson", "[]"))
                .andExpect(status().isConflict()).andReturn();

        assertThat(result.getModelAndView().getModel().get("existingWikidataDestinationId"))
                .isEqualTo(42L);
    }

    @Test
    void unexpectedServerFailureIsNotShownAsAnImageFormatProblem() {
        doThrow(new IllegalStateException("db failure"))
                .when(destinationSaveOrchestrationService)
                .registerDestination(any(), any(), any());

        assertThatThrownBy(() -> mockMvc.perform(multipart("/admin/destinations")
                .param("regionId", "31")
                .param("season", "SPRING")
                .param("type", "ATTRACTION")
                .param("ktoSelectedPhotosJson", "[]")))
                .hasRootCauseInstanceOf(IllegalStateException.class);
    }

    private HandlerMethodArgumentResolver principalResolver(CustomUserDetails principal) {
        return new HandlerMethodArgumentResolver() {
            @Override
            public boolean supportsParameter(MethodParameter parameter) {
                return parameter.hasParameterAnnotation(AuthenticationPrincipal.class);
            }

            @Override
            public Object resolveArgument(MethodParameter parameter,
                                          ModelAndViewContainer mavContainer,
                                          NativeWebRequest webRequest,
                                          WebDataBinderFactory binderFactory) {
                return principal;
            }
        };
    }
}
