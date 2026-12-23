package com.tripbora.controller.admin;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tripbora.config.CustomLoginSuccessHandler;
import com.tripbora.config.CustomLogoutSuccessHandler;
import com.tripbora.config.SecurityConfig;
import com.tripbora.model.User;
import com.tripbora.model.UserRole;
import com.tripbora.repository.user.UserMapper;
import com.tripbora.security.CustomUserDetails;
import com.tripbora.service.destination.DestinationImageService;
import com.tripbora.service.destination.DestinationSavePersistenceService;
import com.tripbora.operations.application.DestinationDeletionService;
import com.tripbora.service.destination.DestinationService;
import com.tripbora.service.category.CountryCategoryService;
import com.tripbora.service.category.CategoryService;
import com.tripbora.service.category.CountryCategoryAdminService;
import com.tripbora.service.category.CountryCategoryBulkCreateService;
import com.tripbora.service.amenity.AmenityService;
import com.tripbora.service.info.*;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest({ AdminDestinationCatalogController.class, AdminDestinationMediaController.class, AdminDestinationReferenceController.class })
@Import(SecurityConfig.class)
class AdminDestinationCatalogApiTest {
    private static final String BASE = "/admin/api/v1/destinations";
    private static final String FORM = """
            {"regionId":"11","type":"ATTRACTION","season":"SPRING",
             "categoryIds":["19"],"mainCategoryId":"19"}
            """;

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired RequestMappingHandlerMapping mappings;
    @MockitoBean CategoryService category;
    @MockitoBean AmenityService amenity;
    @MockitoBean CountryCategoryAdminService regionAdmin;
    @MockitoBean CountryCategoryBulkCreateService regionBulk;
    @MockitoBean DestinationService destinations;
    @MockitoBean DestinationDeletionService deletionService;
    @MockitoBean DestinationSavePersistenceService registration;
    @MockitoBean DestinationImageService images;
    @MockitoBean CountryCategoryService regions;
    @MockitoBean RestaurantInfoService restaurant;
    @MockitoBean AccommodationInfoService accommodation;
    @MockitoBean AttractionInfoService attraction;
    @MockitoBean ActivityInfoService activity;
    @MockitoBean ShopInfoService shop;
    @MockitoBean CustomLoginSuccessHandler login;
    @MockitoBean CustomLogoutSuccessHandler logout;
    @MockitoBean UserMapper members;

    @Test
    void writeRequiresDbBackedAdminAndCsrfBeforeCallingService() throws Exception {
        String path = BASE + "/5/images/8";
        mvc.perform(delete(path).with(csrf()))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        mvc.perform(delete(path).with(user(account(UserRole.USER))).with(csrf()))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mvc.perform(delete(path).with(user(account(UserRole.ADMIN))))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("INVALID_CSRF"));
        verifyNoInteractions(images, destinations, registration);
    }

    @Test
    void destinationDeletionRequiresAnAdminSessionAndCsrf() throws Exception {
        String body = "{\"destinationIds\":[\"5\"]}";
        mvc.perform(delete(BASE + "/5").with(csrf())).andExpect(status().isUnauthorized());
        mvc.perform(post(BASE + "/bulk-delete").contentType(MediaType.APPLICATION_JSON).content(body).with(csrf()))
                .andExpect(status().isUnauthorized());
        mvc.perform(delete(BASE + "/5").with(user(account(UserRole.USER))).with(csrf()))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mvc.perform(post(BASE + "/bulk-delete").contentType(MediaType.APPLICATION_JSON).content(body)
                        .with(user(account(UserRole.USER))).with(csrf()))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mvc.perform(delete(BASE + "/5").with(user(account(UserRole.ADMIN))))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("INVALID_CSRF"));
        mvc.perform(post(BASE + "/bulk-delete").with(user(account(UserRole.ADMIN)))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("INVALID_CSRF"));
        verifyNoInteractions(deletionService);
    }

    @Test
    void singleAndBulkDeletionKeepTheExistingResponsesAndSelectionOrder() throws Exception {
        var admin = user(account(UserRole.ADMIN));
        mvc.perform(delete(BASE + "/5").with(admin).with(csrf()))
                .andExpect(status().isNoContent()).andExpect(content().string(""));
        verify(deletionService).deleteById(5L);

        var selection = List.of(8L, 3L, 8L);
        when(deletionService.deleteByIds(selection)).thenReturn(2);
        mvc.perform(post(BASE + "/bulk-delete").with(admin).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"destinationIds\":[\"8\",\"3\",\"8\"]}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.deleted").value(2));
        verify(deletionService).deleteByIds(selection);
    }

    @Test
    void multipartRegistrationPassesImagesToTheExistingTransactionAndReturnsLocation() throws Exception {
        var form = new MockMultipartFile("destination", "", "application/json", FORM.getBytes(StandardCharsets.UTF_8));
        var photo = new MockMultipartFile("images", "photo.jpg", "image/jpeg", new byte[] {1, 2, 3});
        long id = 9007199254740993L;
        when(registration.registerDestination(any(), eq(42L), isNull(), eq(List.of()))).thenReturn(id);

        mvc.perform(multipart(BASE).file(form).file(photo).with(user(account(UserRole.ADMIN))).with(csrf()))
                .andExpect(status().isCreated()).andExpect(header().string("Location", BASE + "/" + id))
                .andExpect(jsonPath("$.id").value(Long.toString(id)));

        var formCaptor = ArgumentCaptor.forClass(com.tripbora.dto.DestinationForm.class);
        verify(registration).registerDestination(formCaptor.capture(), eq(42L), isNull(), eq(List.of()));
        assertThat(formCaptor.getValue().getImages()).containsExactly(photo);
        assertThat(formCaptor.getValue().getMainCategoryId()).isEqualTo(19L);
    }

    @Test
    void registrationRejectsUnselectedMainCategoryAndProviderImportBeforePersistence() throws Exception {
        mvc.perform(post(BASE).with(user(account(UserRole.ADMIN))).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content(FORM.replace("\"mainCategoryId\":\"19\"", "\"mainCategoryId\":\"20\"")))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.violations[0].field").value("mainCategoryId"));
        mvc.perform(post(BASE).with(user(account(UserRole.ADMIN))).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content(FORM.replace("\"regionId\"", "\"wikidataQid\":\"Q42\",\"regionId\"")))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(registration);
    }

    @Test
    void metadataAndDeletionUseExistingImageOwnershipBoundary() throws Exception {
        doThrow(new IllegalArgumentException("internal details")).when(images).deleteImage(5L, 8L);
        mvc.perform(delete(BASE + "/5/images/8").with(user(account(UserRole.ADMIN))).with(csrf()))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("BAD_REQUEST"))
                .andExpect(jsonPath("$.detail").doesNotExist());

        mvc.perform(put(BASE + "/5/images/8/metadata").with(user(account(UserRole.ADMIN))).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"licenseType":"KOGL_3","sourceName":"Archive",
                                 "workPageUrl":"https://archive.example/work"}
                                """))
                .andExpect(status().isNoContent());
        verify(images).updateImageMetadataAndPages(5L, 8L, "Archive", null, "KOGL_3",
                null, null, null, "https://archive.example/work");
    }

    @Test
    void bulkWritesRejectCoercedIdsAndLicenseAcknowledgements() throws Exception {
        var administrator = user(account(UserRole.ADMIN));
        mvc.perform(post(BASE + "/bulk-delete").with(administrator).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"destinationIds\":[5.1]}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post(BASE + "/5/images/bulk-delete").with(administrator).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"imageIds\":[8]}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post(BASE + "/5/images/sources/bulk").with(administrator).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"imageIds":["8"],"licenseType":"KOGL_TYPE_3","licenseConfirmed":"true"}
                                """))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(images, destinations, registration);
    }

    @Test
    void administratorRoutesMatchOpenApiAndDeclareCsrfForWrites() throws Exception {
        var spec = json.readTree(Path.of("docs/refactoring/phase04-openapi.json").toFile());
        var documented = new HashSet<String>();
        spec.path("paths").fields().forEachRemaining(path -> path.getValue().fields().forEachRemaining(operation -> {
            var tags = operation.getValue().path("tags");
            if (!"AdminDestinationCatalog".equals(tags.path(0).asText())) return;
            documented.add(operation.getKey().toUpperCase(java.util.Locale.ROOT) + " " + path.getKey());
            var policy = operation.getValue().path("security").path(0);
            assertThat(policy.has("WebSession")).isTrue();
            assertThat(policy.has("DestinationCatalogCsrf")).isEqualTo(!operation.getKey().equals("get"));
        }));

        var implemented = new HashSet<String>();
        mappings.getHandlerMethods().forEach((mapping, handler) -> {
            var bean = handler.getBeanType();
            if (bean != AdminDestinationCatalogController.class && bean != AdminDestinationMediaController.class
                    && bean != AdminDestinationReferenceController.class) return;
            mapping.getPatternValues().forEach(path -> mapping.getMethodsCondition().getMethods()
                    .forEach(method -> implemented.add(method.name() + " " + path)));
        });
        assertThat(implemented).hasSize(32).containsExactlyInAnyOrderElementsOf(documented);
    }

    @Test
    void categoryCreationAndBlockedDeletionKeepReferenceServiceRules() throws Exception {
        String collection = "/admin/api/v1/categories";
        when(category.createCategory(any())).thenReturn(31L);
        mvc.perform(post(collection).with(user(account(UserRole.ADMIN))).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"문화","destinationTypes":["ATTRACTION"]}
                                """))
                .andExpect(status().isCreated()).andExpect(header().string("Location", collection + "/31"))
                .andExpect(jsonPath("$.id").value("31"));

        doThrow(new com.tripbora.service.category.CategoryInUseException(1)).when(category).deleteCategory(31L);
        mvc.perform(delete(collection + "/31").with(user(account(UserRole.ADMIN))).with(csrf()))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CONFLICT"));
    }

    private static CustomUserDetails account(UserRole role) {
        var user = new User();
        user.setId(42L);
        user.setUserRole(role);
        return new CustomUserDetails(user);
    }
}
