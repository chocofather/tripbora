package com.tripbora.service.destinationimport;

import com.tripbora.dto.destinationimport.DestinationUpdatePreview;
import com.tripbora.model.CountryCategory;
import com.tripbora.model.DestinationTranslation;
import com.tripbora.model.DestinationTranslationSource;
import com.tripbora.repository.destination.DestinationFieldProtectionMapper;
import com.tripbora.repository.destination.DestinationJsonUpdateMapper;
import com.tripbora.repository.destination.DestinationMapper;
import com.tripbora.repository.destination.DestinationTranslationSourceMapper;
import com.tripbora.service.category.CountryCategoryService;
import com.tripbora.service.destination.DestinationDuplicateService;
import com.tripbora.service.destination.DestinationFieldProtectionService;
import com.tripbora.service.destination.DestinationService;
import com.tripbora.service.destination.DestinationUpdateStore;
import com.tripbora.service.destination.TranslationSourceHash;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mockito;
import org.mockito.invocation.InvocationOnMock;
import org.springframework.aop.support.AopUtils;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.jdbc.DataSourceTransactionManagerAutoConfiguration;
import org.springframework.boot.autoconfigure.transaction.TransactionAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * JSON 보강 저장의 트랜잭션 계약. 저장 클래스와 Spring 트랜잭션은 실제 구현을 쓰고 Mapper와 연결만 기록용으로 바꾼다.
 * 잠금이 첫 조회이고, 필드와 보호 기록이 한 트랜잭션에서 함께 저장되거나 함께 취소되는 것을 확인한다.
 */
class DestinationImportUpdateTransactionTest {
    private static final String FIELD = "translations.en.description";
    private static final String JSON = """
            {"version":1,"destinations":[
             {"external":{"tourApiContentId":"100042"},"translations":{
               "ko":{"description":"선택하지 않은 한국어 본문"},"en":{"description":"Merged body"}}},
             {"external":{"tourApiContentId":"100043"},"translations":{"en":{"description":"Merged body"}}}]}
            """;

    private final List<String> events = new ArrayList<>();
    private final Map<Long, String> storedDescriptions = new HashMap<>(Map.of(42L, "Old body", 43L, "Old body"));
    private final MockHttpSession session = new MockHttpSession();
    private String failingStatement;
    private RuntimeException statementFailure = new DataIntegrityViolationException("simulated");
    private boolean refuseBeforeCommit;
    private SQLException commitFailure;
    private SQLException rollbackFailure;
    private boolean pooled;
    private DestinationImportUpdateService service;
    private DestinationUpdateStore store;
    private DestinationFieldProtectionService protections;

    @Test
    void theDestinationLockIsTheFirstReadAndOnlySelectedValuesAreWrittenInOneTransaction() {
        run(() -> {
            String token = preview().get(0).token();

            var result = apply(token);

            assertThat(result.status()).isEqualTo("UPDATED");
            assertThat(result.changedFields()).isEqualTo(1);
            List<String> expected = new ArrayList<>(List.of("begin"));
            expected.addAll(lockedSnapshot(42));
            expected.addAll(List.of("findFieldPaths[42]", "loadMaster"));
            // 저장소는 쓰기 직전에 같은 잠금으로 현재 값을 다시 읽는다.
            expected.addAll(lockedSnapshot(42));
            expected.addAll(List.of(
                    "updateTranslationField[42, en, description, Merged body]",
                    "findTranslationByDestinationAndLanguage[42, en]",
                    "findByTranslationId[420]",
                    "updateModified[420, true]",
                    "insert[42, " + FIELD + ", 7]",
                    "commit"));
            assertThat(events).containsExactlyElementsOf(expected);
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"updateTranslationField", "updateModified", "insert"})
    void aFailedStatementRollsBackThatDestinationOnlyAndItsTicketStaysUsed(String statement) {
        run(() -> {
            var rows = preview();
            failingStatement = statement + "[42";
            if (statement.equals("updateModified")) failingStatement = "updateModified[420";

            assertThat(apply(rows.get(0).token()).status()).isEqualTo("FAILED");
            assertThat(events).first().isEqualTo("begin");
            assertThat(events).last().isEqualTo("rollback");
            assertThat(events).doesNotContain("commit").filteredOn("begin"::equals).hasSize(1);
            assertThat(events.get(events.size() - 2)).startsWith(failingStatement);
            assertThat(service.applyStatus(rows.get(0).token(), session, 7L).status()).isEqualTo("FAILED");

            events.clear();
            assertThat(apply(rows.get(0).token()).status()).isEqualTo("INVALID");
            assertThat(events).isEmpty();

            assertThat(apply(rows.get(1).token()).status()).isEqualTo("UPDATED");
            assertThat(events).startsWith("begin", "lockDestination[43]")
                    .endsWith("insert[43, " + FIELD + ", 7]", "commit");
        });
    }

    @Test
    void aChangeAfterThePreviewIsAConflictFoundUnderTheLockBeforeAnyWrite() {
        run(() -> {
            String token = preview().get(0).token();
            storedDescriptions.put(42L, "관리자가 직접 고친 본문");

            assertThat(apply(token).status()).isEqualTo("CONFLICT");

            List<String> expected = new ArrayList<>(List.of("begin"));
            expected.addAll(lockedSnapshot(42));
            expected.add("rollback");
            assertThat(events).containsExactlyElementsOf(expected);
        });
    }

    /** 커밋을 보낸 뒤의 실패는 서버가 롤백했다고 답한 경우(SQLState 40, 40003 제외)만 취소로 안내한다. */
    @ParameterizedTest
    @CsvSource({"08S01,false,UNKNOWN", "08007,false,UNKNOWN", "08S01,true,UNKNOWN", "HY000,false,UNKNOWN", "40003,false,UNKNOWN",
            "40000,false,FAILED", "40001,false,FAILED", "40001,true,UNKNOWN"})
    void aFailedCommitIsReportedAsCancelledOnlyWhenTheServerRolledItBack(String state, boolean rollbackFails, String status) {
        requireCommitOutcome(state, rollbackFails, status);
    }

    /** 운영과 같은 커넥션 풀은 끊긴 연결을 먼저 버리므로 이어지는 롤백이 SQLState 없는 다른 예외로 실패한다. */
    @ParameterizedTest
    @CsvSource({"08S01,UNKNOWN", "08007,UNKNOWN", "HY000,UNKNOWN", "40003,UNKNOWN", "40000,FAILED", "40001,FAILED"})
    void aFailedCommitIsReportedTheSameWayThroughTheConnectionPool(String state, String status) {
        pooled = true;
        requireCommitOutcome(state, false, status);
    }

    private void requireCommitOutcome(String state, boolean rollbackFails, String status) {
        run(() -> {
            String token = preview().get(0).token();
            commitFailure = new SQLException("commit failed", state);
            // 연결이 끊기면 이어지는 롤백도 실패하고 그 예외가 커밋 예외를 덮는다.
            if (rollbackFails) rollbackFailure = new SQLException("connection closed", "08003");

            var result = apply(token);

            assertThat(result.status()).isEqualTo(status);
            assertThat(result.message().contains("모두 취소")).isEqualTo(status.equals("FAILED"));
            assertThat(events).containsSequence("insert[42, " + FIELD + ", 7]", "commit")
                    .filteredOn("commit"::equals).hasSize(1);
            requireNoSecondAttempt(token, status);
        });
    }

    @Test
    void aFailureBeforeTheCommitIsSentIsReportedAsCancelled() {
        run(() -> {
            String token = preview().get(0).token();
            refuseBeforeCommit = true;

            assertThat(apply(token).status()).isEqualTo("FAILED");

            assertThat(events).doesNotContain("commit").endsWith("insert[42, " + FIELD + ", 7]", "rollback");
            requireNoSecondAttempt(token, "FAILED");
        });
    }

    /** 두 번째 값은 커넥션 풀이 버린 연결에서 롤백할 때처럼 SQLState가 없는 경우다. */
    @ParameterizedTest
    @CsvSource({"08003", "''"})
    void aConnectionLostWhileWritingIsReportedAsCancelledBecauseTheCommitWasNeverSent(String rollbackState) {
        run(() -> {
            String token = preview().get(0).token();
            failingStatement = "updateModified[420";
            statementFailure = new DataAccessResourceFailureException("lost", new SQLException("lost", "08S01"));
            rollbackFailure = new SQLException("connection closed", rollbackState.isEmpty() ? null : rollbackState);

            assertThat(apply(token).status()).isEqualTo("FAILED");

            assertThat(events).doesNotContain("commit").endsWith("updateModified[420, true]", "rollback");
            requireNoSecondAttempt(token, "FAILED");
        });
    }

    /** 결과 확인은 기록된 상태를 그대로 돌려주고, 같은 티켓은 DB를 다시 건드리지 않는다. */
    private void requireNoSecondAttempt(String token, String status) {
        events.clear();
        assertThat(service.applyStatus(token, session, 7L).status()).isEqualTo(status);
        assertThat(apply(token).status()).isEqualTo("INVALID");
        assertThat(events).isEmpty();
    }

    @Test
    void lockedReadsAndProtectionRecordsAreRefusedOutsideTheCallersTransaction() {
        run(() -> {
            assertThat(AopUtils.isAopProxy(protections)).isTrue();
            assertThatThrownBy(() -> protections.protect(42L, Set.of(FIELD), 7L))
                    .isInstanceOf(IllegalTransactionStateException.class);
            assertThatThrownBy(() -> store.read(42L, true)).isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> store.apply(42L, com.tripbora.model.DestinationType.ATTRACTION, Map.of(FIELD, "x")))
                    .isInstanceOf(IllegalStateException.class);
            assertThat(events).isEmpty();
        });
    }

    private static List<String> lockedSnapshot(int id) {
        return List.of("lockDestination[" + id + "]", "findBase[" + id + ", true]",
                "findTranslations[" + id + ", true]", "findInfo[" + id + ", ATTRACTION, true]",
                "findInfoTranslations[" + id + ", ATTRACTION, true]", "findCategories[" + id + ", true]",
                "findAmenities[" + id + ", ATTRACTION, true]");
    }

    private List<DestinationUpdatePreview.Row> preview() {
        var preview = service.preview(new DestinationUpdatePreview.Request(JSON, List.of(
                new DestinationUpdatePreview.Selection(0, null, false, Set.of(FIELD), false),
                new DestinationUpdatePreview.Selection(1, null, false, Set.of(FIELD), false))), session, 7L);
        assertThat(preview.fileErrors()).isEmpty();
        assertThat(preview.rows()).hasSize(2).allSatisfy(row -> assertThat(row.token()).isNotBlank());
        assertThat(events).as("미리보기는 트랜잭션을 열지 않는다").isEmpty();
        return preview.rows();
    }

    private DestinationUpdatePreview.Result apply(String token) {
        return service.apply(new DestinationUpdatePreview.ApplyRequest(token, true, true, true), session, 7L);
    }

    /** 트랜잭션 관리자와 보호 서비스의 프록시는 자동 구성된 실제 빈을 쓴다. */
    private void run(Runnable scenario) {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(DataSourceTransactionManagerAutoConfiguration.class,
                        TransactionAutoConfiguration.class))
                .withBean(DataSource.class, this::recordingDataSource)
                .withBean(DestinationFieldProtectionMapper.class,
                        () -> mock(DestinationFieldProtectionMapper.class, this::statement))
                .withBean(DestinationFieldProtectionService.class)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    protections = context.getBean(DestinationFieldProtectionService.class);
                    store = new DestinationUpdateStore(mock(DestinationJsonUpdateMapper.class, this::statement),
                            mock(DestinationMapper.class, this::statement),
                            mock(DestinationTranslationSourceMapper.class, this::statement));
                    service = new DestinationImportUpdateService(new DestinationImportParser(), resolver(),
                            new DestinationImportValidator(), new DestinationUpdateMerge(), store, protections,
                            mock(DestinationDuplicateService.class), mock(DestinationService.class), regions(),
                            context.getBean(PlatformTransactionManager.class));
                    scenario.run();
                });
    }

    private DataSource recordingDataSource() {
        try {
            Connection connection = mock(Connection.class);
            when(connection.getAutoCommit()).thenReturn(true);
            doAnswer(call -> record("begin")).when(connection).setAutoCommit(false);
            doAnswer(call -> record("commit", commitFailure)).when(connection).commit();
            doAnswer(call -> record("rollback", rollbackFailure)).when(connection).rollback();
            DataSource dataSource = mock(DataSource.class);
            when(dataSource.getConnection()).thenReturn(connection);
            if (!pooled) return dataSource;
            when(connection.isValid(anyInt())).thenReturn(true);
            HikariDataSource pool = new HikariDataSource();
            pool.setDataSource(dataSource);
            pool.setMaximumPoolSize(1);
            return pool;
        } catch (SQLException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private Object record(String event) {
        events.add(event);
        return null;
    }

    private Object record(String event, SQLException failure) throws SQLException {
        events.add(event);
        if (failure != null) throw failure;
        return null;
    }

    /** 트랜잭션 안의 SQL만 순서대로 남기고, 조회에는 여행지 두 건의 저장된 값을 돌려준다. */
    private Object statement(InvocationOnMock call) throws Throwable {
        if (call.getMethod().getDeclaringClass() == Object.class) return Mockito.RETURNS_DEFAULTS.answer(call);
        String event = call.getMethod().getName() + Arrays.toString(call.getArguments());
        if (TransactionSynchronizationManager.isActualTransactionActive()) events.add(event);
        if (failingStatement != null && event.startsWith(failingStatement)) {
            throw statementFailure;
        }
        if (refuseBeforeCommit && event.startsWith("insert[")) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void beforeCommit(boolean readOnly) {
                    throw new IllegalStateException("refused before commit");
                }
            });
        }
        return switch (call.getMethod().getName()) {
            case "findExternalTargets" -> List.of(Map.of("id", 42L, "external_content_id", "100042"),
                    Map.of("id", 43L, "external_content_id", "100043"));
            case "findBases" -> List.of(base(42L), base(43L));
            case "findTranslationsBatch" -> List.of(korean(42L), english(42L), korean(43L), english(43L));
            case "lockDestination" -> call.getArgument(0);
            case "findBase" -> base(call.getArgument(0));
            case "findTranslations" -> List.of(korean(call.getArgument(0)), english(call.getArgument(0)));
            case "findTranslationByDestinationAndLanguage" -> {
                DestinationTranslation translation = new DestinationTranslation();
                translation.setId(call.<Long>getArgument(0) * 10);
                yield translation;
            }
            case "findByTranslationId" -> {
                DestinationTranslationSource source = new DestinationTranslationSource();
                source.setOriginalContentSha256(TranslationSourceHash.sha256("Old body"));
                yield source;
            }
            default -> Mockito.RETURNS_DEFAULTS.answer(call);
        };
    }

    private static Map<String, Object> base(Long id) {
        return Map.of("id", id, "type", "ATTRACTION", "region_id", 235L, "region_name", "종로구",
                "source_type", "KTO_TOURAPI", "external_content_id", "1000" + id);
    }

    private static Map<String, Object> korean(Long id) {
        return Map.of("destination_id", id, "language_code", "ko", "name", "여행지 " + id,
                "short_description", "관리자가 쓴 요약", "description", "관리자가 쓴 본문");
    }

    private Map<String, Object> english(Long id) {
        return Map.of("destination_id", id, "language_code", "en", "name", "Destination " + id,
                "short_description", "Summary", "description", storedDescriptions.get(id));
    }

    private DestinationImportMasterResolver resolver() {
        var resolver = mock(DestinationImportMasterResolver.class);
        var master = mock(DestinationImportMasterResolver.MasterData.class);
        when(resolver.load()).thenAnswer(call -> {
            if (TransactionSynchronizationManager.isActualTransactionActive()) events.add("loadMaster");
            return master;
        });
        when(resolver.resolve(any(), anyString(), any())).thenReturn(new DestinationImportMasterResolver.Resolution(
                235L, true, List.of("대한민국", "서울", "종로구"), List.of(), null, null, null, List.of(), List.of()));
        return resolver;
    }

    private static CountryCategoryService regions() {
        CountryCategory country = new CountryCategory();
        country.setId(235L);
        country.setCode("KR");
        var regions = mock(CountryCategoryService.class);
        when(regions.getById(235L)).thenReturn(country);
        return regions;
    }
}
