package com.tripbora.dto;

import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@NoArgsConstructor
public class MyPageCommentDto {
    private Long commentId;
    private String commentType;
    private String contentPreview;
    private LocalDateTime createdAt;
    private boolean reply;
    private Long targetId;
    private String targetTitle;
    // 내 댓글 활동을 유지하면서 공개 가능한 코스에만 v1 이동 링크를 제공한다.
    private boolean targetPublished;
    private String postType;
}
