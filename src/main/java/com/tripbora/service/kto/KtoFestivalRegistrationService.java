package com.tripbora.service.kto;

import com.tripbora.dto.FestivalCreateForm;
import com.tripbora.dto.kto.KtoFestivalAdditionalImage;
import com.tripbora.dto.kto.KtoFestivalImageDetail;
import com.tripbora.service.travelinfo.FestivalRegistrationResult;
import com.tripbora.service.travelinfo.FestivalRegistrationService;
import com.tripbora.service.travelinfo.FestivalRegistrationService.ValidatedFestival;
import com.tripbora.service.travelinfo.FestivalValidationException;
import com.tripbora.service.travelinfo.PreparedFestivalImage;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 관광공사 축제 등록의 진입점. 입력 검증, 공급자 재조회, 이용 조건 확인, 사진 내려받기를 끝낸 뒤
 * {@link FestivalRegistrationService}의 저장 트랜잭션을 한 번 호출한다.
 *
 * <p>외부 응답을 기다리는 동안 DB 커넥션을 잡지 않도록 이 클래스에는 트랜잭션을 두지 않으며,
 * 다른 트랜잭션 안에서 호출하지 않는다. 이번에 받은 파일은 이 클래스만 정리한다.
 * 준비 도중의 실패, 트랜잭션을 시작하지 못한 실패, 저장 실패가 모두 같은 자리로 모인다.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class KtoFestivalRegistrationService {

    private static final String SOURCE_NAME = "한국관광공사";
    private static final String UNSUPPORTED_LICENSE_WARNING =
            "TourAPI 대표이미지의 저작권 유형을 확인할 수 없어 이미지는 저장하지 않았습니다.";
    private static final String IMAGE_DOWNLOAD_WARNING =
            "TourAPI 대표이미지를 저장하지 못해 이미지 없이 등록했습니다.";
    private static final String ADDITIONAL_IMAGE_WARNING =
            "일부 TourAPI 추가이미지는 저작권을 확인할 수 없거나 다운로드하지 못해 건너뛰었습니다.";
    private static final String THUMBNAIL_DOWNLOAD_WARNING =
            "선택한 목록 썸네일 이미지를 저장하지 못해 대표이미지를 사용합니다.";
    private static final String INVALID_THUMBNAIL_SELECTION_MESSAGE =
            "선택한 목록 썸네일 이미지를 다시 확인해 주세요.";

    private final FestivalRegistrationService festivalRegistrationService;
    private final KtoFestivalService ktoFestivalService;
    private final KtoFestivalImageDownloadService festivalImageDownloadService;

    /** 사진을 쓸 수 없으면 경고와 함께 등록한다. contentId가 없는 입력은 직접 등록과 똑같이 저장한다. */
    public FestivalRegistrationResult create(FestivalCreateForm form, Long userId) {
        if (form == null || optionalText(form.getKtoFestivalContentId()) == null) {
            return festivalRegistrationService.create(form, userId);
        }
        return register(festivalRegistrationService.validateForCreate(form, userId), false);
    }

    /** 고른 목록 썸네일을 저장할 수 없으면 등록하지 않는다. */
    public FestivalRegistrationResult createWithRequiredThumbnail(FestivalCreateForm form, Long userId) {
        ValidatedFestival festival = festivalRegistrationService.validateForCreate(form, userId);
        if (festival.externalContentId() == null) {
            throw new FestivalValidationException("ktoFestivalContentId", "TourAPI 축제를 선택해 주세요.");
        }
        if (festival.thumbnailSelection() == null) {
            throw invalidThumbnailSelection();
        }
        return register(festival, true);
    }

    private FestivalRegistrationResult register(ValidatedFestival festival, boolean requiredThumbnail) {
        List<KtoDownloadedFestivalImage> downloadedImages = new ArrayList<>();
        boolean saved = false;
        try {
            PreparedFestivalImages preparedImages = prepareImages(festival, downloadedImages);
            if (requiredThumbnail && preparedImages.images().stream()
                    .noneMatch(image -> image.thumbnail() && optionalText(image.localImageUrl()) != null)) {
                throw invalidThumbnailSelection();
            }
            Long festivalId = festivalRegistrationService.createPrepared(festival, preparedImages.images());
            // 프록시가 반환한 뒤이므로 커밋까지 끝났다.
            saved = true;
            return new FestivalRegistrationResult(festivalId, preparedImages.warning());
        } finally {
            if (!saved) {
                downloadedImages.forEach(this::deleteDownloadedImageSafely);
            }
        }
    }

    /** @param downloadedImages 내려받는 즉시 더할 목록. 도중에 실패해도 호출한 쪽이 앞의 파일을 지울 수 있다. */
    private PreparedFestivalImages prepareImages(ValidatedFestival festival,
                                                 List<KtoDownloadedFestivalImage> downloadedImages) {
        String externalContentId = festival.externalContentId();
        String thumbnailSelection = festival.thumbnailSelection();
        KtoFestivalImageDetail detail;
        try {
            detail = ktoFestivalService.getImageDetail(externalContentId);
        } catch (KtoTourApiException exception) {
            throw detailUnavailable(exception.getKind() == KtoTourApiException.Kind.CONFIGURATION
                    ? FestivalValidationException.Reason.CONFIGURATION : FestivalValidationException.Reason.UPSTREAM);
        }
        if (detail == null || !externalContentId.equals(optionalText(detail.contentId()))) {
            throw detailUnavailable(FestivalValidationException.Reason.UPSTREAM);
        }
        String copyrightDivisionCode = optionalText(detail.copyrightDivisionCode());
        log.info("TourAPI 축제 대표이미지 저작권 코드 확인: contentId={}, cpyrhtDivCd={}",
                externalContentId, copyrightDivisionCode);
        List<String> warnings = new ArrayList<>();
        String sourceTitle = firstNonBlank(optionalText(detail.title()), festival.title());
        List<KtoFestivalAdditionalImage> additionalImages = null;
        try {
            additionalImages = ktoFestivalService.getAdditionalImages(externalContentId);
        } catch (KtoTourApiException exception) {
            if (isDetailThumbnailSelection(thumbnailSelection)) {
                throw invalidThumbnailSelection();
            }
            warnings.add(ADDITIONAL_IMAGE_WARNING);
        }

        SelectedThumbnail selectedThumbnail = resolveThumbnailSelection(
                externalContentId, thumbnailSelection, detail, additionalImages);
        List<PreparedFestivalImage> images = new ArrayList<>();
        Set<String> sourceImageUrls = new LinkedHashSet<>();

        String mainImageUrl = optionalText(detail.firstImage());
        if (mainImageUrl != null) {
            KtoFestivalImageLicense license = KtoFestivalImageLicense
                    .fromCopyrightDivisionCode(copyrightDivisionCode)
                    .orElse(null);
            if (license == null) {
                warnings.add(UNSUPPORTED_LICENSE_WARNING);
            } else {
                try {
                    images.add(prepared(download(mainImageUrl, downloadedImages), license, sourceTitle, true, 1,
                            selectedThumbnail != null && selectedThumbnail.sourceImageUrl().equals(mainImageUrl)));
                    sourceImageUrls.add(mainImageUrl);
                } catch (InvalidKtoPhotoUrlException | KtoPhotoDownloadException exception) {
                    warnings.add(IMAGE_DOWNLOAD_WARNING);
                }
            }
        }

        if (additionalImages == null) {
            addThumbnailFallbackWarningIfNeeded(selectedThumbnail, images, warnings);
            return new PreparedFestivalImages(images, warningText(warnings));
        }

        int orderIndex = 2;
        for (KtoFestivalAdditionalImage additionalImage : additionalImages) {
            if (additionalImage == null
                    || !externalContentId.equals(optionalText(additionalImage.contentId()))) {
                warnings.add(ADDITIONAL_IMAGE_WARNING);
                continue;
            }
            String sourceImageUrl = optionalText(additionalImage.originalImageUrl());
            if (sourceImageUrl == null || sourceImageUrls.contains(sourceImageUrl)) {
                continue;
            }
            KtoFestivalImageLicense license = KtoFestivalImageLicense
                    .fromCopyrightDivisionCode(additionalImage.copyrightDivisionCode())
                    .orElse(null);
            if (license == null) {
                warnings.add(ADDITIONAL_IMAGE_WARNING);
                continue;
            }
            try {
                KtoDownloadedFestivalImage downloaded = download(sourceImageUrl, downloadedImages);
                sourceImageUrls.add(sourceImageUrl);
                images.add(prepared(downloaded, license,
                        firstNonBlank(optionalText(additionalImage.imageName()), sourceTitle), false, orderIndex++,
                        selectedThumbnail != null && selectedThumbnail.sourceImageUrl().equals(sourceImageUrl)));
            } catch (InvalidKtoPhotoUrlException | KtoPhotoDownloadException exception) {
                warnings.add(ADDITIONAL_IMAGE_WARNING);
            }
        }
        addThumbnailFallbackWarningIfNeeded(selectedThumbnail, images, warnings);
        return new PreparedFestivalImages(images, warningText(warnings));
    }

    private KtoDownloadedFestivalImage download(String sourceImageUrl,
                                                List<KtoDownloadedFestivalImage> downloadedImages) {
        KtoDownloadedFestivalImage downloaded = festivalImageDownloadService.download(sourceImageUrl);
        downloadedImages.add(downloaded);
        return downloaded;
    }

    private PreparedFestivalImage prepared(KtoDownloadedFestivalImage downloaded, KtoFestivalImageLicense license,
                                           String sourceTitle, boolean main, int orderIndex, boolean thumbnail) {
        return new PreparedFestivalImage(downloaded.localImageUrl(), downloaded.sourceImageUrl(), SOURCE_NAME,
                sourceTitle, license.name(), main, orderIndex, thumbnail);
    }

    private void deleteDownloadedImageSafely(KtoDownloadedFestivalImage downloadedImage) {
        try {
            festivalImageDownloadService.deleteDownloadedFestivalImage(downloadedImage);
        } catch (RuntimeException exception) {
            log.warn("축제 TourAPI 이미지 파일을 정리하지 못했습니다.");
        }
    }

    private SelectedThumbnail resolveThumbnailSelection(String externalContentId,
                                                        String thumbnailSelection,
                                                        KtoFestivalImageDetail detail,
                                                        List<KtoFestivalAdditionalImage> additionalImages) {
        if (thumbnailSelection == null) {
            return null;
        }
        if ("MAIN".equals(thumbnailSelection)) {
            String mainImageUrl = optionalText(detail.firstImage());
            if (mainImageUrl == null || KtoFestivalImageLicense
                    .fromCopyrightDivisionCode(detail.copyrightDivisionCode()).isEmpty()) {
                throw invalidThumbnailSelection();
            }
            return new SelectedThumbnail(mainImageUrl);
        }
        if (!isDetailThumbnailSelection(thumbnailSelection) || additionalImages == null) {
            throw invalidThumbnailSelection();
        }
        String serialNumber = thumbnailSelection.substring("DETAIL:".length());
        for (KtoFestivalAdditionalImage image : additionalImages) {
            if (image == null
                    || !externalContentId.equals(optionalText(image.contentId()))
                    || !serialNumber.equals(optionalText(image.serialNumber()))) {
                continue;
            }
            String sourceImageUrl = optionalText(image.originalImageUrl());
            if (sourceImageUrl == null || KtoFestivalImageLicense
                    .fromCopyrightDivisionCode(image.copyrightDivisionCode()).isEmpty()) {
                break;
            }
            return new SelectedThumbnail(sourceImageUrl);
        }
        throw invalidThumbnailSelection();
    }

    private boolean isDetailThumbnailSelection(String thumbnailSelection) {
        return thumbnailSelection != null
                && thumbnailSelection.startsWith("DETAIL:")
                && thumbnailSelection.length() > "DETAIL:".length();
    }

    private void addThumbnailFallbackWarningIfNeeded(SelectedThumbnail selectedThumbnail,
                                                      List<PreparedFestivalImage> images,
                                                      List<String> warnings) {
        if (selectedThumbnail != null && images.stream().noneMatch(PreparedFestivalImage::thumbnail)) {
            warnings.add(THUMBNAIL_DOWNLOAD_WARNING);
        }
    }

    private FestivalValidationException detailUnavailable(FestivalValidationException.Reason reason) {
        return new FestivalValidationException("ktoFestivalContentId", "TourAPI 축제 정보를 다시 확인하지 못했습니다.", reason);
    }

    private FestivalValidationException invalidThumbnailSelection() {
        return new FestivalValidationException("ktoThumbnailImageSelection", INVALID_THUMBNAIL_SELECTION_MESSAGE);
    }

    private String warningText(List<String> warnings) {
        return warnings.stream().distinct().reduce((first, second) -> first + " " + second).orElse(null);
    }

    private String optionalText(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private String firstNonBlank(String first, String second) {
        return first != null && !first.isBlank() ? first : second;
    }

    private record SelectedThumbnail(String sourceImageUrl) {
    }

    private record PreparedFestivalImages(List<PreparedFestivalImage> images, String warning) {
    }
}
