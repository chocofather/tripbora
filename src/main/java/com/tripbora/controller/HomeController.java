package com.tripbora.controller;

import com.tripbora.config.i18n.SupportedLanguage;
import com.tripbora.security.CustomUserDetails;
import com.tripbora.seo.SeoStructuredData;
import com.tripbora.service.discovery.HomeDiscoveryService;
import lombok.RequiredArgsConstructor;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
@RequiredArgsConstructor
public class HomeController {

    private final HomeDiscoveryService discovery;

    @GetMapping("/")
    public String home(Model model, Authentication auth) {
        SupportedLanguage language = SupportedLanguage.fromLocale(LocaleContextHolder.getLocale())
                .orElse(SupportedLanguage.KOREAN);
        var content = discovery.load(language);
        model.addAttribute("isLoggedIn",
                auth != null && auth.isAuthenticated() && auth.getPrincipal() instanceof CustomUserDetails);
        model.addAttribute("homeHeroItems", content.hero());
        model.addAttribute("homePromotionEvents", content.promotions());
        model.addAttribute("homeFestivals", content.festivals());
        model.addAttribute("homeLandmarks", content.landmarks());
        model.addAttribute("popularTrending", content.popularTrending());
        model.addAttribute("popularDestinations", content.popular());
        SeoStructuredData.website(model);
        return "home";
    }

    @GetMapping("/about")
    public String about() {
        return "about";
    }
}
