package com.tripbora.service.destination;

import com.tripbora.config.i18n.SupportedLanguage;
import com.tripbora.dto.AdminDestinationDataStatusCounts;
import com.tripbora.dto.AdminDestinationListItemDto;
import com.tripbora.dto.DestinationDetailDto;
import com.tripbora.dto.DestinationForm;
import com.tripbora.dto.DestinationTranslationForm;
import com.tripbora.model.Destination;
import com.tripbora.model.DestinationSeason;
import com.tripbora.model.DestinationTranslation;
import com.tripbora.model.DestinationTranslationSource;
import com.tripbora.repository.destination.DestinationMapper;
import com.tripbora.repository.destination.DestinationTranslationSourceMapper;
import com.tripbora.repository.destination.DestinationViewDailyMapper;
import com.tripbora.service.amenity.AmenityService;
import com.tripbora.service.info.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.*;
import java.util.function.Function;
import java.util.function.Predicate;

@Service
public class DestinationService {

    private final DestinationMapper destinationMapper;
    private final DestinationImageService destinationImageService;
    /** 유형별 상세정보와 편의시설 */
    private final DestinationTypeDetails typeDetails;

    /** 여행지 번역 일괄 조회와 언어 대체 규칙은 코스 STOP 과 함께 쓰도록 떼어 두었다. */
    private final DestinationLocalizationService destinationLocalizationService;
    @Autowired private DestinationTranslationSourceMapper translationSourceMapper;
    /** 상세 조회의 일별 집계(지금 뜨는 여행지). 날짜는 Asia/Seoul 기준이다. */
    @Autowired private DestinationViewDailyMapper viewDailyMapper;
    @Autowired private DestinationViewClock viewClock;

    /** 관리자가 화면에서 직접 입력한 여행지. 등록 출처는 ADMIN 이다. */
    public static final String ADMIN_SOURCE_TYPE = "ADMIN";
    /** TourAPI 에서 가져온 여행지. contentId 와 짝을 이뤄 중복 판정 기준이 된다. */
    public static final String KTO_TOUR_API_SOURCE_TYPE = "KTO_TOURAPI";
    public static final String WIKIDATA_SOURCE_TYPE = "WIKIDATA";

    public DestinationService(DestinationMapper destinationMapper, DestinationImageService destinationImageService,
                              AmenityService amenityService, AccommodationInfoService accommodationInfoService,
                              AttractionInfoService attractionInfoService,
                              RestaurantInfoService restaurantInfoService, ActivityInfoService activityInfoService,
                              ShopInfoService shopInfoService,
                              DestinationLocalizationService destinationLocalizationService) {
        this.destinationMapper = destinationMapper;
        this.destinationImageService = destinationImageService;
        this.typeDetails = new DestinationTypeDetails(amenityService, attractionInfoService,
                accommodationInfoService, restaurantInfoService, activityInfoService, shopInfoService);
        this.destinationLocalizationService = destinationLocalizationService;
    }

    public Long registerDestination(DestinationForm form, Long userId) {
        return registerDestination(form, userId, null);
    }

    /**
     * @param externalContentId TourAPI contentId. null 이면 관리자 직접 등록(ADMIN)으로 저장한다.
     */
    public Long registerDestination(DestinationForm form, Long userId, String externalContentId) {
        return registerDestination(form, userId,
                externalContentId == null ? ADMIN_SOURCE_TYPE : KTO_TOUR_API_SOURCE_TYPE,
                externalContentId);
    }

    /**
     * 여행지와 상세정보, 번역, 카테고리, 편의시설, 올린 사진을 차례로 저장한다.
     *
     * <p>트랜잭션을 직접 열지 않는다. 출처와 외부 사진까지 함께 저장하는 바깥 서비스가 열어야 전체가 한 번에 되돌아간다.
     */
    public Long registerDestination(DestinationForm form, Long userId, String sourceType,
                                    String externalContentId) {
        // 잘못된 대표값이면 어떤 DB 작업도 시작하지 않는다. KTO·Wikidata 처럼 값이 없으면 가장 작은 ID가 대표다.
        Long mainCategoryId = resolveMainCategoryId(form.getCategoryIds(), form.getMainCategoryId());
        Destination destination = newDestination(form, userId, sourceType, externalContentId);
        destinationMapper.insertDestination(destination);
        Long destinationId = destination.getId();

        // 상세정보 번역과 편의시설이 상세정보 행을 참조하므로 먼저 만든다.
        typeDetails.insertInfo(destinationId, form);
        for (DestinationTranslationForm slot : form.getTranslations()) {
            if (keepsTranslation(slot)) insertTranslation(destinationId, slot);
        }
        for (Long categoryId : form.getCategoryIds()) {
            destinationMapper.insertDestinationCategory(destinationId, categoryId);
        }
        saveMainCategory(destinationId, null, mainCategoryId);
        typeDetails.insertAmenities(destinationId, form);
        saveUploadedImages(destinationId, form);
        return destinationId;
    }

    private static Destination newDestination(DestinationForm form, Long userId, String sourceType,
                                              String externalContentId) {
        Destination destination = new Destination();
        applyBasicFields(destination, form);
        destination.setUserID(userId);
        destination.setViews(0);
        destination.setCreatedAt(new java.sql.Timestamp(System.currentTimeMillis()));
        destination.setSourceType(sourceType);
        destination.setExternalContentId(externalContentId);
        return destination;
    }

    /** 등록과 수정이 함께 다루는 값. 등록자, 조회수, 등록일, 출처는 등록할 때만 정한다. */
    private static void applyBasicFields(Destination destination, DestinationForm form) {
        destination.setLatitude(form.getLatitude());
        destination.setLongitude(form.getLongitude());
        destination.setGooglePlaceId(form.getGooglePlaceId());
        destination.setSeason(DestinationSeason.valueOf(form.getSeason()));
        destination.setRegionId(form.getRegionId());
        destination.setType(form.getType());
    }

    private void insertTranslation(Long destinationId, DestinationTranslationForm slot) {
        DestinationTranslation translation = new DestinationTranslation();
        translation.setDestinationId(destinationId);
        translation.setLanguageCode(slot.getLanguageCode());
        applyTexts(translation, slot);
        destinationMapper.insertTranslation(translation);
    }

    private static void applyTexts(DestinationTranslation translation, DestinationTranslationForm slot) {
        translation.setName(slot.getName());
        translation.setDescription(slot.getDescription());
        translation.setShortDescription(slot.getShortDescription());
    }

    private void saveUploadedImages(Long destinationId, DestinationForm form) {
        destinationImageService.saveImages(
                destinationId,
                form.getImages(),
                form.isMain(),
                form.isSlide(),
                form.getImageSourceNames(),
                form.getImagePhotographers(),
                form.getImageLicenseTypes(),
                form.getImageLicenseDetails(),
                form.getImageSourceUrls(),
                form.getImageCommonSourceUrls(),
                form.getImageWorkPageUrls());
    }

    /** TourAPI contentId 로만 본 중복 여부. 여행지명은 보지 않는다. */
    public boolean existsTourApiDestination(String externalContentId) {
        if (externalContentId == null || externalContentId.isBlank()) {
            return false;
        }
        return destinationMapper.countByExternalContentId(
                KTO_TOUR_API_SOURCE_TYPE, externalContentId.strip()) > 0;
    }

    public Long findTourApiDestinationId(String externalContentId) {
        if (externalContentId == null || externalContentId.isBlank()) {
            return null;
        }
        return destinationMapper.findIdByExternalContentId(KTO_TOUR_API_SOURCE_TYPE, externalContentId.strip());
    }

    public Long findWikidataDestinationId(String qid) {
        return destinationMapper.findIdByExternalContentId(WIKIDATA_SOURCE_TYPE, qid);
    }

    /** 여행지에 연결된 Wikidata QID를 저장된 그대로 돌려준다. 없으면 null이며 형식은 확인하지 않는다. */
    public String findWikidataQid(Long destinationId) {
        return destinationMapper.findExternalContentIdBySourceType(destinationId, WIKIDATA_SOURCE_TYPE);
    }

    // 후보 목록의 등록 여부 표시는 DestinationDuplicateService(외부 ID·Place ID·이름·위치 공통 판별)가 맡는다.

    public List<Destination> getDomesticDestinations() {
        return destinationMapper.findDomestic();
    }

    public DestinationDetailDto getDestinationDetailWithInfo(Long id) {
        return getDestinationDetailWithInfo(id, SupportedLanguage.KOREAN, false);
    }

    public DestinationDetailDto getDestinationDetailWithInfo(Long id,
                                                              SupportedLanguage requestedLanguage) {
        return getDestinationDetailWithInfo(id, requestedLanguage, true);
    }

    /** 공개 상세는 이미지 전체 JOIN/조회 없이 대표 사진 한 개만 읽는다. */
    public DestinationDetailDto getPublicDestinationDetailWithInfo(Long id, SupportedLanguage language) {
        return getDestinationDetailWithInfo(id, language, true, true);
    }

    private DestinationDetailDto getDestinationDetailWithInfo(Long id,
                                                               SupportedLanguage requestedLanguage,
                                                               boolean localizeSubtypeInfo) {
        return getDestinationDetailWithInfo(id, requestedLanguage, localizeSubtypeInfo, false);
    }

    private DestinationDetailDto getDestinationDetailWithInfo(Long id, SupportedLanguage requestedLanguage,
                                                               boolean localizeSubtypeInfo, boolean publicDetail) {
        Destination destination = publicDetail ? destinationMapper.findPublicDestinationDetail(id)
                : destinationMapper.findDestinationDetail(id);
        if (destination == null) return null;

        List<DestinationTranslation> translations =
                destinationMapper.findTranslationsByDestinationId(id);
        if (translations == null || translations.isEmpty()) return null;

        applyLocalizedContent(destination, translations,
                requestedLanguage == null ? SupportedLanguage.KOREAN : requestedLanguage);

        DestinationDetailDto dto = new DestinationDetailDto();
        dto.setDestination(destination);

        // 이미지 리스트
        dto.setImages(publicDetail ? destinationMapper.findPublicRepresentativeImage(id)
                : destinationMapper.findImagesByDestinationId(id));
        dto.setCategoryIds(destinationMapper.findCategoryIdsByDestinationId(id));
        dto.setMainCategoryId(destinationMapper.findMainCategoryId(id));

        // 타입별 상세정보 및 amenity 리스트 셋팅
        typeDetails.load(dto, destination.getType(), id, requestedLanguage, localizeSubtypeInfo);
        return dto;
    }

    private void applyLocalizedContent(Destination destination,
                                       List<DestinationTranslation> translations,
                                       SupportedLanguage requestedLanguage) {
        List<DestinationTranslation> ordered = orderedTranslations(translations);
        DestinationTranslation requested = translationFor(
                ordered, requestedLanguage.getLanguageTag());
        DestinationTranslation korean = translationFor(
                ordered, SupportedLanguage.KOREAN.getLanguageTag());

        destination.setName(localizedField(
                DestinationTranslation::getName, requested, korean, ordered));
        destination.setShortDescription(localizedField(
                DestinationTranslation::getShortDescription, requested, korean, ordered));
        destination.setDescription(localizedField(
                DestinationTranslation::getDescription, requested, korean, ordered));
    }

    /**
     * 그 언어 줄을 남길지 정한다.
     *
     * <p>한국어는 원본이라 늘 남기고, 나머지 언어는 이름·간단 설명·상세 설명 중
     * 하나라도 실제 값이 있어야 남긴다. 공백만 있는 값은 없는 것으로 본다.
     * (유형별 상세정보 번역과 같은 규칙)
     */
    private boolean keepsTranslation(DestinationTranslationForm form) {
        if (form == null || form.getLanguageCode() == null) {
            return false;
        }
        if (SupportedLanguage.KOREAN.getLanguageTag().equals(form.getLanguageCode())) {
            return true;
        }
        return hasText(form.getName())
                || hasText(form.getShortDescription())
                || hasText(form.getDescription());
    }

    private boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private List<DestinationTranslation> orderedTranslations(
            Collection<DestinationTranslation> translations) {
        return destinationLocalizationService.orderedTranslations(translations);
    }

    private DestinationTranslation translationFor(List<DestinationTranslation> translations,
                                                  String languageTag) {
        return destinationLocalizationService.translationFor(translations, languageTag);
    }

    private String localizedField(Function<DestinationTranslation, String> field,
                                  DestinationTranslation requested,
                                  DestinationTranslation korean,
                                  List<DestinationTranslation> ordered) {
        return destinationLocalizationService.localizedField(field, requested, korean, ordered);
    }

    // 상세 페이지 여행지 추천
    public List<Destination> getSimilarDestinations(Long destinationId, int limit) {
        Destination destination = destinationMapper.findById(destinationId);
        if (destination == null) return Collections.emptyList();

        Long regionId = destination.getRegionId();
        List<Long> categoryIds = destinationMapper.findCategoryIdsByDestinationId(destinationId);

        if (categoryIds == null || categoryIds.isEmpty()) return Collections.emptyList();

        return destinationMapper.findSimilarDestinations(regionId, categoryIds, destinationId, limit);
    }

    public Destination findById(Long id) {
        return destinationMapper.findById(id);
    }

    /** 공개 상태만 갱신한다. 본문·이미지·번역·기존 코스/계획 참조에는 손대지 않는다. */
    @Transactional
    @org.springframework.security.access.prepost.PreAuthorize("hasRole('ADMIN')")
    public boolean setPublicVisible(Long id, boolean publicVisible) {
        if (id == null || id <= 0) throw new IllegalArgumentException("여행지 ID가 올바르지 않습니다.");
        if (destinationMapper.updateVisibility(id, publicVisible) == 0) {
            // 동일 상태로 재요청한 경우에도 대상이 존재하면 성공이다.
            if (destinationMapper.findById(id) == null) throw new DestinationNotFoundException();
        }
        return publicVisible;
    }

    /** 관리자 여행지 목록 한 쪽. 지역·분류·데이터 상태·검색·정렬은 모두 DB 조회 단계에서 적용한다. */
    public List<AdminDestinationListItemDto> getAdminDestinationPage(List<Long> regionIds, String destinationType,
                                                                     String dataStatus, String keyword, String sort,
                                                                     long offset, int size) {
        return getAdminDestinationPage(regionIds, destinationType, dataStatus, keyword, sort, offset, size, null);
    }

    public List<AdminDestinationListItemDto> getAdminDestinationPage(List<Long> regionIds, String destinationType,
            String dataStatus, String keyword, String sort, long offset, int size, Boolean publicVisible) {
        if (regionIds == null || regionIds.isEmpty()) {
            return List.of();
        }
        DestinationSearchKeyword search = DestinationSearchKeyword.of(keyword);
        return destinationMapper.findAdminDestinationPage(regionIds, destinationType, dataStatus,
                search.namePattern(), search.chosungPattern(), sort, offset, size, publicVisible);
    }

    public int countAdminDestinations(List<Long> regionIds, String destinationType, String dataStatus,
                                      String keyword) {
        return countAdminDestinations(regionIds, destinationType, dataStatus, keyword, null);
    }

    public int countAdminDestinations(List<Long> regionIds, String destinationType, String dataStatus,
                                      String keyword, Boolean publicVisible) {
        if (regionIds == null || regionIds.isEmpty()) {
            return 0;
        }
        DestinationSearchKeyword search = DestinationSearchKeyword.of(keyword);
        return destinationMapper.countAdminDestinations(regionIds, destinationType, dataStatus,
                search.namePattern(), search.chosungPattern(), publicVisible);
    }

    /** 관리자 목록 상단 데이터 상태별 건수. 데이터 상태 필터만 빼고 지금 목록 조건을 그대로 쓴다. */
    public AdminDestinationDataStatusCounts getAdminDestinationDataStatusCounts(List<Long> regionIds,
                                                                                String destinationType,
                                                                                String keyword) {
        return getAdminDestinationDataStatusCounts(regionIds, destinationType, keyword, null);
    }

    public AdminDestinationDataStatusCounts getAdminDestinationDataStatusCounts(List<Long> regionIds,
            String destinationType, String keyword, Boolean publicVisible) {
        if (regionIds == null || regionIds.isEmpty()) {
            return new AdminDestinationDataStatusCounts();
        }
        DestinationSearchKeyword search = DestinationSearchKeyword.of(keyword);
        AdminDestinationDataStatusCounts counts = destinationMapper.countAdminDestinationDataStatus(
                regionIds, destinationType, search.namePattern(), search.chosungPattern(), publicVisible);
        return counts != null ? counts : new AdminDestinationDataStatusCounts();
    }


    // 조회수 증가
    public void incrementViewCount(Long id) {
        destinationMapper.incrementViewCount(id);
    }

    /**
     * 여행지 상세 조회 한 번을 기록한다.
     * 누적 조회수(destinations.views)는 매번 +1 하고, 일별 집계(destination_view_daily)는
     * firstViewOn 이 '오늘(KST) 처음 본 여행지'라고 답할 때만 +1 한다. 두 쓰기는 한 트랜잭션이다.
     * 세션 중복 판정은 웹 계층이 firstViewOn 으로 넘긴다. (이 서비스와 Mapper 는 세션을 모른다)
     */
    @Transactional
    public void recordDetailView(Long destinationId, Predicate<LocalDate> firstViewOn) {
        incrementViewCount(destinationId);
        LocalDate today = viewClock.today();
        if (firstViewOn.test(today)) {
            viewDailyMapper.incrementDailyView(destinationId, today);
        }
    }

    /** 관리자 삭제 트랜잭션에서 카탈로그 연관 행과 여행지 본체를 순서대로 제거한다. */
    public void deleteDestinationRows(Long id) {
        destinationMapper.deleteImagesByDestinationId(id);
        destinationMapper.deleteTranslationsByDestinationId(id);
        destinationMapper.deleteCommentsByDestinationId(id);
        destinationMapper.deleteDestinationCategoriesByDestinationId(id);
        destinationMapper.deleteById(id);
    }

    public Map<Long, DestinationTranslation> resolveLocalizedContentByDestinationIds(
            Collection<Long> destinationIds,
            SupportedLanguage requestedLanguage) {
        return destinationLocalizationService.resolveLocalizedContentByDestinationIds(
                destinationIds, requestedLanguage);
    }

    /**
     * 저장할 대표 카테고리. 선택한 카테고리 중 하나여야 한다.
     *
     * @return 요청한 대표, 요청이 없으면 선택한 것 중 가장 작은 ID, 선택이 없으면 null
     * @throws InvalidMainCategoryException 선택하지 않은 카테고리를 대표로 보낸 경우
     */
    public static Long resolveMainCategoryId(List<Long> categoryIds, Long requestedMainCategoryId) {
        List<Long> selected = categoryIds == null ? List.of()
                : categoryIds.stream().filter(Objects::nonNull).toList();
        if (requestedMainCategoryId != null) {
            if (!selected.contains(requestedMainCategoryId)) {
                throw new InvalidMainCategoryException();
            }
            return requestedMainCategoryId;
        }
        return selected.stream().min(Comparator.naturalOrder()).orElse(null);
    }

    /**
     * 연결을 모두 맞춘 뒤 대표 표시만 바꾼다. 기존 대표를 먼저 지워야 여행지당 대표 1개 UNIQUE 와 부딪히지 않는다.
     *
     * @param current 연결을 맞춘 뒤의 현재 대표(새로 등록한 여행지는 null)
     */
    private void saveMainCategory(Long destinationId, Long current, Long mainCategoryId) {
        if (Objects.equals(current, mainCategoryId)) {
            return;
        }
        if (current != null) {
            destinationMapper.clearMainCategory(destinationId);
        }
        if (mainCategoryId != null && destinationMapper.markMainCategory(destinationId, mainCategoryId) != 1) {
            // 방금 맞춘 연결에 없는 대표 → 트랜잭션을 되돌린다.
            throw new IllegalStateException("Main category link is missing: destinationId="
                    + destinationId + ", categoryId=" + mainCategoryId);
        }
    }

    /**
     * 기본 정보, 상세정보, 번역과 출처, 카테고리, 편의시설을 차례로 고친다. 사진은 다루지 않는다.
     *
     * <p>{@code UPDATE destinations}가 여행지 행을 잠그므로, 같은 여행지를 동시에 고치면 뒤 요청은 거기서 기다린다.
     * 하위 행을 읽거나 쓰는 일을 그 앞으로 옮기면 안 된다.
     */
    @Transactional
    public void updateDestination(Long destinationId, DestinationForm form) {
        // 이미 삭제된 여행지의 stale 수정 폼이면 어떤 DB 작업도 시작하지 않는다.
        Destination destination = destinationMapper.findById(destinationId);
        if (destination == null) {
            throw new DestinationNotFoundException();
        }
        Long mainCategoryId = resolveMainCategoryId(form.getCategoryIds(), form.getMainCategoryId());
        applyBasicFields(destination, form);
        destinationMapper.updateDestination(destination);

        typeDetails.updateInfo(destinationId, form);
        updateTranslations(destinationId, form);
        updateCategories(destinationId, form.getCategoryIds(), mainCategoryId);
        typeDetails.replaceAmenities(destinationId, form);
    }

    /** 값이 하나도 없는 번역 언어는 남기지 않는다. 있던 줄이면 그 언어만 지운다. */
    private void updateTranslations(Long destinationId, DestinationForm form) {
        List<DestinationTranslation> stored = destinationMapper.findTranslationsByDestinationId(destinationId);
        for (DestinationTranslationForm slot : form.getTranslations()) {
            DestinationTranslation match = stored.stream()
                    .filter(translation -> translation.getLanguageCode().equals(slot.getLanguageCode()))
                    .findFirst().orElse(null);
            if (!keepsTranslation(slot)) {
                if (match != null) {
                    destinationMapper.deleteTranslation(destinationId, slot.getLanguageCode());
                }
            } else if (match == null) {
                insertTranslation(destinationId, slot);
            } else {
                applyTexts(match, slot);
                destinationMapper.updateTranslation(match);
                updateTranslationSource(match, form.getWikipediaUnlinkLanguages());
            }
        }
    }

    /** 설명을 비우거나 연결 해제를 고르면 Wikipedia 출처를 지우고, 아니면 원문에서 고쳤는지만 다시 표시한다. */
    private void updateTranslationSource(DestinationTranslation translation, List<String> unlinkLanguages) {
        DestinationTranslationSource source = translationSourceMapper == null ? null
                : translationSourceMapper.findByTranslationId(translation.getId());
        if (source == null) {
            return;
        }
        if (!hasText(translation.getDescription()) || unlinkLanguages.contains(translation.getLanguageCode())) {
            translationSourceMapper.deleteByTranslationId(translation.getId());
        } else {
            translationSourceMapper.updateModified(translation.getId(), !Arrays.equals(
                    TranslationSourceHash.sha256(translation.getDescription()),
                    source.getOriginalContentSha256()));
        }
    }

    /** 달라진 연결만 넣고 지운다. 새 연결을 먼저 넣고 뺀 연결을 나중에 지운다. */
    private void updateCategories(Long destinationId, List<Long> afterIds, Long mainCategoryId) {
        List<Long> beforeIds = destinationMapper.findCategoryIdsByDestinationId(destinationId);
        for (Long id : afterIds) {
            if (!beforeIds.contains(id)) {
                destinationMapper.insertDestinationCategory(destinationId, id);
            }
        }
        for (Long id : beforeIds) {
            if (!afterIds.contains(id)) {
                destinationMapper.deleteDestinationCategory(destinationId, id);
            }
        }
        // 대표는 연결 행의 표시만 바꾼다(대표만 바뀌면 위 연결 INSERT/DELETE 는 일어나지 않는다).
        saveMainCategory(destinationId, destinationMapper.findMainCategoryId(destinationId), mainCategoryId);
    }

    public List<DestinationTranslation> getTranslationsByDestinationId(Long destinationId) {
        return destinationMapper.findTranslationsByDestinationId(destinationId);
    }

    public Map<String, DestinationTranslationSource> getWikipediaSourcesByDestinationId(Long destinationId) {
        Map<String, DestinationTranslationSource> sources = new LinkedHashMap<>();
        List<DestinationTranslation> translations = destinationMapper.findTranslationsByDestinationId(destinationId);
        if (translations == null) return sources;
        for (DestinationTranslation translation : translations) {
            DestinationTranslationSource source = translationSourceMapper == null ? null
                    : translationSourceMapper.findByTranslationId(translation.getId());
            if (source != null) sources.put(translation.getLanguageCode(), source);
        }
        return sources;
    }

    public DestinationTranslationSource findDisplayedWikipediaSource(Long destinationId,
            SupportedLanguage requestedLanguage, String displayedDescription) {
        if (!hasText(displayedDescription)) return null;
        List<DestinationTranslation> ordered = orderedTranslations(
                destinationMapper.findTranslationsByDestinationId(destinationId));
        DestinationTranslation requested = translationFor(ordered, requestedLanguage.getLanguageTag());
        DestinationTranslation korean = translationFor(ordered, SupportedLanguage.KOREAN.getLanguageTag());
        List<DestinationTranslation> candidates = new ArrayList<>();
        if (requested != null) candidates.add(requested);
        if (korean != null && !candidates.contains(korean)) candidates.add(korean);
        for (DestinationTranslation translation : ordered) {
            if (!candidates.contains(translation)) candidates.add(translation);
        }
        for (DestinationTranslation translation : candidates) {
            if (hasText(translation.getDescription())) {
                return displayedDescription.equals(translation.getDescription())
                        ? translationSourceMapper.findByTranslationId(translation.getId()) : null;
            }
        }
        return null;
    }

    // 페이징
    // 국내 전체 여행지 페이징 (대한민국=7 기준)
    public List<Destination> getDomesticDestinationsPaged(int offset, int size, String sort) {
        return destinationMapper.findDomesticPaged(offset, size, sort);
    }
    public int countDomesticDestinations() {
        return destinationMapper.countDomestic();
    }

    // 지역별 여행지 페이징
    /**
     * 지역 목록 한 쪽.
     *
     * @param categoryIds 비어 있지 않으면 그중 하나라도 등록된 여행지만(대표만이 아니라 모든 카테고리 연결 기준)
     */
    public List<Destination> getDestinationsByRegionIdsPaged(List<Long> regionIds, List<Long> categoryIds,
                                                             int offset, int size, String sort) {
        return destinationMapper.findByRegionIdsPaged(regionIds, categoryIds, offset, size, sort);
    }
    public int countDestinationsByRegionIds(List<Long> regionIds, List<Long> categoryIds) {
        return destinationMapper.countByRegionIds(regionIds, categoryIds);
    }

    /**
     * 목록 카테고리 필터의 선택지: 카테고리 ID → 지역 범위에서 그 카테고리가 등록된 여행지 수.
     * 지역 범위 여행지에 등록된 카테고리와, 고른 카테고리 중 실제로 있는 것(0곳이어도)만 들어 있다.
     */
    public Map<Long, Integer> getCategoryFilterCounts(List<Long> regionIds, List<Long> selectedCategoryIds) {
        Map<Long, Integer> counts = new LinkedHashMap<>();
        if (regionIds == null || regionIds.isEmpty()) {
            return counts;
        }
        for (var row : destinationMapper.findCategoryFilterCounts(regionIds, selectedCategoryIds)) {
            if (row != null && row.getCategoryId() != null) {
                counts.put(row.getCategoryId(), row.getDestinationCount());
            }
        }
        return counts;
    }




}
