package com.tripbora.service.post;

import com.tripbora.model.PostImage;
import com.tripbora.model.UserPost;
import com.tripbora.service.file.FileUploadService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;

import java.util.ArrayList;
import java.util.List;

/** 기존 게시글 저장과 multipart 업로드를 한 트랜잭션에서 조율한다. */
@Slf4j
@Service
@RequiredArgsConstructor
public class PostPublicationService {
    private static final String IMAGE_DIRECTORY = "posts";
    private final PostService posts;
    private final FileUploadService files;

    @Transactional
    public Long publish(UserPost post, List<MultipartFile> uploads) {
        var images = new ArrayList<PostImage>();
        boolean synchronizedTransaction = TransactionSynchronizationManager.isSynchronizationActive();
        if (synchronizedTransaction) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    if (status == STATUS_ROLLED_BACK) cleanup(images);
                }
            });
        }
        try {
            for (var upload : uploads) {
                if (upload == null || upload.isEmpty()) continue;
                var image = new PostImage();
                image.setImageUrl(files.saveFile(upload, IMAGE_DIRECTORY));
                images.add(image);
            }
            Long id = posts.createPost(post, images);
            if (id == null || id <= 0) throw new IllegalStateException("게시글 번호가 생성되지 않았습니다.");
            return id;
        } catch (RuntimeException error) {
            if (!synchronizedTransaction) cleanup(images);
            throw error;
        }
    }

    private void cleanup(List<PostImage> images) {
        for (var image : images) {
            try {
                files.deleteSavedFile(image.getImageUrl(), IMAGE_DIRECTORY);
            } catch (RuntimeException error) {
                log.warn("게시글 롤백 이미지 정리 실패", error);
            }
        }
    }
}
