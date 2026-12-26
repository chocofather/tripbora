package com.tripbora.service.kto;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.tripbora.dto.kto.KtoTourBulkImportRequest;
import com.tripbora.dto.kto.KtoTourBulkImportResponse;
import com.tripbora.dto.kto.KtoTourBulkImportResponse.ItemResult;
import com.tripbora.dto.kto.KtoTourBulkImportResponse.Status;
import com.tripbora.model.CountryCategory;
import com.tripbora.model.Destination;
import com.tripbora.model.DestinationDuplicateIndexRow;
import com.tripbora.model.DestinationImage;
import com.tripbora.repository.destination.DestinationTranslationSourceMapper;
import com.tripbora.repository.destination.DestinationViewDailyMapper;
import com.tripbora.service.category.CountryCategoryService;
import com.tripbora.service.category.KoreanRegionMatchService;
import com.tripbora.service.destination.DestinationDuplicateService;
import com.tripbora.service.destination.DestinationSavePersistenceService;
import com.tripbora.service.destination.DestinationViewClock;
import com.tripbora.service.user.PurgeSqlRecorder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriComponentsBuilder;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

/**
 * 관광공사 여행지 일괄 등록이 조회부터 저장까지 지나는 전체 흐름을 DB와 외부 연결 없이 고정한다.
 *
 * <p>실제 서비스와 트랜잭션 프록시를 그대로 조립하고 TourAPI와 원본 서버만 로컬 HTTP 서버로,
 * Mapper만 {@link PurgeSqlRecorder}로 대신한다. 트랜잭션을 여는 클래스는 기대값에 넣지 않으므로
 * 책임을 옮겨도 기대값은 바뀌지 않아야 한다.
 */
class KtoTourBulkImportFlowTest {
    private static final Long ADMIN = 7L;
    private static final String HOST = "https://tong.visitkorea.or.kr";
    private static final String SAVE_FAILED = "여행지를 저장하지 못했습니다.";
    private static final String REGISTERED = "이미 등록된 여행지입니다.";
    /** 이 요청과 관계없는 기존 파일. 어떤 실패에서도 남아야 한다. */
    private static final String EXISTING_FILE = "99999999-9999-4999-8999-999999999999.jpg";

    @TempDir Path uploads;

    /** 외부 요청, 트랜잭션, SQL을 일어난 순서대로 남긴다. */
    private final List<String> log = Collections.synchronizedList(new ArrayList<>() {
        @Override public boolean add(String event) {
            if (event.equals(failAt) && failingItem.equals(currentItem)) throw failure;
            if (event.equals("begin")) uncommitted.clear();
            if (event.equals("commit")) saved.putAll(uncommitted);
            inTransaction = event.equals("begin") || inTransaction && !event.equals("commit") && !event.equals("rollback");
            return super.add(event);
        }
    });
    private final Map<String, Destination> uncommitted = new LinkedHashMap<>();
    /** 커밋까지 끝난 여행지. 롤백한 여행지는 다음 확인에서 보이지 않는다. */
    private final Map<String, Destination> saved = new LinkedHashMap<>();
    private final List<DestinationImage> images = new ArrayList<>();
    private final List<DestinationDuplicateIndexRow> index = new ArrayList<>();
    /** 상세조회를 가장 최근에 시작한 항목. */
    private volatile String currentItem = "";
    private String failingItem = "2";
    private String failAt = "";
    private RuntimeException failure = new DataAccessResourceFailureException("synthetic failure");
    private boolean inTransaction;
    /** 사전 확인을 통과한 뒤 다른 요청이 먼저 저장한 contentId. 저장 트랜잭션 안에서만 보인다. */
    private String savedMeanwhile = "";
    private byte[] mainPhoto;
    private byte[] extraPhoto;
    private HttpServer server;
    private AnnotationConfigApplicationContext context;
    private KtoTourBulkImportService service;

    @BeforeEach
    void setUp() throws IOException {
        mainPhoto = jpeg(800, 500);
        extraPhoto = jpeg(640, 400);
        Files.createDirectories(uploads.resolve("destinations"));
        Files.write(uploads.resolve("destinations").resolve(EXISTING_FILE), mainPhoto);

        startServer();
        String local = "http://127.0.0.1:" + server.getAddress().getPort();
        context = new PurgeSqlRecorder(log, this::execute).context(Map.of("custom.upload-path", uploads.toString()),
                KtoPhotoImportPersistenceService.class, DestinationSavePersistenceService.class,
                DestinationDuplicateService.class, CountryCategoryService.class,
                DestinationTranslationSourceMapper.class, DestinationViewDailyMapper.class, DestinationViewClock.class);
        context.registerBean(KtoPhotoDownloadService.class,
                () -> LocalPhotoDownloads.commons(uploads, local, uri -> log.add("GET " + uri.getPath())));
        context.registerBean(KtoTourService.class,
                () -> new KtoTourService(RestClient.builder(), new ObjectMapper(), "sample-key", local + "/KorService2"));
        for (Class<?> type : List.of(KtoTourAreaCandidateCache.class, KoreanRegionMatchService.class,
                KtoTourDetailLookupService.class, KtoTourDestinationFormMapper.class, KtoTourImageImportService.class,
                KtoPhotoImportService.class, KtoTourDuplicateMarker.class, KtoTourBulkImportService.class)) {
            context.registerBean(type);
        }
        service = context.getBean(KtoTourBulkImportService.class);
        log.clear();
    }

    @AfterEach
    void tearDown() {
        if (context != null) context.close();
        if (server != null) server.stop(0);
    }

    @Test
    void everyItemIsCheckedDownloadedAndSavedInItsOwnTransactionBeforeTheNextStarts() throws IOException {
        var response = importItems("1", "2");

        assertThat(response.results()).containsExactly(
                ItemResult.success("1", "장소 1", 101L), ItemResult.success("2", "장소 2", 102L));
        assertThat(response.successCount()).isEqualTo(2);
        assertThat(log).containsExactlyElementsOf(Stream.of("1", "2").flatMap(KtoTourBulkImportFlowTest::savedItem).toList());
        assertThat(saved.values()).extracting(Destination::getSourceType, Destination::getExternalContentId,
                        Destination::getUserID, Destination::getRegionId)
                .containsExactly(tuple("KTO_TOURAPI", "1", ADMIN, 38L), tuple("KTO_TOURAPI", "2", ADMIN, 38L));
        assertThat(images).extracting(DestinationImage::getDestinationId, DestinationImage::getSourceType,
                        DestinationImage::getLicenseType, DestinationImage::getExternalContentId,
                        DestinationImage::getSourceImageUrl, DestinationImage::getIsMain, DestinationImage::getOrderIndex)
                .containsExactly(
                        tuple(101L, "KTO_TOURAPI", "KOGL_TYPE_1", "1", HOST + "/cms/resource/1/main.jpg", true, 0),
                        tuple(101L, "KTO_TOURAPI", "KOGL_TYPE_3", "1", HOST + "/cms/resource/1/extra.jpg", false, 1),
                        tuple(102L, "KTO_TOURAPI", "KOGL_TYPE_1", "2", HOST + "/cms/resource/2/main.jpg", true, 0),
                        tuple(102L, "KTO_TOURAPI", "KOGL_TYPE_3", "2", HOST + "/cms/resource/2/extra.jpg", false, 1));
        assertThat(newFiles()).hasSize(4);
    }

    /** 여행지 저장 서비스에는 트랜잭션 선언이 없으므로, 앞 단계까지 되돌아가는지는 바깥 진입점의 프록시에 달려 있다. */
    @ParameterizedTest
    @ValueSource(strings = {"INSERT destinations", "INSERT attraction_info", "INSERT destination_translations",
            "INSERT destination_images", "INSERT destination_image_sources", "commit"})
    void aFailedItemIsRolledBackAloneAndOnlyItIsSavedWhenTheSameSelectionIsSentAgain(String event) throws IOException {
        failAt = event;

        assertThat(importItems("1", "2", "3").results()).containsExactly(ItemResult.success("1", "장소 1", 101L),
                ItemResult.failed("2", "장소 2", SAVE_FAILED), ItemResult.success("3", "장소 3", 103L));

        assertThat(transactions()).containsExactly("begin", "commit", "begin", "rollback", "begin", "commit");
        assertThat(saved).containsOnlyKeys("1", "3");
        assertThat(newFiles()).hasSize(4);

        failAt = "";
        log.clear();
        assertThat(importItems("1", "2", "3").results()).containsExactly(ItemResult.duplicate("1", null),
                ItemResult.success("2", "장소 2", 102L), ItemResult.duplicate("3", null));
        // 이미 저장된 항목은 외부에 다시 요청하지 않는다.
        assertThat(log).containsExactlyElementsOf(Stream.of(Stream.of("SELECT destinations"), savedItem("2"),
                Stream.of("SELECT destinations")).flatMap(events -> events).toList());
        assertThat(newFiles()).hasSize(6);
    }

    @Test
    void anItemSavedMeanwhileIsSkippedAsADuplicateAfterTheCheckInsideItsTransaction() throws IOException {
        savedMeanwhile = "2";

        assertThat(importItems("1", "2", "3").results()).containsExactly(ItemResult.success("1", "장소 1", 101L),
                ItemResult.duplicate("2", "장소 2"), ItemResult.success("3", "장소 3", 103L));

        int second = log.indexOf("GET /cms/resource/2/extra.jpg");
        assertThat(log.subList(second + 1, second + 4)).containsExactly("begin", "SELECT destinations", "rollback");
        assertThat(newFiles()).hasSize(4);
    }

    @Test
    void aUniqueKeyViolationIsAlsoSkippedAsADuplicateInsteadOfAFailure() throws IOException {
        failAt = "INSERT destinations";
        failure = new DuplicateKeyException("uq_destinations_source_content");

        var response = importItems("1", "2", "3");

        assertThat(response.results()).extracting(ItemResult::status, ItemResult::message).containsExactly(
                tuple(Status.SUCCESS, null), tuple(Status.DUPLICATE, REGISTERED), tuple(Status.SUCCESS, null));
        assertThat(transactions()).containsExactly("begin", "commit", "begin", "rollback", "begin", "commit");
        assertThat(newFiles()).hasSize(4);
    }

    @Test
    void itemsThatCannotBeSavedNeverOpenATransactionAndTheRestContinue() throws IOException {
        index.add(nearby("장소 3"));

        var response = service.importSelected(List.of(item("upstream"), item("unmatched"),
                new KtoTourBulkImportRequest.Item("2", "39"), item("3"), item("1"), item(" 1 ")), ADMIN);

        assertThat(response.results()).extracting(ItemResult::contentId, ItemResult::status, ItemResult::message)
                .containsExactly(
                        tuple("upstream", Status.FAILED, "TourAPI 상세정보를 불러오지 못했습니다."),
                        tuple("unmatched", Status.FAILED,
                                "주소로 지역을 찾지 못했습니다. 단건 등록 화면에서 지역을 직접 선택해 주세요."),
                        tuple("2", Status.FAILED, "여행지로 등록할 수 없는 관광 콘텐츠 유형입니다."),
                        tuple("3", Status.POSSIBLE_DUPLICATE,
                                "기존 여행지 #5 장소 3와 중복일 수 있습니다 (같은 이름 · 가까운 위치 (약 0m)). 확인 후 다시 선택해 주세요."),
                        // 같은 contentId를 두 번 보내도 한 번만 처리한다.
                        tuple("1", Status.SUCCESS, null));
        assertThat(transactions()).containsExactly("begin", "commit");
        assertThat(newFiles()).hasSize(2);

        // 관리자가 확인하고 다시 고른 중복 가능 항목은 저장한다.
        assertThat(service.importSelected(List.of(new KtoTourBulkImportRequest.Item("3", "12", true)), ADMIN)
                .successCount()).isEqualTo(1);
    }

    /**
     * 알려진 기존 동작(Phase 09에서 다룬다): 저장 전 조회의 DB 오류는 항목 실패로 바꾸지 않고 요청 전체를 중단한다.
     * 이미 커밋한 앞 항목은 남으므로 같은 선택을 다시 보내면 나머지만 저장된다.
     */
    @Test
    void aDatabaseErrorBeforeSavingStopsTheRequestButKeepsEarlierItemsForARetry() throws IOException {
        failAt = "SELECT destinations";

        assertThatThrownBy(() -> importItems("1", "2", "3")).isSameAs(failure);

        assertThat(transactions()).containsExactly("begin", "commit");
        assertThat(newFiles()).hasSize(2);

        failAt = "";
        assertThat(importItems("1", "2", "3").results()).extracting(ItemResult::status)
                .containsExactly(Status.DUPLICATE, Status.SUCCESS, Status.SUCCESS);
    }

    private KtoTourBulkImportResponse importItems(String... contentIds) {
        return service.importSelected(Stream.of(contentIds).map(KtoTourBulkImportFlowTest::item).toList(), ADMIN);
    }

    private static KtoTourBulkImportRequest.Item item(String contentId) {
        return new KtoTourBulkImportRequest.Item(contentId, "12");
    }

    /** 새 항목 하나를 저장할 때 일어나는 일. 외부 요청은 모두 트랜잭션보다 먼저 끝난다. */
    private static Stream<String> savedItem(String contentId) {
        return Stream.of("SELECT destinations", "TourAPI " + contentId, "SELECT destinations", "TourAPI " + contentId,
                "GET /cms/resource/" + contentId + "/main.jpg", "GET /cms/resource/" + contentId + "/extra.jpg",
                // 저장 트랜잭션 안에서 같은 contentId를 다시 확인한다.
                "begin", "SELECT destinations", "INSERT destinations",
                "INSERT attraction_info", "SELECT attraction_info_translations", "INSERT attraction_info_translations",
                "INSERT destination_translations",
                "SELECT destination_images", "UPDATE destination_images",
                "INSERT destination_images", "INSERT destination_image_sources",
                "SELECT destination_images", "INSERT destination_images", "INSERT destination_image_sources", "commit");
    }

    private List<String> transactions() {
        return log.stream().filter(List.of("begin", "commit", "rollback")::contains).toList();
    }

    /** 기존 파일이 남아 있는지 확인하고 이번 요청이 만든 파일만 돌려준다. */
    private List<String> newFiles() throws IOException {
        try (var files = Files.list(uploads.resolve("destinations"))) {
            var names = files.map(file -> file.getFileName().toString()).collect(Collectors.toCollection(ArrayList::new));
            assertThat(names.remove(EXISTING_FILE)).as("기존 파일").isTrue();
            return names;
        }
    }

    private Object execute(String mapperMethod, String statement, Object[] arguments) {
        // 지역 목록은 캐시되므로 첫 항목에서만 조회한다. 항목마다 같은 흐름을 비교하도록 기록하지 않는다.
        if (!statement.equals("SELECT country_categories")) log.add(statement);
        return switch (mapperMethod) {
            case "countByExternalContentId" ->
                    saved.containsKey(arguments[1]) || inTransaction && savedMeanwhile.equals(arguments[1]) ? 1 : 0;
            case "findDuplicateIndex" -> index;
            case "selectCourseCountries" -> List.of(region(9L, "대한민국", null));
            case "selectById" -> region(9L, "대한민국", null);
            case "selectByParentId" -> Long.valueOf(9L).equals(arguments[0]) ? List.of(region(38L, "서울", 9L)) : List.of();
            case "insertDestination" -> {
                var destination = (Destination) arguments[0];
                destination.setId(100L + Long.parseLong(destination.getExternalContentId()));
                uncommitted.put(destination.getExternalContentId(), destination);
                yield null;
            }
            case "findImagesByDestinationId" ->
                    images.stream().filter(image -> image.getDestinationId().equals(arguments[0])).toList();
            case "insertImage" -> {
                var image = (DestinationImage) arguments[0];
                image.setId(500L + images.size());
                images.add(image);
                yield null;
            }
            case "findTranslationsByDestinationId" -> List.of();
            case "insert", "insertTranslation", "insertImageSource", "clearMainImagesByDestinationId" -> null;
            default -> throw new AssertionError("예상하지 않은 SQL: " + mapperMethod);
        };
    }

    private static CountryCategory region(Long id, String name, Long parentId) {
        var region = new CountryCategory();
        region.setId(id);
        region.setRegionName(name);
        region.setParentId(parentId);
        return region;
    }

    private static DestinationDuplicateIndexRow nearby(String name) {
        var row = new DestinationDuplicateIndexRow();
        row.setDestinationId(5L);
        row.setRegionId(38L);
        row.setLatitude(new BigDecimal("37.579"));
        row.setLongitude(new BigDecimal("126.991"));
        row.setSourceType("ADMIN");
        row.setLanguageCode("ko");
        row.setName(name);
        return row;
    }

    /** 일괄 등록은 긴 변 640px·짧은 변 400px부터 정상 품질로 본다. */
    private static byte[] jpeg(int width, int height) throws IOException {
        var bytes = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB), "jpg", bytes);
        return bytes.toByteArray();
    }

    private void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/cms", exchange -> respond(exchange, 200, "image/jpeg",
                exchange.getRequestURI().getPath().endsWith("/main.jpg") ? mainPhoto : extraPhoto));
        server.createContext("/KorService2", this::answerTourApi);
        server.start();
    }

    private void answerTourApi(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        String contentId = UriComponentsBuilder.fromUri(exchange.getRequestURI()).build().getQueryParams().getFirst("contentId");
        if (path.endsWith("/detailCommon2")) {
            currentItem = contentId;
            log.add("TourAPI " + contentId);
        }
        String photo = "\":\"" + HOST + "/cms/resource/" + contentId;
        String item = path.endsWith("/detailCommon2") ? """
                {"title":"장소 %s","addr1":"%s 종로구","mapx":"126.991","mapy":"37.579","overview":"설명",
                 "firstimage%s/main.jpg","cpyrhtDivCd":"Type1"}"""
                .formatted(contentId, contentId.equals("unmatched") ? "알수없는곳" : "서울특별시", photo)
                : path.endsWith("/detailImage2") ? "{\"originimgurl" + photo + "/extra.jpg\",\"cpyrhtDivCd\":\"Type3\"}"
                : "{\"usetime\":\"09:00~18:00\"}";
        respond(exchange, contentId.equals("upstream") ? 500 : 200, "application/json;charset=UTF-8", """
                {"response":{"header":{"resultCode":"0000","resultMsg":"OK"},"body":{"items":{"item":[%s]}}}}"""
                .formatted(item).getBytes(StandardCharsets.UTF_8));
    }

    private static void respond(HttpExchange exchange, int status, String type, byte[] body) throws IOException {
        exchange.getResponseHeaders().add("Content-Type", type);
        exchange.sendResponseHeaders(status, body.length);
        exchange.getResponseBody().write(body);
        exchange.close();
    }
}
