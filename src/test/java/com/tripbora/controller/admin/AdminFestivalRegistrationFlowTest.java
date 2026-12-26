package com.tripbora.controller.admin;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.tripbora.model.FestivalInfo;
import com.tripbora.model.InfoCategory;
import com.tripbora.model.InfoImage;
import com.tripbora.model.TravelInfo;
import com.tripbora.model.TravelInfoContentType;
import com.tripbora.model.User;
import com.tripbora.model.UserRole;
import com.tripbora.security.CustomUserDetails;
import com.tripbora.service.kto.KtoFestivalImageDownloadService;
import com.tripbora.service.kto.KtoFestivalService;
import com.tripbora.service.kto.KtoForeignTourService;
import com.tripbora.service.kto.LocalPhotoDownloads;
import com.tripbora.service.travelinfo.TravelInfoService;
import com.tripbora.service.user.PurgeSqlRecorder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriComponentsBuilder;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.lang.reflect.Constructor;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 관리자가 축제를 등록하는 세 경로(화면, REST 가져오기, 일괄등록)를 DB와 외부 연결 없이 고정한다.
 *
 * <p>실제 Controller·서비스·트랜잭션 프록시를 조립하고 관광공사와 원본 서버만 로컬 HTTP 서버로,
 * Mapper만 {@link PurgeSqlRecorder}로 대신한다. 어느 서비스가 준비와 저장을 맡는지는 기대값에 넣지 않는다.
 * 인증·CSRF는 각 Controller의 기존 테스트가 확인한다.
 */
class AdminFestivalRegistrationFlowTest {
    private static final Long ADMIN = 7L;
    private static final long FESTIVAL_CATEGORY = 8L;
    private static final long GENERAL_CATEGORY = 3L;
    private static final String HOST = "https://tong.visitkorea.or.kr";
    private static final String CATEGORY = "SELECT info_categories";
    private static final String OCCURRENCE = "SELECT festival_info";
    private static final String LICENSE_WARNING = "TourAPI 대표이미지의 저작권 유형을 확인할 수 없어 이미지는 저장하지 않았습니다.";
    private static final String EXTRA_WARNING = "일부 TourAPI 추가이미지는 저작권을 확인할 수 없거나 다운로드하지 못해 건너뛰었습니다.";
    private static final String THUMBNAIL_WARNING = "선택한 목록 썸네일 이미지를 저장하지 못해 대표이미지를 사용합니다.";
    /** 이 요청과 관계없는 기존 파일. 어떤 실패에서도 남아야 한다. */
    private static final String EXISTING_FILE = "99999999-9999-4999-8999-999999999999.jpg";
    private static final Set<String> TRANSACTION = Set.of("begin", "commit", "rollback");

    @TempDir Path uploads;

    /** 외부 요청, 트랜잭션, SQL을 일어난 순서대로 남긴다. 일괄등록은 다른 스레드에서 실행된다. */
    private final List<String> log = Collections.synchronizedList(new ArrayList<>() {
        @Override public boolean add(String event) {
            if (event.equals("begin") && beginFails) throw new CannotCreateTransactionException("synthetic failure");
            if (event.equals(failAt) && failingItem.equals(currentItem)) throw failure;
            if (event.equals("begin")) uncommitted.clear();
            if (event.equals("commit")) saved.addAll(uncommitted);
            return super.add(event);
        }
    });
    private final Set<String> uncommitted = new HashSet<>();
    /** 커밋까지 끝난 축제의 contentId. 롤백한 축제는 다음 확인에서 보이지 않는다. */
    private final Set<String> saved = new HashSet<>();
    private final List<InfoImage> images = new ArrayList<>();
    private final List<TravelInfo> articles = new ArrayList<>();
    private final RuntimeException broken = new DataAccessResourceFailureException("synthetic failure");
    private volatile String currentItem = "";
    private volatile String failingItem = "1";
    private volatile String failAt = "";
    private volatile RuntimeException failure = broken;
    private volatile boolean beginFails;
    private volatile boolean tourApiDown;
    private volatile String mainLicense = "Type1";
    private volatile List<String> extras = List.of(extra("extra", "s1", "야간 공연", "Type3"));
    private byte[] photo;
    private HttpServer server;
    private AnnotationConfigApplicationContext context;
    private MockMvc mvc;
    private final ObjectMapper json = Jackson2ObjectMapperBuilder.json().build();

    @BeforeEach
    void setUp() throws Exception {
        photo = jpeg();
        Files.createDirectories(uploads.resolve("travel-info/festivals"));
        Files.write(uploads.resolve("travel-info/festivals").resolve(EXISTING_FILE), photo);
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", this::answer);
        server.start();
        String local = "http://127.0.0.1:" + server.getAddress().getPort();

        context = new PurgeSqlRecorder(log, this::execute).context(
                Map.of("custom.upload-path", uploads.toString()), TravelInfoService.class);
        context.registerBean(ObjectMapper.class, () -> json);
        context.registerBean(KtoFestivalService.class,
                () -> new KtoFestivalService(RestClient.builder(), json, "sample-key", local + "/KorService2"));
        context.registerBean(KtoFestivalImageDownloadService.class,
                () -> LocalPhotoDownloads.festivals(uploads, local, uri -> log.add("GET " + uri.getPath())));
        context.registerBean(KtoForeignTourService.class, () -> mock(KtoForeignTourService.class));
        register(AdminTravelInfoInput.class);
        register(AdminFestivalController.class);
        register(AdminKtoFestivalBulkController.class);
        mvc = MockMvcBuilders.standaloneSetup(context.getBean(AdminFestivalController.class),
                        context.getBean(AdminKtoFestivalBulkController.class), withUnusedMocks(AdminExternalImportController.class))
                .setControllerAdvice(new AdminExternalImportErrors())
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver()).build();

        var user = new User();
        user.setId(ADMIN);
        user.setUserRole(UserRole.ADMIN);
        SecurityContextHolder.getContext().setAuthentication(
                new TestingAuthenticationToken(new CustomUserDetails(user), null, "ROLE_ADMIN"));
        log.clear();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        if (context != null) context.close();
        if (server != null) server.stop(0);
    }

    @Test
    void theFormSavesTheArticleTranslationsPeriodDetailsAndPhotosInOneTransaction() throws Exception {
        form("1", "ktoThumbnailImageSelection", "DETAIL:s1", "translations[1].languageCode", "en",
                "translations[1].title", "Festival", "festivalInfoTranslations[1].languageCode", "en",
                "festivalInfoTranslations[1].eventPlace", "Plaza")
                .andExpect(redirectedUrl("/admin/festivals"))
                .andExpect(flash().attribute("festivalMessage", "축제·행사가 등록되었습니다."))
                .andExpect(flash().attributeCount(1));

        assertThat(work()).containsExactly(CATEGORY, OCCURRENCE, "TourAPI detailCommon2 1", "TourAPI detailImage2 1",
                "GET /cms/resource/1/main.jpg", "GET /cms/resource/1/extra.jpg", "INSERT travel_info",
                "SELECT travel_info_translations", "INSERT travel_info_translations", "INSERT travel_info_translations",
                "INSERT info_periods", "INSERT festival_info", "SELECT festival_info_translations",
                "INSERT festival_info_translations", "INSERT festival_info_translations",
                "INSERT info_images", "INSERT info_images");
        assertThat(transactions()).containsExactly("begin", "commit");
        assertThat(log).endsWith("commit");
        assertThat(log.indexOf("begin")).isLessThan(log.indexOf("INSERT travel_info"));
        assertThat(articles).extracting(TravelInfo::getTitle, TravelInfo::getUserId, TravelInfo::getCategoryId)
                .containsExactly(tuple("축제 1", ADMIN, FESTIVAL_CATEGORY));
        assertThat(images).extracting(InfoImage::getInfoId, InfoImage::getSourceType, InfoImage::getSourceName,
                        InfoImage::getExternalContentId, InfoImage::getSourceTitle, InfoImage::getSourceImageUrl,
                        InfoImage::getLicenseType, InfoImage::getIsMain, InfoImage::getIsThumbnail, InfoImage::getOrderIndex)
                .containsExactly(
                        tuple(101L, "KTO_TOURAPI", "한국관광공사", "1", "원본 1", HOST + "/cms/resource/1/main.jpg",
                                "KOGL_TYPE_1", true, false, 1),
                        tuple(101L, "KTO_TOURAPI", "한국관광공사", "1", "야간 공연", HOST + "/cms/resource/1/extra.jpg",
                                "KOGL_TYPE_3", false, true, 2));
        assertThat(images).allSatisfy(image -> assertThat(image.getLicenseCheckedAt()).isNotNull());
        assertThat(newFiles()).containsExactlyInAnyOrderElementsOf(images.stream()
                .map(image -> image.getImageUrl().substring("/uploads/travel-info/festivals/".length())).toList());
    }

    @Test
    void photosThatCannotBeUsedAreSkippedWithTheSameWarningInTheFormAndTheApi() throws Exception {
        mainLicense = "Type2";
        extras = List.of(extra("missing", "s1", "없는 사진", "Type1"), extra("extra", "s2", "", "Type3"));
        String warning = LICENSE_WARNING + " " + EXTRA_WARNING + " " + THUMBNAIL_WARNING;

        form("1", "ktoThumbnailImageSelection", "DETAIL:s1").andExpect(redirectedUrl("/admin/festivals"))
                .andExpect(flash().attribute("festivalImageWarning", warning));
        rest("2", "DETAIL:s1").andExpect(status().isCreated()).andExpect(jsonPath("$.imageWarning").value(warning));

        // 이름이 없는 추가 사진은 대표 이름을 쓰고, 대표 사진이 없어도 추가 사진의 순서는 2부터다.
        assertThat(images).extracting(InfoImage::getSourceTitle, InfoImage::getIsMain, InfoImage::getIsThumbnail,
                InfoImage::getOrderIndex).containsExactly(tuple("원본 1", false, false, 2), tuple("원본 2", false, false, 2));
        assertThat(newFiles()).hasSize(2);
    }

    @Test
    void refusedRegistrationsKeepTheirResponseAndSaveNothing() throws Exception {
        saved.add("1");
        rest("1", null).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("DUPLICATE_FESTIVAL"))
                .andExpect(jsonPath("$.field").value("ktoFestivalContentId"));
        form("1").andExpect(status().isOk()).andExpect(model().attributeHasFieldErrors("festivalForm", "ktoFestivalContentId"));
        assertThat(work()).noneMatch(event -> event.startsWith("TourAPI"));

        rest("2", "DETAIL:other").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.field").value("ktoThumbnailImageSelection"));
        form("2", "ktoThumbnailImageSelection", "DETAIL:other").andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("festivalForm", "ktoThumbnailImageSelection"));
        form("2", "categoryId", String.valueOf(GENERAL_CATEGORY)).andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("festivalForm", "categoryId"));
        form("", "ktoThumbnailImageSelection", "MAIN").andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("festivalForm", "ktoThumbnailImageSelection"));

        tourApiDown = true;
        rest("2", null).andExpect(status().isBadGateway()).andExpect(jsonPath("$.code").value("UPSTREAM_ERROR"));
        form("2").andExpect(status().isOk()).andExpect(model().attributeHasFieldErrors("festivalForm", "ktoFestivalContentId"));

        assertThat(log).noneMatch(event -> event.startsWith("INSERT") || event.startsWith("GET"));
        assertThat(newFiles()).isEmpty();
    }

    /** 저장의 어느 단계에서 실패해도 전체가 되돌아가고 이번에 받은 파일만 사라진다. */
    @ParameterizedTest
    @ValueSource(strings = {"INSERT travel_info", "INSERT travel_info_translations", "INSERT info_periods",
            "INSERT festival_info", "INSERT festival_info_translations", "INSERT info_images", "commit"})
    void aFailedSaveIsRolledBackWithItsFilesAndTheSameRequestCanBeSentAgain(String event) throws Exception {
        failAt = event;

        rest("1", "MAIN").andExpect(status().isInternalServerError()).andExpect(jsonPath("$.code").value("INTERNAL_ERROR"));
        assertThat(transactions()).containsExactly("begin", "rollback");
        assertThat(newFiles()).isEmpty();
        assertThatThrownBy(() -> form("1")).hasRootCause(broken);
        assertThat(newFiles()).isEmpty();
        assertThat(saved).isEmpty();

        failAt = "";
        rest("1", "MAIN").andExpect(status().isCreated()).andExpect(jsonPath("$.imageWarning").isEmpty());
        assertThat(saved).containsExactly("1");
        assertThat(newFiles()).hasSize(2);
    }

    @Test
    void anOccurrenceSavedMeanwhileIsRefusedAsADuplicateByTheUniqueKey() throws Exception {
        failAt = "INSERT festival_info";
        failure = new DuplicateKeyException("uq_festival_info_source_content_year");

        rest("1", null).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("DUPLICATE_FESTIVAL"));
        form("1").andExpect(status().isOk()).andExpect(model().attributeHasFieldErrors("festivalForm", "ktoFestivalContentId"));

        // 마지막 한 쌍은 거절한 화면을 다시 그리며 분류 목록을 읽는 조회 트랜잭션이다.
        assertThat(transactions()).containsExactly("begin", "rollback", "begin", "rollback", "begin", "commit");
        assertThat(newFiles()).isEmpty();
    }

    @Test
    void aBulkJobSavesEachItemInItsOwnTransactionAndContinuesAfterAFailure() throws Exception {
        failAt = "INSERT info_images";
        failingItem = "2";
        var request = bulkRequest("DETAIL:s1", "1", "2", "3");

        JsonNode job = bulk(request);
        assertThat(job.get("items")).extracting(item -> item.get("status").asText(), item -> item.get("message").asText())
                .containsExactly(tuple("SUCCESS", "등록 완료"),
                        tuple("FAILED", "등록 결과를 확인하지 못했습니다. 관리자 목록에서 확인 후 다시 진행해 주세요."),
                        tuple("SUCCESS", "등록 완료"));
        assertThat(transactions()).containsExactly("begin", "commit", "begin", "rollback", "begin", "commit");
        assertThat(saved).containsExactlyInAnyOrder("1", "3");
        assertThat(newFiles()).hasSize(4);

        failAt = "";
        assertThat(bulk(Map.of("requestId", UUID.randomUUID(), "previewTokens", request.get("previewTokens"))).get("items"))
                .extracting(item -> item.get("status").asText()).containsExactly("DUPLICATE", "SUCCESS", "DUPLICATE");
        assertThat(newFiles()).hasSize(6);
    }

    /** 일괄등록은 고른 포스터가 없으면 경고로 넘기지 않고, 이미 받은 대표 사진도 지운다. */
    @Test
    void aBulkItemWithoutItsChosenPosterIsRefusedBeforeSaving() throws Exception {
        extras = List.of(extra("missing", "s1", "포스터", "Type1"));

        assertThat(bulk(bulkRequest("DETAIL:s1", "1")).get("items"))
                .extracting(item -> item.get("status").asText(), item -> item.get("message").asText())
                .containsExactly(tuple("FAILED", "선택한 목록 썸네일 이미지를 다시 확인해 주세요."));

        assertThat(log).contains("GET /cms/resource/1/main.jpg").noneMatch(event -> event.startsWith("INSERT"));
        assertThat(newFiles()).isEmpty();
    }

    @Test
    void aFestivalWrittenByHandNeverCallsTheProviderAndIsCheckedInsideItsTransaction() throws Exception {
        form("").andExpect(redirectedUrl("/admin/festivals")).andExpect(flash().attributeCount(1));

        assertThat(log).startsWith("begin", CATEGORY, "INSERT travel_info").endsWith("commit")
                .noneMatch(event -> event.startsWith("TourAPI") || event.startsWith("GET"));
        assertThat(transactions()).containsExactly("begin", "commit");
        assertThat(images).isEmpty();
    }

    /** 외부 응답을 기다리는 동안 DB 커넥션을 잡지 않으려면 저장할 때만 트랜잭션이 있어야 한다. */
    @ParameterizedTest
    @CsvSource({"FORM", "REST", "BULK"})
    void everyProviderRequestFinishesBeforeTheTransactionStarts(String entry) throws Exception {
        switch (entry) {
            case "FORM" -> form("1", "ktoThumbnailImageSelection", "MAIN").andExpect(redirectedUrl("/admin/festivals"));
            case "REST" -> rest("1", "MAIN").andExpect(status().isCreated());
            default -> assertThat(bulk(bulkRequest("MAIN", "1")).get("success").asInt()).isEqualTo(1);
        }

        int begin = log.indexOf("begin");
        assertThat(log.subList(0, begin)).endsWith("GET /cms/resource/1/main.jpg", "GET /cms/resource/1/extra.jpg");
        assertThat(log.subList(begin, log.size())).startsWith("begin", "INSERT travel_info").endsWith("commit")
                .noneMatch(event -> event.startsWith("TourAPI") || event.startsWith("GET"));
    }

    @Test
    void aRefusedRegistrationNeverOpensATransaction() throws Exception {
        rest("1", "DETAIL:other").andExpect(status().isBadRequest());
        assertThat(log).doesNotContain("begin");
    }

    /** 사진을 받은 뒤 커넥션을 얻지 못하면 롤백할 트랜잭션이 없으므로 파일을 따로 지워야 한다. */
    @Test
    void filesAreRemovedWhenTheTransactionCannotStart() throws Exception {
        beginFails = true;

        rest("1", "MAIN").andExpect(status().isInternalServerError());

        assertThat(log).contains("GET /cms/resource/1/extra.jpg").doesNotContain("begin", "INSERT travel_info");
        assertThat(newFiles()).isEmpty();

        beginFails = false;
        rest("1", "MAIN").andExpect(status().isCreated());
        assertThat(newFiles()).hasSize(2);
    }

    /** 화면에서 보낸 등록. 관광공사 축제가 아니면 contentId를 비운다. 뒤의 값이 기본값을 덮어쓴다. */
    private ResultActions form(String contentId, String... parameters) throws Exception {
        var request = post("/admin/festivals/create").param("title", "축제 " + contentId).param("content", "<p>소개</p>")
                .param("scope", "DOMESTIC").param("startDate", "2026-10-01").param("endDate", "2026-10-03")
                .param("eventPlace", "행사장").param("ktoFestivalContentId", contentId);
        if (!List.of(parameters).contains("categoryId")) request.param("categoryId", String.valueOf(FESTIVAL_CATEGORY));
        for (int index = 0; index < parameters.length; index += 2) request.param(parameters[index], parameters[index + 1]);
        return mvc.perform(request);
    }

    private ResultActions rest(String contentId, String thumbnail) throws Exception {
        var body = json.createObjectNode().put("title", "축제 " + contentId).put("content", "<p>소개</p>")
                .put("categoryId", String.valueOf(FESTIVAL_CATEGORY)).put("startDate", "2026-10-01")
                .put("endDate", "2026-10-03").put("eventPlace", "행사장").put("ktoFestivalContentId", contentId)
                .put("ktoThumbnailImageSelection", thumbnail);
        return mvc.perform(post("/admin/api/v1/festivals/external-import").contentType(MediaType.APPLICATION_JSON)
                .content(body.toString()));
    }

    /** 미리보기로 받은 토큰을 묶는다. 등록만 비교하도록 미리보기의 기록은 지운다. */
    private Map<String, Object> bulkRequest(String poster, String... contentIds) throws Exception {
        var tokens = new ArrayList<String>();
        for (String contentId : contentIds) {
            var response = mvc.perform(post("/admin/api/kto/festivals/bulk/preview").contentType(MediaType.APPLICATION_JSON)
                            .content(json.writeValueAsString(Map.of("contentId", contentId, "eventYear", 2026, "posterSelection", poster))))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("READY")).andReturn().getResponse();
            tokens.add(json.readTree(response.getContentAsByteArray()).get("token").asText());
        }
        log.clear();
        return Map.of("requestId", UUID.randomUUID(), "previewTokens", tokens);
    }

    private JsonNode bulk(Map<String, Object> request) throws Exception {
        mvc.perform(post("/admin/api/kto/festivals/bulk/start").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(request))).andExpect(status().isOk());
        for (int attempt = 0; attempt < 500; attempt++) {
            var job = json.readTree(mvc.perform(get("/admin/api/kto/festivals/bulk/jobs/" + request.get("requestId")))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
            if (job.get("status").asText().equals("COMPLETE")) return job;
            Thread.sleep(20);
        }
        throw new AssertionError("일괄등록이 끝나지 않았습니다: " + log);
    }

    private List<String> transactions() {
        return List.copyOf(log).stream().filter(TRANSACTION::contains).toList();
    }

    /** 트랜잭션의 경계를 뺀 외부 요청과 SQL의 순서. */
    private List<String> work() {
        return List.copyOf(log).stream().filter(event -> !TRANSACTION.contains(event)).toList();
    }

    /** 기존 파일이 남아 있는지 확인하고 이번 요청이 만든 파일만 돌려준다. */
    private List<String> newFiles() throws IOException {
        try (var files = Files.list(uploads.resolve("travel-info/festivals"))) {
            var names = files.map(file -> file.getFileName().toString()).collect(Collectors.toCollection(ArrayList::new));
            assertThat(names.remove(EXISTING_FILE)).as("기존 파일").isTrue();
            return names;
        }
    }

    /** 이미 있는 Bean은 두고 생성자가 요구하는 서비스를 차례로 등록한다. */
    private void register(Class<?> type) {
        if (!type.getName().startsWith("com.tripbora.") || context.getBeanNamesForType(type).length > 0) return;
        for (Class<?> dependency : constructor(type).getParameterTypes()) register(dependency);
        context.registerBean(type);
    }

    /** 축제 가져오기와 관계없는 의존성은 대역으로 채운다. */
    private Object withUnusedMocks(Class<?> type) throws ReflectiveOperationException {
        var constructor = constructor(type);
        return constructor.newInstance(Arrays.stream(constructor.getParameterTypes())
                .map(dependency -> context.getBeanNamesForType(dependency).length > 0 ? context.getBean(dependency) : mock(dependency))
                .toArray());
    }

    private static Constructor<?> constructor(Class<?> type) {
        return Stream.of(type.getConstructors()).findFirst().orElseThrow();
    }

    private Object execute(String mapperMethod, String statement, Object[] arguments) {
        log.add(statement);
        return switch (mapperMethod) {
            case "findAll" -> List.of(category(FESTIVAL_CATEGORY));
            case "findById" -> category((Long) arguments[0]);
            case "countOccurrence" -> saved.contains((String) arguments[1]) ? 1 : 0;
            case "insertTravelInfo" -> {
                var article = (TravelInfo) arguments[0];
                article.setId(101L + articles.size());
                articles.add(article);
                yield 1;
            }
            case "insert" -> {
                uncommitted.add(((FestivalInfo) arguments[0]).getExternalContentId());
                yield 1;
            }
            case "insertInfoImage" -> {
                images.add((InfoImage) arguments[0]);
                yield 1;
            }
            default -> statement.startsWith("SELECT ") ? List.of() : 1;
        };
    }

    private static InfoCategory category(long id) {
        var category = new InfoCategory();
        category.setId(id);
        category.setName("축제");
        category.setContentType(id == FESTIVAL_CATEGORY ? TravelInfoContentType.FESTIVAL : TravelInfoContentType.GENERAL);
        return category;
    }

    private void answer(HttpExchange exchange) throws IOException {
        try (exchange) {
            String path = exchange.getRequestURI().getPath();
            if (!path.startsWith("/KorService2/")) {
                if (path.contains("missing")) exchange.sendResponseHeaders(404, -1);
                else respond(exchange, "image/jpeg", photo);
                return;
            }
            String contentId = UriComponentsBuilder.fromUri(exchange.getRequestURI()).build().getQueryParams().getFirst("contentId");
            String operation = path.substring("/KorService2/".length());
            currentItem = contentId;
            log.add("TourAPI " + operation + " " + contentId);
            if (tourApiDown) exchange.sendResponseHeaders(500, -1);
            else respond(exchange, "application/json;charset=UTF-8", tourApi(operation, contentId).getBytes(StandardCharsets.UTF_8));
        }
    }

    private String tourApi(String operation, String contentId) {
        List<String> items = switch (operation) {
            case "detailCommon2" -> List.of("""
                    {"contentid":"%1$s","contenttypeid":"15","title":"원본 %1$s","firstimage":"%2$s/cms/resource/%1$s/main.jpg",
                     "cpyrhtDivCd":"%3$s","lclsSystm1":"EV","lclsSystm2":"EV01","lclsSystm3":"EV010100"}"""
                    .formatted(contentId, HOST, mainLicense));
            case "detailIntro2" -> List.of("{\"eventstartdate\":\"20261001\",\"eventenddate\":\"20261003\"}");
            default -> extras.stream().map(item -> item.replace("{id}", contentId)).toList();
        };
        return "{\"response\":{\"header\":{\"resultCode\":\"0000\"},\"body\":{\"items\":{\"item\":["
                + String.join(",", items) + "]}}}}";
    }

    private static String extra(String file, String serial, String name, String license) {
        return """
                {"contentid":"{id}","imgname":"%s","originimgurl":"%s/cms/resource/{id}/%s.jpg","serialnum":"%s","cpyrhtDivCd":"%s"}"""
                .formatted(name, HOST, file, serial, license);
    }

    private static void respond(HttpExchange exchange, String type, byte[] body) throws IOException {
        exchange.getResponseHeaders().add("Content-Type", type);
        exchange.sendResponseHeaders(200, body.length);
        exchange.getResponseBody().write(body);
    }

    private static byte[] jpeg() throws IOException {
        var bytes = new ByteArrayOutputStream();
        assertThat(ImageIO.write(new BufferedImage(8, 5, BufferedImage.TYPE_INT_RGB), "jpg", bytes)).isTrue();
        return bytes.toByteArray();
    }
}
