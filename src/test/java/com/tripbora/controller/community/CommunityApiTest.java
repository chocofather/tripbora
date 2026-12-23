package com.tripbora.controller.community;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tripbora.config.CustomLoginSuccessHandler;
import com.tripbora.config.CustomLogoutSuccessHandler;
import com.tripbora.config.SecurityConfig;
import com.tripbora.config.i18n.I18nConfig;
import com.tripbora.controller.admin.api.AdminCommunityModerationController;
import com.tripbora.controller.admin.api.AdminReviewImageApiController;
import com.tripbora.dto.MyPageCommentDto;
import com.tripbora.dto.MyPageCommentPageDto;
import com.tripbora.dto.PostDetailDto;
import com.tripbora.model.ModerationTargetType;
import com.tripbora.model.User;
import com.tripbora.model.UserRole;
import com.tripbora.repository.user.UserMapper;
import com.tripbora.security.CustomUserDetails;
import com.tripbora.service.board.BoardService;
import com.tripbora.service.bookmark.MyPageBookmarkService;
import com.tripbora.service.comment.DestinationCommentService;
import com.tripbora.service.comment.MyPageCommentService;
import com.tripbora.service.comment.ReviewImageService;
import com.tripbora.service.comment.ReviewPhotoAdminService;
import com.tripbora.service.moderation.ContentModerationService;
import com.tripbora.service.comment.GalleryConsentService;
import com.tripbora.service.post.PostPublicationService;
import com.tripbora.service.post.PostService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest({CommunityPostController.class, CommunityActivityController.class,
        AdminCommunityModerationController.class, AdminReviewImageApiController.class})
@Import({SecurityConfig.class, I18nConfig.class, CommunityApiInput.class})
class CommunityApiTest {
    private static final String POSTS = "/api/v1/posts";
    private static final String MODERATIONS = "/admin/api/v1/community-moderations";
    private static final String PHOTOS = "/admin/api/v1/review-images";
    private static final long BIG_ID = 9007199254740993L;

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired RequestMappingHandlerMapping mappings;
    @MockitoBean BoardService board;
    @MockitoBean PostService posts;
    @MockitoBean PostPublicationService publication;
    @MockitoBean MyPageCommentService comments;
    @MockitoBean MyPageBookmarkService bookmarks;
    @MockitoBean DestinationCommentService destinations;
    @MockitoBean ReviewImageService images;
    @MockitoBean GalleryConsentService consent;
    @MockitoBean ContentModerationService moderation;
    @MockitoBean ReviewPhotoAdminService queue;
    @MockitoBean CustomLoginSuccessHandler login;
    @MockitoBean CustomLogoutSuccessHandler logout;
    @MockitoBean UserMapper users;

    @Test
    void publicDetailUsesReadOnlyServiceAndSuppressesPrivateMediaAndWithdrawnProfile() throws Exception {
        var post = new PostDetailDto();
        post.setContent("<img src='/uploads/editor/ok.jpg'><img src='/uploads/diary-pages/private.jpg'>"
                + "<a href='https://tripbora.example/diaries/123'>link</a>");
        post.setWriterWithdrawn(true);
        post.setUserId(42L);
        when(posts.readPostDetail(BIG_ID, null)).thenReturn(post);
        mvc.perform(get(POSTS + "/" + BIG_ID).header("Accept-Language", "en"))
                .andExpect(status().isOk()).andExpect(header().string("Content-Language", "en"))
                .andExpect(header().string("Cache-Control", "no-store, private"))
                .andExpect(jsonPath("$.id").value(Long.toString(BIG_ID)))
                .andExpect(jsonPath("$.author.profileUrl").doesNotExist())
                .andExpect(jsonPath("$.html").value(containsString("/uploads/editor/ok.jpg")))
                .andExpect(jsonPath("$.html").value(not(containsString("private.jpg"))))
                .andExpect(jsonPath("$.html").value(not(containsString("/diaries/"))));
        verify(posts, never()).getPostDetail(any(), any());
    }

    @Test
    void memberWritesRequireDatabasePrincipalAndCsrfAndRejectUnknownFields() throws Exception {
        var request = """
                {"title":"Trip","postType":"TIP","content":"<p>Route</p>","userId":"99"}
                """;
        mvc.perform(post(POSTS).contentType(MediaType.APPLICATION_JSON).content(request).with(csrf()))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        mvc.perform(post(POSTS).contentType(MediaType.APPLICATION_JSON).content(request).with(user(account(UserRole.USER))))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("INVALID_CSRF"));
        mvc.perform(post(POSTS).contentType(MediaType.APPLICATION_JSON).content(request)
                        .with(user(account(UserRole.USER))).with(csrf()))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_INPUT"));
        verifyNoInteractions(publication);
    }

    @Test
    void multipartCreationUsesSessionOwnerAndReturnsStringIdentifier() throws Exception {
        var payload = new MockMultipartFile("post", "", "application/json", """
                {"title":"Trip","postType":"TIP","content":"<p>Route</p>"}
                """.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        var image = new MockMultipartFile("images", "test.jpg", "image/jpeg", new byte[]{1});
        when(publication.publish(argThat(post -> post.getUserId().equals(42L)), eq(List.of(image)))).thenReturn(BIG_ID);
        mvc.perform(multipart(POSTS).file(payload).file(image).with(user(account(UserRole.USER))).with(csrf()))
                .andExpect(status().isCreated()).andExpect(header().string("Location", POSTS + "/" + BIG_ID))
                .andExpect(jsonPath("$.id").value(Long.toString(BIG_ID)));
    }

    @Test
    void editPreservesOwnershipErrorsAndRejectsOutOfRangeIds() throws Exception {
        when(posts.getPostForEdit(7L, 42L)).thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "internal reason"));
        mvc.perform(get(POSTS + "/7/edit").with(user(account(UserRole.USER))))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"))
                .andExpect(content().string(not(containsString("internal reason"))));
        mvc.perform(get(POSTS + "/9223372036854775808")).andExpect(status().isBadRequest());
    }

    @Test
    void memberActivitySuppressesHiddenDestinationAndUsesSessionIdentity() throws Exception {
        var row = new MyPageCommentDto();
        row.setCommentType("destination");
        row.setCommentId(7L);
        row.setTargetId(8L);
        row.setTargetTitle("hidden location");
        row.setTargetPublished(true);
        when(comments.getMyComments(42L, "all", 1)).thenReturn(new MyPageCommentPageDto(List.of(row), "all", 1, 1, 1));
        doThrow(new ResponseStatusException(HttpStatus.NOT_FOUND)).when(destinations).requireDestinationAccessible(8L, false);
        mvc.perform(get("/api/v1/me/comments")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/me/comments").param("userId", "99").with(user(account(UserRole.USER))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].id").value("7"))
                .andExpect(jsonPath("$.items[0].targetId").doesNotExist())
                .andExpect(content().string(not(containsString("hidden location"))));
        verify(comments).getMyComments(42L, "all", 1);
    }

    @Test
    void moderationChecksRoleAndCsrfBeforeCallingExistingService() throws Exception {
        String path = MODERATIONS + "/POST_COMMENT/7/hide";
        String request = "{\"reason\":\"reviewed\",\"adminNote\":\"internal\"}";
        mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(request).with(csrf()))
                .andExpect(status().isUnauthorized());
        mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(request)
                        .with(user(account(UserRole.USER))).with(csrf())).andExpect(status().isForbidden());
        mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(request)
                        .with(user(account(UserRole.ADMIN)))).andExpect(jsonPath("$.code").value("INVALID_CSRF"));
        verifyNoInteractions(moderation);
        mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(request)
                        .with(user(account(UserRole.ADMIN))).with(csrf())).andExpect(status().isNoContent());
        verify(moderation).hide(eq(ModerationTargetType.POST_COMMENT), eq(7L),
                argThat(form -> "reviewed".equals(form.getReason()) && "internal".equals(form.getAdminNote())), eq(42L));
    }

    @Test
    void destinationPhotoBatchPreservesScopeAndReportsPartialResult() throws Exception {
        when(queue.batchForDestination(8L, List.of(BIG_ID, 7L), 42L, "APPROVE", null))
                .thenReturn(new ReviewPhotoAdminService.Result(1, 1));
        mvc.perform(post(PHOTOS + "/destinations/8/batch").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ids\":[\"" + BIG_ID + "\",\"7\"],\"action\":\"APPROVE\"}")
                        .with(user(account(UserRole.ADMIN))).with(csrf()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.success").value(1))
                .andExpect(jsonPath("$.failed").value(1));
        mvc.perform(post(PHOTOS + "/destinations/8/batch").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ids\":[7],\"action\":\"APPROVE\"}")
                        .with(user(account(UserRole.ADMIN))).with(csrf())).andExpect(status().isBadRequest());
        verify(queue).batchForDestination(8L, List.of(BIG_ID, 7L), 42L, "APPROVE", null);
        verifyNoMoreInteractions(queue);
    }

    @Test
    void openApiCoversEveryNewMethodAndPath() throws Exception {
        var live = new HashSet<String>();
        var controllers = List.of(CommunityPostController.class, CommunityActivityController.class,
                AdminCommunityModerationController.class, AdminReviewImageApiController.class);
        mappings.getHandlerMethods().forEach((mapping, handler) -> {
            if (controllers.contains(handler.getBeanType())) {
                mapping.getMethodsCondition().getMethods().forEach(method ->
                        mapping.getPatternValues().forEach(path -> live.add(method.name().toLowerCase(java.util.Locale.ROOT) + " " + path)));
            }
        });
        var documented = new HashSet<String>();
        json.readTree(Path.of("docs/refactoring/phase04-openapi.json").toFile()).path("paths").fields()
                .forEachRemaining(path -> path.getValue().fields().forEachRemaining(operation -> {
                    var tags = operation.getValue().path("tags");
                    tags.forEach(tag -> {
                        if (List.of("Community", "AdminCommunity").contains(tag.asText())) {
                            documented.add(operation.getKey() + " " + path.getKey());
                        }
                    });
                }));
        assertThat(live).hasSize(19).containsExactlyInAnyOrderElementsOf(documented);
    }

    private static CustomUserDetails account(UserRole role) {
        var user = new User();
        user.setId(42L);
        user.setUserRole(role);
        return new CustomUserDetails(user);
    }
}
