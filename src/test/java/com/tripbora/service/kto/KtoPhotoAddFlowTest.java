package com.tripbora.service.kto;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import com.tripbora.model.DestinationImage;
import com.tripbora.repository.destination.DestinationTranslationSourceMapper;
import com.tripbora.repository.destination.DestinationViewDailyMapper;
import com.tripbora.service.destination.DestinationViewClock;
import com.tripbora.service.user.PurgeSqlRecorder;
import jakarta.validation.Validation;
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
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.assertj.core.api.Assertions.tuple;

/**
 * 관리자가 고른 관광사진이 선택값 해석부터 저장까지 지나는 전체 흐름을 DB와 외부 연결 없이 고정한다.
 *
 * <p>실제 서비스를 그대로 조립하고 원본 서버와 TourAPI만 로컬 HTTP 서버로, Mapper만 {@link PurgeSqlRecorder}로
 * 대신한다. 서비스가 놓인 패키지는 기대값에 넣지 않으므로 책임을 옮겨도 기대값은 바뀌지 않아야 한다.
 */
class KtoPhotoAddFlowTest {
    private static final Long DESTINATION_ID = 10L;
    private static final Instant CHECKED_AT = Instant.parse("2026-08-21T03:04:05Z");
    private static final String HOST = "https://tong.visitkorea.or.kr";
    private static final String GALLERY = "/cms2/website/10/gallery.jpg";
    private static final String TYPE_1 = "/cms/resource/10/type1.jpg";
    private static final String TYPE_2 = "/cms/resource/20/type2.jpg";
    private static final String TYPE_3 = "/cms/resource/30/type3.jpg";
    private static final String MISSING = "/cms2/website/99/missing.jpg";
    /** 이 요청과 관계없는 기존 파일. 어떤 실패에서도 남아야 한다. */
    private static final String EXISTING_FILE = "99999999-9999-4999-8999-999999999999.jpg";

    @TempDir Path uploads;

    /** 원본 요청, 트랜잭션, SQL을 일어난 순서대로 남긴다. */
    private final List<String> log = Collections.synchronizedList(new ArrayList<>() {
        @Override public boolean add(String event) {
            if (event.equals(failAt)) throw new DataAccessResourceFailureException("synthetic failure");
            return super.add(event);
        }
    });
    private final List<DestinationImage> images = new ArrayList<>();
    private final List<DestinationImage> sources = new ArrayList<>();
    private String failAt = "";
    private byte[] original;
    private HttpServer server;
    private AnnotationConfigApplicationContext context;
    private DestinationKtoImageManagementService service;

    @BeforeEach
    void setUp() throws IOException {
        var bytes = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(3, 2, BufferedImage.TYPE_INT_RGB), "jpg", bytes);
        original = bytes.toByteArray();
        Files.createDirectories(uploads.resolve("destinations"));
        Files.write(uploads.resolve("destinations").resolve(EXISTING_FILE), original);

        startServer();
        String local = "http://127.0.0.1:" + server.getAddress().getPort();
        var http = new JdkKtoPhotoHttpTransport(Duration.ofSeconds(5), Duration.ofSeconds(5));
        var downloads = new KtoPhotoDownloadService(
                new KtoPhotoUrlValidator(host -> new InetAddress[]{
                        InetAddress.getByAddress(new byte[]{(byte) 203, 0, 113, 10})}),
                uri -> {
                    log.add("GET " + uri.getPath());
                    return http.get(URI.create(local + uri.getRawPath()));
                }, uploads, 10 * 1024);
        var tour = new KtoTourService(RestClient.builder(), new ObjectMapper(), "sample-key", local + "/KorService2");
        context = new PurgeSqlRecorder(log, this::execute).context(
                Map.of("custom.upload-path", uploads.toString()), KtoPhotoImportPersistenceService.class,
                DestinationTranslationSourceMapper.class, DestinationViewDailyMapper.class, DestinationViewClock.class);
        service = new DestinationKtoImageManagementService(
                new KtoPhotoImportService(downloads, tour, Clock.fixed(CHECKED_AT, ZoneOffset.UTC)),
                context.getBean(KtoPhotoImportPersistenceService.class));
    }

    @AfterEach
    void tearDown() {
        if (context != null) context.close();
        if (server != null) server.stop(0);
    }

    @Test
    void sourceLicenseAndMainPhotoAreStoredAndExternalRequestsFinishBeforeTheTransaction() throws IOException {
        add(photo("G-1", GALLERY, "경복궁 전경", "김작가", true), photo("126508", TYPE_3, "근정전", null, false));

        assertThat(log).containsExactly("GET " + GALLERY, "TourAPI", "GET " + TYPE_3, "begin",
                // 새 대표 사진을 넣기 전에 기존 대표 지정을 해제한다.
                "SELECT destination_images", "UPDATE destination_images",
                "INSERT destination_images", "INSERT destination_image_sources",
                "SELECT destination_images",
                "INSERT destination_images", "INSERT destination_image_sources", "commit");
        assertThat(images).extracting(DestinationImage::getSourceType, DestinationImage::getLicenseType,
                        DestinationImage::getExternalContentId, DestinationImage::getSourceTitle,
                        DestinationImage::getPhotographer, DestinationImage::getSourceImageUrl,
                        DestinationImage::getIsMain, DestinationImage::getOrderIndex)
                .containsExactly(
                        tuple("KTO_PHOTO_GALLERY", "KOGL_TYPE_1", "G-1", "경복궁 전경", "김작가",
                                HOST + GALLERY, true, 5),
                        // 3유형은 변형이 금지되므로 유형을 그대로 남긴다.
                        tuple("KTO_TOURAPI", "KOGL_TYPE_3", "126508", "근정전", null, HOST + TYPE_3, false, 6));
        assertThat(images).allSatisfy(image -> {
            assertThat(image.getDestinationId()).isEqualTo(DESTINATION_ID);
            assertThat(image.getSourceName()).isEqualTo("한국관광공사");
            assertThat(image.getLicenseCheckedAt()).isEqualTo(Timestamp.from(CHECKED_AT));
            assertThat(image.getIsSlide()).isFalse();
            // 내려받은 원본을 자르거나 다시 압축하지 않는다.
            assertThat(uploads.resolve(image.getImageUrl().substring("/uploads/".length())))
                    .hasBinaryContent(original);
        });
        assertThat(sources).containsExactlyElementsOf(images);
        assertThat(newFiles()).hasSize(2);
    }

    @Test
    void theCurrentMainPhotoStaysWhenNoneOfTheSelectionIsMain() throws IOException {
        add(photo("126508", TYPE_1, "경복궁", null, false));

        assertThat(log).doesNotContain("UPDATE destination_images").endsWith("commit");
        assertThat(images).extracting(DestinationImage::getIsMain, DestinationImage::getLicenseType)
                .containsExactly(tuple(false, "KOGL_TYPE_1"));
    }

    @Test
    void thirtyPhotosAreStoredInTheSelectedOrderAndMoreAreRejectedBeforeAnyRequest() throws IOException {
        String[] thirty = IntStream.range(0, 30)
                .mapToObj(index -> photo("G-" + index, "/cms2/website/" + index + "/photo.jpg", "사진", null, false))
                .toArray(String[]::new);
        add(thirty);

        assertThat(images).extracting(DestinationImage::getExternalContentId).containsExactlyElementsOf(
                IntStream.range(0, 30).mapToObj(index -> "G-" + index).toList());
        assertThat(images).extracting(DestinationImage::getOrderIndex)
                .containsExactlyElementsOf(IntStream.range(5, 35).boxed().toList());
        assertThat(newFiles()).hasSize(30);

        log.clear();
        String[] tooMany = java.util.Arrays.copyOf(thirty, 31);
        tooMany[30] = photo("G-30", "/cms2/website/30/photo.jpg", "사진", null, false);
        assertThatThrownBy(() -> add(tooMany)).isInstanceOf(InvalidKtoSelectedPhotosException.class);
        assertThat(log).isEmpty();
        assertThat(newFiles()).hasSize(30);
    }

    @Test
    void aPhotoWithoutAnAllowedLicenseIsNeverRequestedAndNothingIsKept() throws IOException {
        var failure = failure(photo("126508", TYPE_1, "경복궁", null, false),
                photo("126508", TYPE_2, "변경 금지", null, false));

        assertThat(failure).extracting(KtoPhotoItemFailureException::position,
                        KtoPhotoItemFailureException::stage, KtoPhotoItemFailureException::title)
                .containsExactly(2, KtoPhotoItemFailureException.Stage.LICENSE, "변경 금지");
        assertThat(log).containsExactly("TourAPI", "GET " + TYPE_1);
        assertThat(newFiles()).isEmpty();
    }

    @Test
    void aFailedDownloadRemovesEarlierFilesWithoutOpeningATransaction() throws IOException {
        var failure = failure(photo("G-1", GALLERY, "경복궁", null, false), photo("G-2", MISSING, "없는 사진", null, false));

        assertThat(failure).extracting(KtoPhotoItemFailureException::position, KtoPhotoItemFailureException::stage)
                .containsExactly(2, KtoPhotoItemFailureException.Stage.DOWNLOAD);
        assertThat(log).containsExactly("GET " + GALLERY, "GET " + MISSING);
        assertThat(newFiles()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"INSERT destination_images", "INSERT destination_image_sources"})
    void aFailedSaveRollsBackRemovesOnlyThisRequestsFilesAndCanBeRetried(String statement) throws IOException {
        String[] selection = {photo("G-1", GALLERY, "경복궁", null, true), photo("126508", TYPE_3, "근정전", null, false)};
        failAt = statement;

        assertThat(failure(selection)).extracting(
                        KtoPhotoItemFailureException::position, KtoPhotoItemFailureException::stage)
                .containsExactly(1, KtoPhotoItemFailureException.Stage.PERSIST);
        assertThat(log).contains("begin").endsWith("rollback").doesNotContain("commit");
        assertThat(newFiles()).isEmpty();

        failAt = "";
        log.clear();
        images.clear();
        add(selection);
        assertThat(log).endsWith("commit");
        assertThat(newFiles()).hasSize(2);
    }

    @Test
    void aFailedCommitRemovesTheFilesAndPassesTheOriginalFailureOn() throws IOException {
        failAt = "commit";

        assertThatThrownBy(() -> add(photo("G-1", GALLERY, "경복궁", null, false)))
                .isExactlyInstanceOf(DataAccessResourceFailureException.class);
        assertThat(newFiles()).isEmpty();
    }

    private void add(String... photos) {
        var parser = new KtoSelectedPhotoRequestParser(
                new ObjectMapper(), Validation.buildDefaultValidatorFactory().getValidator());
        service.addPhotos(DESTINATION_ID, parser.parse("[" + String.join(",", photos) + "]"));
    }

    private KtoPhotoItemFailureException failure(String... photos) {
        return catchThrowableOfType(KtoPhotoItemFailureException.class, () -> add(photos));
    }

    /** 관리 화면이 보내는 형식. 출처와 라이선스는 화면에서 받지 않는다. */
    private static String photo(String contentId, String path, String title, String photographer, boolean main) {
        return """
                {"externalContentId":"%s","imageUrl":"%s","title":"%s","photographer":%s,"isMain":%s}"""
                .formatted(contentId, HOST + path, title, photographer == null ? null : '"' + photographer + '"', main);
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
        if (statement.startsWith("SELECT")) {
            var existing = new DestinationImage();
            existing.setOrderIndex(4);
            var stored = new ArrayList<>(List.of(existing));
            stored.addAll(images);
            return stored;
        }
        if (statement.equals("INSERT destination_images")) {
            var image = (DestinationImage) arguments[0];
            image.setId(100L + images.size());
            images.add(image);
        }
        if (statement.equals("INSERT destination_image_sources")) sources.add((DestinationImage) arguments[0]);
        return null;
    }

    private void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/cms", exchange -> {
            boolean missing = exchange.getRequestURI().getPath().equals(MISSING);
            exchange.getResponseHeaders().add("Content-Type", "image/jpeg");
            exchange.sendResponseHeaders(missing ? 404 : 200, missing ? -1 : original.length);
            if (!missing) exchange.getResponseBody().write(original);
            exchange.close();
        });
        server.createContext("/KorService2", exchange -> {
            boolean common = exchange.getRequestURI().getPath().endsWith("/detailCommon2");
            if (common) log.add("TourAPI");
            byte[] body = """
                    {"response":{"header":{"resultCode":"0000","resultMsg":"OK"},"body":{"items":{"item":[%s]}}}}"""
                    .formatted(common
                            ? "{\"title\":\"경복궁\",\"firstimage\":\"" + HOST + TYPE_1 + "\",\"cpyrhtDivCd\":\"Type1\"}"
                            : "{\"originimgurl\":\"" + HOST + TYPE_2 + "\",\"cpyrhtDivCd\":\"Type2\"},"
                            + "{\"originimgurl\":\"" + HOST + TYPE_3 + "\",\"cpyrhtDivCd\":\"Type3\"}")
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json;charset=UTF-8");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
    }
}
