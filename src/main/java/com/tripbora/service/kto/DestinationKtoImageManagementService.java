package com.tripbora.service.kto;

import com.tripbora.dto.kto.KtoSelectedPhotoRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 관리자가 고른 관광공사 사진을 기존 여행지에 추가한다.
 *
 * <p>원본 조회와 다운로드는 DB 트랜잭션을 열기 전에 끝낸다. 저장에 실패하면 이번에 받은 파일을 지우고
 * 원래 예외를 그대로 전달한다.
 */
@Service
@RequiredArgsConstructor
public class DestinationKtoImageManagementService {

    private final KtoPhotoImportService ktoPhotoImportService;
    private final KtoPhotoImportPersistenceService persistenceService;

    public void addPhotos(Long destinationId, List<KtoSelectedPhotoRequest> selectedPhotos) {
        if (selectedPhotos == null || selectedPhotos.isEmpty()) {
            return;
        }

        List<PreparedKtoPhoto> preparedPhotos = ktoPhotoImportService.preparePhotos(selectedPhotos);
        try {
            persistenceService.persistPhotos(destinationId, preparedPhotos);
        } catch (RuntimeException exception) {
            ktoPhotoImportService.cleanupPreparedPhotos(preparedPhotos);
            throw exception;
        }
    }
}
