package com.tripbora.config;

import com.tripbora.model.User;
import com.tripbora.model.UserRole;
import com.tripbora.security.AdminOperationsApiSecurity;
import com.tripbora.security.CustomUserDetails;
import com.tripbora.testsupport.RestoreLogLevels;
import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.boot.autoconfigure.mail.MailSenderAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.Ordered;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.stereotype.Controller;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseBody;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * 거부된 요청이 받는 화면을 실제 서버에서 확인한다.
 *
 * <p>403 오류 화면은 컨테이너의 오류 전달을 거쳐야 그려지므로 MockMvc 로는 볼 수 없다.
 * v1 API 는 JSON, 그 밖의 웹 요청은 403 화면을 받고, 어느 쪽도 서비스까지 가지 않는다.
 */
@ExtendWith(RestoreLogLevels.class)
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        classes = AccessDeniedResponseTest.DeniedApplication.class,
        properties = {"spring.main.banner-mode=off", "logging.level.root=ERROR"})
class AccessDeniedResponseTest {

    private static final String ROLE_HEADER = "X-Test-Role";
    private static final String HTML = "text/html";
    private static final String PAGE = "/admin/access-denied-probe";

    interface ProbeService {
        void run();
    }

    @LocalServerPort
    private int port;
    @Autowired
    private ProbeController controller;
    @MockitoBean
    private ProbeService service;
    @MockitoBean
    private CustomLoginSuccessHandler customLoginSuccessHandler;
    @MockitoBean
    private CustomLogoutSuccessHandler customLogoutSuccessHandler;

    /** 권한이 없는 회원과 CSRF 토큰이 없는 폼은 모두 기존 403 화면을 받는다. */
    @ParameterizedTest
    @CsvSource({
            "GET,  " + PAGE + ", USER",
            "POST, " + PAGE + ", USER",
            "POST, " + PAGE + ", ADMIN",
            "POST, /login, ''",
            "POST, /logout, ADMIN"})
    void deniedWebRequestsShowTheHtmlErrorPageWithoutReachingTheService(String method, String path, String role)
            throws Exception {
        HttpResponse<String> response = send(method, path, role, HTML);

        assertThat(response.statusCode()).isEqualTo(403);
        assertThat(response.headers().firstValue("content-type")).hasValueSatisfying(
                type -> assertThat(type).startsWith(HTML));
        assertThat(response.body())
                .contains("tripbora-error-page", "접근할 수 없는 페이지예요.")
                .doesNotContain("about:blank", "FORBIDDEN");
        verifyNoInteractions(service);
    }

    /** v1 API 는 브라우저가 HTML 을 원해도 지금까지와 같은 JSON 을 받는다. */
    @ParameterizedTest
    @CsvSource({
            "GET,  " + AdminOperationsApiSecurity.DASHBOARD + ", USER, FORBIDDEN, 접근 권한이 없습니다.",
            "POST, " + AdminOperationsApiSecurity.EXECUTE + ", ADMIN, INVALID_CSRF, CSRF 토큰이 유효하지 않습니다."})
    void deniedApiRequestsKeepTheProblemJsonWithoutReachingTheService(String method, String path, String role,
                                                                      String code, String title) throws Exception {
        for (String accept : new String[]{"application/json", HTML}) {
            HttpResponse<String> response = send(method, path, role, accept);

            assertThat(response.statusCode()).isEqualTo(403);
            assertThat(response.headers().firstValue("content-type")).hasValueSatisfying(
                    type -> assertThat(type).startsWith("application/problem+json"));
            assertThat(response.body()).isEqualToIgnoringNewLines(
                    "{\"type\":\"about:blank\",\"title\":\"" + title + "\",\"status\":403,\"code\":\"" + code + "\"}");
        }
        verifyNoInteractions(service);
    }

    /** 허용된 요청은 서비스까지 간다. 위의 "호출되지 않음"이 헛검증이 아니라는 확인이기도 하다. */
    @Test
    void anAllowedAdminRequestStillReachesTheService() throws Exception {
        assertThat(controller).isNotNull();
        assertThat(send("GET", PAGE, "ADMIN", HTML).statusCode()).isEqualTo(200);
        verify(service).run();
    }

    /** 로그인 전의 요청은 거부 화면이 아니라 예전처럼 로그인 화면으로 간다. */
    @Test
    void anAnonymousVisitorIsStillSentToTheLoginPage() throws Exception {
        HttpResponse<String> response = send("GET", PAGE, "", HTML);

        assertThat(response.statusCode()).isEqualTo(302);
        assertThat(response.headers().firstValue("location")).hasValueSatisfying(
                location -> assertThat(location).endsWith("/login?redirect=" + PAGE));
        verifyNoInteractions(service);
    }

    private HttpResponse<String> send(String method, String path, String role, String accept) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path))
                .header("Accept", accept)
                .header("Accept-Language", "ko")
                .method(method, HttpRequest.BodyPublishers.noBody());
        if (!role.isEmpty()) request.header(ROLE_HEADER, role);
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration(exclude = {DataSourceAutoConfiguration.class, MailSenderAutoConfiguration.class})
    @Import({SecurityConfig.class, WebSecurityIgnoreConfig.class, ProbeController.class})
    static class DeniedApplication {

        /** 로그인 화면을 거치지 않고, 로그인이 끝난 세션을 요청마다 만들어 준다. */
        @Bean
        FilterRegistrationBean<Filter> signedInSession() {
            var registration = new FilterRegistrationBean<Filter>((request, response, chain) -> {
                String role = ((HttpServletRequest) request).getHeader(ROLE_HEADER);
                if (role != null) {
                    User user = new User();
                    user.setId(7L);
                    user.setUserPassword("{noop}password");
                    user.setUserRole(UserRole.valueOf(role));
                    var principal = new CustomUserDetails(user);
                    ((HttpServletRequest) request).getSession().setAttribute(
                            HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,
                            new SecurityContextImpl(UsernamePasswordAuthenticationToken.authenticated(
                                    principal, null, principal.getAuthorities())));
                }
                chain.doFilter(request, response);
            });
            registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
            return registration;
        }
    }

    @Controller
    static class ProbeController {
        private final ProbeService service;

        ProbeController(ProbeService service) {
            this.service = service;
        }

        @RequestMapping({PAGE, "/login", "/logout",
                AdminOperationsApiSecurity.DASHBOARD, AdminOperationsApiSecurity.EXECUTE})
        @ResponseBody
        String run() {
            service.run();
            return "reached";
        }
    }
}
