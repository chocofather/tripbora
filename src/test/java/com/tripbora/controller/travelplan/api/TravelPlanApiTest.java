package com.tripbora.controller.travelplan.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tripbora.config.CustomLoginSuccessHandler;
import com.tripbora.config.CustomLogoutSuccessHandler;
import com.tripbora.config.SecurityConfig;
import com.tripbora.dto.TravelPlanDetailDto;
import com.tripbora.dto.TravelPlanFinalDetailDto;
import com.tripbora.dto.TravelPlanInvitePreviewDto;
import com.tripbora.dto.TravelPlanMembersDto;
import com.tripbora.dto.TravelPlanPastMemberDto;
import com.tripbora.model.TravelPlan;
import com.tripbora.model.TravelPlanFinalDay;
import com.tripbora.model.TravelPlanFinalMember;
import com.tripbora.model.TravelPlanFinalSnapshot;
import com.tripbora.model.TravelPlanMember;
import com.tripbora.model.TravelPlanRole;
import com.tripbora.model.TravelPlanStatus;
import com.tripbora.model.User;
import com.tripbora.model.UserRole;
import com.tripbora.repository.user.UserMapper;
import com.tripbora.security.CustomUserDetails;
import com.tripbora.service.travelplan.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.nio.file.Path;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static com.tripbora.security.TravelPlanApiSecurity.PLANS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest({TravelPlanApiController.class, TravelPlanPeopleApiController.class, TravelPlanScheduleApiController.class})
@Import(SecurityConfig.class)
class TravelPlanApiTest {
    private static final long ACTOR = 7;
    private static final long PLAN_ID = 9007199254740993L;
    private static final String PLAN = PLANS + "/" + PLAN_ID;
    private static final String DAY = PLAN + "/days/4";
    private static final String ITEM = DAY + "/items/5";
    private static final String INVITE = PLANS + "/invitations/example-preview";
    private static final LocalDate START = LocalDate.of(2026, 12, 20);
    private static final LocalDate END = START.plusDays(2);
    private static final String CREATE = """
            {"title":"여행","startDate":"2026-12-20","endDate":"2026-12-22","displayName":"방장"}
            """;

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper json;
    @Autowired @Qualifier("requestMappingHandlerMapping") private RequestMappingHandlerMapping mappings;
    @MockitoBean private TravelPlanService plans;
    @MockitoBean private TravelPlanDeleteService deletion;
    @MockitoBean private TravelPlanFinalDeleteService finalDeletion;
    @MockitoBean private TravelPlanFinalReadService finals;
    @MockitoBean private TravelPlanMemberService members;
    @MockitoBean private TravelPlanInvitationService invites;
    @MockitoBean private CustomLoginSuccessHandler login;
    @MockitoBean private CustomLogoutSuccessHandler logout;
    @MockitoBean private UserMapper users;

    @Test
    void orphansCannotExistBetweenOpenApiAndSecuredControllerMappings() throws Exception {
        var document = json.readTree(Path.of("docs/refactoring/phase04-openapi.json").toFile());
        var expected = new HashSet<String>();
        var paths = document.path("paths").fields();
        while (paths.hasNext()) {
            var path = paths.next();
            if (!path.getKey().startsWith(PLANS)) continue;
            var operations = path.getValue().fields();
            while (operations.hasNext()) {
                var operation = operations.next();
                var method = HttpMethod.valueOf(operation.getKey().toUpperCase(java.util.Locale.ROOT));
                var url = path.getKey().replace("{token}", "example-preview").replaceAll("\\{[^}]+}", "123");
                expected.add(method + " " + path.getKey());
                if (HttpMethod.GET.equals(method) && url.equals(INVITE)) continue;
                mvc.perform(request(method, url).with(csrf())).andExpect(status().isUnauthorized())
                        .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
            }
        }
        var actual = new HashSet<String>();
        var controllers = Set.of(TravelPlanApiController.class, TravelPlanPeopleApiController.class,
                TravelPlanScheduleApiController.class);
        mappings.getHandlerMethods().forEach((mapping, handler) -> {
            if (!controllers.contains(handler.getBeanType())) return;
            for (String pattern : mapping.getPatternValues()) {
                for (var method : mapping.getMethodsCondition().getMethods()) {
                    actual.add(method + " " + pattern.replace("{token:[A-Za-z0-9_-]+}", "{token}"));
                }
            }
        });
        assertThat(expected).hasSize(29).containsExactlyInAnyOrderElementsOf(actual);
        verifyNoInteractions(plans, deletion, finalDeletion, finals, members, invites);
    }

    @Test
    void privateRoutesDoNotCreateNavigationSessionsAndWritesRequireCsrf() throws Exception {
        for (String path : List.of(PLANS, PLAN, PLAN + "/final", DAY, PLAN + "/members", PLAN + "/invitation")) {
            var result = mvc.perform(get(path).accept(MediaType.TEXT_HTML)).andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("UNAUTHENTICATED")).andReturn();
            assertThat(result.getRequest().getSession(false)).isNull();
        }
        for (var write : List.of(post(PLANS), post(INVITE + "/join"), put(ITEM), delete(PLAN),
                delete(PLAN + "/final"), delete(PLAN + "/members/5"), post(PLAN + "/invitation/regenerate"))) {
            mvc.perform(write).andExpect(status().isUnauthorized());
            mvc.perform(write.with(user(account(UserRole.USER)))).andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("INVALID_CSRF"));
        }
        verifyNoInteractions(plans, deletion, finalDeletion, members, invites);
    }

    @Test
    void createReturnsStringIdAndLocationAndRejectsUnmodeledInput() throws Exception {
        when(plans.createPlan(ACTOR, "여행", START, END, "방장")).thenReturn(PLAN_ID);
        mvc.perform(post(PLANS).with(user(account(UserRole.USER))).with(csrf().asHeader())
                        .contentType(MediaType.APPLICATION_JSON).content(CREATE))
                .andExpect(status().isCreated()).andExpect(header().string("Location", PLAN))
                .andExpect(header().string("Cache-Control", "no-store, private"))
                .andExpect(jsonPath("$.id").isString()).andExpect(jsonPath("$.id").value(Long.toString(PLAN_ID)));
        for (String body : List.of("{\"title\":1}", "{\"ownerId\":5}", "{\"title\":\"a\",\"title\":\"b\"}",
                "{\"startDate\":\"2026-02-30\"}", "{} {}")) {
            mvc.perform(post(PLANS).with(user(account(UserRole.USER))).with(csrf())
                            .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_INPUT"));
        }
        mvc.perform(post(PLANS).with(user(account(UserRole.USER))).with(csrf())
                        .contentType(MediaType.TEXT_PLAIN).content(CREATE))
                .andExpect(status().isUnsupportedMediaType()).andExpect(jsonPath("$.code").value("UNSUPPORTED_MEDIA_TYPE"));
        verify(plans).createPlan(ACTOR, "여행", START, END, "방장");
        verifyNoMoreInteractions(plans);
    }

    @Test
    void nonMembershipAndOwnershipChecksAreNotBypassedByAnAdministrator() throws Exception {
        var missing = new ResponseStatusException(HttpStatus.NOT_FOUND);
        when(plans.getActivePlanDetail(ACTOR, PLAN_ID)).thenThrow(missing);
        when(finals.getCompletedPlanDetail(ACTOR, PLAN_ID)).thenThrow(missing);
        doThrow(missing).when(deletion).deletePlan(ACTOR, PLAN_ID);
        doThrow(missing).when(finalDeletion).deleteForMe(ACTOR, PLAN_ID);
        doThrow(missing).when(members).transferOwnership(ACTOR, PLAN_ID, 5L);
        for (var request : List.of(get(PLAN), get(PLAN + "/final"), delete(PLAN),
                delete(PLAN + "/final"), post(PLAN + "/members/5/transfer-owner"))) {
            mvc.perform(request.with(user(account(UserRole.ADMIN))).with(csrf())).andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("NOT_FOUND"));
        }
        verify(deletion).deletePlan(ACTOR, PLAN_ID);
        verify(finalDeletion).deleteForMe(ACTOR, PLAN_ID);
        verify(members).transferOwnership(ACTOR, PLAN_ID, 5L);
    }

    @Test
    void memberProjectionHidesAccountIdsAndRemovedMembersAndScopedDayCannotLeak() throws Exception {
        var plan = new TravelPlan();
        plan.setId(PLAN_ID);
        plan.setCreatedByUserId(81L);
        plan.setStatus(TravelPlanStatus.ACTIVE);
        var member = new TravelPlanMember();
        member.setUserId(ACTOR);
        member.setRole(TravelPlanRole.MEMBER);
        var removed = List.of(new TravelPlanPastMemberDto(6L, "이전 참여자", true));
        when(plans.getActivePlanDetail(ACTOR, PLAN_ID))
                .thenReturn(new TravelPlanDetailDto(plan, member, List.of(), Map.of(), Map.of(), List.of(), removed, 8));
        when(plans.getActivePlanMembers(ACTOR, PLAN_ID))
                .thenReturn(new TravelPlanMembersDto(plan, member, List.of(), removed, 8));
        mvc.perform(get(PLAN).with(user(account(UserRole.USER)))).andExpect(status().isOk())
                .andExpect(jsonPath("$.plan.id").value(Long.toString(PLAN_ID)))
                .andExpect(jsonPath("$.plan.createdByUserId").doesNotExist())
                .andExpect(jsonPath("$.membership.pastMembers").isEmpty());
        mvc.perform(get(DAY).with(user(account(UserRole.USER)))).andExpect(status().isNotFound());
        mvc.perform(get(PLAN + "/invitation").with(user(account(UserRole.USER)))).andExpect(status().isNotFound());
        verifyNoInteractions(invites);
    }

    @Test
    void finalProjectionIsReadOnlyAndDeleteTargetsOnlyTheCurrentUsersCopy() throws Exception {
        var snapshot = new TravelPlanFinalSnapshot();
        snapshot.setTravelPlanId(PLAN_ID);
        var day = new TravelPlanFinalDay();
        day.setId(4L);
        var member = new TravelPlanFinalMember();
        member.setId(5L);
        member.setUserId(ACTOR);
        member.setRole(TravelPlanRole.MEMBER);
        var finalDetail = new TravelPlanFinalDetailDto(snapshot, List.of(member), List.of(day), Map.of(), Map.of());
        when(finals.getCompletedPlanDetail(ACTOR, PLAN_ID)).thenReturn(finalDetail)
                .thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND));
        mvc.perform(get(PLAN + "/final").with(user(account(UserRole.USER))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.plan.status").value("COMPLETED"))
                .andExpect(jsonPath("$.days[0].id").value("4")).andExpect(jsonPath("$.days[0].titleVersion").doesNotExist())
                .andExpect(jsonPath("$.membership.members[0].currentUser").value(true))
                .andExpect(jsonPath("$.membership.members[0].userId").doesNotExist());
        mvc.perform(delete(PLAN + "/final").with(user(account(UserRole.USER))).with(csrf()))
                .andExpect(status().isNoContent());
        mvc.perform(get(PLAN + "/final").with(user(account(UserRole.USER)))).andExpect(status().isNotFound());
        verify(finalDeletion).deleteForMe(ACTOR, PLAN_ID);
        verifyNoInteractions(plans, deletion);
    }

    @Test
    void completedListClampsTheRequestedPageAndReadsOnlyTheCurrentUsersPlans() throws Exception {
        when(finals.countCompletedPlans(ACTOR)).thenReturn(21);
        mvc.perform(get(PLANS).param("completedPage", "99").with(user(account(UserRole.USER))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.completedPage.page").value(3))
                .andExpect(jsonPath("$.completedPage.pageSize").value(8))
                .andExpect(jsonPath("$.completedPage.totalItems").value(21));
        verify(plans).getActivePlans(ACTOR);
        verify(finals).getCompletedPlans(ACTOR, 16, 8);
    }

    @Test
    void previewIsPublicAndPrivateCachedAndRepeatJoinDelegatesToExistingPolicy() throws Exception {
        when(invites.resolvePreview(null, "example-preview")).thenReturn(Optional.of(
                new TravelPlanInvitePreviewDto(PLAN_ID, "여행", START, END, null, 2, 8, "방장", false, false, false, null)));
        mvc.perform(get(INVITE)).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store, private"))
                .andExpect(header().string("Referrer-Policy", "no-referrer"))
                .andExpect(jsonPath("$.planId").value(Long.toString(PLAN_ID)))
                .andExpect(jsonPath("$.token").doesNotExist());
        mvc.perform(get(PLANS + "/invitations/unknown")).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
        when(invites.join(ACTOR, "example-preview", null)).thenReturn(PLAN_ID);
        for (int attempt = 0; attempt < 2; attempt++) {
            mvc.perform(post(INVITE + "/join").with(user(account(UserRole.USER))).with(csrf())
                            .contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.id").value(Long.toString(PLAN_ID)));
        }
        verify(invites, times(2)).join(ACTOR, "example-preview", null);
    }

    @Test
    void optimisticVersionIsPassedThroughAndConflictIsAProblem() throws Exception {
        doThrow(new TravelPlanConflictException()).when(plans).moveItemToDay(ACTOR, PLAN_ID, 4L, 5L, 9L, 2);
        mvc.perform(post(ITEM + "/move").with(user(account(UserRole.USER))).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"targetDayId\":\"9\",\"version\":2}"))
                .andExpect(status().isConflict()).andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"));
        when(plans.addEmptyTypedItem(ACTOR, PLAN_ID, 4L, "FLIGHT", 5L)).thenReturn(PLAN_ID);
        mvc.perform(post(DAY + "/items").with(user(account(UserRole.USER))).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"itemType\":\"FLIGHT\",\"emptyCard\":true,\"beforeItemId\":\"5\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.itemId").value(Long.toString(PLAN_ID)));
        mvc.perform(post(ITEM + "/alternatives").with(user(account(UserRole.USER))).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"카페\"}"))
                .andExpect(status().isNoContent());
        mvc.perform(post(ITEM + "/alternatives").with(user(account(UserRole.USER))).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"카페\",\"version\":1}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_INPUT"));
        verify(plans).addAlternative(ACTOR, PLAN_ID, 4L, 5L, null, "카페");
    }

    private static CustomUserDetails account(UserRole role) {
        User user = new User();
        user.setId(ACTOR);
        user.setUserRole(role);
        return new CustomUserDetails(user);
    }
}
