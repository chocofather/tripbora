package com.tripbora.controller.post;

import com.tripbora.dto.PostUpdateRequest;
import com.tripbora.dto.PostDetailDto;
import com.tripbora.model.PostImage;
import com.tripbora.model.UserPost;
import com.tripbora.security.CustomUserDetails;
import com.tripbora.seo.SeoModel;
import com.tripbora.seo.SeoStructuredData;
import com.tripbora.service.post.PostPublicationService;
import com.tripbora.service.post.PostService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

@Controller
@RequiredArgsConstructor
@RequestMapping("/post")
public class PostController {

    private final PostService postService;
    private final PostPublicationService publication;

    @GetMapping("/{id}")
    public String postDetail(@PathVariable Long id,
                             @AuthenticationPrincipal CustomUserDetails loginUser,
                             Model model) {
        Long currentUserId = loginUser == null ? null : loginUser.getId();
        PostDetailDto post = postService.getPostDetail(id, currentUserId);
        model.addAttribute("post", post);
        String seoImage = post.getImages() == null ? null : post.getImages().stream()
                .map(PostImage::getImageUrl)
                .filter(url -> url != null && !url.isBlank())
                .findFirst()
                .orElse(null);
        SeoModel.apply(model, post.getTitle() + " | TripBora", post.getContent(),
                "/post/" + id, seoImage, "article");
        SeoStructuredData.article(model, "/post/" + id,
                post.getTitle(), post.getContent(), seoImage,
                post.getCreatedAt(), post.getUpdatedAt(),
                post.isWriterWithdrawn() ? null : post.getNickname());
        return "post/detail";
    }

    @GetMapping("/{id}/edit")
    public String postEditPage(@PathVariable Long id,
                               @AuthenticationPrincipal CustomUserDetails loginUser,
                               Model model) {
        model.addAttribute("post", postService.getPostForEdit(id, loginUser.getId()));
        return "post/edit";
    }

    @PostMapping("/{id}/edit")
    public String updatePost(@PathVariable Long id,
                             @ModelAttribute PostUpdateRequest request,
                             @AuthenticationPrincipal CustomUserDetails loginUser) {
        postService.updatePost(id, loginUser.getId(), request);
        return "redirect:/post/" + id;
    }

    @PostMapping("/{id}/delete")
    public String deletePost(@PathVariable Long id,
                             @AuthenticationPrincipal CustomUserDetails loginUser) {
        postService.deletePost(id, loginUser.getId());
        return "redirect:/board/list?boardType=post";
    }

    // 글쓰기 폼 페이지 (GET)
    @GetMapping("/write")
    public String postWritePage(Model model) {
        // 필요시 model.addAttribute로 카테고리 등 전달
        return "post/write"; // templates/post/write.html
    }

    // 글쓰기 저장 (POST)
    @PostMapping("/write")
    public String submitPost(
            @ModelAttribute UserPost post,
            @RequestParam(value = "images", required = false) List<MultipartFile> imageFiles,
            @AuthenticationPrincipal CustomUserDetails loginUser
    ) {
        post.setUserId(loginUser.getId());

        publication.publish(post, imageFiles == null ? List.of() : imageFiles);
        return "redirect:/board/list?boardType=post";
    }

}
