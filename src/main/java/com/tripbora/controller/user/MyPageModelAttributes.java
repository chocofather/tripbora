package com.tripbora.controller.user;

import com.tripbora.security.CustomUserDetails;
import com.tripbora.service.user.MyPageAccountService;
import org.springframework.context.annotation.Lazy;
import org.springframework.security.core.Authentication;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

@ControllerAdvice(assignableTypes = {MyPageController.class, MyPageAccountController.class})
public class MyPageModelAttributes {

    private final MyPageAccountService accounts;

    // Advice가 전역으로 등록되므로 적용 대상의 모델을 채울 때 계정 서비스를 해석한다.
    public MyPageModelAttributes(@Lazy MyPageAccountService accounts) {
        this.accounts = accounts;
    }

    @ModelAttribute
    public void addMyPageAttributes(Model model, Authentication authentication) {
        if (authentication == null
                || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof CustomUserDetails userDetails)) {
            return;
        }
        model.addAttribute("hasLocalPassword", accounts.hasLocalPassword(userDetails.getId()));
    }
}
