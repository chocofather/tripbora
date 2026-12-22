package com.tripbora.service.post;

import com.tripbora.dto.PostDetailDto;
import com.tripbora.dto.PostEditDto;
import com.tripbora.dto.PostUpdateRequest;
import com.tripbora.model.PostImage;
import com.tripbora.model.UserPost;

import java.util.List;

public interface PostService {

    PostDetailDto getPostDetail(Long postId, Long currentUserId);

    /** 게시글을 조회하며 집계는 기존 상세 화면에 맡긴다. */
    PostDetailDto readPostDetail(Long postId, Long currentUserId);

    /** 호출자의 북마크 쓰기 트랜잭션에서 활성 질문·팁 게시글을 잠근다. */
    void requireBookmarkablePostForUpdate(Long postId);

    PostEditDto getPostForEdit(Long postId, Long userId);

    void updatePost(Long postId, Long userId, PostUpdateRequest request);

    void deletePost(Long postId, Long userId);

    /**
     * 게시글(질문/팁) 등록 + 이미지 등록
     * @param post      게시글(질문/팁) 정보
     * @param images    이미지 리스트(없으면 null/빈 리스트)
     * @return 생성된 게시글 id
     */
    Long createPost(UserPost post, List<PostImage> images);
}
