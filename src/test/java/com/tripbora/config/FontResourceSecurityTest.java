package com.tripbora.config;

import com.tripbora.controller.user.LoginController;
import com.tripbora.model.User;
import com.tripbora.model.UserRole;
import com.tripbora.model.UserStatus;
import com.tripbora.repository.user.UserMapper;
import com.tripbora.security.CustomUserDetails;
import com.tripbora.security.LoginThrottle;
import com.tripbora.service.user.CustomUserDetailsService;
import com.tripbora.service.user.UserSanctionService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(LoginController.class)
@Import({SecurityConfig.class, CustomLoginSuccessHandler.class, CustomUserDetailsService.class})
class FontResourceSecurityTest {

    private static final String FONT_URL = "/fonts/SpoqaHanSansNeo-Regular.woff2";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private CustomLoginSuccessHandler loginSuccessHandler;

    @MockitoBean
    private UserMapper userMapper;

    @MockitoBean
    private UserSanctionService userSanctionService;

    @MockitoBean
    private CustomLogoutSuccessHandler customLogoutSuccessHandler;

    @MockitoBean
    private LoginThrottle loginThrottle;

    @MockitoBean
    private com.tripbora.service.user.WithdrawalGraceService withdrawalGraceService;

    @MockitoBean
    private com.tripbora.service.user.SocialLoginLinkService socialLoginLinkService;

    @MockitoBean
    private com.tripbora.service.user.MissingEmailRegistrationService
            missingEmailRegistrationService;

    @Test
    void anonymousFontRequestReturnsInlineStaticResource() throws Exception {
        mockMvc.perform(get(FONT_URL))
                .andExpect(status().isOk())
                .andExpect(content().contentType("font/woff2"))
                .andExpect(header().doesNotExist("Content-Disposition"));
    }

    @Test
    void fontRequestDoesNotOverrideLoginSuccessRedirect() throws Exception {
        MockHttpSession session = new MockHttpSession();
        mockMvc.perform(get(FONT_URL).session(session))
                .andExpect(status().isOk());

        User user = new User();
        user.setId(7L);
        user.setUserRole(UserRole.USER);
        when(userMapper.findStatusById(7L)).thenReturn(UserStatus.ACTIVE);

        MockHttpServletRequest loginRequest = new MockHttpServletRequest();
        loginRequest.setSession(session);
        loginRequest.addParameter("redirect", "/destinations?type=domestic");
        MockHttpServletResponse loginResponse = new MockHttpServletResponse();
        CustomUserDetails userDetails = new CustomUserDetails(user);
        var authentication = new UsernamePasswordAuthenticationToken(
                userDetails, userDetails.getPassword(), userDetails.getAuthorities());

        loginSuccessHandler.onAuthenticationSuccess(
                loginRequest, loginResponse, authentication);

        assertThat(loginResponse.getRedirectedUrl())
                .isEqualTo("/destinations?type=domestic");
    }
}
