package com.tripbora.service.wikidata;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.tripbora.model.DestinationImage;
import com.tripbora.model.DestinationImageCommonsSource;
import com.tripbora.repository.destination.DestinationTranslationSourceMapper;
import com.tripbora.repository.destination.DestinationViewDailyMapper;
import com.tripbora.service.category.CountryCategoryService;
import com.tripbora.service.destination.DestinationSavePersistenceService;
import com.tripbora.service.destination.DestinationViewClock;
import com.tripbora.service.kto.LocalPhotoDownloads;
import com.tripbora.service.user.PurgeSqlRecorder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriComponentsBuilder;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.assertj.core.api.Assertions.tuple;

/**
 * 관리자가 고른 Commons 사진이 선택값 해석부터 저장까지 지나는 전체 흐름을 DB와 외부 연결 없이 고정한다.
 *
 * <p>실제 서비스를 그대로 조립하고 Wikidata·Commons·원본 서버만 로컬 HTTP 서버로, Mapper만 {@link PurgeSqlRecorder}로
 * 대신한다. 서비스가 놓인 패키지와 생성자, 중복 예외의 구체적인 타입은 기대값에 넣지 않으므로 책임을 옮겨도
 * 기대값은 바뀌지 않아야 한다.
 */
class CommonsPhotoAddFlowTest {
    private static final Long DESTINATION_ID = 10L;
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-09-25T01:00:00Z"), ZoneId.of("Asia/Seoul"));
    private static final String TOUR = "Tour Eiffel.jpg";
    private static final String VIEW = "Other view.jpg";
    private static final String NON_COMMERCIAL = "Nc.jpg";
    private static final String MISSING_FILE = "Missing file.jpg";
    private static final String LIMITED = "Limited.jpg";
    /** 이미 이 여행지에 저장된 파일. */
    private static final String REGISTERED = "Registered.jpg";
    private static final List<String> CATEGORY = List.of(
            VIEW, NON_COMMERCIAL, MISSING_FILE, LIMITED, REGISTERED, "C1.jpg", "C2.jpg", "C3.jpg", "C4.jpg", "C5.jpg");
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
    private final ObjectMapper json = new ObjectMapper();
    private final CountDownLatch viewServed = new CountDownLatch(1);
    private final AtomicInteger downloading = new AtomicInteger();
    private final AtomicInteger peakDownloads = new AtomicInteger();
    private volatile String failAt = "";
    private volatile String requestedWidth;
    private boolean destinationHasMain = true;
    private boolean savedByAnotherRequest;
    private byte[] original;
    private HttpServer server;
    private ExecutorService serverThreads;
    private AnnotationConfigApplicationContext context;
    private DestinationCommonsImageManagementService service;

    @BeforeEach
    void setUp() throws IOException {
        var bytes = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(3, 2, BufferedImage.TYPE_INT_RGB), "jpg", bytes);
        original = bytes.toByteArray();
        Files.createDirectories(uploads.resolve("destinations"));
        Files.write(uploads.resolve("destinations").resolve(EXISTING_FILE), original);

        startServer();
        String local = "http://127.0.0.1:" + server.getAddress().getPort();
        var limiter = new ExternalApiRateLimiter();
        var wikidata = new WikidataApiClient(RestClient.create(local + "/wikidata"), limiter);
        var commons = new CommonsApiClient(RestClient.create(local + "/commons"), json, limiter);
        var downloads = LocalPhotoDownloads.commons(uploads, local,
                uri -> log.add("GET " + uri.getHost() + uri.getPath()));

        context = new PurgeSqlRecorder(log, this::execute).context(Map.of("custom.upload-path", uploads.toString()),
                DestinationSavePersistenceService.class, CountryCategoryService.class,
                DestinationTranslationSourceMapper.class, DestinationViewDailyMapper.class, DestinationViewClock.class);
        context.registerBean(WikidataAutofillCache.class, () -> new WikidataAutofillCache(wikidata));
        context.registerBean(CommonsPhotoImportService.class, () -> new CommonsPhotoImportService(
                new CommonsPhotoPreviewService(wikidata, commons, context.getBean(WikidataAutofillCache.class)),
                commons, downloads, json, CLOCK, limiter));
        context.registerBean(DestinationCommonsImageManagementService.class);
        service = context.getBean(DestinationCommonsImageManagementService.class);
        log.clear();
    }

    @AfterEach
    void tearDown() {
        if (context != null) context.close();
        if (server != null) server.stop(0);
        if (serverThreads != null) serverThreads.shutdownNow();
    }

    @Test
    void metadataIsRefetchedAndStoredAndExternalRequestsFinishBeforeTheTransaction() throws IOException {
        assertThat(service.addPhotos(DESTINATION_ID, candidates(photo(TOUR, true), photo(VIEW, false)))).isEqualTo(2);

        assertThat(log.subList(0, log.indexOf("begin"))).containsExactlyInAnyOrder(
                "SELECT destinations", "SELECT destination_images",
                "Wikidata P18", "Wikidata P373", "Wikidata sitelinks", "Commons category", "Commons imageinfo",
                "GET " + rendition(TOUR), "GET " + rendition(VIEW));
        assertThat(log.subList(log.indexOf("begin"), log.size())).containsExactly("begin",
                // 여행지 행을 먼저 잠근 뒤 같은 파일이 있는지 다시 확인한다.
                "SELECT destinations", "SELECT destination_image_sources", "SELECT destination_image_sources",
                "SELECT destination_images", "UPDATE destination_images",
                "INSERT destination_images", "INSERT destination_images",
                "INSERT destination_image_sources", "INSERT destination_image_sources", "commit");
        assertThat(requestedWidth).isEqualTo("1920");
        assertThat(images).extracting(DestinationImage::getSourceType, DestinationImage::getIsMain,
                        DestinationImage::getIsSlide, DestinationImage::getOrderIndex, DestinationImage::getDestinationId)
                .containsExactly(tuple("WIKIMEDIA_COMMONS", true, false, 5, DESTINATION_ID),
                        tuple("WIKIMEDIA_COMMONS", false, false, 6, DESTINATION_ID));
        assertThat(images).allSatisfy(image -> assertThat(
                // 내려받은 렌디션을 자르거나 다시 압축하지 않는다.
                uploads.resolve(image.getImageUrl().substring("/uploads/".length()))).hasBinaryContent(original));
        assertThat(newFiles()).hasSize(2);

        assertThat(sources.get(0)).isEqualTo(expectedTourSource());
        assertThat(sources.get(1)).extracting(DestinationImageCommonsSource::getDestinationImageId,
                        DestinationImageCommonsSource::getLicenseName, DestinationImageCommonsSource::getAuthorText,
                        DestinationImageCommonsSource::getAttributionText, DestinationImageCommonsSource::getCommonsFileTitle,
                        DestinationImageCommonsSource::getWikidataQid)
                .containsExactly(101L, "CC BY 4.0", "Artist", "Artist, CC BY 4.0, via Wikimedia Commons",
                        "File:" + VIEW, "Q243");
    }

    private static DestinationImageCommonsSource expectedTourSource() {
        var source = new DestinationImageCommonsSource();
        source.setDestinationImageId(100L);
        source.setSourceName("Wikimedia Commons");
        source.setExternalContentId("M" + pageId(TOUR));
        source.setSourceTitle(TOUR);
        source.setAuthorText("Studio Artist");
        source.setWorkPageUrl("https://commons.wikimedia.org/wiki/File:Tour_Eiffel.jpg");
        source.setOriginalImageUrl("https://upload.wikimedia.org/wikipedia/commons/a/a8/Tour_Eiffel.jpg");
        source.setLicenseType("CREATIVE_COMMONS");
        source.setLicenseName("CC BY-SA 4.0");
        source.setLicenseVersion("4.0");
        source.setLicenseUrl("https://creativecommons.org/licenses/by-sa/4.0/");
        source.setAttributionText("Photo: Studio Paris, CC BY-SA 4.0, via Wikimedia Commons");
        source.setSourceCredit("Own work");
        source.setCustomAttribution("Photo: Studio Paris");
        source.setCreditLinksJson("[{\"label\":\"Studio Artist\",\"url\":\"https://commons.wikimedia.org/wiki/User:A\"}]");
        source.setLicenseEvidenceUrl("https://commons.wikimedia.org/w/index.php?oldid=9001");
        source.setLicenseEvidenceDetail("Commons API extmetadata·템플릿 재조회 · 판별 근거: License=cc-by-sa-4.0"
                + " · LicenseShortName=CC BY-SA 4.0 · LicenseUrl=https://creativecommons.org/licenses/by-sa/4.0"
                + " · 파일 페이지 판본 9001 · 저장 파일: Commons 제공 1920px 폭 렌디션");
        source.setLicenseEvidenceRevisionId(9001L);
        source.setLicenseConditions("저작자·출처·라이선스 표시, 변경사항 표시, 수정물 동일조건변경허락 필요");
        source.setAttributionRequired(true);
        source.setChangesRequired(true);
        source.setShareAlikeRequired(true);
        source.setContentModified(false);
        source.setLicenseCheckedAt(LocalDateTime.of(2026, 9, 25, 10, 0));
        source.setWikidataQid("Q243");
        source.setCommonsFileTitle("File:" + TOUR);
        return source;
    }

    @Test
    void searchedPhotosAreRecheckedInCommonsWithoutWikidataAndStoredWithoutAQid() throws IOException {
        service.addPhotos(DESTINATION_ID, "{\"source\":\"SEARCH\",\"photos\":[" + photo("Anything else.jpg", false) + "]}");

        assertThat(log.subList(0, log.indexOf("begin"))).containsExactlyInAnyOrder("SELECT destinations",
                "SELECT destination_images", "Commons imageinfo", "GET " + rendition("Anything else.jpg"));
        assertThat(sources).extracting(DestinationImageCommonsSource::getWikidataQid,
                        DestinationImageCommonsSource::getCommonsFileTitle, DestinationImageCommonsSource::getLicenseEvidenceRevisionId)
                .containsExactly(tuple(null, "File:Anything else.jpg", 9001L));
        assertThat(newFiles()).hasSize(1);
    }

    @Test
    void theCurrentMainPhotoStaysAndADestinationWithoutOneGetsTheFirstPhoto() {
        service.addPhotos(DESTINATION_ID, candidates(photo(TOUR, false), photo(VIEW, false)));
        assertThat(log).doesNotContain("UPDATE destination_images").endsWith("commit");
        assertThat(images).extracting(DestinationImage::getIsMain).containsExactly(false, false);

        images.clear();
        destinationHasMain = false;
        service.addPhotos(DESTINATION_ID, candidates(photo(TOUR, false), photo(VIEW, false)));
        assertThat(images).extracting(DestinationImage::getIsMain).containsExactly(true, false);
    }

    @Test
    void fivePhotosAreStoredInTheSelectedOrderThreeAtATimeAndSixAreRejectedBeforeAnyRequest() throws IOException {
        String[] five = {photo("C3.jpg", false), photo("C1.jpg", false), photo("C5.jpg", false),
                photo("C2.jpg", false), photo("C4.jpg", false)};
        assertThat(service.addPhotos(DESTINATION_ID, candidates(five))).isEqualTo(5);

        assertThat(sources).extracting(DestinationImageCommonsSource::getSourceTitle)
                .containsExactly("C3.jpg", "C1.jpg", "C5.jpg", "C2.jpg", "C4.jpg");
        assertThat(images).extracting(DestinationImage::getOrderIndex).containsExactly(5, 6, 7, 8, 9);
        assertThat(peakDownloads.get()).isBetween(1, 3);
        assertThat(newFiles()).hasSize(5);

        log.clear();
        String[] six = Arrays.copyOf(five, 6);
        six[5] = photo(VIEW, false);
        assertThatThrownBy(() -> service.addPhotos(DESTINATION_ID, candidates(six)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("최대 5장");
        assertThat(log).containsExactly("SELECT destinations");
        assertThat(newFiles()).hasSize(5);
    }

    @Test
    void photosOutsideTheCandidatesOrWithoutAnAllowedLicenseAreNeverDownloaded() throws IOException {
        assertThatThrownBy(() -> service.addPhotos(DESTINATION_ID, candidates(photo(TOUR, false), photo("Foreign.jpg", false))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("다음 Commons 사진은 자동 저장할 수 없습니다. 선택을 해제한 뒤 다시 등록해 주세요. "
                        + "Foreign.jpg: 현재 Wikidata 후보에 없는 사진입니다. 사진 후보를 다시 불러와 주세요.");
        assertThatThrownBy(() -> service.addPhotos(DESTINATION_ID, candidates(photo(TOUR, false), photo(NON_COMMERCIAL, false))))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining(NON_COMMERCIAL + ": ");

        assertThat(log).noneMatch(event -> event.startsWith("GET ")).doesNotContain("begin");
        assertThat(newFiles()).isEmpty();
    }

    @Test
    void aRegisteredPhotoIsRejectedBeforeAnyExternalRequest() {
        assertThatThrownBy(() -> service.addPhotos(DESTINATION_ID, candidates(photo(TOUR, false), photo(REGISTERED, false))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("이미 이 여행지에 등록된 Commons 사진입니다: " + REGISTERED);

        assertThat(log).containsExactly("SELECT destinations", "SELECT destination_images");
    }

    @Test
    void aPhotoSavedMeanwhileIsRejectedAfterTheLockAndOnlyThisRequestsFilesAreRemoved() throws IOException {
        savedByAnotherRequest = true;

        assertThatThrownBy(() -> service.addPhotos(DESTINATION_ID, candidates(photo(TOUR, false), photo(VIEW, false))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("이미 이 여행지에 등록된 Commons 사진입니다: " + TOUR);

        assertThat(log.subList(log.indexOf("begin"), log.size())).containsExactly(
                "begin", "SELECT destinations", "SELECT destination_image_sources", "rollback");
        assertThat(log).contains("GET " + rendition(TOUR), "GET " + rendition(VIEW));
        assertThat(newFiles()).isEmpty();
    }

    @Test
    void aFailedDownloadRemovesTheOtherFileWithoutOpeningATransaction() throws IOException {
        Throwable failure = catchThrowable(() ->
                service.addPhotos(DESTINATION_ID, candidates(photo(VIEW, false), photo(MISSING_FILE, false))));

        assertThat(failure).isInstanceOf(CommonsPhotoDownloadException.class)
                .hasMessage("Commons 사진을 내려받지 못했습니다: " + MISSING_FILE
                        + ". 잠시 후 다시 시도하거나 이 사진을 제외하고 등록해 주세요. 입력값은 저장되지 않았습니다.");
        assertThat(log).contains("GET " + rendition(VIEW)).doesNotContain("begin");
        assertThat(newFiles()).isEmpty();
    }

    @Test
    void aRateLimitedDownloadKeepsTheProvidersWaitAndRemovesTheOtherFile() throws IOException {
        var limited = catchThrowableOfType(CommonsRateLimitException.class, () ->
                service.addPhotos(DESTINATION_ID, candidates(photo(VIEW, false), photo(LIMITED, false))));

        assertThat(limited.retryAfter()).isBetween(Duration.ofSeconds(19), Duration.ofSeconds(20));
        assertThat(log).contains("GET " + rendition(VIEW), "GET " + rendition(LIMITED)).doesNotContain("begin");
        assertThat(newFiles()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"INSERT destination_images", "INSERT destination_image_sources", "commit"})
    void aFailedSaveRemovesOnlyThisRequestsFilesAndCanBeRetried(String event) throws IOException {
        String selection = candidates(photo(TOUR, true), photo(VIEW, false));
        failAt = event;

        assertThatThrownBy(() -> service.addPhotos(DESTINATION_ID, selection))
                .isExactlyInstanceOf(DataAccessResourceFailureException.class);
        assertThat(log).contains("begin").doesNotContain("commit");
        if (!event.equals("commit")) assertThat(log).endsWith("rollback");
        assertThat(newFiles()).isEmpty();

        failAt = "";
        log.clear();
        images.clear();
        assertThat(service.addPhotos(DESTINATION_ID, selection)).isEqualTo(2);
        assertThat(log).endsWith("commit");
        assertThat(newFiles()).hasSize(2);
    }

    private static String candidates(String... photos) {
        return "{\"qid\":\"Q243\",\"photos\":[" + String.join(",", photos) + "]}";
    }

    /** 관리 화면이 보내는 형식. 주소·저작자·라이선스는 화면에서 받지 않는다. */
    private static String photo(String fileName, boolean main) {
        return "{\"fileName\":\"" + fileName + "\",\"main\":" + main + "}";
    }

    private static String rendition(String fileName) {
        String name = fileName.replace(' ', '_');
        return "thumb.wikimedia.org/wikipedia/commons/thumb/a/a8/" + name + "/1920px-" + name;
    }

    private static int pageId(String fileName) {
        return 1000 + fileName.length();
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
        log.add(statement);
        return switch (mapperMethod) {
            case "findExternalContentIdBySourceType" -> "WIKIDATA".equals(arguments[1]) ? "Q243" : null;
            case "lockDestinationForImageUpdate" -> arguments[0];
            case "countCommonsImageSource" -> savedByAnotherRequest ? 1 : 0;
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
            default -> throw new AssertionError("예상하지 않은 SQL: " + mapperMethod);
        };
    }

    private DestinationImage registeredImage() {
        var image = new DestinationImage();
        image.setOrderIndex(4);
        image.setIsMain(destinationHasMain);
        image.setCommonsFileTitle("File:" + REGISTERED);
        return image;
    }

    private void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        serverThreads = Executors.newCachedThreadPool();
        server.setExecutor(serverThreads);
        server.createContext("/wikidata", this::answerWikidata);
        server.createContext("/commons", this::answerCommons);
        server.createContext("/wikipedia/commons", this::answerFile);
        server.start();
    }

    private void answerWikidata(HttpExchange exchange) throws IOException {
        var query = query(exchange);
        if ("wbgetentities".equals(query.get("action"))) {
            log.add("Wikidata sitelinks");
            respond(exchange, "{\"entities\":{\"Q243\":{\"id\":\"Q243\"}}}");
            return;
        }
        String property = query.get("property");
        log.add("Wikidata " + property);
        respond(exchange, """
                {"claims":{"%s":[{"mainsnak":{"datavalue":{"value":"%s"}}}]}}"""
                .formatted(property, property.equals("P18") ? TOUR : "Eiffel Tower"));
    }

    private void answerCommons(HttpExchange exchange) throws IOException {
        var query = query(exchange);
        var response = json.createObjectNode();
        if (query.containsKey("list")) {
            log.add("Commons category");
            var members = response.putObject("query").putArray("categorymembers");
            CATEGORY.forEach(name -> members.addObject().put("ns", 6).put("title", "File:" + name));
        } else {
            log.add("Commons imageinfo");
            requestedWidth = query.get("iiurlwidth");
            var pages = response.putObject("query").putArray("pages");
            for (String title : query.get("titles").split("\\|")) describe(pages.addObject(), title.substring("File:".length()));
        }
        respond(exchange, json.writeValueAsString(response));
    }

    private static void describe(ObjectNode page, String name) {
        String path = name.replace(' ', '_');
        page.put("title", "File:" + name).put("pageid", pageId(name)).put("lastrevid", 9001);
        ObjectNode info = page.putArray("imageinfo").addObject();
        info.put("mime", "image/jpeg").put("width", 3000).put("height", 2000)
                .put("thumburl", "https://" + rendition(name) + "?utm_source=commons.wikimedia.org")
                .put("url", "https://upload.wikimedia.org/wikipedia/commons/a/a8/" + path + "?utm_source=commons.wikimedia.org")
                .put("descriptionurl", "https://commons.wikimedia.org/wiki/File:" + path);
        ObjectNode metadata = info.putObject("extmetadata");
        boolean tour = name.equals(TOUR);
        String license = tour ? "by-sa" : name.equals(NON_COMMERCIAL) ? "by-nc" : "by";
        value(metadata, "Artist", tour ? "<a href=\"//commons.wikimedia.org/wiki/User:A\">Studio Artist</a>" : "Artist");
        value(metadata, "License", "cc-" + license + "-4.0");
        value(metadata, "LicenseShortName", "CC " + license.toUpperCase() + " 4.0");
        value(metadata, "LicenseUrl", "https://creativecommons.org/licenses/" + license + "/4.0");
        value(metadata, "AttributionRequired", "true");
        if (tour) {
            value(metadata, "Credit", "Own work");
            value(metadata, "Attribution", "Photo: Studio Paris");
        }
    }

    private static void value(ObjectNode metadata, String name, String value) {
        metadata.putObject(name).put("value", value);
    }

    private void answerFile(HttpExchange exchange) throws IOException {
        peakDownloads.accumulateAndGet(downloading.incrementAndGet(), Math::max);
        try {
            String path = exchange.getRequestURI().getPath();
            if (path.contains("Limited")) {
                // 받은 파일이 있는 상태에서 제한되도록 다른 사진을 먼저 보낸다.
                assertThat(viewServed.await(5, TimeUnit.SECONDS)).isTrue();
                exchange.getResponseHeaders().add("Retry-After", "20");
                exchange.sendResponseHeaders(429, -1);
            } else if (path.contains("Missing")) {
                exchange.sendResponseHeaders(404, -1);
            } else {
                Thread.sleep(30);
                exchange.getResponseHeaders().add("Content-Type", "image/jpeg");
                exchange.sendResponseHeaders(200, original.length);
                exchange.getResponseBody().write(original);
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        } finally {
            downloading.decrementAndGet();
            exchange.close();
            viewServed.countDown();
        }
    }

    private static Map<String, String> query(HttpExchange exchange) {
        return UriComponentsBuilder.fromUri(exchange.getRequestURI()).build().getQueryParams().toSingleValueMap()
                .entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey,
                        entry -> URLDecoder.decode(entry.getValue(), StandardCharsets.UTF_8)));
    }

    private static void respond(HttpExchange exchange, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json;charset=UTF-8");
        exchange.sendResponseHeaders(200, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }
}
