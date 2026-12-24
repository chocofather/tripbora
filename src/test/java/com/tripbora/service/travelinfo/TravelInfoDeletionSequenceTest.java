package com.tripbora.service.travelinfo;

import com.tripbora.model.InfoImage;
import com.tripbora.model.TravelInfo;
import com.tripbora.model.TravelInfoContentFormat;
import com.tripbora.model.TravelInfoContentType;
import com.tripbora.service.user.PurgeSqlRecorder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 관리자의 여행정보·축제 삭제가 실행하는 SQL의 순서, 전체 롤백과 커밋 후 파일 삭제를 DB 연결 없이 확인한다.
 *
 * <p>실제 서비스를 {@link PurgeSqlRecorder}로 조립한다. 북마크 SQL을 어느 모듈이 소유하는지는 기대값에
 * 넣지 않으므로, 소유권을 옮겨도 이 테스트의 기대값은 바뀌지 않아야 한다.
 */
class TravelInfoDeletionSequenceTest {
    private static final Long ID = 10L;
    private static final String FILE = "11111111-1111-4111-8111-111111111111.jpg";
    /** 북마크는 대상 글의 외래 키가 없으므로 본체와 같은 트랜잭션에서 본체보다 먼저 지운다. */
    private static final List<String> COMMITTED = List.of("begin", "SELECT travel_info", "SELECT info_images",
            "DELETE bookmarks", "DELETE travel_info", "commit");

    @TempDir Path uploads;

    /** 트랜잭션과 SQL을 한 줄로 이어 기록한다. 커밋할 때까지 파일이 남아 있는지도 함께 본다. */
    private final List<String> log = new ArrayList<>() {
        @Override public boolean add(String event) {
            assertThat(image).as(event + " 시점의 파일").exists();
            return super.add(event);
        }
    };
    private Path image;
    private TravelInfo stored;
    private String failAt = "";
    private int deletedRows = 1;

    enum Screen {
        INFO(TravelInfoContentType.GENERAL, "thumbnails") {
            @Override void delete(AnnotationConfigApplicationContext context) {
                context.getBean(TravelInfoService.class).delete(ID);
            }
        },
        FESTIVAL(TravelInfoContentType.FESTIVAL, "festivals") {
            @Override void delete(AnnotationConfigApplicationContext context) {
                context.getBean(FestivalAdminService.class).delete(ID);
            }
        };

        final TravelInfoContentType type;
        final String directory;

        Screen(TravelInfoContentType type, String directory) {
            this.type = type;
            this.directory = directory;
        }

        abstract void delete(AnnotationConfigApplicationContext context);
    }

    @ParameterizedTest
    @EnumSource(Screen.class)
    void bookmarksAreDeletedBeforeTheArticleAndFilesOnlyAfterCommit(Screen screen) throws IOException {
        try (var context = context(screen)) {
            screen.delete(context);
        }
        assertThat(log).containsExactlyElementsOf(COMMITTED);
        assertThat(image).doesNotExist();
    }

    static Stream<Arguments> failures() {
        return Arrays.stream(Screen.values()).flatMap(screen -> Stream.of(
                Arguments.of(screen, "DELETE bookmarks", 1, DataAccessResourceFailureException.class),
                Arguments.of(screen, "DELETE travel_info", 1, DataAccessResourceFailureException.class),
                // 본체가 지워지지 않으면 이미 지운 북마크까지 되돌린다.
                Arguments.of(screen, "", 0, screen == Screen.INFO
                        ? ResponseStatusException.class : IllegalStateException.class)));
    }

    @ParameterizedTest(name = "{0} {1} rows={2}")
    @MethodSource("failures")
    void aFailureRollsBackBookmarksAndArticleTogetherAndKeepsFiles(
            Screen screen, String statement, int rows, Class<? extends Throwable> expected) throws IOException {
        try (var context = context(screen)) {
            failAt = statement;
            deletedRows = rows;
            assertThatThrownBy(() -> screen.delete(context)).isInstanceOf(expected);

            var executed = new ArrayList<>(COMMITTED.subList(0, statement.equals("DELETE bookmarks") ? 4 : 5));
            executed.add("rollback");
            assertThat(log).containsExactlyElementsOf(executed);
            assertThat(image).exists();

            log.clear();
            failAt = "";
            deletedRows = 1;
            screen.delete(context);
            assertThat(log).containsExactlyElementsOf(COMMITTED);
            assertThat(image).doesNotExist();
        }
    }

    @ParameterizedTest
    @EnumSource(Screen.class)
    void aMissingArticleIsRejectedAfterTheLockOnly(Screen screen) throws IOException {
        try (var context = context(screen)) {
            stored = null;
            assertRejected(context, screen);
        }
    }

    @Test
    void theFestivalScreenRejectsAGeneralArticleAfterTheLockOnly() throws IOException {
        try (var context = context(Screen.FESTIVAL)) {
            stored.setContentType(TravelInfoContentType.GENERAL);
            assertRejected(context, Screen.FESTIVAL);
        }
    }

    private void assertRejected(AnnotationConfigApplicationContext context, Screen screen) {
        assertThatThrownBy(() -> screen.delete(context)).isInstanceOfSatisfying(ResponseStatusException.class,
                exception -> assertThat(exception.getStatusCode().value()).isEqualTo(404));
        assertThat(log).containsExactly("begin", "SELECT travel_info", "rollback");
        assertThat(image).exists();
    }

    private AnnotationConfigApplicationContext context(Screen screen) throws IOException {
        image = uploads.resolve("travel-info").resolve(screen.directory).resolve(FILE);
        Files.createDirectories(image.getParent());
        Files.writeString(image, "image");
        stored = new TravelInfo();
        stored.setId(ID);
        stored.setContentType(screen.type);
        stored.setContentFormat(TravelInfoContentFormat.QUILL);
        return new PurgeSqlRecorder(log, this::execute).context(
                Map.of("custom.upload-path", uploads.toString()), TravelInfoService.class, FestivalAdminService.class);
    }

    private Object execute(String method, String statement, Object[] arguments) {
        log.add(statement);
        if (statement.equals(failAt)) throw new DataAccessResourceFailureException(statement);
        String url = "/uploads/" + uploads.relativize(image).toString().replace('\\', '/');
        return switch (method) {
            case "findByIdForUpdate" -> stored;
            case "findMainImageUrlsByInfoId" -> List.of(url);
            case "findImagesByInfoId" -> {
                var row = new InfoImage();
                row.setImageUrl(url);
                yield List.of(row);
            }
            case "deleteByTarget" -> {
                assertThat(arguments).containsExactly("TRAVEL_INFO", ID);
                yield 3;
            }
            case "deleteTravelInfo" -> deletedRows;
            default -> throw new AssertionError("예상하지 않은 SQL: " + method);
        };
    }
}
