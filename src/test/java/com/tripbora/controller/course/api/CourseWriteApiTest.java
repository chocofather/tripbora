package com.tripbora.controller.course.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tripbora.config.CustomLoginSuccessHandler;
import com.tripbora.config.CustomLogoutSuccessHandler;
import com.tripbora.config.MultipartLimitExceptionAdvice;
import com.tripbora.config.SecurityConfig;
import com.tripbora.dto.CourseCreateRequest;
import com.tripbora.dto.CourseUpdateRequest;
import com.tripbora.model.User;
import com.tripbora.model.UserRole;
import com.tripbora.repository.user.UserMapper;
import com.tripbora.security.CustomUserDetails;
import com.tripbora.service.course.CourseService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockPart;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;

import static com.tripbora.security.CourseMemberApiSecurity.COURSE_COLLECTION;
import static com.tripbora.security.CourseMemberApiSecurity.COURSE_RESOURCE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(CourseWriteController.class)
@Import(SecurityConfig.class)
class CourseWriteApiTest {
    private static final long COURSE_ID = 9_007_199_254_740_993L;
    private static final String RESOURCE = COURSE_COLLECTION + "/" + COURSE_ID;
    private static final String KEY = "00000000-0000-4000-8000-000000000012";
    private static final String DIFFERENT_KEY = "00000000-0000-4000-8000-000000000013";
    private static final String BODY = """
        {"title":"코스", "content":"<p>소개</p>", "themeIds":["9007199254740995"],
         "days":[{"dayNumber":1,"title":"첫날","items":[
          {"destinationId":"9007199254740997","displayOrder":1,"startTime":"09:30"},
          {"countryId":"9007199254740999","itemType":"FOOD","placeName":"식당","displayOrder":2,
           "latitude":30.5,"longitude":120.1,"memo":"메모"}]}]}
        """;

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @MockitoBean CourseService courses;
    @MockitoBean CustomLoginSuccessHandler login;
    @MockitoBean CustomLogoutSuccessHandler logout;
    @MockitoBean UserMapper users;

    @Test
    void createCarriesOrderedScheduleStringIdsAndCoverToExistingService() throws Exception {
        when(courses.createCourse(any(), eq(7L))).thenReturn(COURSE_ID);
        var result = mvc.perform(create(BODY, KEY).part(image("fixture bytes")).with(user(member(7L, UserRole.USER)))
                        .with(csrf().asHeader()))
                .andExpect(status().isCreated())
                .andExpect(header().string(HttpHeaders.LOCATION, RESOURCE))
                .andExpect(jsonPath("$.id").value(Long.toString(COURSE_ID))).andReturn();
        assertContract(result, COURSE_COLLECTION, "post");

        var capture = ArgumentCaptor.forClass(CourseCreateRequest.class);
        verify(courses).createCourse(capture.capture(), eq(7L));
        var form = capture.getValue();
        assertThat(form.getTitle()).isEqualTo("코스");
        assertThat(form.getContent()).isEqualTo("<p>소개</p>");
        assertThat(form.getThemeIds()).containsExactly(9_007_199_254_740_995L);
        assertThat(form.getDays().get(0).getItems()).hasSize(2);
        assertThat(form.getDays().get(0).getItems().get(0).getDestinationId()).isEqualTo(9_007_199_254_740_997L);
        assertThat(form.getDays().get(0).getItems().get(1).getCountryId()).isEqualTo(9_007_199_254_740_999L);
        assertThat(form.getDays().get(0).getItems().get(1).getLongitude()).isEqualByComparingTo("120.1");
        assertThat(form.getCoverImage().getOriginalFilename()).isEqualTo("cover.png");
    }

    @Test
    void replacementForwardsAnOwnedDayAndCoverRemovalAndDeleteUsesExistingService() throws Exception {
        String replacement = BODY.replace("\"themeIds\"", "\"removeCoverImage\":true,\"themeIds\"")
                .replace("\"dayNumber\":1", "\"id\":\"19\",\"dayNumber\":1");
        var updated = mvc.perform(replace(replacement, KEY).with(user(member(7L, UserRole.ADMIN))).with(csrf().asHeader()))
                .andExpect(status().isNoContent()).andReturn();
        assertContract(updated, COURSE_RESOURCE, "put");
        var capture = ArgumentCaptor.forClass(CourseUpdateRequest.class);
        verify(courses).updateCourse(eq(COURSE_ID), eq(7L), capture.capture());
        assertThat(capture.getValue().isRemoveCoverImage()).isTrue();
        assertThat(capture.getValue().getDays().get(0).getId()).isEqualTo(19L);

        var removed = mvc.perform(remove(KEY).with(user(member(7L, UserRole.USER))).with(csrf().asHeader()))
                .andExpect(status().isNoContent()).andReturn();
        assertContract(removed, COURSE_RESOURCE, "delete");
        verify(courses).deleteCourse(COURSE_ID, 7L);
    }

    @ParameterizedTest
    @ValueSource(strings = {"post", "put", "delete"})
    void allRoutesRejectAnonymousAndMissingOrInvalidCsrf(String method) throws Exception {
        var denied = mvc.perform(request(method).accept(MediaType.TEXT_HTML))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHENTICATED")).andReturn();
        assertContract(denied, path(method), method);
        var noCsrf = mvc.perform(request(method).with(user(member(7L, UserRole.USER))))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("INVALID_CSRF")).andReturn();
        assertContract(noCsrf, path(method), method);
        mvc.perform(request(method).with(user(member(7L, UserRole.USER))).with(csrf().asHeader().useInvalidToken()))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("INVALID_CSRF"));
        verifyNoInteractions(courses);
    }

    @Test
    void domainDenialsHideOfficialOrDeletedAndGrantNoAdministratorOverride() throws Exception {
        doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN)).when(courses).updateCourse(eq(COURSE_ID), eq(9L), any());
        doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN)).when(courses).deleteCourse(COURSE_ID, 9L);
        doThrow(new ResponseStatusException(HttpStatus.NOT_FOUND)).when(courses).deleteCourse(COURSE_ID, 7L);
        var denied = mvc.perform(replace(BODY, KEY).with(user(member(9L, UserRole.ADMIN))).with(csrf().asHeader()))
                .andExpect(status().isForbidden()).andReturn();
        assertContract(denied, COURSE_RESOURCE, "put");
        mvc.perform(remove(KEY).with(user(member(9L, UserRole.USER))).with(csrf().asHeader()))
                .andExpect(status().isForbidden());
        var missing = mvc.perform(remove(KEY).with(user(member(7L, UserRole.USER))).with(csrf().asHeader()))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND")).andReturn();
        assertContract(missing, COURSE_RESOURCE, "delete");
    }

    @ParameterizedTest
    @ValueSource(strings = {"userId", "status", "courseKind", "coverImageUrl", "countryId", "removeCoverImage"})
    void rejectFieldsOutsideCreateAllowlist(String field) throws Exception {
        String patch = "{\"" + field + "\":null," + BODY.strip().substring(1);
        mvc.perform(create(patch, KEY).with(user(member(7L, UserRole.USER))).with(csrf().asHeader()))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_INPUT"));
        verifyNoInteractions(courses);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "{\"title\":\"first\",\"title\":\"second\"}",
        "{\"days\":[{\"dayNumber\":1,\"items\":[{\"destinationId\":9007199254740997}]}]}",
        "{\"days\":[{\"dayNumber\":\"1\"}]}",
        "{\"days\":[{\"dayNumber\":1,\"items\":[{\"userId\":\"9\"}]}]}",
        "{\"themeIds\":[\"01\"]}",
        "{\"days\":[{\"id\":\"19\",\"dayNumber\":1}]}",
        "{} {}"
    })
    void rejectDuplicateCoercedOutOfRangeAndTrailingJson(String body) throws Exception {
        var result = mvc.perform(create(body, KEY).with(user(member(7L, UserRole.USER))).with(csrf().asHeader()))
                .andExpect(status().isBadRequest()).andReturn();
        assertContract(result, COURSE_COLLECTION, "post");
        verifyNoInteractions(courses);
    }

    @Test
    void rejectMissingDuplicateUnknownPartsAndQueryAndWrongContentType() throws Exception {
        var principal = user(member(7L, UserRole.USER));
        mvc.perform(multipart(COURSE_COLLECTION).header(CourseWriteReplay.KEY_HEADER, KEY).with(principal).with(csrf().asHeader()))
                .andExpect(status().isBadRequest());
        for (var extra : List.of(course("{}"), part("status", "value"))) {
            mvc.perform(create(BODY, KEY).part(extra).with(principal).with(csrf().asHeader()))
                    .andExpect(status().isBadRequest());
        }
        mvc.perform(create(BODY, KEY).queryParam("userId", "99").with(principal).with(csrf().asHeader()))
                .andExpect(status().isBadRequest());
        var mediaError = mvc.perform(post(COURSE_COLLECTION).contentType(MediaType.APPLICATION_JSON).content(BODY)
                        .header(CourseWriteReplay.KEY_HEADER, KEY).with(principal).with(csrf().asHeader()))
                .andExpect(status().isUnsupportedMediaType()).andReturn();
        assertContract(mediaError, COURSE_COLLECTION, "post");
        mvc.perform(remove(KEY).content("{}").contentType(MediaType.APPLICATION_JSON).with(principal).with(csrf().asHeader()))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(courses);
    }

    @Test
    void multipartParserFailuresHaveScopedProblemsAndTheLegacyLimitViewRemains() throws Exception {
        var advice = new MultipartLimitExceptionAdvice();
        var request = new MockHttpServletRequest("POST", COURSE_COLLECTION);
        var limited = new MockHttpServletResponse();
        assertThat(advice.handleMaxUploadSizeExceeded(new MaxUploadSizeExceededException(1), request, limited).isEmpty()).isTrue();
        assertThat(limited.getStatus()).isEqualTo(413);
        assertThat(json.readTree(limited.getContentAsByteArray()).path("code").asText()).isEqualTo("PAYLOAD_TOO_LARGE");

        var malformed = new MockHttpServletResponse();
        assertThat(advice.handleMalformedCourseMultipart(new MultipartException("fixture"), request, malformed).isEmpty()).isTrue();
        assertThat(malformed.getStatus()).isEqualTo(400);
        assertThat(malformed.getHeader(HttpHeaders.CACHE_CONTROL)).isEqualTo("no-store, private");

        var legacy = new MockHttpServletRequest("POST", "/courses/new");
        assertThat(advice.handleMaxUploadSizeExceeded(new MaxUploadSizeExceededException(1), legacy,
                new MockHttpServletResponse()).getViewName()).isEqualTo("error/413");
    }

    @Test
    void rejectsBadKeyAndPathIdsBeforeExecuting() throws Exception {
        var principal = user(member(7L, UserRole.USER));
        mvc.perform(create(BODY, "not-a-uuid").with(principal).with(csrf().asHeader())).andExpect(status().isBadRequest());
        mvc.perform(delete(COURSE_COLLECTION + "/9223372036854775808").header(CourseWriteReplay.KEY_HEADER, KEY)
                        .with(principal).with(csrf().asHeader()))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.violations[0].field").value("courseId"));
        verifyNoInteractions(courses);
    }

    @Test
    void sameKeyRepeatsCreatedResponseWithoutAnotherInsertAndChangedCoverConflicts() throws Exception {
        var principal = user(member(7L, UserRole.USER));
        var session = new MockHttpSession();
        when(courses.createCourse(any(), eq(7L))).thenReturn(COURSE_ID);
        for (int attempt = 0; attempt < 2; attempt++) {
            mvc.perform(create(BODY, KEY).part(image("first")).session(session).with(principal).with(csrf().asHeader()))
                    .andExpect(status().isCreated()).andExpect(header().string(HttpHeaders.LOCATION, RESOURCE));
        }
        var conflict = mvc.perform(create(BODY, KEY).part(image("changed")).session(session).with(principal)
                        .with(csrf().asHeader())).andExpect(status().isConflict()).andReturn();
        assertContract(conflict, COURSE_COLLECTION, "post");
        verify(courses).createCourse(any(), eq(7L));
    }

    @Test
    void updateAndDeleteReplayWithoutReplacingTheScheduleOrDeletingAgain() throws Exception {
        var principal = user(member(7L, UserRole.USER));
        var session = new MockHttpSession();
        for (int attempt = 0; attempt < 2; attempt++) {
            mvc.perform(replace(BODY, KEY).session(session).with(principal).with(csrf().asHeader()))
                    .andExpect(status().isNoContent());
            mvc.perform(remove(DIFFERENT_KEY).session(session).with(principal).with(csrf().asHeader()))
                    .andExpect(status().isNoContent());
        }
        mvc.perform(remove(KEY).session(session).with(principal).with(csrf().asHeader())).andExpect(status().isConflict());
        verify(courses).updateCourse(eq(COURSE_ID), eq(7L), any());
        verify(courses).deleteCourse(COURSE_ID, 7L);
    }

    @Test
    void validationFailureCanBeCorrectedButIndeterminateFailureCannotBeReplayed() throws Exception {
        var principal = user(member(7L, UserRole.USER));
        var session = new MockHttpSession();
        when(courses.createCourse(any(), eq(7L)))
                .thenThrow(new ResponseStatusException(HttpStatus.BAD_REQUEST, "코스 제목을 입력해 주세요."))
                .thenThrow(new IllegalStateException("system diagnostic"));
        mvc.perform(create("{}", KEY).session(session).with(principal).with(csrf().asHeader()))
                .andExpect(status().isBadRequest());
        var failed = mvc.perform(create(BODY, KEY).session(session).with(principal).with(csrf().asHeader()))
                .andExpect(status().isInternalServerError()).andExpect(jsonPath("$.code").value("INTERNAL_ERROR")).andReturn();
        assertThat(failed.getResponse().getContentAsString()).doesNotContain("system diagnostic");
        assertContract(failed, COURSE_COLLECTION, "post");
        mvc.perform(create(BODY, KEY).session(session).with(principal).with(csrf().asHeader()))
                .andExpect(status().isConflict());
        verify(courses, org.mockito.Mockito.times(2)).createCourse(any(), eq(7L));
    }

    private void assertContract(MvcResult result, String path, String method) throws Exception {
        var spec = json.readTree(Path.of("docs/refactoring/phase04-openapi.json").toFile());
        var operation = spec.path("paths").path(path).path(method);
        assertThat(operation.path("security").get(0).has("WebSession")).isTrue();
        var response = result.getResponse();
        var contract = resolve(spec, operation.path("responses").path(Integer.toString(response.getStatus())));
        assertThat(contract.path("headers").path("Cache-Control").path("$ref").asText())
                .isEqualTo("#/components/headers/PrivateNoStore");
        assertThat(response.getHeader(HttpHeaders.CACHE_CONTROL)).isEqualTo("no-store, private");
        if (response.getStatus() == 204) {
            assertThat(response.getContentAsString()).isEmpty();
            assertThat(contract.has("content")).isFalse();
            return;
        }
        var type = response.getStatus() == 201 ? MediaType.APPLICATION_JSON : MediaType.APPLICATION_PROBLEM_JSON;
        content().contentTypeCompatibleWith(type).match(result);
        var expected = resolve(spec, contract.path("content").path(type.toString()).path("schema"));
        var body = json.readTree(response.getContentAsByteArray());
        assertThat(expected.isMissingNode()).isFalse();
        expected.path("required").forEach(field -> assertThat(body.has(field.asText())).isTrue());
        body.fieldNames().forEachRemaining(field -> assertThat(expected.path("properties").has(field)).isTrue());
        if (response.getStatus() == 201) {
            assertThat(body.path("id").isTextual()).isTrue();
            assertThat(resolve(spec, expected.path("properties").path("id")).path("pattern").asText())
                    .isNotBlank();
        } else {
            assertThat(body.path("status").asInt()).isEqualTo(response.getStatus());
        }
    }

    private static JsonNode resolve(JsonNode spec, JsonNode node) {
        return node.has("$ref") ? spec.at(node.get("$ref").asText().substring(1)) : node;
    }

    private static String path(String method) {
        return method.equals("post") ? COURSE_COLLECTION : COURSE_RESOURCE;
    }

    private static MockHttpServletRequestBuilder request(String method) {
        return switch (method) {
            case "post" -> create(BODY, KEY);
            case "put" -> replace(BODY, KEY);
            default -> remove(KEY);
        };
    }

    private static MockMultipartHttpServletRequestBuilder create(String body, String key) {
        var request = multipart(COURSE_COLLECTION).part(course(body));
        request.header(CourseWriteReplay.KEY_HEADER, key);
        return request;
    }

    private static MockMultipartHttpServletRequestBuilder replace(String body, String key) {
        var request = multipart(HttpMethod.PUT, RESOURCE).part(course(body));
        request.header(CourseWriteReplay.KEY_HEADER, key);
        return request;
    }

    private static MockHttpServletRequestBuilder remove(String key) {
        return delete(RESOURCE).header(CourseWriteReplay.KEY_HEADER, key);
    }

    private static MockPart course(String body) {
        var part = part("course", body);
        part.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        return part;
    }

    private static MockPart part(String name, String content) {
        return new MockPart(name, content.getBytes(StandardCharsets.UTF_8));
    }

    private static MockPart image(String value) {
        var part = new MockPart("coverImage", "cover.png", value.getBytes(StandardCharsets.UTF_8));
        part.getHeaders().setContentType(MediaType.IMAGE_PNG);
        return part;
    }

    private static CustomUserDetails member(long id, UserRole role) {
        var user = new User();
        user.setId(id);
        user.setUserRole(role);
        return new CustomUserDetails(user);
    }
}
