package com.tripbora.service.travelinfo;

import com.tripbora.dto.FestivalCreateForm;
import com.tripbora.config.i18n.SupportedLanguage;
import com.tripbora.model.FestivalInfo;
import com.tripbora.model.InfoCategory;
import com.tripbora.model.InfoImage;
import com.tripbora.model.InfoPeriod;
import com.tripbora.model.TravelInfo;
import com.tripbora.model.TravelInfoContentType;
import com.tripbora.repository.travelinfo.FestivalInfoMapper;
import com.tripbora.repository.travelinfo.TravelInfoMapper;
import com.tripbora.service.category.InfoCategoryService;
import com.tripbora.service.post.PostContentSanitizer;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.util.List;
import java.util.Set;

/**
 * 축제 입력을 검증하고 기본정보, 번역, 개최 기간, 상세정보, 사진을 한 트랜잭션으로 저장한다.
 *
 * <p>외부 API와 파일은 다루지 않는다. 공급자의 축제는 그쪽 서비스가 {@link #validateForCreate}로 입력을 확인하고
 * 사진까지 준비한 다음 {@link #createPrepared}로 넘기며, 저장에 실패했을 때의 파일 정리도 넘긴 쪽이 맡는다.
 */
@Service
@RequiredArgsConstructor
public class FestivalRegistrationService {

    private static final Set<String> TRANSLATION_CODES = SupportedLanguage.all().stream()
            .filter(language -> language != SupportedLanguage.KOREAN)
            .map(SupportedLanguage::getLanguageTag)
            .collect(java.util.stream.Collectors.toUnmodifiableSet());

    private static final String ADMIN_SOURCE_TYPE = "ADMIN";
    private static final String KTO_SOURCE_TYPE = "KTO_TOURAPI";

    private final TravelInfoMapper travelInfoMapper;
    private final FestivalInfoMapper festivalInfoMapper;
    private final InfoCategoryService infoCategoryService;
    private final PostContentSanitizer postContentSanitizer;
    private final TravelInfoService travelInfoService;
    private final FestivalInfoService festivalInfoService;

    /** 관리자가 직접 입력한 축제를 저장한다. */
    @Transactional
    public FestivalRegistrationResult create(FestivalCreateForm form, Long userId) {
        ValidatedFestival festival = validateForCreate(form, userId);
        if (festival.externalContentId() != null) {
            // 사진과 이용 조건을 확인하지 않은 채 공급자의 축제로 저장되는 것을 막는다.
            throw new IllegalArgumentException("공급자의 축제는 사진을 준비한 뒤 저장해야 합니다.");
        }
        return new FestivalRegistrationResult(save(festival, List.of()), null);
    }

    /**
     * 준비를 마친 축제와 사진을 저장한다. 하나라도 실패하면 전체를 되돌린다.
     *
     * <p>분류와 중복은 다시 조회하지 않는다. 검증한 뒤에 같은 개최분이 먼저 저장됐으면 유일 키가,
     * 분류가 삭제됐으면 외래 키가 저장을 막는다.
     *
     * @return 저장된 축제 번호
     */
    @Transactional
    public Long createPrepared(ValidatedFestival festival, List<PreparedFestivalImage> images) {
        return save(festival, images);
    }

    /** 저장하지 않고 입력과 분류, 같은 개최분의 등록 여부만 확인한다. */
    public ValidatedFestival validateForCreate(FestivalCreateForm form, Long userId) {
        if (form == null) {
            throw new FestivalValidationException(null, "축제·행사 정보를 입력해 주세요.");
        }
        if (userId == null) {
            throw new FestivalValidationException(null, "작성자 정보를 확인할 수 없습니다.");
        }

        String title = requiredText(form.getTitle(), "title", "제목을 입력해 주세요.", 255);
        if (form.getScope() == null) {
            throw new FestivalValidationException("scope", "여행 범위를 선택해 주세요.");
        }
        if (form.getStartDate() == null) {
            throw new FestivalValidationException("startDate", "행사 시작일을 입력해 주세요.");
        }
        if (form.getEndDate() == null) {
            throw new FestivalValidationException("endDate", "행사 종료일을 입력해 주세요.");
        }
        if (form.getEndDate().isBefore(form.getStartDate())) {
            throw new FestivalValidationException("endDate", "행사 종료일은 시작일보다 빠를 수 없습니다.");
        }
        InfoCategory category = validateFestivalCategory(form.getCategoryId());

        String externalContentId = optionalText(form.getKtoFestivalContentId(), "ktoFestivalContentId", 100);
        String thumbnailSelection = optionalText(form.getKtoThumbnailImageSelection(),
                "ktoThumbnailImageSelection", 100);
        if (externalContentId == null && thumbnailSelection != null) {
            throw new FestivalValidationException("ktoThumbnailImageSelection",
                    "TourAPI 축제 이미지에서만 목록 썸네일을 선택할 수 있습니다.");
        }
        String sourceType = externalContentId == null ? ADMIN_SOURCE_TYPE : KTO_SOURCE_TYPE;
        // 개최연도는 화면 입력이 아니라 언제나 행사 시작일에서 계산한다.
        int eventYear = form.getStartDate().getYear();
        // 같은 축제라도 개최연도가 다르면 다른 개최분이라 새로 등록된다.
        if (externalContentId != null
                && festivalInfoMapper.countOccurrence(sourceType, externalContentId, eventYear) > 0) {
            throw duplicateTourApiFestival();
        }

        validateDetailFields(form);
        return new ValidatedFestival(form, userId, title, category.getId(), externalContentId, thumbnailSelection,
                sourceType, eventYear);
    }

    private Long save(ValidatedFestival festival, List<PreparedFestivalImage> images) {
        FestivalCreateForm form = festival.form();
        String externalContentId = festival.externalContentId();
        TravelInfo travelInfo = new TravelInfo();
        travelInfo.setTitle(festival.title());
        String baseContent = postContentSanitizer.sanitize(form.getContent());
        travelInfo.setContent(baseContent);
        travelInfo.setScope(form.getScope());
        travelInfo.setContentType(TravelInfoContentType.FESTIVAL);
        travelInfo.setCategoryId(festival.categoryId());
        travelInfo.setViews(0);
        travelInfo.setUserId(festival.userId());
        requireSingleRow(travelInfoMapper.insertTravelInfo(travelInfo), "축제·행사 기본정보를 저장하지 못했습니다.");
        if (travelInfo.getId() == null) {
            throw new IllegalStateException("생성된 축제·행사 ID를 확인할 수 없습니다.");
        }
        // base 저장과 같은 트랜잭션에서 번역까지 끝낸다.
        // 저장 규칙(ko 동기화 / 외국어 insert·update·delete)은 여행정보 서비스가 갖고 있다.
        travelInfoService.saveTranslations(
                travelInfo.getId(), festival.title(), baseContent, form.getTranslations());

        InfoPeriod period = new InfoPeriod();
        period.setInfoId(travelInfo.getId());
        period.setStartDate(form.getStartDate());
        period.setEndDate(form.getEndDate());
        requireSingleRow(travelInfoMapper.insertPeriod(period), "축제·행사 기간을 저장하지 못했습니다.");

        FestivalInfo festivalInfo = new FestivalInfo();
        festivalInfo.setInfoId(travelInfo.getId());
        festivalInfo.setEventPlace(optionalText(form.getEventPlace(), "eventPlace", 255));
        festivalInfo.setAddress(optionalText(form.getAddress(), "address", 500));
        festivalInfo.setPlayTime(optionalText(form.getPlayTime(), "playTime", 500));
        festivalInfo.setUseTime(optionalText(form.getUseTime()));
        festivalInfo.setSponsor1(optionalText(form.getSponsor1(), "sponsor1", 255));
        festivalInfo.setSponsor1Tel(optionalText(form.getSponsor1Tel(), "sponsor1Tel", 100));
        festivalInfo.setSponsor2(optionalText(form.getSponsor2(), "sponsor2", 255));
        festivalInfo.setSponsor2Tel(optionalText(form.getSponsor2Tel(), "sponsor2Tel", 100));
        festivalInfo.setContactTel(optionalText(form.getContactTel(), "contactTel", 100));
        festivalInfo.setHomepageUrl(optionalText(form.getHomepageUrl(), "homepageUrl", 1000));
        festivalInfo.setSourceType(festival.sourceType());
        festivalInfo.setExternalContentId(externalContentId);
        festivalInfo.setEventYear(festival.eventYear());
        try {
            requireSingleRow(festivalInfoMapper.insert(festivalInfo), "축제·행사 상세정보를 저장하지 못했습니다.");
        } catch (DuplicateKeyException exception) {
            if (externalContentId != null) {
                throw duplicateTourApiFestival();
            }
            throw exception;
        }
        // 행사 상세정보 번역도 같은 트랜잭션에서 저장한다. ko 는 base 여섯 칸으로 맞춰진다.
        festivalInfoService.saveTranslations(travelInfo.getId(), festivalInfo,
                form.getFestivalInfoTranslations());

        for (PreparedFestivalImage image : images) {
            insertImage(travelInfo.getId(), festival, image);
        }
        return travelInfo.getId();
    }

    private void validateDetailFields(FestivalCreateForm form) {
        optionalText(form.getEventPlace(), "eventPlace", 255);
        optionalText(form.getAddress(), "address", 500);
        optionalText(form.getPlayTime(), "playTime", 500);
        optionalText(form.getSponsor1(), "sponsor1", 255);
        optionalText(form.getSponsor1Tel(), "sponsor1Tel", 100);
        optionalText(form.getSponsor2(), "sponsor2", 255);
        optionalText(form.getSponsor2Tel(), "sponsor2Tel", 100);
        optionalText(form.getContactTel(), "contactTel", 100);
        optionalText(form.getHomepageUrl(), "homepageUrl", 1000);
        if (form.getStartDate().getYear() < 1900 || form.getStartDate().getYear() > 2999) {
            throw new FestivalValidationException("startDate", "개최 시작 연도는 1900~2999년이어야 합니다.");
        }
        // 번역도 같은 VARCHAR 제약을 가진다. 자동입력 미리보기에서 실패 원인을 먼저 알린다.
        if (form.getTranslations() != null) {
            for (int index = 0; index < form.getTranslations().size(); index++) {
                var translation = form.getTranslations().get(index);
                if (translation == null || translation.getLanguageCode() == null
                        || !TRANSLATION_CODES.contains(translation.getLanguageCode())) continue;
                optionalText(translation.getTitle(), "translations[" + index + "].title", 255);
            }
        }
        if (form.getFestivalInfoTranslations() != null) {
            for (int index = 0; index < form.getFestivalInfoTranslations().size(); index++) {
                var translation = form.getFestivalInfoTranslations().get(index);
                if (translation == null || translation.getLanguageCode() == null
                        || !TRANSLATION_CODES.contains(translation.getLanguageCode())) continue;
                String prefix = "festivalInfoTranslations[" + index + "].";
                optionalText(translation.getEventPlace(), prefix + "eventPlace", 255);
                optionalText(translation.getAddress(), prefix + "address", 500);
                optionalText(translation.getPlayTime(), prefix + "playTime", 500);
                optionalText(translation.getSponsor1(), prefix + "sponsor1", 255);
                optionalText(translation.getSponsor2(), prefix + "sponsor2", 255);
            }
        }
    }

    private void insertImage(Long infoId, ValidatedFestival festival, PreparedFestivalImage preparedImage) {
        InfoImage image = new InfoImage();
        image.setImageUrl(preparedImage.localImageUrl());
        image.setIsMain(preparedImage.main());
        image.setOrderIndex(preparedImage.orderIndex());
        image.setSourceType(festival.sourceType());
        image.setSourceName(preparedImage.sourceName());
        image.setExternalContentId(festival.externalContentId());
        image.setSourceTitle(preparedImage.sourceTitle());
        image.setSourceImageUrl(preparedImage.sourceImageUrl());
        image.setLicenseType(preparedImage.licenseType());
        image.setLicenseCheckedAt(new Timestamp(System.currentTimeMillis()));
        image.setIsThumbnail(preparedImage.thumbnail());
        image.setInfoId(infoId);
        requireSingleRow(travelInfoMapper.insertInfoImage(image), "축제·행사 이미지를 저장하지 못했습니다.");
    }

    private InfoCategory validateFestivalCategory(Long categoryId) {
        if (categoryId == null) {
            throw new FestivalValidationException("categoryId", "축제 분류를 선택해 주세요.");
        }
        InfoCategory category = infoCategoryService.findCategory(categoryId);
        if (category == null || category.getContentType() != TravelInfoContentType.FESTIVAL) {
            throw new FestivalValidationException("categoryId", "축제·행사 분류만 선택할 수 있습니다.");
        }
        return category;
    }

    private String requiredText(String value, String field, String message, int maxLength) {
        String normalized = optionalText(value);
        if (normalized == null) {
            throw new FestivalValidationException(field, message);
        }
        if (normalized.length() > maxLength) {
            throw new FestivalValidationException(field, maxLength + "자 이내로 입력해 주세요.");
        }
        return normalized;
    }

    private String optionalText(String value, String field, int maxLength) {
        String normalized = optionalText(value);
        if (normalized != null && normalized.length() > maxLength) {
            throw new FestivalValidationException(field, maxLength + "자 이내로 입력해 주세요.");
        }
        return normalized;
    }

    private String optionalText(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private void requireSingleRow(int affectedRows, String message) {
        if (affectedRows != 1) {
            throw new IllegalStateException(message);
        }
    }

    /** 다른 연도 개최분은 막지 않는다. 같은 축제의 같은 해 개최분만 중복이다. */
    private FestivalValidationException duplicateTourApiFestival() {
        return new FestivalValidationException("ktoFestivalContentId",
                "이미 등록된 해당 연도의 TourAPI 축제·행사입니다.", FestivalValidationException.Reason.DUPLICATE);
    }

    /**
     * 검증을 통과한 축제 입력. {@link #validateForCreate}의 결과만 {@link #createPrepared}에 넘긴다.
     *
     * @param externalContentId  공급자의 축제가 아니면 {@code null}
     * @param thumbnailSelection 고른 목록 썸네일. 고르지 않았으면 {@code null}
     */
    public record ValidatedFestival(FestivalCreateForm form, Long userId, String title, Long categoryId,
                                    String externalContentId, String thumbnailSelection, String sourceType,
                                    int eventYear) {
    }
}
