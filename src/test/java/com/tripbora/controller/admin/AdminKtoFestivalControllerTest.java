package com.tripbora.controller.admin;

import com.tripbora.config.CustomLoginSuccessHandler;
import com.tripbora.config.CustomLogoutSuccessHandler;
import com.tripbora.config.SecurityConfig;
import com.tripbora.dto.kto.KtoFestivalAutofillResponse;
import com.tripbora.dto.kto.KtoFestivalSearchItemResponse;
import com.tripbora.dto.kto.KtoFestivalSearchResponse;
import com.tripbora.dto.kto.KtoFestivalThumbnailCandidate;
import com.tripbora.repository.travelinfo.FestivalInfoMapper;
import com.tripbora.repository.user.UserMapper;
import com.tripbora.service.kto.AdminKtoFestivalSearchService;
import com.tripbora.service.kto.KtoFestivalService;
import com.tripbora.service.kto.KtoTourApiException;
import com.tripbora.service.travelinfo.FestivalInfoService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(AdminKtoFestivalController.class)
@Import({SecurityConfig.class, AdminKtoFestivalSearchService.class, FestivalInfoService.class})
class AdminKtoFestivalControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private KtoFestivalService ktoFestivalService;
    @MockitoBean
    private FestivalInfoMapper festivalInfoMapper;
    @MockitoBean
    private CustomLoginSuccessHandler customLoginSuccessHandler;
    @MockitoBean
    private CustomLogoutSuccessHandler customLogoutSuccessHandler;
    @MockitoBean
    private UserMapper userMapper;

    @BeforeEach
    void noRegisteredFestivalsByDefault() {
        when(festivalInfoMapper.findOccurrencesByContentIds(anyString(), anyList())).thenReturn(List.of());
    }

    @Test
    void adminCanSearchFestivalsForADateRange() throws Exception {
        LocalDate startDate = LocalDate.of(2026, 9, 1);
        LocalDate endDate = LocalDate.of(2026, 9, 30);
        when(ktoFestivalService.search(startDate, endDate, 1, 10)).thenReturn(new KtoFestivalSearchResponse(
                1, 10, 1, List.of(new KtoFestivalSearchItemResponse(
                "12345", "서울 축제", startDate, LocalDate.of(2026, 9, 3),
                "https://images.example.test/main.jpg", "https://images.example.test/thumb.jpg",
                "서울 종로구", "EV", "EV01", "EV010100", "축제"
        ))));

        mockMvc.perform(get("/admin/api/kto/festivals/search")
                        .param("eventStartDate", "2026-09-01")
                        .param("eventEndDate", "2026-09-30")
                        .with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pageNo").value(1))
                .andExpect(jsonPath("$.items[0].contentId").value("12345"))
                .andExpect(jsonPath("$.items[0].eventStartDate").value("2026-09-01"))
                .andExpect(jsonPath("$.items[0].categoryName").value("축제"))
                .andExpect(jsonPath("$.items[0].registrationStatus").value("UNREGISTERED"));

        verify(ktoFestivalService).search(startDate, endDate, 1, 10);
    }

    @Test
    void registrationLookupFailureReturnsAnErrorInsteadOfUnregisteredStatus() throws Exception {
        LocalDate startDate = LocalDate.of(2026, 9, 1);
        when(ktoFestivalService.search(startDate, null, 1, 20)).thenReturn(new KtoFestivalSearchResponse(
                1, 20, 1, List.of(new KtoFestivalSearchItemResponse(
                        "festival-1", "축제", startDate, startDate, null, null, "서울",
                        "EV", "EV01", "EV010100", "축제"))));
        when(festivalInfoMapper.findOccurrencesByContentIds("KTO_TOURAPI", List.of("festival-1")))
                .thenThrow(new DataAccessResourceFailureException("DB unavailable"));

        mockMvc.perform(get("/admin/api/kto/festivals/search")
                        .param("eventStartDate", "2026-09-01")
                        .param("numOfRows", "20")
                        .with(user("admin").roles("ADMIN")))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.message").value("축제 등록 여부를 확인하지 못했습니다. 다시 검색해 주세요."))
                .andExpect(jsonPath("$.items").doesNotExist());
    }

    @Test
    void adminCanRequestTheSecondPageOfTwentyFestivalCandidates() throws Exception {
        LocalDate startDate = LocalDate.of(2026, 9, 1);
        LocalDate endDate = LocalDate.of(2026, 9, 30);
        when(ktoFestivalService.search(startDate, endDate, 2, 20))
                .thenReturn(new KtoFestivalSearchResponse(2, 20, 87, List.of(
                        new KtoFestivalSearchItemResponse(
                                "page-two", "두 번째 페이지 축제", startDate, endDate,
                                null, null, "서울", "EV", "EV01", "EV010100", "축제"))));

        mockMvc.perform(get("/admin/api/kto/festivals/search")
                        .param("eventStartDate", "2026-09-01")
                        .param("eventEndDate", "2026-09-30")
                        .param("pageNo", "2")
                        .param("numOfRows", "20")
                        .with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pageNo").value(2))
                .andExpect(jsonPath("$.numOfRows").value(20))
                .andExpect(jsonPath("$.totalCount").value(87))
                .andExpect(jsonPath("$.items[0].contentId").value("page-two"));

        verify(ktoFestivalService).search(startDate, endDate, 2, 20);
    }

    @Test
    void adminCanSearchFestivalsByKeywordWithoutDates() throws Exception {
        when(ktoFestivalService.searchByKeyword("경복궁", 1, 10)).thenReturn(new KtoFestivalSearchResponse(
                1, 10, 1, List.of(new KtoFestivalSearchItemResponse(
                "keyword-15", "경복궁 야간관람", LocalDate.of(2026, 10, 1), LocalDate.of(2026, 10, 31),
                "https://images.example.test/main.jpg", null, "서울 종로구",
                "EV", "EV01", "EV010100", "축제"
        ))));

        mockMvc.perform(get("/admin/api/kto/festivals/search-by-keyword")
                        .param("keyword", " 경복궁 ")
                        .with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].contentId").value("keyword-15"))
                .andExpect(jsonPath("$.items[0].categoryName").value("축제"));

        verify(ktoFestivalService).searchByKeyword("경복궁", 1, 10);
    }

    @Test
    void adminCanLoadFestivalAutofillDetail() throws Exception {
        when(ktoFestivalService.getDetail("12345")).thenReturn(new KtoFestivalAutofillResponse(
                "12345", "서울 축제", LocalDate.of(2026, 9, 1), LocalDate.of(2026, 9, 3),
                "https://images.example.test/main.jpg", "https://images.example.test/thumb.jpg",
                "서울 종로구", "광화문광장", "축제 소개", "10:00~21:00", "무료",
                "서울시", "02-120", "축제위원회", "02-0000-0000",
                "https://festival.example.test", "https://event.example.test", "02-1111-2222",
                "EV", "EV01", "EV010100", "축제"
        ));

        mockMvc.perform(get("/admin/api/kto/festivals/detail")
                        .param("contentId", " 12345 ")
                        .with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.contentId").value("12345"))
                .andExpect(jsonPath("$.eventPlace").value("광화문광장"))
                .andExpect(jsonPath("$.eventHomepage").value("https://event.example.test"))
                .andExpect(jsonPath("$.categoryName").value("축제"));

        verify(ktoFestivalService).getDetail("12345");
    }

    @Test
    void adminCanLoadSelectableAndDisabledFestivalThumbnailCandidates() throws Exception {
        when(ktoFestivalService.getThumbnailCandidates("12345")).thenReturn(List.of(
                new KtoFestivalThumbnailCandidate(
                        "MAIN", "https://tong.visitkorea.or.kr/cms/resource/35/main.jpg",
                        "서울 축제", "대표사진", "KOGL_TYPE_1", true, null),
                new KtoFestivalThumbnailCandidate(
                        "DETAIL:poster-2", "https://tong.visitkorea.or.kr/cms/resource/35/poster.jpg",
                        "공식 포스터", "추가사진", "KOGL_TYPE_3", true, null),
                new KtoFestivalThumbnailCandidate(
                        "DETAIL:type2", "https://tong.visitkorea.or.kr/cms/resource/35/blocked.jpg",
                        "미지원 이미지", "추가사진", null, false, "지원하지 않는 저작권 유형입니다.")));

        mockMvc.perform(get("/admin/api/kto/festivals/images")
                        .param("contentId", " 12345 ")
                        .with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].selectionKey").value("MAIN"))
                .andExpect(jsonPath("$.items[0].selectable").value(true))
                .andExpect(jsonPath("$.items[1].selectionKey").value("DETAIL:poster-2"))
                .andExpect(jsonPath("$.items[2].selectable").value(false))
                .andExpect(jsonPath("$.items[2].unavailableReason").value("지원하지 않는 저작권 유형입니다."));

        verify(ktoFestivalService).getThumbnailCandidates("12345");
    }

    @Test
    void invalidFestivalSearchAndDetailInputsReturnBadRequestWithoutCallingTheService() throws Exception {
        mockMvc.perform(get("/admin/api/kto/festivals/search")
                        .with(user("admin").roles("ADMIN")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("행사 시작일을 yyyy-MM-dd 형식으로 입력해 주세요."));
        mockMvc.perform(get("/admin/api/kto/festivals/search")
                        .param("eventStartDate", "2026-09-01")
                        .param("eventEndDate", "2026-08-31")
                        .with(user("admin").roles("ADMIN")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("행사 종료일은 시작일보다 빠를 수 없습니다."));
        mockMvc.perform(get("/admin/api/kto/festivals/search")
                        .param("eventStartDate", "2026/09/01")
                        .with(user("admin").roles("ADMIN")))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/admin/api/kto/festivals/search")
                        .param("eventStartDate", "2026-09-01")
                        .param("pageNo", "0")
                        .with(user("admin").roles("ADMIN")))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/admin/api/kto/festivals/detail")
                        .param("contentId", "  ")
                        .with(user("admin").roles("ADMIN")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("축제 정보 식별값이 올바르지 않습니다."));
        mockMvc.perform(get("/admin/api/kto/festivals/images")
                        .param("contentId", "  ")
                        .with(user("admin").roles("ADMIN")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("축제 정보 식별값이 올바르지 않습니다."));
        mockMvc.perform(get("/admin/api/kto/festivals/search-by-keyword")
                        .param("keyword", "  ")
                        .with(user("admin").roles("ADMIN")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("축제·행사명을 입력해 주세요."));

        verify(ktoFestivalService, never()).search(
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyInt());
        verify(ktoFestivalService, never()).getDetail(org.mockito.ArgumentMatchers.any());
        verify(ktoFestivalService, never()).getThumbnailCandidates(org.mockito.ArgumentMatchers.any());
        verify(ktoFestivalService, never()).searchByKeyword(
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyInt(),
                org.mockito.ArgumentMatchers.anyInt());
    }

    @Test
    void festivalServiceFailuresUseExistingSafeStatusContract() throws Exception {
        when(ktoFestivalService.search(LocalDate.of(2026, 9, 1), null, 1, 10))
                .thenThrow(KtoTourApiException.missingApiKey());
        String configurationBody = mockMvc.perform(get("/admin/api/kto/festivals/search")
                        .param("eventStartDate", "2026-09-01")
                        .with(user("admin").roles("ADMIN")))
                .andExpect(status().isServiceUnavailable())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.message").value("TourAPI 인증키가 설정되지 않았습니다."))
                .andReturn().getResponse().getContentAsString();

        when(ktoFestivalService.getDetail("12345")).thenThrow(KtoTourApiException.upstreamFailure());
        String upstreamBody = mockMvc.perform(get("/admin/api/kto/festivals/detail")
                        .param("contentId", "12345")
                        .with(user("admin").roles("ADMIN")))
                .andExpect(status().isBadGateway())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.message").value("관광정보를 불러오지 못했습니다."))
                .andReturn().getResponse().getContentAsString();

        when(ktoFestivalService.getThumbnailCandidates("12345"))
                .thenThrow(KtoTourApiException.upstreamFailure());
        String imageBody = mockMvc.perform(get("/admin/api/kto/festivals/images")
                        .param("contentId", "12345")
                        .with(user("admin").roles("ADMIN")))
                .andExpect(status().isBadGateway())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.message").value("관광정보를 불러오지 못했습니다."))
                .andReturn().getResponse().getContentAsString();

        assertThat(configurationBody).doesNotContain("org.springframework", "com.tripbora", "stackTrace");
        assertThat(upstreamBody).doesNotContain("org.springframework", "com.tripbora", "stackTrace");
        assertThat(imageBody).doesNotContain("org.springframework", "com.tripbora", "stackTrace");
    }

    @Test
    void keywordSearchUsesExistingSafeServiceFailureStatusContract() throws Exception {
        when(ktoFestivalService.searchByKeyword("경복궁", 1, 10))
                .thenThrow(KtoTourApiException.upstreamFailure());

        mockMvc.perform(get("/admin/api/kto/festivals/search-by-keyword")
                        .param("keyword", "경복궁")
                        .with(user("admin").roles("ADMIN")))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.message").value("관광정보를 불러오지 못했습니다."));

        doThrow(KtoTourApiException.missingApiKey())
                .when(ktoFestivalService).searchByKeyword("경복궁", 1, 10);
        mockMvc.perform(get("/admin/api/kto/festivals/search-by-keyword")
                        .param("keyword", "경복궁")
                        .with(user("admin").roles("ADMIN")))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.message").value("TourAPI 인증키가 설정되지 않았습니다."));
    }

    @Test
    void nonAdminsCannotUseFestivalEndpoints() throws Exception {
        mockMvc.perform(get("/admin/api/kto/festivals/search")
                        .param("eventStartDate", "2026-09-01")
                        .with(user("member").roles("USER")))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/admin/api/kto/festivals/detail")
                        .param("contentId", "12345")
                        .with(user("member").roles("USER")))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/admin/api/kto/festivals/images")
                        .param("contentId", "12345")
                        .with(user("member").roles("USER")))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/admin/api/kto/festivals/search-by-keyword")
                        .param("keyword", "경복궁")
                        .with(user("member").roles("USER")))
                .andExpect(status().isForbidden());

        verify(ktoFestivalService, never()).search(
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyInt());
        verify(ktoFestivalService, never()).getDetail(org.mockito.ArgumentMatchers.any());
        verify(ktoFestivalService, never()).getThumbnailCandidates(org.mockito.ArgumentMatchers.any());
        verify(ktoFestivalService, never()).searchByKeyword(
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyInt(),
                org.mockito.ArgumentMatchers.anyInt());
    }
}
