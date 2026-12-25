package com.tripbora.controller.admin;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tripbora.model.Destination;
import com.tripbora.model.User;
import com.tripbora.model.UserRole;
import com.tripbora.repository.destination.DestinationTranslationSourceMapper;
import com.tripbora.repository.destination.DestinationViewDailyMapper;
import com.tripbora.security.CustomUserDetails;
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
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

/**
 * 외부 자료 없는 REST 여행지 등록이 저장까지 지나는 흐름을 DB 없이 고정한다.
 *
 * <p>Controller가 부르는 실제 저장 서비스와 트랜잭션 프록시를 조립하고 Mapper만 {@link PurgeSqlRecorder}로 대신한다.
 * 인증·CSRF와 응답 직렬화는 {@link AdminDestinationCatalogApiTest}가 확인한다.
 */
class AdminDestinationRegistrationFlowTest {
    private static final long DESTINATION_ID = 9007199254740993L;
    private static final String FORM = """
            {"regionId":"11","type":"ATTRACTION","season":"SPRING","categoryIds":["19"],"mainCategoryId":"19",
             "translations":[{"languageCode":"ko","name":"경복궁"}]}
            """;

    @TempDir Path uploads;

    private final List<String> log = new ArrayList<>() {
        @Override public boolean add(String event) {
            if (event.equals(failAt)) throw new DataAccessResourceFailureException("synthetic failure");
            return super.add(event);
        }
    };
    private final List<Destination> destinations = new ArrayList<>();
    private final ObjectMapper json = new ObjectMapper();
    private String failAt = "";
    private AnnotationConfigApplicationContext context;
    private AdminDestinationCatalogController controller;

    @BeforeEach
    void setUp() {
        context = new PurgeSqlRecorder(log, this::execute).context(Map.of("custom.upload-path", uploads.toString()),
                DestinationSavePersistenceService.class, DestinationTranslationSourceMapper.class,
                DestinationViewDailyMapper.class, DestinationViewClock.class);
        controller = new AdminDestinationCatalogController(null, null, null,
                context.getBean(DestinationSavePersistenceService.class), null, null, null, null, null, json);
    }

    @AfterEach
    void tearDown() {
        if (context != null) context.close();
    }

    @Test
    void theDestinationAndItsUploadsAreSavedInOneTransactionAsAnAdministratorEntry() throws IOException {
        ResponseEntity<?> response = register();

        assertThat(response.getStatusCode().value()).isEqualTo(201);
        assertThat(response.getHeaders().getLocation()).hasToString("/admin/api/v1/destinations/" + DESTINATION_ID);
        assertThat(response.getBody()).isEqualTo(new AdminDestinationCatalogController.Created("" + DESTINATION_ID));
        // 외부 ID가 없으므로 등록 여부를 조회하지 않는다.
        assertThat(log).containsExactly("begin", "INSERT destinations", "INSERT destination_translations",
                "INSERT destination_categories", "UPDATE destination_categories",
                "SELECT destination_images", "INSERT destination_images", "commit");
        assertThat(destinations).extracting(Destination::getSourceType, Destination::getExternalContentId,
                Destination::getUserID).containsExactly(tuple("ADMIN", null, 42L));
        assertThat(files()).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"INSERT destination_translations", "INSERT destination_images", "commit"})
    void aFailedSaveIsRolledBackWithItsUploadAndTheSameRequestCanBeSentAgain(String event) throws IOException {
        failAt = event;

        assertThatThrownBy(this::register).isExactlyInstanceOf(DataAccessResourceFailureException.class);

        assertThat(log).startsWith("begin", "INSERT destinations").endsWith("rollback").doesNotContain("commit");
        assertThat(files()).isZero();

        failAt = "";
        log.clear();
        assertThat(register().getStatusCode().value()).isEqualTo(201);
        assertThat(log).endsWith("commit");
        assertThat(files()).isEqualTo(1);
    }

    private ResponseEntity<?> register() throws IOException {
        var user = new User();
        user.setId(42L);
        user.setUserRole(UserRole.ADMIN);
        var bytes = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(3, 2, BufferedImage.TYPE_INT_RGB), "jpg", bytes);
        return controller.createWithImages(json.readTree(FORM), new MultipartFile[]{
                new MockMultipartFile("images", "photo.jpg", "image/jpeg", bytes.toByteArray())}, new CustomUserDetails(user));
    }

    private long files() throws IOException {
        Path folder = uploads.resolve("destinations");
        if (Files.notExists(folder)) return 0;
        try (var files = Files.list(folder)) {
            return files.count();
        }
    }

    private Object execute(String mapperMethod, String statement, Object[] arguments) {
        log.add(statement);
        return switch (mapperMethod) {
            case "insertDestination" -> {
                var destination = (Destination) arguments[0];
                destination.setId(DESTINATION_ID);
                destinations.add(destination);
                yield null;
            }
            case "markMainCategory" -> 1;
            case "findImagesByDestinationId" -> List.of();
            case "insertTranslation", "insertDestinationCategory", "insertImage" -> null;
            default -> throw new AssertionError("예상하지 않은 SQL: " + mapperMethod);
        };
    }
}
