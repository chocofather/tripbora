package com.tripbora.service.pixabay;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.tripbora.model.CountryCategory;
import com.tripbora.model.Destination;
import com.tripbora.model.DestinationImage;
import com.tripbora.model.DestinationImageCommonsSource;
import com.tripbora.model.DestinationTranslation;
import com.tripbora.repository.destination.DestinationTranslationSourceMapper;
import com.tripbora.repository.destination.DestinationViewDailyMapper;
import com.tripbora.service.category.CountryCategoryService;
import com.tripbora.service.destination.DestinationSavePersistenceService;
import com.tripbora.service.destination.DestinationViewClock;
import com.tripbora.service.kto.KtoPhotoDownloadService;
import com.tripbora.service.kto.LocalPhotoDownloads;
import com.tripbora.service.user.PurgeSqlRecorder;
import com.tripbora.service.wikidata.CommonsPhotoImportService;
import com.tripbora.service.wikidata.DestinationCommonsImageManagementService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.web.client.RestClient;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.mock;

/**
 * 관리자가 검색하고 고른 Pixabay 사진이 저장되기까지 지나는 전체 흐름을 DB와 외부 연결 없이 고정한다.
 *
 * <p>실제 서비스를 그대로 조립하고 검색 API와 원본 서버만 로컬 HTTP 서버로, Mapper만 {@link PurgeSqlRecorder}로
 * 대신한다. 서비스가 놓인 패키지와 생성자, 저장 직전 중복 예외의 구체적인 타입은 기대값에 넣지 않으므로
 * 책임을 옮겨도 기대값은 바뀌지 않아야 한다.
 */
class PixabayPhotoAddFlowTest {
    private static final Long DESTINATION_ID = 10L;
    private static final Long EIFFEL = 101L;
    /** 첫 주소는 허용되지 않은 호스트, 둘째는 저장 한도를 넘고, 셋째만 받을 수 있다. */
    private static final Long VIEW = 102L;
    private static final Long MISSING_FILE = 103L;
    private static final Long LIMITED = 104L;
    /** 이미 이 여행지에 저장된 사진. */
    private static final Long REGISTERED = 105L;
    private static final List<Long> TWENTY = LongStream.rangeClosed(201, 220).map(id -> 421 - id).boxed().toList();
    /** 이 요청과 관계없는 기존 파일. 어떤 실패에서도 남아야 한다. */
    private static final String EXISTING_FILE = "99999999-9999-4999-8999-999999999999.jpg";

    @TempDir Path uploads;

    /** 외부 요청, 트랜잭션, SQL을 일어난 순서대로 남긴다. 외부 요청끼리의 순서는 병렬이라 정해지지 않는다. */
    private final List<String> log = Collections.synchronizedList(new ArrayList<>() {
        @Override public boolean add(String event) {
            if (event.equals(failAt)) throw new DataAccessResourceFailureException("synthetic failure");
            return super.add(event);
        }
    });
    private final List<DestinationImage> images = new ArrayList<>();
    private final List<DestinationImageCommonsSource> sources = new ArrayList<>();
    private final CountDownLatch eiffelServed = new CountDownLatch(1);
    private final AtomicInteger downloading = new AtomicInteger();
    private final AtomicInteger peakDownloads = new AtomicInteger();
    private volatile String failAt = "";
    private volatile Instant now = Instant.parse("2026-10-10T03:00:00Z");
    private boolean destinationHasMain = true;
    private boolean savedByAnotherRequest;
    private byte[] original;
    private HttpServer server;
    private ExecutorService serverThreads;
    private AnnotationConfigApplicationContext context;
    private DestinationPixabayImageManagementService service;

    @BeforeEach
    void setUp() throws IOException {
        var bytes = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(3, 2, BufferedImage.TYPE_INT_RGB), "jpg", bytes);
        original = bytes.toByteArray();
        Files.createDirectories(uploads.resolve("destinations"));
        Files.write(uploads.resolve("destinations").resolve(EXISTING_FILE), original);

        startServer();
        String local = "http://127.0.0.1:" + server.getAddress().getPort();
        var searches = new PixabayImageSearchService(new PixabayApiClient(
                RestClient.create(local), new ObjectMapper(), "sample-key", searchClock()), searchClock());
        var downloads = LocalPhotoDownloads.pixabay(uploads, local,
                uri -> log.add("GET " + uri.getHost() + uri.getPath()));

        context = new PurgeSqlRecorder(log, this::execute).context(Map.of("custom.upload-path", uploads.toString()),
                DestinationSavePersistenceService.class, CountryCategoryService.class,
                DestinationTranslationSourceMapper.class, DestinationViewDailyMapper.class, DestinationViewClock.class);
        context.registerBean(PixabayImageSearchService.class, () -> searches);
        context.registerBean(KtoPhotoDownloadService.class, () -> downloads);
        // Commons 서비스에서는 해외 여행지 판별만 쓴다. Commons 다운로드는 부르지 않는다.
        context.registerBean(CommonsPhotoImportService.class, () -> mock(CommonsPhotoImportService.class));
        context.registerBean(DestinationCommonsImageManagementService.class);
        context.registerBean(DestinationPixabayImageManagementService.class);
        service = context.getBean(DestinationPixabayImageManagementService.class);
        log.clear();
    }

    @AfterEach
    void tearDown() {
        if (context != null) context.close();
        if (server != null) server.stop(0);
        if (serverThreads != null) serverThreads.shutdownNow();
    }

    @Test
    void searchedValuesAreStoredAndExternalRequestsFinishBeforeTheTransaction() throws IOException {
        search();
        LocalDateTime before = LocalDateTime.now();
        assertThat(service.addPhotos(DESTINATION_ID, List.of(EIFFEL, VIEW))).isEqualTo(2);
        LocalDateTime after = LocalDateTime.now();

        // 저장할 때 검색 API를 다시 부르지 않는다. 허용되지 않은 주소는 요청하지 않고 다음 주소로 넘어간다.
        assertThat(log.subList(0, log.indexOf("begin"))).containsExactlyInAnyOrder("SELECT destination_images",
                "GET pixabay.com/get/101_1280.jpg", "GET pixabay.com/get/102_1920.jpg", "GET cdn.pixabay.com/photo/102_1280.jpg");
        assertThat(log.subList(log.indexOf("begin"), log.size())).containsExactly("begin",
                // 여행지 행을 먼저 잠근 뒤 같은 사진이 있는지 다시 확인한다.
                "SELECT destinations", "SELECT destination_image_sources", "SELECT destination_image_sources",
                "SELECT destination_images", "INSERT destination_images", "INSERT destination_images",
                "INSERT destination_image_sources", "INSERT destination_image_sources", "commit");
        assertThat(images).extracting(DestinationImage::getSourceType, DestinationImage::getIsMain,
                        DestinationImage::getIsSlide, DestinationImage::getOrderIndex, DestinationImage::getDestinationId)
                .containsExactly(tuple("PIXABAY", false, false, 5, DESTINATION_ID),
                        tuple("PIXABAY", false, false, 6, DESTINATION_ID));
        assertThat(images).allSatisfy(image -> assertThat(
                // 내려받은 사진을 자르거나 다시 압축하지 않는다.
                uploads.resolve(image.getImageUrl().substring("/uploads/".length()))).hasBinaryContent(original));
        assertThat(newFiles()).hasSize(2);

        assertThat(sources).allSatisfy(source -> assertThat(source.getLicenseCheckedAt()).isBetween(before, after));
        sources.forEach(source -> source.setLicenseCheckedAt(null));
        assertThat(sources).containsExactly(
                expectedSource(100L, EIFFEL, "Hans", "사진: Hans / Pixabay",
                        "https://pixabay.com/get/101_1280.jpg", "largeImageURL · 원본 크기 4000x3000"),
                expectedSource(101L, VIEW, null, "사진: 작가 정보 없음 / Pixabay",
                        "https://cdn.pixabay.com/photo/102_1280.jpg", "largeImageURL"));
    }

    private static DestinationImageCommonsSource expectedSource(Long imageId, Long id, String author,
                                                                String attribution, String url, String stored) {
        var source = new DestinationImageCommonsSource();
        source.setDestinationImageId(imageId);
        source.setSourceName("Pixabay");
        source.setExternalContentId(id.toString());
        source.setSourceTitle("eiffel, paris");
        source.setAuthorText(author);
        source.setWorkPageUrl("https://pixabay.com/photos/sample-" + id + "/");
        source.setOriginalImageUrl(url);
        source.setLicenseType("PIXABAY_CONTENT_LICENSE");
        source.setLicenseName("Pixabay Content License");
        source.setLicenseUrl("https://pixabay.com/service/license-summary/");
        source.setAttributionText(attribution);
        source.setLicenseEvidenceDetail("Pixabay API 검색 응답 · 사진 ID " + id + " · 저장 파일: " + stored);
        source.setAttributionRequired(false);
        source.setChangesRequired(false);
        source.setShareAlikeRequired(false);
        source.setContentModified(false);
        return source;
    }

    @Test
    void theCurrentMainPhotoStaysAndADestinationWithoutOneGetsTheFirstPhoto() {
        search();
        service.addPhotos(DESTINATION_ID, List.of(EIFFEL, VIEW));
        assertThat(log).doesNotContain("UPDATE destination_images").endsWith("commit");
        assertThat(images).extracting(DestinationImage::getIsMain).containsExactly(false, false);

        images.clear();
        destinationHasMain = false;
        service.addPhotos(DESTINATION_ID, List.of(EIFFEL, VIEW));
        assertThat(images).extracting(DestinationImage::getIsMain).containsExactly(true, false);
    }

    @Test
    void twentyPhotosAreStoredInTheSelectedOrderThreeAtATimeAndMoreAreRejectedBeforeAnyRequest() throws IOException {
        search();
        assertThat(service.addPhotos(DESTINATION_ID, TWENTY)).isEqualTo(20);

        assertThat(sources).extracting(DestinationImageCommonsSource::getExternalContentId)
                .containsExactlyElementsOf(TWENTY.stream().map(String::valueOf).toList());
        assertThat(images).extracting(DestinationImage::getOrderIndex)
                .containsExactlyElementsOf(IntStream.range(5, 25).boxed().toList());
        assertThat(peakDownloads.get()).isBetween(1, 3);
        assertThat(newFiles()).hasSize(20);

        log.clear();
        var tooMany = new ArrayList<>(TWENTY);
        tooMany.add(EIFFEL);
        assertThatThrownBy(() -> service.addPhotos(DESTINATION_ID, tooMany))
                .hasMessage("Pixabay 사진은 한 번에 최대 20장까지 추가할 수 있습니다.");
        assertThat(log).isEmpty();
        assertThat(newFiles()).hasSize(20);
    }

    @Test
    void onlyPhotosFoundByASearchInTheLastDayCanBeAdded() throws IOException {
        search();
        assertThatThrownBy(() -> service.addPhotos(DESTINATION_ID, List.of(EIFFEL, 999L)))
                .hasMessage("최근 검색 결과에서 확인할 수 없는 Pixabay 사진입니다(ID 999). 다시 검색한 뒤 선택해 주세요.");

        now = now.plus(Duration.ofHours(24));
        assertThatThrownBy(() -> service.addPhotos(DESTINATION_ID, List.of(EIFFEL)))
                .hasMessage("최근 검색 결과에서 확인할 수 없는 Pixabay 사진입니다(ID 101). 다시 검색한 뒤 선택해 주세요.");
        assertThat(log).containsExactly("SELECT destination_images", "SELECT destination_images");

        search();
        now = now.plus(Duration.ofHours(24)).minusMillis(1);
        assertThat(service.addPhotos(DESTINATION_ID, List.of(EIFFEL))).isEqualTo(1);
        assertThat(newFiles()).hasSize(1);
    }

    @Test
    void aRegisteredPhotoIsMarkedInTheSearchAndRejectedBeforeAnyDownload() {
        assertThat(search()).extracting(DestinationPixabayImageManagementService.Photo::id)
                .containsExactly(REGISTERED);

        assertThatThrownBy(() -> service.addPhotos(DESTINATION_ID, List.of(EIFFEL, REGISTERED)))
                .hasMessage("이미 이 여행지에 등록된 Pixabay 사진입니다: ID 105");
        assertThat(log).containsExactly("SELECT destination_images");
    }

    @Test
    void aPhotoSavedMeanwhileIsRejectedAfterTheLockAndOnlyThisRequestsFilesAreRemoved() throws IOException {
        search();
        savedByAnotherRequest = true;

        assertThatThrownBy(() -> service.addPhotos(DESTINATION_ID, List.of(EIFFEL, VIEW)))
                .hasMessage("이미 이 여행지에 등록된 Pixabay 사진입니다: ID 101");

        assertThat(log.subList(log.indexOf("begin"), log.size())).containsExactly(
                "begin", "SELECT destinations", "SELECT destination_image_sources", "rollback");
        assertThat(log).contains("GET pixabay.com/get/101_1280.jpg", "GET cdn.pixabay.com/photo/102_1280.jpg");
        assertThat(newFiles()).isEmpty();
    }

    @Test
    void aFailedDownloadRemovesTheOtherFileWithoutOpeningATransaction() throws IOException {
        search();
        assertThatThrownBy(() -> service.addPhotos(DESTINATION_ID, List.of(EIFFEL, MISSING_FILE)))
                .isInstanceOf(PixabayPhotoException.class)
                .hasMessage("Pixabay 사진을 내려받지 못했습니다(ID 103, HTTP 상태 404). 잠시 후 다시 시도하거나"
                        + " 이 사진을 빼고 추가해 주세요. 선택한 사진은 하나도 저장되지 않았습니다.");

        assertThat(log).contains("GET pixabay.com/get/101_1280.jpg").doesNotContain("begin");
        assertThat(newFiles()).isEmpty();
    }

    @Test
    void aRateLimitedDownloadDoesNotTryTheNextUrlAndRemovesTheOtherFile() throws IOException {
        search();
        assertThatThrownBy(() -> service.addPhotos(DESTINATION_ID, List.of(EIFFEL, LIMITED)))
                .isInstanceOfSatisfying(PixabayApiException.class,
                        limited -> assertThat(limited.reason()).isEqualTo(PixabayApiException.Reason.RATE_LIMITED))
                .hasMessage("Pixabay 요청 한도를 초과했습니다. 잠시 후 다시 시도해 주세요.");

        assertThat(log).containsExactlyInAnyOrder("SELECT destination_images",
                "GET pixabay.com/get/101_1280.jpg", "GET pixabay.com/get/104_1920.jpg");
        assertThat(newFiles()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"INSERT destination_images", "INSERT destination_image_sources", "commit"})
    void aFailedSaveRemovesOnlyThisRequestsFilesAndCanBeRetried(String event) throws IOException {
        search();
        failAt = event;
        assertThatThrownBy(() -> service.addPhotos(DESTINATION_ID, List.of(EIFFEL, VIEW)))
                .isExactlyInstanceOf(DataAccessResourceFailureException.class);
        assertThat(log).contains("begin").doesNotContain("commit");
        if (!event.equals("commit")) assertThat(log).endsWith("rollback");
        assertThat(newFiles()).isEmpty();

        // 다시 검색하지 않아도 같은 선택을 다시 보낼 수 있다.
        failAt = "";
        log.clear();
        images.clear();
        assertThat(service.addPhotos(DESTINATION_ID, List.of(EIFFEL, VIEW))).isEqualTo(2);
        assertThat(log).endsWith("commit");
        assertThat(newFiles()).hasSize(2);
    }

    @Test
    void theDefaultQueryUsesTheStoredNamesAndRegions() {
        assertThat(service.defaultSearchQuery(DESTINATION_ID)).isEqualTo("Eiffel Tower Paris France");
        assertThat(log).contains("SELECT destination_translations", "SELECT destinations", "SELECT country_categories")
                .doesNotContain("begin");
    }

    /** 화면처럼 먼저 검색하고 이 여행지에 이미 등록된 사진을 돌려준다. 검색에서 생긴 기록은 지운다. */
    private List<DestinationPixabayImageManagementService.Photo> search() {
        var page = service.search(DESTINATION_ID, "Eiffel Tower", 0);
        assertThat(page.photos()).hasSize(5 + TWENTY.size());
        log.clear();
        return page.photos().stream().filter(DestinationPixabayImageManagementService.Photo::registered).toList();
    }

    /** 기존 파일이 남아 있는지 확인하고 이번 요청이 만든 파일만 돌려준다. */
    private List<String> newFiles() throws IOException {
        try (var files = Files.list(uploads.resolve("destinations"))) {
            var names = files.map(file -> file.getFileName().toString()).collect(Collectors.toCollection(ArrayList::new));
            assertThat(names.remove(EXISTING_FILE)).as("기존 파일").isTrue();
            return names;
        }
    }

    private Clock searchClock() {
        return new Clock() {
            @Override public ZoneId getZone() { return ZoneOffset.UTC; }

            @Override public Clock withZone(ZoneId zone) { return this; }

            @Override public Instant instant() { return now; }
        };
    }

    private Object execute(String mapperMethod, String statement, Object[] arguments) {
        log.add(statement);
        return switch (mapperMethod) {
            case "lockDestinationForImageUpdate" -> arguments[0];
            case "countPixabayImageSource" -> savedByAnotherRequest ? 1 : 0;
            case "findImagesByDestinationId" -> List.of(registeredImage());
            case "insertImage" -> {
                var image = (DestinationImage) arguments[0];
                image.setId(100L + images.size());
                images.add(image);
                yield null;
            }
            case "insertCommonsImageSource" -> {
                sources.add((DestinationImageCommonsSource) arguments[0]);
                yield null;
            }
            case "clearMainImagesByDestinationId" -> null;
            case "findTranslationsByDestinationId" -> List.of(name("ko", "에펠탑"), name("en", "Eiffel Tower"));
            case "findById" -> {
                var destination = new Destination();
                destination.setRegionId(3L);
                yield destination;
            }
            case "selectById" -> region((Long) arguments[0]);
            case "selectCourseCountries" -> List.of();
            default -> throw new AssertionError("예상하지 않은 SQL: " + mapperMethod);
        };
    }

    private DestinationImage registeredImage() {
        var image = new DestinationImage();
        image.setOrderIndex(4);
        image.setIsMain(destinationHasMain);
        image.setSourceType("PIXABAY");
        image.setExternalContentId(REGISTERED.toString());
        return image;
    }

    private static DestinationTranslation name(String language, String name) {
        var translation = new DestinationTranslation();
        translation.setLanguageCode(language);
        translation.setName(name);
        return translation;
    }

    /** 유럽(1) → 프랑스(2) → 파리(3). */
    private static CountryCategory region(Long id) {
        var region = new CountryCategory();
        region.setId(id);
        region.setDepth(id.intValue());
        region.setParentId(id == 1 ? null : id - 1);
        region.setNameEn(List.of("Europe", "France", "Paris").get(id.intValue() - 1));
        return region;
    }

    private void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        serverThreads = Executors.newCachedThreadPool();
        server.setExecutor(serverThreads);
        server.createContext("/api/", this::answerSearch);
        server.createContext("/get/", this::answerFile);
        server.createContext("/photo/", this::answerFile);
        server.start();
    }

    private void answerSearch(HttpExchange exchange) throws IOException {
        var hits = new ArrayList<String>();
        hits.add(hit(EIFFEL, "\"user\":\"Hans\",\"imageWidth\":4000,\"imageHeight\":3000,"
                + "\"largeImageURL\":\"https://pixabay.com/get/101_1280.jpg\""));
        hits.add(hit(VIEW, "\"imageURL\":\"https://files.example/get/102.jpg\","
                + "\"fullHDURL\":\"https://pixabay.com/get/102_1920.jpg\","
                + "\"largeImageURL\":\"https://cdn.pixabay.com/photo/102_1280.jpg\""));
        hits.add(hit(MISSING_FILE, "\"largeImageURL\":\"https://pixabay.com/get/103_1280.jpg\""));
        hits.add(hit(LIMITED, "\"fullHDURL\":\"https://pixabay.com/get/104_1920.jpg\","
                + "\"largeImageURL\":\"https://pixabay.com/get/104_1280.jpg\""));
        hits.add(hit(REGISTERED, "\"largeImageURL\":\"https://pixabay.com/get/105_1280.jpg\""));
        TWENTY.forEach(id -> hits.add(hit(id, "\"largeImageURL\":\"https://pixabay.com/get/" + id + "_1280.jpg\"")));
        byte[] body = ("{\"totalHits\":" + hits.size() + ",\"hits\":[" + String.join(",", hits) + "]}")
                .getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json;charset=UTF-8");
        exchange.sendResponseHeaders(200, body.length);
        exchange.getResponseBody().write(body);
        exchange.close();
    }

    private static String hit(Long id, String fields) {
        return "{\"id\":" + id + ",\"type\":\"photo\",\"tags\":\"eiffel, paris\",\"pageURL\":\"https://pixabay.com/photos/sample-"
                + id + "/\",\"webformatURL\":\"https://pixabay.com/get/" + id + "_640.jpg\"," + fields + "}";
    }

    private void answerFile(HttpExchange exchange) throws IOException {
        peakDownloads.accumulateAndGet(downloading.incrementAndGet(), Math::max);
        try {
            String path = exchange.getRequestURI().getPath();
            if (path.contains("/104_")) {
                // 받은 파일이 있는 상태에서 제한되도록 다른 사진을 먼저 보낸다.
                assertThat(eiffelServed.await(5, TimeUnit.SECONDS)).isTrue();
                exchange.getResponseHeaders().add("Retry-After", "20");
                exchange.sendResponseHeaders(429, -1);
            } else if (path.contains("/103_")) {
                exchange.sendResponseHeaders(404, -1);
            } else {
                // 가운데 크기는 저장 한도(10KB)를 넘는다.
                byte[] body = path.contains("_1920") ? new byte[10 * 1024 + 1] : original;
                Thread.sleep(30);
                exchange.getResponseHeaders().add("Content-Type", "image/jpeg");
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        } finally {
            downloading.decrementAndGet();
            exchange.close();
            eiffelServed.countDown();
        }
    }
}
