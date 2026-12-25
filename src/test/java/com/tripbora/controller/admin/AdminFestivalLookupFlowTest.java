package com.tripbora.controller.admin;

import com.tripbora.dto.FestivalCreateForm;
import com.tripbora.dto.FestivalEditForm;
import com.tripbora.dto.TravelInfoForm;
import com.tripbora.dto.kto.KtoFestivalAutofillResponse;
import com.tripbora.dto.kto.KtoFestivalSearchItemResponse;
import com.tripbora.dto.kto.KtoFestivalSearchResponse;
import com.tripbora.dto.kto.KtoFestivalThumbnailCandidate;
import com.tripbora.model.FestivalInfo;
import com.tripbora.model.InfoCategory;
import com.tripbora.model.TravelInfo;
import com.tripbora.model.TravelInfoContentFormat;
import com.tripbora.model.TravelInfoContentType;
import com.tripbora.model.TravelInfoScope;
import com.tripbora.model.User;
import com.tripbora.model.UserRole;
import com.tripbora.security.CustomUserDetails;
import com.tripbora.service.kto.AdminKtoFestivalSearchService;
import com.tripbora.service.kto.KtoFestivalBulkJobService;
import com.tripbora.service.kto.KtoFestivalBulkPreparationService;
import com.tripbora.service.kto.KtoFestivalService;
import com.tripbora.service.kto.KtoForeignTourService;
import com.tripbora.service.travelinfo.FestivalAdminService;
import com.tripbora.service.travelinfo.FestivalRegistrationService;
import com.tripbora.service.travelinfo.FestivalValidationException;
import com.tripbora.service.travelinfo.TravelInfoService;
import com.tripbora.service.travelinfo.TravelInfoValidationException;
import com.tripbora.service.user.PurgeSqlRecorder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mybatis.spring.MyBatisSystemException;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.CannotCreateTransactionException;

import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 축제·여행정보 기능이 분류와 등록된 개최분을 조회하는 다섯 경로를 DB와 외부 연결 없이 고정한다.
 *
 * <p>실제 서비스와 트랜잭션 프록시를 조립하고 관광공사 응답만 대역으로, Mapper만 {@link PurgeSqlRecorder}로
 * 대신한다. 어느 서비스가 조회를 소유하는지는 기대값에 넣지 않으므로 책임을 옮겨도 기대값은 그대로여야 한다.
 * 인증·CSRF는 각 Controller의 기존 테스트가 확인한다.
 */
class AdminFestivalLookupFlowTest {
    private static final Long ADMIN = 7L;
    private static final long INFO_ID = 10L;
    private static final long FESTIVAL_CATEGORY = 8L;
    private static final long GENERAL_CATEGORY = 3L;
    private static final long MISSING_CATEGORY = 999L;
    private static final String CATEGORY = "SELECT info_categories";
    private static final String OCCURRENCE = "SELECT festival_info";
    private static final String BULK_PREVIEW = "/admin/api/kto/festivals/bulk/preview";

    @TempDir Path uploads;

    /** 트랜잭션과 SQL을 일어난 순서대로 남긴다. */
    private final List<String> log = new ArrayList<>() {
        @Override public boolean add(String event) {
            // 연결이 끊기면 트랜잭션 시작은 DataAccessException이 아닌 예외로 실패한다.
            if (event.equals("begin") && connectionDown) throw new CannotCreateTransactionException("synthetic failure");
            return super.add(event);
        }
    };
    private final List<List<Object>> lookups = new ArrayList<>();
    private final KtoFestivalService kto = mock(KtoFestivalService.class);
    private final RuntimeException failure = new MyBatisSystemException(new IllegalStateException("synthetic failure"));
    private String failAt = "";
    private boolean connectionDown;
    private int registeredCount;
    private TravelInfo stored;
    private AnnotationConfigApplicationContext context;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        context = new PurgeSqlRecorder(log, this::execute).context(
                Map.of("custom.upload-path", uploads.toString()), TravelInfoService.class, FestivalAdminService.class);
        context.registerBean(KtoFestivalService.class, () -> kto);
        context.registerBean(KtoForeignTourService.class, () -> mock(KtoForeignTourService.class));
        for (Class<?> type : List.of(FestivalRegistrationService.class, KtoFestivalBulkPreparationService.class,
                AdminKtoFestivalSearchService.class)) {
            context.registerBean(type);
        }
        mvc = MockMvcBuilders.standaloneSetup(
                        new AdminKtoFestivalController(kto, context.getBean(AdminKtoFestivalSearchService.class)),
                        new AdminKtoFestivalBulkController(context.getBean(KtoFestivalBulkPreparationService.class),
                                mock(KtoFestivalBulkJobService.class)))
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver()).build();
        var user = new User();
        user.setId(ADMIN);
        user.setUserRole(UserRole.ADMIN);
        SecurityContextHolder.getContext().setAuthentication(
                new TestingAuthenticationToken(new CustomUserDetails(user), null, "ROLE_ADMIN"));

        var found = new KtoFestivalSearchResponse(1, 10, 3, List.of(item("1", 2026), item("2", 2026), item("1", 2027)));
        when(kto.search(any(), any(), anyInt(), anyInt())).thenReturn(found);
        when(kto.searchByKeyword(anyString(), anyInt(), anyInt())).thenReturn(found);
        when(kto.getDetail("123")).thenReturn(new KtoFestivalAutofillResponse("123", "서울 축제",
                LocalDate.of(2026, 10, 1), LocalDate.of(2026, 10, 3), null, null, "서울 주소", "행사장", "소개", null, null,
                null, null, null, null, null, null, null, "EV", "EV01", "EV010100", "축제"));
        when(kto.getThumbnailCandidates("123")).thenReturn(List.of(new KtoFestivalThumbnailCandidate(
                "MAIN", "https://example.test/main.jpg", "대표", "대표사진", "KOGL_TYPE_1", true, null)));
        when(kto.getCoordinates("123")).thenReturn(Optional.empty());

        stored = new TravelInfo();
        stored.setId(INFO_ID);
        stored.setTitle("저장된 글");
        stored.setContent("<p>본문</p>");
        stored.setContentFormat(TravelInfoContentFormat.QUILL);
        stored.setContentType(TravelInfoContentType.FESTIVAL);
        stored.setCategoryId(FESTIVAL_CATEGORY);
        log.clear();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        if (context != null) context.close();
    }

    @ParameterizedTest
    @EnumSource(Search.class)
    void aSearchReadsRegisteredOccurrencesOnceWithoutATransaction(Search search) throws Exception {
        mvc.perform(get(search.url)).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].registrationStatus").value("REGISTERED"))
                .andExpect(jsonPath("$.items[0].registeredFestivalId").value(501))
                .andExpect(jsonPath("$.items[1].registrationStatus").value("UNREGISTERED"))
                // 같은 축제라도 개최연도가 다르면 등록하지 않은 개최분이다.
                .andExpect(jsonPath("$.items[2].registrationStatus").value("UNREGISTERED"));

        assertThat(log).containsExactly(OCCURRENCE);
        assertThat(lookups).containsExactly(List.of("KTO_TOURAPI", List.of("1", "2")));
    }

    @ParameterizedTest
    @EnumSource(Search.class)
    void aSearchAnswers503WhenTheDatabaseIsUnavailable(Search search) throws Exception {
        connectionDown = true;
        failAt = "findOccurrencesByContentIds";

        mvc.perform(get(search.url)).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.message").value("축제 등록 여부를 확인하지 못했습니다. 다시 검색해 주세요."));
        assertThat(log).containsExactly(OCCURRENCE);
    }

    @Test
    void aBulkPreviewReadsCategoriesAndOccurrencesWithoutATransaction() throws Exception {
        preview().andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("READY"))
                .andExpect(jsonPath("$.errors").isEmpty());

        // 분류 이름 찾기와 등록 여부 확인 뒤, 번역을 채우기 전과 후에 단건 검증을 한 번씩 한다.
        assertThat(log).containsExactly(CATEGORY, OCCURRENCE, CATEGORY, OCCURRENCE, CATEGORY, OCCURRENCE);
        assertThat(lookups).containsExactly(List.of(), List.of("KTO_TOURAPI", "123", 2026),
                List.of(FESTIVAL_CATEGORY), List.of("KTO_TOURAPI", "123", 2026),
                List.of(FESTIVAL_CATEGORY), List.of("KTO_TOURAPI", "123", 2026));
    }

    @Test
    void aBulkPreviewOfARegisteredOccurrenceStopsAtTheFirstCheck() throws Exception {
        registeredCount = 1;

        preview().andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DUPLICATE"))
                .andExpect(jsonPath("$.token").isEmpty())
                .andExpect(jsonPath("$.errors[0]").value("이미 등록된 해당 연도의 TourAPI 축제·행사입니다."));
        assertThat(log).containsExactly(CATEGORY, OCCURRENCE);
    }

    @ParameterizedTest
    @ValueSource(strings = {"findAll", "countOccurrence", "findById"})
    void aBulkPreviewAnswers503WhicheverLookupFails(String lookup) throws Exception {
        connectionDown = true;
        failAt = lookup;

        preview().andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.message").value("등록 여부를 확인하지 못했습니다. 잠시 후 다시 확인해 주세요."));
        assertThat(log).doesNotContain("begin");
    }

    @Test
    void aFestivalIsSavedInTheSameTransactionThatReadItsCategory() {
        Long id = context.getBean(FestivalRegistrationService.class).create(createForm(FESTIVAL_CATEGORY), ADMIN).festivalId();

        assertThat(id).isEqualTo(INFO_ID);
        assertThat(log).startsWith("begin", CATEGORY, "INSERT travel_info").endsWith("commit")
                .filteredOn(CATEGORY::equals).hasSize(1);
        assertThat(log).filteredOn("begin"::equals).hasSize(1);
    }

    /** 없는 분류는 조회 서비스의 404가 아니라 각 기능의 입력 오류다. */
    @ParameterizedTest
    @EnumSource(Save.class)
    void aMissingCategoryIsAnInputErrorOfTheFeature(Save save) {
        var thrown = catchThrowable(() -> save.run(this, MISSING_CATEGORY));

        assertRejected(save, thrown, save == Save.TRAVEL_INFO
                ? "존재하지 않는 정보 카테고리입니다." : "축제·행사 분류만 선택할 수 있습니다.");
    }

    @ParameterizedTest
    @EnumSource(Save.class)
    void aCategoryOfAnotherTypeIsAnInputErrorOfTheFeature(Save save) {
        var thrown = catchThrowable(() -> save.run(this,
                save == Save.TRAVEL_INFO ? FESTIVAL_CATEGORY : GENERAL_CATEGORY));

        assertRejected(save, thrown, save == Save.TRAVEL_INFO
                ? "선택한 정보 카테고리의 유형이 여행정보 유형과 일치하지 않습니다." : "축제·행사 분류만 선택할 수 있습니다.");
    }

    @ParameterizedTest
    @EnumSource(Save.class)
    void aFailedCategoryLookupKeepsItsExceptionAndRollsBack(Save save) {
        failAt = "findById";

        assertThatThrownBy(() -> save.run(this, FESTIVAL_CATEGORY)).isSameAs(failure);
        assertThat(log).containsExactlyElementsOf(save.rejected);
    }

    /** 분류를 찾지 못해도 참여한 읽기 트랜잭션을 되돌리지 않고 이름만 비운다. */
    @Test
    void theAdminDetailIsShownWithoutANameWhenItsCategoryIsMissing() {
        var service = context.getBean(TravelInfoService.class);
        assertThat(service.getAdminDetail(INFO_ID).getCategoryName()).isEqualTo("축제");

        log.clear();
        stored.setCategoryId(MISSING_CATEGORY);
        assertThat(service.getAdminDetail(INFO_ID).getCategoryName()).isNull();
        assertThat(log).containsExactly("begin", "SELECT travel_info", CATEGORY, "SELECT info_periods", "commit");
    }

    enum Search {
        DATE("/admin/api/kto/festivals/search?eventStartDate=2026-09-01"),
        KEYWORD("/admin/api/kto/festivals/search-by-keyword?keyword=festival");

        final String url;

        Search(String url) { this.url = url; }
    }

    enum Save {
        FESTIVAL_CREATE("begin", CATEGORY, "rollback") {
            @Override void run(AdminFestivalLookupFlowTest test, long categoryId) {
                test.context.getBean(FestivalRegistrationService.class).create(createForm(categoryId), ADMIN);
            }
        },
        FESTIVAL_UPDATE("begin", "SELECT travel_info", CATEGORY, "rollback") {
            @Override void run(AdminFestivalLookupFlowTest test, long categoryId) {
                var form = new FestivalEditForm();
                form.setTitle("축제");
                form.setContent("<p>소개</p>");
                form.setScope(TravelInfoScope.DOMESTIC);
                form.setCategoryId(categoryId);
                form.setStartDate(LocalDate.of(2026, 10, 1));
                form.setEndDate(LocalDate.of(2026, 10, 2));
                test.context.getBean(FestivalAdminService.class).update(INFO_ID, form);
            }
        },
        TRAVEL_INFO("begin", CATEGORY, "rollback") {
            @Override void run(AdminFestivalLookupFlowTest test, long categoryId) {
                var form = new TravelInfoForm();
                form.setTitle("여행정보");
                form.setContent("<p>본문</p>");
                form.setScope(TravelInfoScope.DOMESTIC);
                form.setContentType(TravelInfoContentType.GENERAL);
                form.setCategoryId(categoryId);
                test.context.getBean(TravelInfoService.class).create(form, ADMIN);
            }
        };

        final List<String> rejected;

        Save(String... rejected) { this.rejected = List.of(rejected); }

        abstract void run(AdminFestivalLookupFlowTest test, long categoryId);
    }

    private void assertRejected(Save save, Throwable thrown, String message) {
        assertThat(thrown).hasMessage(message);
        if (save == Save.TRAVEL_INFO) {
            assertThat(thrown).isInstanceOfSatisfying(TravelInfoValidationException.class,
                    exception -> assertThat(exception.getField()).isEqualTo("categoryId"));
        } else {
            assertThat(thrown).isInstanceOfSatisfying(FestivalValidationException.class, exception -> {
                assertThat(exception.getField()).isEqualTo("categoryId");
                assertThat(exception.reason()).isEqualTo(FestivalValidationException.Reason.INPUT);
            });
        }
        assertThat(log).containsExactlyElementsOf(save.rejected);
    }

    private ResultActions preview() throws Exception {
        return mvc.perform(post(BULK_PREVIEW).contentType(MediaType.APPLICATION_JSON)
                .content("{\"contentId\":\"123\",\"eventYear\":2026,\"posterSelection\":\"MAIN\"}"));
    }

    private Object execute(String method, String statement, Object[] arguments) {
        log.add(statement);
        if (statement.equals(CATEGORY) || statement.equals(OCCURRENCE)) {
            lookups.add(arguments == null ? List.of() : Arrays.asList(arguments));
        }
        boolean category = statement.equals(CATEGORY);
        // 여행정보에도 같은 이름의 조회가 있으므로 분류 조회일 때만 실패시킨다.
        if (method.equals(failAt) && (category || !method.equals("findById"))) throw failure;
        if (category) {
            return method.equals("findAll")
                    ? List.of(category(GENERAL_CATEGORY), category(FESTIVAL_CATEGORY))
                    : category((Long) arguments[0]);
        }
        return switch (method) {
            case "findById", "findByIdForUpdate" -> stored;
            case "countOccurrence" -> registeredCount;
            case "findOccurrencesByContentIds" -> List.of(occurrence());
            case "insertTravelInfo" -> {
                ((TravelInfo) arguments[0]).setId(INFO_ID);
                yield 1;
            }
            default -> statement.startsWith("SELECT ") ? List.of() : 1;
        };
    }

    /** 이름은 같고 유형만 다른 분류를 함께 두어, 축제 유형의 분류를 고르는지 본다. */
    private static InfoCategory category(long id) {
        if (id == MISSING_CATEGORY) return null;
        var category = new InfoCategory();
        category.setId(id);
        category.setName("축제");
        category.setContentType(id == FESTIVAL_CATEGORY ? TravelInfoContentType.FESTIVAL : TravelInfoContentType.GENERAL);
        return category;
    }

    private static FestivalInfo occurrence() {
        var info = new FestivalInfo();
        info.setInfoId(501L);
        info.setExternalContentId("1");
        info.setEventYear(2026);
        return info;
    }

    private static KtoFestivalSearchItemResponse item(String contentId, int year) {
        return new KtoFestivalSearchItemResponse(contentId, "축제 " + contentId, LocalDate.of(year, 10, 1),
                LocalDate.of(year, 10, 2), null, null, "서울", "EV", "EV01", "EV010100", "축제");
    }

    private static FestivalCreateForm createForm(long categoryId) {
        var form = new FestivalCreateForm();
        form.setTitle("축제");
        form.setContent("<p>소개</p>");
        form.setScope(TravelInfoScope.DOMESTIC);
        form.setCategoryId(categoryId);
        form.setStartDate(LocalDate.of(2026, 10, 1));
        form.setEndDate(LocalDate.of(2026, 10, 2));
        return form;
    }
}
