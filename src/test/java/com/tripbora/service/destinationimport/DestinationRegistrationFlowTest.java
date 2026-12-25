package com.tripbora.service.destinationimport;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.tripbora.dto.DestinationForm;
import com.tripbora.dto.kto.KtoSelectedPhotoRequest;
import com.tripbora.model.CountryCategory;
import com.tripbora.model.Destination;
import com.tripbora.model.DestinationDuplicateIndexRow;
import com.tripbora.model.DestinationImage;
import com.tripbora.model.DestinationImageCommonsSource;
import com.tripbora.model.DestinationTranslation;
import com.tripbora.model.DestinationTranslationSource;
import com.tripbora.model.DestinationType;
import com.tripbora.repository.destination.DestinationTranslationSourceMapper;
import com.tripbora.repository.destination.DestinationViewDailyMapper;
import com.tripbora.service.category.CountryCategoryService;
import com.tripbora.service.destination.DestinationDuplicateService;
import com.tripbora.service.destination.DestinationSavePersistenceService;
import com.tripbora.service.destination.DestinationViewClock;
import com.tripbora.service.destination.DuplicateDestinationException;
import com.tripbora.service.destination.DuplicateTourApiDestinationException;
import com.tripbora.service.destination.DuplicateWikidataDestinationException;
import com.tripbora.service.kto.InvalidKtoSelectedPhotosException;
import com.tripbora.service.kto.KtoPhotoDownloadService;
import com.tripbora.service.kto.KtoPhotoImportPersistenceService;
import com.tripbora.service.kto.KtoPhotoImportService;
import com.tripbora.service.kto.KtoPhotoItemFailureException;
import com.tripbora.service.kto.KtoTourService;
import com.tripbora.service.kto.LocalPhotoDownloads;
import com.tripbora.service.user.PurgeSqlRecorder;
import com.tripbora.service.wikidata.CommonsPhotoDownloadException;
import com.tripbora.service.wikidata.LocalWikimedia;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.client.RestClient;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.util.UriComponentsBuilder;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.assertj.core.api.Assertions.tuple;

/**
 * 여행지 한 곳의 등록이 입력 검증부터 저장까지 지나는 전체 흐름을 DB와 외부 연결 없이 고정한다.
 *
 * <p>실제 서비스를 그대로 조립하고 TourAPI·Wikidata·Wikipedia·Commons·원본 서버만 로컬 HTTP 서버로,
 * Mapper만 {@link PurgeSqlRecorder}로 대신한다. 서비스가 놓인 패키지는 기대값에 넣지 않으므로
 * 책임을 옮겨도 기대값은 바뀌지 않아야 한다.
 */
class DestinationRegistrationFlowTest {
    private static final Long ADMIN = 7L;
    private static final Long DESTINATION_ID = 42L;
    private static final String KTO_HOST = "https://tong.visitkorea.or.kr";
    private static final String GALLERY = "/cms2/website/10/gallery.jpg";
    private static final String TYPE_3 = "/cms/resource/30/type3.jpg";
    private static final String MISSING = "/cms2/website/99/missing.jpg";
    private static final String TOUR = "Tour Eiffel.jpg";
    private static final String VIEW = "Other view.jpg";
    private static final String MISSING_FILE = "Missing file.jpg";
    private static final String KOREAN_TEXT = "에펠탑은 파리에 있는 철탑이다.\n1889년에 세웠다.";
    private static final String ENGLISH_TEXT = "The Eiffel Tower is a tower in Paris.";
    /** 이 요청과 관계없는 기존 파일. 어떤 실패에서도 남아야 한다. */
    private static final String EXISTING_FILE = "99999999-9999-4999-8999-999999999999.jpg";

    @TempDir Path uploads;

    /** 외부 요청, 트랜잭션, SQL을 일어난 순서대로 남긴다. Wikidata 재검증끼리의 순서는 병렬이라 정해지지 않는다. */
    private final List<String> log = Collections.synchronizedList(new ArrayList<>() {
        @Override public boolean add(String event) {
            if (event.equals(failAt)) throw new DataAccessResourceFailureException("synthetic failure");
            return super.add(event);
        }
    });
    private final List<Destination> destinations = new ArrayList<>();
    private final List<DestinationTranslation> translations = new ArrayList<>();
    private final List<DestinationTranslationSource> translationSources = new ArrayList<>();
    private final List<DestinationImage> images = new ArrayList<>();
    private final List<DestinationImage> imageSources = new ArrayList<>();
    private final List<DestinationImageCommonsSource> commonsSources = new ArrayList<>();
    /** 이미 등록된 여행지의 이름 색인. */
    private final List<DestinationDuplicateIndexRow> registered = new ArrayList<>();
    private final ObjectMapper json = new ObjectMapper();
    private volatile String failAt = "";
    /** 같은 외부 ID가 이미 저장돼 있다. */
    private boolean savedByAnotherRequest;
    /** 사전 확인을 통과한 뒤, 이 요청의 트랜잭션이 시작되기 전에 같은 외부 ID가 저장된다. */
    private boolean savedAfterPreCheck;
    private byte[] original;
    private HttpServer server;
    private ExecutorService serverThreads;
    private AnnotationConfigApplicationContext context;
    private DestinationSaveOrchestrationService service;

    @BeforeEach
    void setUp() throws IOException {
        var bytes = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(3, 2, BufferedImage.TYPE_INT_RGB), "jpg", bytes);
        original = bytes.toByteArray();
        Files.createDirectories(uploads.resolve("destinations"));
        Files.write(uploads.resolve("destinations").resolve(EXISTING_FILE), original);

        startServer();
        String local = "http://127.0.0.1:" + server.getAddress().getPort();
        KtoPhotoDownloadService downloads = LocalPhotoDownloads.commons(uploads, local,
                uri -> log.add("GET " + uri.getPath()));
        context = new PurgeSqlRecorder(log, this::execute).context(Map.of("custom.upload-path", uploads.toString()),
                DestinationSavePersistenceService.class, KtoPhotoImportPersistenceService.class,
                DestinationDuplicateService.class, CountryCategoryService.class,
                DestinationTranslationSourceMapper.class, DestinationViewDailyMapper.class, DestinationViewClock.class);
        context.registerBean(KtoPhotoImportService.class, () -> new KtoPhotoImportService(downloads,
                new KtoTourService(RestClient.builder(), json, "sample-key", local + "/KorService2")));
        LocalWikimedia.register(context, local, downloads, json);
        context.registerBean(DestinationSaveOrchestrationService.class);
        service = context.getBean(DestinationSaveOrchestrationService.class);
        log.clear();
    }

    @AfterEach
    void tearDown() {
        if (context != null) context.close();
        if (server != null) server.stop(0);
        if (serverThreads != null) serverThreads.shutdownNow();
    }

    @Test
    void aManualRegistrationIsSavedInOneTransactionWithoutExternalRequestsOrADuplicateCheck() throws IOException {
        registered.add(nearby("경복궁"));
        var form = koreanForm("경복궁");
        form.setCategoryIds(new ArrayList<>(List.of(5L, 3L)));
        form.setMain(true);
        form.setImages(new MultipartFile[]{upload()});

        assertThat(service.registerDestination(form, ADMIN, List.of())).isEqualTo(DESTINATION_ID);

        assertThat(log).containsExactly("begin",
                "INSERT destinations", "INSERT destination_translations",
                "INSERT destination_categories", "INSERT destination_categories", "UPDATE destination_categories",
                "SELECT destination_images", "UPDATE destination_images", "INSERT destination_images", "commit");
        assertThat(destinations).extracting(Destination::getSourceType, Destination::getExternalContentId,
                        Destination::getUserID, Destination::getRegionId)
                .containsExactly(tuple("ADMIN", null, ADMIN, 3L));
        assertThat(images).extracting(DestinationImage::getIsMain, DestinationImage::getSourceType)
                .containsExactly(tuple(true, null));
        assertThat(newFiles()).hasSize(1);
    }

    @Test
    void aTourApiRegistrationChecksDuplicatesThenDownloadsAndSavesTheContentIdWithItsPhotos() throws IOException {
        var form = koreanForm("경복궁");
        form.setKtoContentId(" 126508 ");

        assertThat(service.registerDestination(form, ADMIN,
                List.of(kto("G-1", GALLERY, true), kto("126508", TYPE_3, false)))).isEqualTo(DESTINATION_ID);

        assertThat(log).containsExactly("SELECT destinations", "GET " + GALLERY, "TourAPI", "GET " + TYPE_3, "begin",
                // 저장 트랜잭션 안에서 같은 contentId를 다시 확인한다.
                "SELECT destinations", "INSERT destinations", "INSERT destination_translations",
                "SELECT destination_images", "UPDATE destination_images",
                "INSERT destination_images", "INSERT destination_image_sources",
                "SELECT destination_images", "INSERT destination_images", "INSERT destination_image_sources", "commit");
        assertThat(destinations).extracting(Destination::getSourceType, Destination::getExternalContentId)
                .containsExactly(tuple("KTO_TOURAPI", "126508"));
        assertThat(images).extracting(DestinationImage::getDestinationId, DestinationImage::getSourceType,
                        DestinationImage::getLicenseType, DestinationImage::getExternalContentId,
                        DestinationImage::getSourceTitle, DestinationImage::getPhotographer,
                        DestinationImage::getSourceImageUrl, DestinationImage::getIsMain, DestinationImage::getOrderIndex)
                .containsExactly(
                        tuple(DESTINATION_ID, "KTO_PHOTO_GALLERY", "KOGL_TYPE_1", "G-1", "사진", "촬영자",
                                KTO_HOST + GALLERY, true, 0),
                        tuple(DESTINATION_ID, "KTO_TOURAPI", "KOGL_TYPE_3", "126508", "사진", "촬영자",
                                KTO_HOST + TYPE_3, false, 1));
        assertThat(images).allSatisfy(image -> assertThat(image.getLicenseCheckedAt()).isNotNull());
        assertThat(imageSources).containsExactlyElementsOf(images);
        assertThat(newFiles()).hasSize(2);
    }

    @Test
    void aWikidataRegistrationRevalidatesEverythingBeforeTheTransactionAndStoresEverySource() throws IOException {
        var form = wikidataForm(commons(photo(TOUR, false), photo(VIEW, true)));
        form.setWikidataQid(" q243 ");

        assertThat(service.registerDestination(form, ADMIN, List.of())).isEqualTo(DESTINATION_ID);

        int begin = log.indexOf("begin");
        // 등록된 QID인지와 공통 중복 판별을 먼저 하고, 지역을 확인한 뒤에만 외부에 요청한다.
        assertThat(log.subList(0, 7)).containsExactly("SELECT destinations", "SELECT destinations",
                "SELECT country_categories", "SELECT country_categories", "SELECT country_categories",
                "SELECT country_categories", "SELECT country_categories");
        assertThat(log.subList(7, begin)).startsWith("Wikidata Q243").containsExactlyInAnyOrder(
                "Wikidata Q243", "Wikidata Q142", "SELECT country_categories", "SELECT country_categories",
                "Wikipedia ko", "Wikipedia en", "Commons category", "Commons imageinfo",
                "GET " + rendition(TOUR), "GET " + rendition(VIEW));
        assertThat(log.subList(begin, log.size())).containsExactly("begin",
                "SELECT destinations", "INSERT destinations",
                "INSERT destination_translations", "INSERT destination_translations",
                "SELECT destination_translations", "INSERT destination_translation_sources",
                "SELECT destination_translations", "INSERT destination_translation_sources",
                "SELECT destination_image_sources", "SELECT destination_image_sources",
                "SELECT destination_images", "INSERT destination_images",
                "UPDATE destination_images", "INSERT destination_images",
                "INSERT destination_image_sources", "INSERT destination_image_sources", "commit");

        assertThat(destinations).extracting(Destination::getSourceType, Destination::getExternalContentId)
                .containsExactly(tuple("WIKIDATA", "Q243"));
        assertThat(translationSources).extracting(DestinationTranslationSource::getSourceLanguage,
                        DestinationTranslationSource::getDestinationTranslationId, DestinationTranslationSource::getWikidataQid,
                        DestinationTranslationSource::getSourceTitle, DestinationTranslationSource::getSourceUrl,
                        DestinationTranslationSource::getSourceRevisionId, DestinationTranslationSource::getLicenseName,
                        DestinationTranslationSource::getLicenseUrl, DestinationTranslationSource::getAttributionText,
                        DestinationTranslationSource::isContentModified,
                        source -> HexFormat.of().formatHex(source.getOriginalContentSha256()))
                .containsExactlyInAnyOrder(
                        // 화면이 줄바꿈을 CRLF로 보내도 원문과 같은 내용으로 본다.
                        tuple("ko", 500L, "Q243", "에펠탑", "https://ko.wikipedia.org/wiki/Eiffel?oldid=101", 101L,
                                "CC BY-SA 4.0", "https://creativecommons.org/licenses/by-sa/4.0/",
                                "Wikipedia contributors", false,
                                "57833f452d3a9817203859745794db6f836b6d08db241273ac81b4f35b10909c"),
                        tuple("en", 501L, "Q243", "Eiffel Tower", "https://en.wikipedia.org/wiki/Eiffel?oldid=102", 102L,
                                "CC BY-SA 4.0", "https://creativecommons.org/licenses/by-sa/4.0/",
                                "Wikipedia contributors", true,
                                "bb4c6d762a07b7ece4c41c98300feb9e8528dc9452131220f0433f47d3332078"));
        assertThat(images).extracting(DestinationImage::getSourceType, DestinationImage::getIsMain,
                        DestinationImage::getOrderIndex)
                .containsExactly(tuple("WIKIMEDIA_COMMONS", false, 0), tuple("WIKIMEDIA_COMMONS", true, 1));
        assertThat(commonsSources).extracting(DestinationImageCommonsSource::getDestinationImageId,
                        DestinationImageCommonsSource::getCommonsFileTitle, DestinationImageCommonsSource::getWikidataQid,
                        DestinationImageCommonsSource::getLicenseName, DestinationImageCommonsSource::getAuthorText,
                        DestinationImageCommonsSource::getLicenseEvidenceRevisionId)
                .containsExactly(tuple(100L, "File:" + TOUR, "Q243", "CC BY 4.0", "Artist", 9001L),
                        tuple(101L, "File:" + VIEW, "Q243", "CC BY 4.0", "Artist", 9001L));
        assertThat(newFiles()).hasSize(2);
    }

    @Test
    void aWikidataRegistrationWithoutAChosenMainPhotoUsesTheFirstOneUnlessAnUploadIsTheMain() {
        service.registerDestination(wikidataForm(commons(photo(TOUR, false), photo(VIEW, false))), ADMIN, List.of());
        assertThat(images).extracting(DestinationImage::getIsMain).containsExactly(true, false);

        images.clear();
        var form = wikidataForm(commons(photo(TOUR, false), photo(VIEW, false)));
        form.setMain(true);
        form.setImages(new MultipartFile[]{upload()});
        service.registerDestination(form, ADMIN, List.of());
        assertThat(images).extracting(DestinationImage::getSourceType, DestinationImage::getIsMain).containsExactly(
                tuple(null, true), tuple("WIKIMEDIA_COMMONS", false), tuple("WIKIMEDIA_COMMONS", false));
    }

    @Test
    void aRegisteredExternalIdIsRejectedBeforeAnyExternalRequestEvenIfAcknowledged() {
        var row = nearby("다른 이름");
        row.setSourceType("KTO_TOURAPI");
        row.setExternalContentId("126508");
        registered.add(row);
        var tour = koreanForm("경복궁");
        tour.setKtoContentId("126508");
        tour.setAllowPossibleDuplicate(true);

        var duplicate = catchThrowableOfType(DuplicateDestinationException.class,
                () -> service.registerDestination(tour, ADMIN, List.of(kto("G-1", GALLERY, true))));
        assertThat(duplicate.getCheck().confirmed()).isTrue();
        assertThat(duplicate.getCheck().destinationId()).isEqualTo(5L);
        assertThat(log).containsExactly("SELECT destinations");

        log.clear();
        savedByAnotherRequest = true;
        assertThatThrownBy(() -> service.registerDestination(wikidataForm(commons(photo(TOUR, true))), ADMIN, List.of()))
                .isInstanceOf(DuplicateWikidataDestinationException.class);
        assertThat(log).containsExactly("SELECT destinations");
    }

    @Test
    void aPossibleDuplicateNeedsAnAcknowledgementAndImportedRowsAreCheckedWithoutAnExternalId() {
        registered.add(nearby("경복궁"));
        var tour = koreanForm("경복궁");
        tour.setKtoContentId("126508");
        var imported = koreanForm("경복궁");

        assertThat(catchThrowableOfType(DuplicateDestinationException.class,
                () -> service.registerDestination(tour, ADMIN, List.of(kto("G-1", GALLERY, true))))
                .getCheck().needsReview()).isTrue();
        assertThat(catchThrowableOfType(DuplicateDestinationException.class,
                () -> service.registerImportedDestination(imported, ADMIN)).getCheck().needsReview()).isTrue();
        assertThat(log).containsExactly("SELECT destinations", "SELECT destinations");

        tour.setAllowPossibleDuplicate(true);
        assertThat(service.registerDestination(tour, ADMIN, List.of())).isEqualTo(DESTINATION_ID);
        imported.setAllowPossibleDuplicate(true);
        log.clear();
        assertThat(service.registerImportedDestination(imported, ADMIN)).isEqualTo(DESTINATION_ID);
        assertThat(log).containsExactly("SELECT destinations", "begin", "INSERT destinations",
                "INSERT destination_translations", "commit");
        assertThat(destinations).extracting(Destination::getSourceType, Destination::getExternalContentId)
                .containsExactly(tuple("KTO_TOURAPI", "126508"), tuple("ADMIN", null));
    }

    @Test
    void anImportedQidIsRevalidatedAndSavedLikeTheSingleRegistration() {
        assertThat(service.registerImportedDestination(wikidataForm(""), ADMIN)).isEqualTo(DESTINATION_ID);

        assertThat(log).contains("Wikidata Q243", "Wikipedia ko").doesNotContain("Commons imageinfo").endsWith("commit");
        assertThat(translationSources).hasSize(2);
        assertThat(images).isEmpty();
    }

    @Test
    void anExternalIdSavedMeanwhileRollsBackAndRemovesOnlyThisRequestsFiles() throws IOException {
        var tour = koreanForm("경복궁");
        tour.setKtoContentId("126508");
        savedByAnotherRequest = true;
        assertThatThrownBy(() -> service.registerDestination(tour, ADMIN, List.of(kto("G-1", GALLERY, true))))
                .isInstanceOf(DuplicateTourApiDestinationException.class);
        assertThat(log).containsExactly("SELECT destinations", "GET " + GALLERY,
                "begin", "SELECT destinations", "rollback");
        assertThat(newFiles()).isEmpty();

        log.clear();
        savedAfterPreCheck = true;
        assertThatThrownBy(() -> service.registerDestination(wikidataForm(commons(photo(TOUR, true))), ADMIN, List.of()))
                .isInstanceOf(DuplicateWikidataDestinationException.class);
        assertThat(log).contains("GET " + rendition(TOUR)).endsWith("begin", "SELECT destinations", "rollback");
        assertThat(newFiles()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"INSERT destinations", "INSERT destination_translations", "INSERT destination_images",
            "INSERT destination_image_sources", "commit"})
    void aFailedTourApiSaveRollsBackRemovesTheFilesAndCanBeRetried(String event) throws IOException {
        var form = koreanForm("경복궁");
        form.setKtoContentId("126508");
        var photos = List.of(kto("G-1", GALLERY, true), kto("126508", TYPE_3, false));
        failAt = event;

        Throwable failure = catchThrowable(() -> service.registerDestination(form, ADMIN, photos));

        if (event.startsWith("INSERT destination_image")) {
            assertThat(failure).isInstanceOf(KtoPhotoItemFailureException.class);
            assertThat(((KtoPhotoItemFailureException) failure).position()).isEqualTo(1);
            assertThat(((KtoPhotoItemFailureException) failure).stage()).isEqualTo(KtoPhotoItemFailureException.Stage.PERSIST);
        } else {
            assertThat(failure).isExactlyInstanceOf(DataAccessResourceFailureException.class);
        }
        assertNothingWasKeptAndRetry(event, () -> service.registerDestination(form, ADMIN, photos), 2);
    }

    @ParameterizedTest
    @ValueSource(strings = {"INSERT destinations", "INSERT destination_translations",
            "INSERT destination_translation_sources", "INSERT destination_images", "INSERT destination_image_sources",
            "commit"})
    void aFailedWikidataSaveRollsBackRemovesTheFilesAndCanBeRetried(String event) throws IOException {
        var form = wikidataForm(commons(photo(TOUR, true), photo(VIEW, false)));
        failAt = event;

        assertThatThrownBy(() -> service.registerDestination(form, ADMIN, List.of()))
                .isExactlyInstanceOf(DataAccessResourceFailureException.class);
        assertNothingWasKeptAndRetry(event, () -> service.registerDestination(form, ADMIN, List.of()), 2);
    }

    @ParameterizedTest
    @ValueSource(strings = {"INSERT destination_images", "commit"})
    void aFailedManualSaveRemovesTheUploadedFileAndCanBeRetried(String event) throws IOException {
        var form = koreanForm("경복궁");
        form.setImages(new MultipartFile[]{upload()});
        failAt = event;

        assertThatThrownBy(() -> service.registerDestination(form, ADMIN, List.of()))
                .isExactlyInstanceOf(DataAccessResourceFailureException.class);
        assertNothingWasKeptAndRetry(event, () -> service.registerDestination(form, ADMIN, List.of()), 1);
    }

    private void assertNothingWasKeptAndRetry(String event, Runnable registration, int files) throws IOException {
        assertThat(log).contains("begin").doesNotContain("commit");
        if (!event.equals("commit")) assertThat(log).endsWith("rollback");
        assertThat(newFiles()).isEmpty();

        failAt = "";
        log.clear();
        images.clear();
        registration.run();
        assertThat(log).endsWith("commit");
        assertThat(newFiles()).hasSize(files);
    }

    @Test
    void failedPreparationNeverOpensATransactionAndRemovesTheFilesAlreadyDownloaded() throws IOException {
        var tour = koreanForm("경복궁");
        tour.setKtoContentId("126508");
        var download = catchThrowableOfType(KtoPhotoItemFailureException.class, () -> service.registerDestination(
                tour, ADMIN, List.of(kto("G-1", GALLERY, true), kto("G-2", MISSING, false))));
        assertThat(download.position()).isEqualTo(2);
        assertThat(download.stage()).isEqualTo(KtoPhotoItemFailureException.Stage.DOWNLOAD);

        assertThatThrownBy(() -> service.registerDestination(
                wikidataForm(commons(photo(TOUR, true), photo(MISSING_FILE, false))), ADMIN, List.of()))
                .isInstanceOf(CommonsPhotoDownloadException.class)
                .hasMessage("Commons 사진을 내려받지 못했습니다: " + MISSING_FILE
                        + ". 잠시 후 다시 시도하거나 이 사진을 제외하고 등록해 주세요. 입력값은 저장되지 않았습니다.");

        // 다른 재검증이 실패해도 함께 진행한 다운로드가 끝나기를 기다려 지운다.
        var stale = wikidataForm(commons(photo(TOUR, true)));
        stale.setWikipediaRevisionIds(Arrays.asList(100L, null, null, null, null));
        assertThatThrownBy(() -> service.registerDestination(stale, ADMIN, List.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("한국어 Wikipedia 문서·판본·라이선스가 바뀌었거나 불완전합니다. 후보를 다시 선택해 적용해 주세요.");

        assertThat(log).doesNotContain("begin");
        assertThat(newFiles()).isEmpty();
    }

    @Test
    void conflictingSelectionsAreRejectedBeforeAnyExternalRequest() {
        var uploadMain = koreanForm("경복궁");
        uploadMain.setMain(true);
        uploadMain.setImages(new MultipartFile[]{upload()});
        assertThatThrownBy(() -> service.registerDestination(uploadMain, ADMIN, List.of(kto("G-1", GALLERY, true))))
                .isInstanceOf(InvalidKtoSelectedPhotosException.class)
                .hasMessage("선택한 관광사진 정보가 올바르지 않습니다.");

        var both = wikidataForm("");
        both.setKtoContentId("126508");
        assertThatThrownBy(() -> service.registerDestination(both, ADMIN, List.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Wikidata 후보와 TourAPI 후보를 함께 연결할 수 없습니다. 하나만 선택해 주세요.");

        var invalid = koreanForm("경복궁");
        invalid.setKtoContentId("12A");
        assertThatThrownBy(() -> service.registerDestination(invalid, ADMIN, List.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("TourAPI contentId 형식이 올바르지 않습니다. TourAPI 후보를 다시 선택해 주세요.");

        var withoutCandidate = koreanForm("에펠탑");
        withoutCandidate.setWikipediaRevisionIds(Arrays.asList(101L, null, null, null, null));
        assertThatThrownBy(() -> service.registerDestination(withoutCandidate, ADMIN, List.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Wikipedia 설명을 저장하려면 Wikidata 후보를 먼저 적용해 주세요.");
        assertThat(log).isEmpty();

        assertThatThrownBy(() -> service.registerDestination(wikidataForm(""), ADMIN, List.of(kto("G-1", GALLERY, true))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Wikidata 등록에서는 KTO 관광사진을 함께 선택할 수 없습니다.");
        assertThat(log).containsExactly("SELECT destinations", "SELECT destinations");
    }

    private static DestinationForm koreanForm(String name) {
        var form = new DestinationForm();
        form.setType(DestinationType.ATTRACTION);
        form.setSeason("ALL_SEASONS");
        form.setRegionId(3L);
        form.setLatitude(new BigDecimal("48.8584"));
        form.setLongitude(new BigDecimal("2.2945"));
        form.getTranslations().get(0).setName(name);
        return form;
    }

    /** 한국어는 원문 그대로, 영어는 관리자가 고친 설명을 보낸다. */
    private static DestinationForm wikidataForm(String commonsSelection) {
        var form = koreanForm("에펠탑");
        form.setWikidataQid("Q243");
        form.setCommonsSelectedPhotosJson(commonsSelection);
        form.setWikipediaRevisionIds(Arrays.asList(101L, 102L, null, null, null));
        form.getTranslations().get(0).setDescription(KOREAN_TEXT.replace("\n", "\r\n"));
        form.getTranslations().get(1).setName("Eiffel Tower");
        form.getTranslations().get(1).setDescription(ENGLISH_TEXT + " Edited.");
        return form;
    }

    private static KtoSelectedPhotoRequest kto(String contentId, String path, boolean main) {
        return new KtoSelectedPhotoRequest(contentId, KTO_HOST + path, "사진", "촬영자", main);
    }

    private static String commons(String... photos) {
        return "{\"qid\":\"Q243\",\"photos\":[" + String.join(",", photos) + "]}";
    }

    private static String photo(String fileName, boolean main) {
        return "{\"fileName\":\"" + fileName + "\",\"main\":" + main + "}";
    }

    private static String rendition(String fileName) {
        String name = fileName.replace(' ', '_');
        return "/wikipedia/commons/thumb/a/a8/" + name + "/1920px-" + name;
    }

    private MultipartFile upload() {
        return new MockMultipartFile("images", "direct.jpg", "image/jpeg", original);
    }

    private static DestinationDuplicateIndexRow nearby(String name) {
        var row = new DestinationDuplicateIndexRow();
        row.setDestinationId(5L);
        row.setRegionId(3L);
        row.setLatitude(new BigDecimal("48.8590"));
        row.setLongitude(new BigDecimal("2.2945"));
        row.setSourceType("ADMIN");
        row.setLanguageCode("ko");
        row.setName(name);
        return row;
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
            case "findDuplicateIndex" -> registered;
            case "countByExternalContentId" ->
                    savedByAnotherRequest && !savedAfterPreCheck || savedAfterPreCheck && log.contains("begin") ? 1 : 0;
            case "selectById" -> switch (((Long) arguments[0]).intValue()) {
                case 3 -> region(3L, "파리", 2L, 3);
                case 2 -> region(2L, "프랑스", 1L, 2);
                default -> region(1L, "유럽", null, 1);
            };
            case "selectCourseCountries" -> List.of(region(9L, "대한민국", null, 1), region(2L, "프랑스", 1L, 2));
            case "findByDepth" -> Integer.valueOf(1).equals(arguments[0])
                    ? List.of(region(1L, "유럽", null, 1), region(9L, "대한민국", null, 1))
                    : List.of(region(2L, "프랑스", 1L, 2));
            case "selectByParentId" -> List.of(region(3L, "파리", 2L, 3));
            case "insertDestination" -> {
                var destination = (Destination) arguments[0];
                destination.setId(DESTINATION_ID);
                destinations.add(destination);
                yield null;
            }
            case "insertTranslation" -> {
                translations.add((DestinationTranslation) arguments[0]);
                yield null;
            }
            case "findTranslationByDestinationAndLanguage" -> {
                var translation = new DestinationTranslation();
                translation.setId("ko".equals(arguments[1]) ? 500L : 501L);
                yield translation;
            }
            case "insert" -> {
                translationSources.add((DestinationTranslationSource) arguments[0]);
                yield null;
            }
            case "markMainCategory" -> 1;
            case "findImagesByDestinationId" -> List.copyOf(images);
            case "countCommonsImageSource" -> 0;
            case "insertImage" -> {
                var image = (DestinationImage) arguments[0];
                image.setId(100L + images.size());
                images.add(image);
                yield null;
            }
            case "insertImageSource" -> {
                imageSources.add((DestinationImage) arguments[0]);
                yield null;
            }
            case "insertCommonsImageSource" -> {
                commonsSources.add((DestinationImageCommonsSource) arguments[0]);
                yield null;
            }
            case "clearMainImagesByDestinationId", "insertDestinationCategory" -> null;
            default -> throw new AssertionError("예상하지 않은 SQL: " + mapperMethod);
        };
    }

    private static CountryCategory region(Long id, String name, Long parentId, int depth) {
        var region = new CountryCategory();
        region.setId(id);
        region.setRegionName(name);
        region.setParentId(parentId);
        region.setDepth(depth);
        return region;
    }

    private void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        serverThreads = Executors.newCachedThreadPool();
        server.setExecutor(serverThreads);
        server.createContext("/cms", this::answerFile);
        server.createContext("/wikipedia/commons", this::answerFile);
        server.createContext("/KorService2", this::answerTourApi);
        server.createContext("/wikidata", this::answerWikidata);
        server.createContext("/pedia", this::answerWikipedia);
        server.createContext("/commons", this::answerCommons);
        server.start();
    }

    private void answerFile(HttpExchange exchange) throws IOException {
        boolean missing = exchange.getRequestURI().getPath().toLowerCase().contains("missing");
        exchange.getResponseHeaders().add("Content-Type", "image/jpeg");
        exchange.sendResponseHeaders(missing ? 404 : 200, missing ? -1 : original.length);
        if (!missing) exchange.getResponseBody().write(original);
        exchange.close();
    }

    private void answerTourApi(HttpExchange exchange) throws IOException {
        boolean common = exchange.getRequestURI().getPath().endsWith("/detailCommon2");
        if (common) log.add("TourAPI");
        respond(exchange, """
                {"response":{"header":{"resultCode":"0000","resultMsg":"OK"},"body":{"items":{"item":[%s]}}}}"""
                .formatted(common ? "{\"title\":\"경복궁\"}"
                        : "{\"originimgurl\":\"" + KTO_HOST + TYPE_3 + "\",\"cpyrhtDivCd\":\"Type3\"}"));
    }

    private void answerWikidata(HttpExchange exchange) throws IOException {
        String qid = query(exchange).get("ids");
        log.add("Wikidata " + qid);
        respond(exchange, qid.equals("Q142")
                ? "{\"entities\":{\"Q142\":{\"id\":\"Q142\",\"labels\":{\"ko\":{\"language\":\"ko\",\"value\":\"프랑스\"}}}}}"
                : """
                {"entities":{"Q243":{"id":"Q243","claims":{
                  "P17":[{"mainsnak":{"datavalue":{"value":{"id":"Q142"}}}}],
                  "P18":[{"mainsnak":{"datavalue":{"value":"%s"}}}],
                  "P373":[{"mainsnak":{"datavalue":{"value":"Eiffel Tower"}}}],
                  "P625":[{"mainsnak":{"datavalue":{"value":{"latitude":48.8584,"longitude":2.2945}}}}]},
                 "sitelinks":{"kowiki":{"title":"에펠탑"},"enwiki":{"title":"Eiffel Tower"}}}}}""".formatted(TOUR));
    }

    private void answerWikipedia(HttpExchange exchange) throws IOException {
        String language = exchange.getRequestURI().getPath().split("/")[2];
        boolean korean = language.equals("ko");
        log.add("Wikipedia " + language);
        var response = json.createObjectNode();
        var body = response.putObject("query");
        body.putArray("pages").addObject().put("title", korean ? "에펠탑" : "Eiffel Tower")
                .put("pagelanguage", language).put("extract", korean ? KOREAN_TEXT : ENGLISH_TEXT)
                .put("fullurl", "https://" + language + ".wikipedia.org/wiki/Eiffel").put("lastrevid", korean ? 101 : 102)
                .putObject("pageprops").put("wikibase_item", "Q243");
        body.putObject("rightsinfo").put("text", "CC BY-SA 4.0")
                .put("url", "https://creativecommons.org/licenses/by-sa/4.0/");
        respond(exchange, json.writeValueAsString(response));
    }

    private void answerCommons(HttpExchange exchange) throws IOException {
        var query = query(exchange);
        var response = json.createObjectNode();
        if (query.containsKey("list")) {
            log.add("Commons category");
            var members = response.putObject("query").putArray("categorymembers");
            List.of(VIEW, MISSING_FILE).forEach(name -> members.addObject().put("ns", 6).put("title", "File:" + name));
        } else {
            log.add("Commons imageinfo");
            var pages = response.putObject("query").putArray("pages");
            for (String title : query.get("titles").split("\\|")) {
                String path = title.substring("File:".length()).replace(' ', '_');
                var page = pages.addObject().put("title", title).put("pageid", 1000 + title.length()).put("lastrevid", 9001);
                var info = page.putArray("imageinfo").addObject();
                info.put("mime", "image/jpeg").put("width", 3000).put("height", 2000)
                        .put("thumburl", "https://thumb.wikimedia.org" + rendition(path))
                        .put("url", "https://upload.wikimedia.org/wikipedia/commons/a/a8/" + path)
                        .put("descriptionurl", "https://commons.wikimedia.org/wiki/File:" + path);
                var metadata = info.putObject("extmetadata");
                metadata.putObject("Artist").put("value", "Artist");
                metadata.putObject("License").put("value", "cc-by-4.0");
                metadata.putObject("LicenseShortName").put("value", "CC BY 4.0");
                metadata.putObject("LicenseUrl").put("value", "https://creativecommons.org/licenses/by/4.0");
                metadata.putObject("AttributionRequired").put("value", "true");
            }
        }
        respond(exchange, json.writeValueAsString(response));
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
