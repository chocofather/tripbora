package com.tripbora.controller.user;

import com.tripbora.config.i18n.SupportedLanguage;
import com.tripbora.dto.MyPageCommentPageDto;
import com.tripbora.dto.MyPageBookmarkPageDto;
import com.tripbora.dto.MyPageProfileDto;
import com.tripbora.dto.ProfileUpdateForm;
import com.tripbora.security.CustomUserDetails;
import com.tripbora.service.board.BoardService;
import com.tripbora.service.bookmark.MyPageBookmarkService;
import com.tripbora.service.comment.MyPageCommentService;
import com.tripbora.service.user.MyPageService;
import com.tripbora.service.user.NicknameCheckStatus;
import com.tripbora.service.user.NicknamePolicy;
import com.tripbora.service.user.ProfileValidationException;
import lombok.RequiredArgsConstructor;
import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@Controller
@RequiredArgsConstructor
@RequestMapping("/mypage")
public class MyPageController {

    private static final Set<String> POST_FILTER_TYPES =
            Set.of("all", "question", "tip", "course");

    private final MyPageService myPageService;
    private final BoardService boardService;
    private final MyPageCommentService myPageCommentService;
    private final MyPageBookmarkService myPageBookmarkService;
    private final MessageSource messageSource;

    @GetMapping
    public String myPage(@AuthenticationPrincipal CustomUserDetails userDetails,
                         Model model) {
        model.addAttribute("profile", myPageService.getProfile(userDetails.getId()));
        model.addAttribute("pageTitle", message("mypage.index.pageTitle"));
        return "mypage/index";
    }

    @GetMapping("/posts")
    public String posts(@AuthenticationPrincipal CustomUserDetails userDetails,
                        @RequestParam(defaultValue = "all") String type,
                        @RequestParam(defaultValue = "1") int page,
                        Model model) {
        String safeType = normalizePostFilter(type);
        var posts = boardService.getMyPostsPage(userDetails.getId(), safeType, page);

        model.addAttribute("posts", posts.posts());
        model.addAttribute("type", safeType);
        model.addAttribute("currentPage", posts.currentPage());
        model.addAttribute("totalPages", posts.totalPages());
        model.addAttribute("pageTitle", message("mypage.posts.pageTitle"));
        return "mypage/posts";
    }

    @GetMapping("/comments")
    public String comments(@AuthenticationPrincipal CustomUserDetails userDetails,
                           @RequestParam(defaultValue = "all") String type,
                           @RequestParam(defaultValue = "1") int page,
                           Model model) {
        MyPageCommentPageDto commentPage = myPageCommentService.getMyComments(
                userDetails.getId(), type, page);

        model.addAttribute("comments", commentPage.getComments());
        model.addAttribute("type", commentPage.getType());
        model.addAttribute("currentPage", commentPage.getCurrentPage());
        model.addAttribute("totalPages", commentPage.getTotalPages());
        model.addAttribute("pageTitle", message("mypage.comments.pageTitle"));
        return "mypage/comments";
    }

    @GetMapping("/bookmarks")
    public String bookmarks(@AuthenticationPrincipal CustomUserDetails userDetails,
                            @RequestParam(defaultValue = "destination") String section,
                            @RequestParam(defaultValue = "all") String scope,
                            @RequestParam(defaultValue = "all") String type,
                            @RequestParam(defaultValue = "1") int page,
                            Model model) {
        MyPageBookmarkPageDto bookmarkPage = myPageBookmarkService.getBookmarks(
                userDetails.getId(), section, scope, type, page);
        // 여행정보 북마크의 카테고리 이름만 현재 언어로 바꾼다. 필터·정렬은 그대로 둔다.
        myPageBookmarkService.localizeTravelInfoBookmarks(
                bookmarkPage.getBookmarks(),
                SupportedLanguage.fromLocale(LocaleContextHolder.getLocale())
                        .orElse(SupportedLanguage.KOREAN));

        model.addAttribute("bookmarks", bookmarkPage.getBookmarks());
        model.addAttribute("section", bookmarkPage.getSection());
        model.addAttribute("scope", bookmarkPage.getScope());
        model.addAttribute("type", bookmarkPage.getType());
        model.addAttribute("currentPage", bookmarkPage.getCurrentPage());
        model.addAttribute("totalPages", bookmarkPage.getTotalPages());
        model.addAttribute("totalCount", bookmarkPage.getTotalCount());
        model.addAttribute("pageTitle", message("mypage.bookmarks.pageTitle"));
        return "mypage/bookmarks";
    }

    @GetMapping("/profile")
    public String profileForm(@AuthenticationPrincipal CustomUserDetails userDetails,
                              Model model) {
        MyPageProfileDto profile = myPageService.getProfile(userDetails.getId());
        ProfileUpdateForm form = new ProfileUpdateForm();
        form.setNickname(profile.getNickname());
        prepareProfileModel(model, profile, form);
        return "mypage/profile";
    }

    @PostMapping("/profile")
    public String updateProfile(@ModelAttribute("profileForm") ProfileUpdateForm form,
                                BindingResult bindingResult,
                                @AuthenticationPrincipal CustomUserDetails userDetails,
                                Model model,
                                RedirectAttributes redirectAttributes) {
        try {
            myPageService.updateProfile(userDetails.getId(), form);
        } catch (ProfileValidationException exception) {
            reject(bindingResult, exception);
            MyPageProfileDto profile = myPageService.getProfile(userDetails.getId());
            prepareProfileModel(model, profile, form);
            return "mypage/profile";
        }

        redirectAttributes.addFlashAttribute("profileMessage", message("mypage.profile.updated"));
        return "redirect:/mypage/profile";
    }

    @GetMapping("/profile/check-nickname")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> checkNickname(
            @RequestParam String nickname,
            @AuthenticationPrincipal CustomUserDetails userDetails) {
        try {
            NicknameCheckStatus status = myPageService.checkNickname(
                    userDetails.getId(), nickname);
            return ResponseEntity.ok(nicknameCheckResponse(status));
        } catch (NicknamePolicy.ViolationException exception) {
            NicknameCheckStatus status = exception.getViolationType()
                    == NicknamePolicy.ViolationType.FORBIDDEN
                    ? NicknameCheckStatus.FORBIDDEN
                    : NicknameCheckStatus.INVALID_FORMAT;
            return ResponseEntity.badRequest().body(nicknameCheckResponse(status));
        }
    }

    /**
     * 닉네임 확인 응답. 상태 코드(enum 이름)와 가용 여부는 그대로 두고 안내 문구만 요청 언어로 고른다.
     * 번들에 없으면 enum 이 들고 있는 한국어 문구가 그대로 쓰인다.
     */
    private Map<String, Object> nicknameCheckResponse(NicknameCheckStatus status) {
        return Map.of(
                "status", status.name(),
                "available", status.isAvailable(),
                "message", messageSource.getMessage(
                        "mypage.profile.nickname.status." + status.name(), null,
                        status.getMessage(), LocaleContextHolder.getLocale())
        );
    }

    private String normalizePostFilter(String type) {
        if (type == null) {
            return "all";
        }
        String normalized = type.toLowerCase(Locale.ROOT);
        return POST_FILTER_TYPES.contains(normalized) ? normalized : "all";
    }

    private void prepareProfileModel(Model model, MyPageProfileDto profile,
                                     ProfileUpdateForm form) {
        model.addAttribute("profile", profile);
        model.addAttribute("profileForm", form);
        model.addAttribute("pageTitle", message("mypage.profile.pageTitle"));
    }

    /**
     * 입력 오류는 메시지 코드로 넘겨 Spring 이 요청 언어 문구를 찾게 한다.
     * 코드가 없거나 번들에 없으면 서비스가 준 한국어 문구가 그대로 쓰인다.
     */
    private void reject(BindingResult bindingResult, ProfileValidationException exception) {
        String code = exception.getMessageCode() == null
                ? "profile.invalid"
                : exception.getMessageCode();
        if (exception.getField() == null) {
            bindingResult.reject(code, null, exception.getMessage());
            return;
        }
        bindingResult.rejectValue(exception.getField(), code, null, exception.getMessage());
    }

    /** 화면 문구는 다른 공개 화면과 같은 방식으로 메시지 번들에서 가져온다. */
    private String message(String code, Object... args) {
        return messageSource.getMessage(code, args, LocaleContextHolder.getLocale());
    }
}
