package com.tripbora.operations.application;

import com.tripbora.community.contract.DestinationCommentFiles;
import com.tripbora.course.contract.DestinationCourseStops;
import com.tripbora.service.destination.DestinationBookmarkService;
import com.tripbora.service.destination.DestinationImageService;
import com.tripbora.service.destination.DestinationService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** 관리자 단건·일괄 삭제의 트랜잭션과 소유 서비스 호출 순서를 관리한다. */
@Service
@RequiredArgsConstructor
public class DestinationDeletionService {
    /** 관리자 목록 한 쪽의 선택 상한이다. */
    public static final int ADMIN_BULK_DELETE_LIMIT = 30;

    private final DestinationService destinations;
    private final DestinationBookmarkService bookmarks;
    private final DestinationImageService images;
    private final DestinationCommentFiles commentFiles;
    private final DestinationCourseStops courseStops;

    @Transactional
    public void deleteById(Long id) {
        deleteDestination(id);
    }

    /** 모든 대상의 존재를 확인한 뒤 한 트랜잭션에서 선택 순서대로 삭제한다. */
    @Transactional
    public int deleteByIds(List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            throw new IllegalArgumentException("삭제할 여행지를 선택해 주세요.");
        }
        if (ids.stream().anyMatch(id -> id == null || id <= 0)) {
            throw new IllegalArgumentException("잘못된 여행지가 선택되었습니다. 새로고침한 뒤 다시 선택해 주세요.");
        }
        Set<Long> targetIds = new LinkedHashSet<>(ids);
        if (targetIds.size() > ADMIN_BULK_DELETE_LIMIT) {
            throw new IllegalArgumentException("한 번에 최대 " + ADMIN_BULK_DELETE_LIMIT + "건까지 삭제할 수 있습니다.");
        }
        if (targetIds.stream().anyMatch(id -> destinations.findById(id) == null)) {
            throw new IllegalArgumentException(
                    "선택한 여행지 중 이미 삭제된 것이 있습니다. 새로고침한 뒤 다시 선택해 주세요.");
        }
        targetIds.forEach(this::deleteDestination);
        return targetIds.size();
    }

    private void deleteDestination(Long id) {
        // 사진 행과 코스 연결 행이 사라지기 전에 정리 대상을 수집한다.
        List<String> imageUrls = images.findImageUrlsForDeletion(id);
        List<String> commentImageUrls = commentFiles.findAllCommentImageUrls(id);
        List<Long> affectedCourseIds = courseStops.getCourseIdsContainingDestination(id);

        bookmarks.deleteAllForDestination(id);
        destinations.deleteDestinationRows(id);
        courseStops.resequenceStops(affectedCourseIds);

        images.deleteFilesAfterCommit(imageUrls);
        commentFiles.deleteImageFilesAfterCommit(commentImageUrls);
    }
}
