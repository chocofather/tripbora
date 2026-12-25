package com.tripbora.service.kto;

import com.tripbora.dto.DestinationForm;
import com.tripbora.model.DestinationImage;
import com.tripbora.service.destination.DestinationImageService;
import com.tripbora.service.destination.DestinationSavePersistenceService;
import com.tripbora.service.destination.DestinationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Slf4j
@Service
@RequiredArgsConstructor
public class KtoPhotoImportPersistenceService {

    /**
     * 출처를 따로 넘기지 않는 관광사진 갤러리 경로의 기본값.
     * 라이선스는 공식 API 데이터셋 이용허락범위를 근거로 한 TYPE1 이다({@link KtoPhotoGalleryService#DATASET_LICENSE_TYPE}).
     */
    private static final String SOURCE_TYPE = KtoPhotoGalleryService.SOURCE_TYPE;
    private static final String SOURCE_NAME = KtoPhotoGalleryService.SOURCE_NAME;
    private static final String LICENSE_TYPE = KtoPhotoGalleryService.DATASET_LICENSE_TYPE;

    private final DestinationImageService destinationImageService;
    private final DestinationService destinationService;
    private final DestinationSavePersistenceService destinationSavePersistenceService;

    /** 관리자 직접 등록(ADMIN)의 여행지와 고른 관광사진을 한 트랜잭션으로 저장한다. */
    @Transactional
    public Long registerDestination(DestinationForm form,
                                    Long userId,
                                    List<PreparedKtoPhoto> preparedPhotos) {
        return registerDestination(form, userId, null, preparedPhotos);
    }

    /**
     * 여행지와 관광공사 사진을 한 트랜잭션으로 저장한다. 외부 ID 재확인과 여행지 저장은 카탈로그가 이 트랜잭션에
     * 참여해 처리하고, 사진 한 장이라도 실패하면 여행지까지 되돌린다(파일 정리는 호출한 쪽이 맡는다).
     *
     * @param externalContentId TourAPI contentId. null 이면 관리자 직접 등록과 똑같이 저장한다.
     * @return 저장된 여행지 번호
     */
    @Transactional
    public Long registerDestination(DestinationForm form,
                                    Long userId,
                                    String externalContentId,
                                    List<PreparedKtoPhoto> preparedPhotos) {
        Long destinationId = destinationSavePersistenceService.registerDestination(form, userId, externalContentId);
        persistPhotos(destinationId, preparedPhotos);
        return destinationId;
    }

    @Transactional
    public void updateDestination(Long destinationId,
                                  DestinationForm form,
                                  List<PreparedKtoPhoto> preparedPhotos) {
        destinationService.updateDestination(destinationId, form);
        persistPhotos(destinationId, preparedPhotos);
    }

    @Transactional
    public void persistPhotos(Long destinationId, List<PreparedKtoPhoto> preparedPhotos) {
        if (preparedPhotos == null || preparedPhotos.isEmpty()) {
            return;
        }

        // 한 장씩 넘겨도 같은 트랜잭션이라 순서·대표 처리는 같고, 실패하면 전체가 롤백된다. 실패한 사진만 식별한다
        for (int index = 0; index < preparedPhotos.size(); index++) {
            PreparedKtoPhoto preparedPhoto = preparedPhotos.get(index);
            try {
                destinationImageService.saveImages(destinationId,
                        List.of(destinationImage(destinationId, preparedPhoto)));
            } catch (RuntimeException exception) {
                throw persistFailure(destinationId, index + 1, preparedPhoto, exception);
            }
        }
    }

    private KtoPhotoItemFailureException persistFailure(Long destinationId, int position,
                                                        PreparedKtoPhoto preparedPhoto,
                                                        RuntimeException exception) {
        Throwable rootCause = NestedExceptionUtils.getMostSpecificCause(exception);
        KtoPhotoItemFailureException failure = new KtoPhotoItemFailureException(
                position, preparedPhoto.externalContentId(), preparedPhoto.sourceImageUrl(), preparedPhoto.title(),
                KtoPhotoItemFailureException.Stage.PERSIST,
                "DB 저장 실패(" + rootCause.getClass().getSimpleName() + ")", exception);
        // DB 원인 메시지(예: 컬럼 길이·문자셋 오류)는 로그에만 남긴다
        log.warn("KTO 관광사진 저장 실패: destinationId={}, {}번째 사진, 단계={}, externalContentId={}, imageUrl={}, "
                        + "title={}, photographerLength={}, 예외={}, 원인={}: {}",
                destinationId, position, failure.stage().code(), failure.externalContentId(), failure.imageUrl(),
                failure.title(), preparedPhoto.photographer() == null ? 0 : preparedPhoto.photographer().length(),
                exception.getClass().getSimpleName(), rootCause.getClass().getSimpleName(), rootCause.getMessage());
        return failure;
    }

    private DestinationImage destinationImage(Long destinationId, PreparedKtoPhoto preparedPhoto) {
        DestinationImage image = new DestinationImage();
        image.setDestinationId(destinationId);
        image.setImageUrl(preparedPhoto.localImageUrl());
        image.setSourceType(valueOrDefault(preparedPhoto.sourceType(), SOURCE_TYPE));
        image.setSourceName(SOURCE_NAME);
        image.setExternalContentId(preparedPhoto.externalContentId());
        image.setSourceTitle(preparedPhoto.title());
        image.setPhotographer(preparedPhoto.photographer());
        image.setLicenseType(valueOrDefault(preparedPhoto.licenseType(), LICENSE_TYPE));
        image.setSourceImageUrl(preparedPhoto.sourceImageUrl());
        image.setLicenseCheckedAt(preparedPhoto.licenseCheckedAt());
        image.setIsMain(preparedPhoto.isMain());
        image.setIsSlide(false);
        return image;
    }

    private String valueOrDefault(String value, String defaultValue) {
        return value == null || value.isBlank() ? defaultValue : value;
    }
}
