// src/main/java/com/tripbora/config/GlobalModelAttributes.java
package com.tripbora.config;

import com.tripbora.security.CustomUserDetails;
import com.tripbora.security.AdminOperationsApiSecurity;
import com.tripbora.security.DiscoveryApiSecurity;
import com.tripbora.service.user.PublicProfileService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.ui.Model;

@ControllerAdvice
public class GlobalModelAttributes {

    private final PublicProfileService profiles;

    public GlobalModelAttributes(PublicProfileService profiles) {
        this.profiles = profiles;
    }

    @ModelAttribute
    void addBrowserAttributes(Model model, Authentication auth, HttpServletRequest request) {
        if (!DiscoveryApiSecurity.READS.matches(request) && !AdminOperationsApiSecurity.ROUTES.matches(request)) {
            addCommonAttributes(model, auth);
        }
    }

    void addCommonAttributes(Model model, Authentication auth) {
        CustomUserDetails userDetails = authenticatedUser(auth);
        boolean isLoggedIn = userDetails != null;
        model.addAttribute("isLoggedIn", isLoggedIn);

        if (isLoggedIn) {
            // 헤더가 쓰는 값은 프로필 사진뿐이다. 회원 한 줄을 통째로 읽지 않는다.
            model.addAttribute("currentUserProfileImage",
                    normalizeProfileImage(
                            profiles.findHeaderProfileImage(userDetails.getId())));
        }
    }

    private CustomUserDetails authenticatedUser(Authentication auth) {
        if (auth == null || !auth.isAuthenticated()
                || !(auth.getPrincipal() instanceof CustomUserDetails userDetails)) {
            return null;
        }
        return userDetails;
    }

    private String normalizeProfileImage(String profileImage) {
        if (profileImage == null || profileImage.isBlank()) {
            return "/images/default.png";
        }
        String normalized = profileImage.trim();
        if (normalized.equals("uploads/default.png")
                || normalized.equals("/uploads/default.png")
                || normalized.equals("/images/default-profile.png")) {
            return "/images/default.png";
        }
        if (normalized.startsWith("uploads/")) {
            normalized = "/" + normalized;
        }
        return normalized.startsWith("/uploads/") ? normalized : "/images/default.png";
    }
}
