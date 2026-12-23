package com.tripbora.community.contract;

import java.util.List;

/** 여행지를 삭제할 때 댓글 사진 원본을 수집하고 커밋 이후 정리하는 계약이다. */
public interface DestinationCommentFiles {
    /** 댓글 행을 삭제하기 전에 소프트 삭제된 댓글까지 포함해 모든 사진 URL을 수집한다. */
    List<String> findAllCommentImageUrls(Long destinationId);

    /** 여행지 삭제 트랜잭션에 파일 정리를 등록한다. */
    void deleteImageFilesAfterCommit(List<String> imageUrls);
}
