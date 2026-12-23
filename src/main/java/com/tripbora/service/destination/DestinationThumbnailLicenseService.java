package com.tripbora.service.destination;

import com.tripbora.service.file.DestinationCardThumbnailService.LicenseLookup;
import com.tripbora.service.file.DestinationCardThumbnails;
import org.springframework.stereotype.Service;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 여행지 카드 썸네일 생성과 캐시 정리가 공유하는 변경금지 원본 판정이다. */
@Service
public class DestinationThumbnailLicenseService implements LicenseLookup {

    /** 폴더 전체를 검사할 때 한 번에 라이선스를 확인할 파일 수. */
    private static final int LICENSE_LOOKUP_BATCH = 500;

    private final DestinationImageService licenses;

    public DestinationThumbnailLicenseService(DestinationImageService licenses) {
        this.licenses = licenses;
    }

    /**
     * 주어진 파일 중 공공누리 제3유형 원본의 이름을 반환한다.
     * {@link DestinationImageService#noDerivativeImageUrls}의 출처 행 우선 규칙을 적용한다.
     *
     * @throws RuntimeException 라이선스 확인을 완료하지 못한 경우
     */
    @Override
    public Set<String> noDerivativeFileNames(List<String> fileNames) {
        Set<String> result = new HashSet<>();
        for (int start = 0; start < fileNames.size(); start += LICENSE_LOOKUP_BATCH) {
            List<String> urls = fileNames.subList(start, Math.min(fileNames.size(), start + LICENSE_LOOKUP_BATCH))
                    .stream()
                    .map(DestinationCardThumbnails::originalUrl)
                    .toList();
            licenses.noDerivativeImageUrls(urls).forEach(url -> DestinationCardThumbnails.fileName(url).ifPresent(result::add));
        }
        return result;
    }
}
