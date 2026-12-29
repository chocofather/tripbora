package com.tripbora.service.destination;

import com.tripbora.config.i18n.SupportedLanguage;
import com.tripbora.dto.AmenityDto;
import com.tripbora.dto.DestinationDetailDto;
import com.tripbora.dto.DestinationForm;
import com.tripbora.dto.DestinationTranslationForm;
import com.tripbora.model.AccommodationInfo;
import com.tripbora.model.ActivityInfo;
import com.tripbora.model.AmenityTranslation;
import com.tripbora.model.AttractionInfo;
import com.tripbora.model.Destination;
import com.tripbora.model.DestinationSeason;
import com.tripbora.model.DestinationTranslation;
import com.tripbora.model.DestinationTranslationSource;
import com.tripbora.model.DestinationType;
import com.tripbora.model.RestaurantInfo;
import com.tripbora.model.ShopInfo;
import com.tripbora.repository.destination.DestinationTranslationSourceMapper;
import com.tripbora.repository.destination.DestinationViewDailyMapper;
import com.tripbora.service.user.PurgeSqlRecorder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.BeanWrapper;
import org.springframework.beans.PropertyAccessorFactory;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.dao.DataAccessResourceFailureException;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 여행지 등록·수정·상세 조회가 여행지 유형별로 어떤 SQL을 어떤 순서와 트랜잭션으로 실행하는지 DB 없이 고정한다.
 *
 * <p>실제 서비스와 트랜잭션 프록시를 조립하고 Mapper만 {@link PurgeSqlRecorder}로 대신한다. 유형별 처리를 어느 클래스가
 * 맡는지는 기대값에 넣지 않는다. 폼에는 다섯 유형의 값을 모두 다르게 채워, 다른 유형의 값이 섞이면 드러나게 한다.
 *
 * <p>상세정보 번역과 편의시설은 {@code *_info} 행을 외래 키로 참조하고, 같은 여행지의 동시 수정은 앞쪽의
 * {@code UPDATE destinations}가 줄 세운다. 그래서 순서 자체가 지켜야 할 동작이다.
 */
class DestinationSaveSequenceTest {
    private static final long ID = 9L;
    private static final List<String> SUBTYPES =
            List.of("attraction", "accommodation", "restaurant", "activity", "shop");

    @TempDir Path uploads;

    /** 트랜잭션과 SQL을 일어난 순서대로 남긴다. {@code failAt}번째 일은 남기는 대신 실패한다. */
    private final List<String> log = new ArrayList<>() {
        @Override public boolean add(String event) {
            if (size() == failAt) {
                failAt = -1;
                throw new DataAccessResourceFailureException("synthetic failure");
            }
            return super.add(event);
        }
    };
    /** SQL에 넘어간 값. {@link #log}의 SQL과 순서가 같다. */
    private final List<Object[]> values = new ArrayList<>();
    private int failAt = -1;

    // 저장돼 있는 값
    private Destination stored;
    private final Map<String, Object> storedInfo = new LinkedHashMap<>();
    private final List<String> storedInfoLanguages = new ArrayList<>();
    private final List<DestinationTranslation> storedTranslations = new ArrayList<>();
    private final Map<Long, DestinationTranslationSource> storedSources = new LinkedHashMap<>();
    private final List<Long> storedCategories = new ArrayList<>();
    private Long storedMainCategory;
    private int markedMainCategories = 1;

    private AnnotationConfigApplicationContext context;
    private DestinationSavePersistenceService registration;
    private DestinationService destinations;

    @BeforeEach
    void setUp() {
        context = new PurgeSqlRecorder(log, this::execute).context(Map.of("custom.upload-path", uploads.toString()),
                DestinationSavePersistenceService.class, DestinationTranslationSourceMapper.class,
                DestinationViewDailyMapper.class, DestinationViewClock.class);
        registration = context.getBean(DestinationSavePersistenceService.class);
        destinations = context.getBean(DestinationService.class);
    }

    @AfterEach
    void tearDown() {
        if (context != null) context.close();
    }

    @ParameterizedTest
    @EnumSource(DestinationType.class)
    void registrationWritesTheInfoRowBeforeEverythingThatRefersToIt(DestinationType type) {
        var form = filledForm(type);

        assertThat(registration.registerDestination(form, 7L, null)).isEqualTo(ID);

        assertThat(log).containsExactlyElementsOf(registrationOf(type));
        var created = (Destination) valueOf("INSERT destinations");
        assertThat(created.getType()).isEqualTo(type);
        assertThat(created.getLatitude()).isEqualByComparingTo("37.5");
        assertThat(created.getLongitude()).isEqualByComparingTo("127.1");
        assertThat(created.getGooglePlaceId()).isEqualTo("place-new");
        assertThat(created.getSeason()).isEqualTo(DestinationSeason.WINTER);
        assertThat(created.getRegionId()).isEqualTo(3L);
        assertThat(created.getUserID()).isEqualTo(7L);
        assertThat(created.getViews()).isZero();
        assertThat(created.getCreatedAt()).isNotNull();
        assertThat(created.getSourceType()).isEqualTo("ADMIN");
        assertThat(created.getExternalContentId()).isNull();
        assertOnlyTheInfoOf(type, form, "INSERT ");
        assertThat(texts("INSERT destination_translations")).containsExactly(
                "9 ko 이름 간단 설명", "9 en Name Short Edited", "9 ja null null 日本語");
    }

    @ParameterizedTest
    @EnumSource(DestinationType.class)
    void anUpdateLocksTheDestinationRowFirstAndReplacesItsRelationsInPlace(DestinationType type) {
        givenStored(type);
        var form = filledForm(type);

        destinations.updateDestination(ID, form);

        assertThat(log).containsExactlyElementsOf(updateOf(type));
        var updated = (Destination) valueOf("UPDATE destinations");
        assertThat(updated.getType()).isEqualTo(type);
        assertThat(updated.getLatitude()).isEqualByComparingTo("37.5");
        assertThat(updated.getLongitude()).isEqualByComparingTo("127.1");
        assertThat(updated.getGooglePlaceId()).isEqualTo("place-new");
        assertThat(updated.getSeason()).isEqualTo(DestinationSeason.WINTER);
        assertThat(updated.getRegionId()).isEqualTo(3L);
        // 수정 화면이 다루지 않는 값은 저장된 그대로다.
        assertThat(updated.getUserID()).isEqualTo(77L);
        assertThat(updated.getViews()).isEqualTo(123);
        assertThat(updated.getCreatedAt()).isEqualTo(new Timestamp(1_000L));
        assertThat(updated.getSourceType()).isEqualTo("WIKIDATA");
        assertThat(updated.getExternalContentId()).isEqualTo("Q243");
        assertOnlyTheInfoOf(type, form, "UPDATE ");
        assertThat(texts("UPDATE destination_translations")).containsExactly(
                "9 ko 이름 간단 설명", "9 en Name Short Edited");
        assertThat(texts("INSERT destination_translations")).containsExactly("9 ja null null 日本語");
    }

    /** 어느 단계에서 실패해도, 커밋이 실패해도 뒤 SQL을 실행하지 않고 전체를 되돌린다. */
    @ParameterizedTest
    @EnumSource(DestinationType.class)
    void aRegistrationThatFailsAtAnyStepIsRolledBackAsAWhole(DestinationType type) {
        List<String> success = registrationOf(type);
        for (int step = 1; step < success.size(); step++) {
            assertRolledBackAt(step, success, () -> registration.registerDestination(filledForm(type), 7L, null));
        }
    }

    @ParameterizedTest
    @EnumSource(DestinationType.class)
    void anUpdateThatFailsAtAnyStepIsRolledBackAsAWhole(DestinationType type) {
        List<String> success = updateOf(type);
        for (int step = 1; step < success.size(); step++) {
            givenStored(type);
            assertRolledBackAt(step, success, () -> destinations.updateDestination(ID, filledForm(type)));
        }
    }

    /** 등록 자체는 트랜잭션을 열지 않는다. 여는 곳은 바깥 저장 서비스이고, 없으면 하위 저장만 각자 묶인다. */
    @ParameterizedTest
    @EnumSource(DestinationType.class)
    void registrationLeavesTheTransactionToItsCaller(DestinationType type) {
        destinations.registerDestination(filledForm(type), 7L);

        List<String> joined = registrationOf(type);
        int amenities = joined.size() - 3;
        var expected = new ArrayList<>(joined.subList(1, 3));
        expected.add("begin");
        expected.addAll(joined.subList(3, 6));
        expected.add("commit");
        expected.addAll(joined.subList(6, amenities));
        expected.add("begin");
        expected.addAll(joined.subList(amenities, joined.size()));
        // 사진이 없어도 사진 저장은 자기 트랜잭션을 연다.
        expected.addAll(List.of("begin", "commit"));
        assertThat(log).containsExactlyElementsOf(expected);
    }

    /** 등록은 null 과 빈 목록이 같지만, 수정은 둘 다 기존 연결을 지운다. */
    @ParameterizedTest
    @EnumSource(DestinationType.class)
    void missingAmenitiesDoNothingOnRegistrationButClearTheLinksOnUpdate(DestinationType type) {
        for (var none : Arrays.<List<Integer>>asList(null, List.of())) {
            var form = filledForm(type);
            PropertyAccessorFactory.forBeanPropertyAccess(form).setPropertyValue(subtype(type) + "AmenityIds", none);
            log.clear();
            registration.registerDestination(form, 7L, null);
            assertThat(log).noneMatch(event -> event.contains("_amenities")).endsWith("commit");

            givenStored(type);
            log.clear();
            destinations.updateDestination(ID, form);
            assertThat(log).filteredOn(event -> event.contains("_amenities"))
                    .containsExactly("DELETE " + subtype(type) + "_amenities 9");
        }
    }

    /** 중복은 거르지 않고 그대로 넘긴다. 기존처럼 DB의 기본 키가 막는다. */
    @Test
    void repeatedAmenitiesAreSentAsTheyAre() {
        var form = filledForm(DestinationType.CAFE);
        form.setRestaurantAmenityIds(List.of(5, 5));

        registration.registerDestination(form, 7L, null);

        assertThat(log).filteredOn(event -> event.contains("_amenities"))
                .containsExactly("INSERT restaurant_amenities 9,5", "INSERT restaurant_amenities 9,5");
    }

    @ParameterizedTest
    @EnumSource(DestinationType.class)
    void missingInfoSkipsItsTranslationsButStillSavesTheRest(DestinationType type) {
        var form = filledForm(type);
        PropertyAccessorFactory.forBeanPropertyAccess(form).setPropertyValue(subtype(type) + "Info", null);

        registration.registerDestination(form, 7L, null);
        assertThat(log).containsExactlyElementsOf(withoutInfo(registrationOf(type)));

        givenStored(type);
        log.clear();
        destinations.updateDestination(ID, form);
        assertThat(log).containsExactlyElementsOf(withoutInfo(updateOf(type)));
    }

    @Test
    void aRegistrationWithoutCategoriesHasNoMainCategory() {
        var form = filledForm(DestinationType.SHOP);
        form.setCategoryIds(List.of());
        form.setMainCategoryId(null);

        registration.registerDestination(form, 7L, null);

        assertThat(log).noneMatch(event -> event.contains("destination_categories")).endsWith("commit");
    }

    @Test
    void aMainCategoryThatMatchesNoLinkRollsEverythingBack() {
        markedMainCategories = 0;
        assertThatThrownBy(() -> registration.registerDestination(filledForm(DestinationType.SHOP), 7L, null))
                .isInstanceOf(IllegalStateException.class);
        assertThat(log).endsWith("UPDATE destination_categories 9,20", "rollback");

        givenStored(DestinationType.SHOP);
        log.clear();
        assertThatThrownBy(() -> destinations.updateDestination(ID, filledForm(DestinationType.SHOP)))
                .isInstanceOf(IllegalStateException.class);
        assertThat(log).endsWith("UPDATE destination_categories 9,20", "rollback");
    }

    /** 대표가 잘못되면 등록은 아무것도 읽거나 쓰지 않고, 수정은 존재만 확인하고 끝난다. */
    @Test
    void anUnselectedMainCategoryIsRejectedBeforeAnyWrite() {
        var form = filledForm(DestinationType.ACTIVITY);
        form.setMainCategoryId(99L);

        assertThatThrownBy(() -> registration.registerDestination(form, 7L, null))
                .isInstanceOf(InvalidMainCategoryException.class);
        assertThat(log).containsExactly("begin", "rollback");

        givenStored(DestinationType.ACTIVITY);
        log.clear();
        assertThatThrownBy(() -> destinations.updateDestination(ID, form))
                .isInstanceOf(InvalidMainCategoryException.class);
        assertThat(log).containsExactly("begin", "SELECT destinations 9", "rollback");

        // 없는 여행지는 대표보다 먼저 확인한다.
        stored = null;
        log.clear();
        assertThatThrownBy(() -> destinations.updateDestination(ID, form))
                .isInstanceOf(DestinationNotFoundException.class);
        assertThat(log).containsExactly("begin", "SELECT destinations 9", "rollback");
    }

    /** 설명을 비우거나 연결 해제를 고른 언어만 출처를 지운다. 출처가 없는 번역은 건드리지 않는다. */
    @Test
    void onlyClearedOrUnlinkedDescriptionsLoseTheirSource() {
        givenStored(DestinationType.ATTRACTION);
        storedTranslations.add(translation(504L, "zh-TW", "이전"));
        var form = filledForm(DestinationType.ATTRACTION);
        form.getTranslations().get(0).setDescription(" ");
        form.getTranslations().get(4).setName("名稱");
        form.setWikipediaUnlinkLanguages(List.of("en", "ja"));

        destinations.updateDestination(ID, form);

        assertThat(log).filteredOn(event -> event.contains("destination_translation")).containsExactly(
                "SELECT destination_translations 9",
                "UPDATE destination_translations ko",
                "SELECT destination_translation_sources 500", "DELETE destination_translation_sources 500",
                "UPDATE destination_translations en",
                "SELECT destination_translation_sources 501", "DELETE destination_translation_sources 501",
                "INSERT destination_translations ja",
                "DELETE destination_translations 9,zh-CN",
                "UPDATE destination_translations zh-TW", "SELECT destination_translation_sources 504");
    }

    /**
     * 번역 목록에 빈 항목이 있으면 등록은 건너뛰지만, 수정은 기존 번역과 견주다 실패해 되돌아간다.
     * 수정 쪽은 고쳐야 할 기존 결함이며 Phase 09에서 다룬다. 여기서는 정리 작업이 결과를 바꾸지 않는지만 본다.
     */
    @Test
    void anEmptyTranslationSlotIsSkippedOnRegistrationButFailsOnUpdate() {
        var form = filledForm(DestinationType.ATTRACTION);
        form.setTranslations(Arrays.asList(null, form.getTranslations().get(0)));

        registration.registerDestination(form, 7L, null);
        assertThat(log).filteredOn(event -> event.contains("destination_translations"))
                .containsExactly("INSERT destination_translations ko");

        givenStored(DestinationType.ATTRACTION);
        log.clear();
        assertThatThrownBy(() -> destinations.updateDestination(ID, form)).isInstanceOf(NullPointerException.class);
        assertThat(log).endsWith("SELECT destination_translations 9", "rollback");
    }

    /** 유형이 없으면 여행지 행을 쓴 뒤 유형별 저장에서 실패하고 되돌아간다. */
    @Test
    void aMissingTypeFailsRightAfterTheDestinationRow() {
        var form = filledForm(DestinationType.ATTRACTION);
        form.setType(null);
        assertThatThrownBy(() -> registration.registerDestination(form, 7L, null))
                .isInstanceOf(NullPointerException.class);
        assertThat(log).containsExactly("begin", "INSERT destinations", "rollback");

        givenStored(DestinationType.ATTRACTION);
        log.clear();
        assertThatThrownBy(() -> destinations.updateDestination(ID, form)).isInstanceOf(NullPointerException.class);
        assertThat(log).containsExactly("begin", "SELECT destinations 9", "UPDATE destinations", "rollback");
    }

    /** 관리자 상세는 원문만, 공개 상세는 번역까지 읽는다. 카페는 식당과 같은 칸에 담긴다. */
    @ParameterizedTest
    @EnumSource(DestinationType.class)
    void theDetailReadsOnlyTheTablesOfItsType(DestinationType type) {
        givenStored(type);
        String subtype = subtype(type);
        List<String> common = List.of("SELECT destinations 9", "SELECT destination_translations 9",
                "SELECT destination_images 9", "SELECT destination_categories 9", "SELECT destination_categories 9");

        var admin = destinations.getDestinationDetailWithInfo(ID);

        assertThat(log).containsExactlyElementsOf(concat(common,
                "SELECT " + subtype + "_info 9", "SELECT " + subtype + "_amenities 9"));
        assertOnlyTheDetailOf(subtype, admin, "원문 " + subtype);
        assertThat(amenities(admin, subtype)).extracting(AmenityDto::getName).containsExactly(subtype + " ko");

        for (boolean representativeOnly : new boolean[]{true, false}) {
            log.clear();
            var shown = representativeOnly
                    ? destinations.getPublicDestinationDetailWithInfo(ID, SupportedLanguage.JAPANESE)
                    : destinations.getDestinationDetailWithInfo(ID, SupportedLanguage.JAPANESE);

            assertThat(log).containsExactlyElementsOf(concat(common, "SELECT " + subtype + "_info 9",
                    "SELECT " + subtype + "_info_translations 9", "SELECT " + subtype + "_amenities 9"));
            assertOnlyTheDetailOf(subtype, shown, "번역 ja " + subtype);
            assertThat(amenities(shown, subtype)).extracting(AmenityDto::getName).containsExactly(subtype + " ja");
        }
    }

    private void assertRolledBackAt(int step, List<String> success, Runnable save) {
        log.clear();
        failAt = step;
        assertThatThrownBy(save::run).as("%d번째 %s", step, success.get(step))
                .isExactlyInstanceOf(DataAccessResourceFailureException.class);
        assertThat(log).containsExactlyElementsOf(concat(success.subList(0, step), "rollback"));
    }

    private List<String> registrationOf(DestinationType type) {
        String subtype = subtype(type);
        return concat(List.of("begin", "INSERT destinations"),
                "INSERT " + subtype + "_info",
                "SELECT " + subtype + "_info_translations 9",
                "INSERT " + subtype + "_info_translations ko",
                "INSERT " + subtype + "_info_translations en",
                "INSERT destination_translations ko",
                "INSERT destination_translations en",
                "INSERT destination_translations ja",
                "INSERT destination_categories 9,20",
                "INSERT destination_categories 9,10",
                "UPDATE destination_categories 9,20",
                "INSERT " + subtype + "_amenities 9," + amenity(type),
                "INSERT " + subtype + "_amenities 9," + (amenity(type) + 1),
                "commit");
    }

    private List<String> updateOf(DestinationType type) {
        String subtype = subtype(type);
        return concat(List.of("begin", "SELECT destinations 9", "UPDATE destinations"),
                "UPDATE " + subtype + "_info",
                "SELECT " + subtype + "_info_translations 9",
                "UPDATE " + subtype + "_info_translations ko",
                "INSERT " + subtype + "_info_translations en",
                "DELETE " + subtype + "_info_translations 9,ja",
                "SELECT destination_translations 9",
                "UPDATE destination_translations ko",
                "SELECT destination_translation_sources 500",
                "UPDATE destination_translation_sources 500,false",
                "UPDATE destination_translations en",
                "SELECT destination_translation_sources 501",
                "UPDATE destination_translation_sources 501,true",
                "INSERT destination_translations ja",
                "DELETE destination_translations 9,zh-CN",
                "SELECT destination_categories 9",
                "INSERT destination_categories 9,20",
                "DELETE destination_categories 9,30",
                "SELECT destination_categories 9",
                "UPDATE destination_categories 9",
                "UPDATE destination_categories 9,20",
                "DELETE " + subtype + "_amenities 9",
                "INSERT " + subtype + "_amenities 9," + amenity(type),
                "INSERT " + subtype + "_amenities 9," + (amenity(type) + 1),
                "commit");
    }

    private static List<String> withoutInfo(List<String> events) {
        return events.stream().filter(event -> !event.contains("_info")).toList();
    }

    private static List<String> concat(List<String> first, String... rest) {
        return Stream.concat(first.stream(), Stream.of(rest)).toList();
    }

    private static String subtype(DestinationType type) {
        return switch (type) {
            case ATTRACTION -> "attraction";
            case ACCOMMODATION -> "accommodation";
            case RESTAURANTS, CAFE -> "restaurant";
            case ACTIVITY -> "activity";
            case SHOP -> "shop";
        };
    }

    /** 유형마다 겹치지 않는 편의시설 번호. */
    private static int amenity(DestinationType type) {
        return SUBTYPES.indexOf(subtype(type)) * 10 + 1;
    }

    /** 다섯 유형의 상세정보·번역·편의시설을 모두 다른 값으로 채운다. */
    private DestinationForm filledForm(DestinationType type) {
        var form = new DestinationForm();
        form.setType(type);
        form.setLatitude(new BigDecimal("37.5"));
        form.setLongitude(new BigDecimal("127.1"));
        form.setGooglePlaceId("place-new");
        form.setSeason("WINTER");
        form.setRegionId(3L);
        form.setCategoryIds(List.of(20L, 10L));
        form.setMainCategoryId(20L);
        fill(form.getTranslations().get(0), "이름", "간단", "설명");
        fill(form.getTranslations().get(1), "Name", "Short", "Edited");
        // 값이 하나만 있어도 저장한다. 간체와 번체는 비워 둔다.
        fill(form.getTranslations().get(2), null, null, "日本語");
        var bean = PropertyAccessorFactory.forBeanPropertyAccess(form);
        for (String subtype : SUBTYPES) {
            bean.setPropertyValue(subtype + "Info", info(subtype, "입력 " + subtype));
            int amenity = SUBTYPES.indexOf(subtype) * 10 + 1;
            bean.setPropertyValue(subtype + "AmenityIds", List.of(amenity, amenity + 1));
            bean.setPropertyValue(subtype + "InfoTranslations[0]." + text(subtype), "English " + subtype);
        }
        return form;
    }

    private static void fill(DestinationTranslationForm slot, String name, String shortDescription, String description) {
        slot.setName(name);
        slot.setShortDescription(shortDescription);
        slot.setDescription(description);
    }

    private void givenStored(DestinationType type) {
        stored = new Destination();
        stored.setId(ID);
        stored.setType(type);
        stored.setLatitude(BigDecimal.ONE);
        stored.setLongitude(BigDecimal.ONE);
        stored.setGooglePlaceId("place-old");
        stored.setSeason(DestinationSeason.SPRING);
        stored.setRegionId(1L);
        stored.setUserID(77L);
        stored.setViews(123);
        stored.setCreatedAt(new Timestamp(1_000L));
        stored.setSourceType("WIKIDATA");
        stored.setExternalContentId("Q243");
        for (String subtype : SUBTYPES) storedInfo.put(subtype, info(subtype, "원문 " + subtype));
        storedInfoLanguages.clear();
        storedInfoLanguages.addAll(List.of("ko", "ja"));
        storedTranslations.clear();
        storedTranslations.addAll(List.of(translation(500L, "ko", "이전"), translation(501L, "en", "Before"),
                translation(502L, "zh-CN", "以前")));
        // 두 출처의 원문은 이번에 보낼 한국어 설명과 같다. 한국어는 원문 그대로, 영어는 고친 것이 된다.
        for (long id : new long[]{500L, 501L}) {
            var source = new DestinationTranslationSource();
            source.setDestinationTranslationId(id);
            source.setOriginalContentSha256(TranslationSourceHash.sha256("설명"));
            storedSources.put(id, source);
        }
        storedCategories.clear();
        storedCategories.addAll(List.of(10L, 30L));
        storedMainCategory = 10L;
    }

    private static DestinationTranslation translation(Long id, String language, String text) {
        var translation = new DestinationTranslation();
        translation.setId(id);
        translation.setDestinationId(ID);
        translation.setLanguageCode(language);
        translation.setName(text);
        return translation;
    }

    /** 번역되는 칸 가운데 유형마다 하나. */
    private static String text(String subtype) {
        return switch (subtype) {
            case "accommodation" -> "etc";
            case "restaurant" -> "mainMenu";
            default -> "guide";
        };
    }

    private static Object info(String subtype, String value) {
        Object info = switch (subtype) {
            case "attraction" -> new AttractionInfo();
            case "accommodation" -> new AccommodationInfo();
            case "restaurant" -> new RestaurantInfo();
            case "activity" -> new ActivityInfo();
            default -> new ShopInfo();
        };
        PropertyAccessorFactory.forBeanPropertyAccess(info).setPropertyValue(text(subtype), value);
        return info;
    }

    /** 자기 유형의 상세정보만 이 여행지 번호로 저장하고, 나머지 유형의 입력은 손대지 않는다. */
    private void assertOnlyTheInfoOf(DestinationType type, DestinationForm form, String verb) {
        var bean = PropertyAccessorFactory.forBeanPropertyAccess(form);
        for (String subtype : SUBTYPES) {
            boolean own = subtype.equals(subtype(type));
            assertThat(bean.getPropertyValue(subtype + "Info.destinationId")).as(subtype).isEqualTo(own ? ID : null);
            if (!own) continue;
            assertThat(valueOf(verb + subtype + "_info")).isSameAs(bean.getPropertyValue(subtype + "Info"));
            assertThat(read(valueOf("INSERT " + subtype + "_info_translations en"), text(subtype)))
                    .isEqualTo("English " + subtype);
            assertThat(read(valueOf(verb + subtype + "_info_translations ko"), text(subtype)))
                    .isEqualTo("입력 " + subtype);
        }
    }

    private static void assertOnlyTheDetailOf(String expected, DestinationDetailDto detail, String value) {
        for (String subtype : SUBTYPES) {
            Object info = read(detail, subtype + "Info");
            if (subtype.equals(expected)) {
                assertThat(read(info, text(subtype))).isEqualTo(value);
            } else {
                assertThat(info).as(subtype).isNull();
                assertThat(amenities(detail, subtype)).as(subtype).isNull();
            }
        }
        assertThat(detail.getCategoryIds()).containsExactly(10L, 30L);
        assertThat(detail.getMainCategoryId()).isEqualTo(10L);
    }

    @SuppressWarnings("unchecked")
    private static List<AmenityDto> amenities(DestinationDetailDto detail, String subtype) {
        return (List<AmenityDto>) read(detail, subtype + "Amenities");
    }

    private static Object read(Object bean, String property) {
        return PropertyAccessorFactory.forBeanPropertyAccess(bean).getPropertyValue(property);
    }

    private List<String> texts(String statement) {
        return values.stream().filter(value -> ((String) value[0]).startsWith(statement + " "))
                .map(value -> (DestinationTranslation) value[1])
                .map(text -> Stream.of(text.getDestinationId(), text.getLanguageCode(), text.getName(),
                        text.getShortDescription(), text.getDescription()).map(String::valueOf)
                        .collect(Collectors.joining(" "))).toList();
    }

    private Object valueOf(String event) {
        return values.stream().filter(value -> value[0].equals(event)).findFirst().orElseThrow()[1];
    }

    private Object execute(String mapperMethod, String statement, Object[] arguments) {
        String event = statement + describe(arguments);
        log.add(event);
        values.add(new Object[]{event, arguments[0]});
        String table = statement.substring(statement.indexOf(' ') + 1);
        String subtype = table.substring(0, Math.max(table.indexOf('_'), 0));
        if (!statement.startsWith("SELECT ")) {
            if (mapperMethod.equals("insertDestination")) ((Destination) arguments[0]).setId(ID);
            return mapperMethod.equals("markMainCategory") ? markedMainCategories : 1;
        }
        return switch (mapperMethod) {
            case "findById", "findDestinationDetail", "findPublicDestinationDetail" -> stored;
            case "findTranslationByDestinationAndLanguage" -> throw new AssertionError(event);
            case "findTranslationsByDestinationId" -> table.equals("destination_translations")
                    ? List.copyOf(storedTranslations)
                    : storedInfoLanguages.stream().map(language -> infoTranslation(subtype, language)).toList();
            case "findByTranslationId" -> storedSources.get((Long) arguments[0]);
            case "findCategoryIdsByDestinationId" -> List.copyOf(storedCategories);
            case "findMainCategoryId" -> storedMainCategory;
            case "findImagesByDestinationId", "findPublicRepresentativeImage" -> List.of();
            case "findByDestinationId" -> storedInfo.get(subtype);
            default -> {
                assertThat(mapperMethod).endsWith("AmenityTranslationsByDestinationId");
                yield List.of(amenityName(subtype, "ko"), amenityName(subtype, "ja"));
            }
        };
    }

    /** 숫자·문자열 인자는 그대로, 번역 객체는 언어로, 나머지 객체는 생략해 적는다. */
    private static String describe(Object[] arguments) {
        if (arguments.length == 1 && !(arguments[0] instanceof Long)) {
            BeanWrapper bean = PropertyAccessorFactory.forBeanPropertyAccess(arguments[0]);
            return bean.isReadableProperty("languageCode") ? " " + bean.getPropertyValue("languageCode") : "";
        }
        return " " + Arrays.stream(arguments).map(String::valueOf).collect(Collectors.joining(","));
    }

    private static Object infoTranslation(String subtype, String language) {
        try {
            Object translation = Class.forName("com.tripbora.model." + Character.toUpperCase(subtype.charAt(0))
                    + subtype.substring(1) + "InfoTranslation").getDeclaredConstructor().newInstance();
            var bean = PropertyAccessorFactory.forBeanPropertyAccess(translation);
            bean.setPropertyValue("languageCode", language);
            bean.setPropertyValue(text(subtype), "번역 " + language + " " + subtype);
            return translation;
        } catch (ReflectiveOperationException exception) {
            throw new IllegalStateException(subtype, exception);
        }
    }

    private static AmenityTranslation amenityName(String subtype, String language) {
        var name = new AmenityTranslation();
        name.setAmenityId(1);
        name.setCode("CODE");
        name.setLanguageCode(language);
        name.setName(subtype + " " + language);
        return name;
    }
}
