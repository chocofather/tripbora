package com.tripbora.controller.travelplan.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tripbora.security.CustomUserDetails;
import com.tripbora.service.travelplan.TravelPlanDeleteService;
import com.tripbora.service.travelplan.TravelPlanFinalDeleteService;
import com.tripbora.service.travelplan.TravelPlanFinalReadService;
import com.tripbora.service.travelplan.TravelPlanService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import static com.tripbora.controller.travelplan.api.TravelPlanApiInput.date;
import static com.tripbora.controller.travelplan.api.TravelPlanApiInput.id;
import static com.tripbora.controller.travelplan.api.TravelPlanApiResponse.created;
import static com.tripbora.controller.travelplan.api.TravelPlanApiResponse.empty;
import static com.tripbora.controller.travelplan.api.TravelPlanApiResponse.ok;
import static com.tripbora.security.TravelPlanApiSecurity.PLAN;
import static com.tripbora.security.TravelPlanApiSecurity.PLANS;
import static com.tripbora.dto.TravelPlanFinalListItemDto.LIST_PAGE_SIZE;

/** 현재 방과 개인 보관 최종본은 각각 기존 접근·삭제 서비스를 통과한다. */
@RestController
@RequestMapping(path = PLANS, produces = MediaType.APPLICATION_JSON_VALUE)
public class TravelPlanApiController {
    private final TravelPlanService plans;
    private final TravelPlanDeleteService deletion;
    private final TravelPlanFinalReadService finalPlans;
    private final TravelPlanFinalDeleteService finalDeletion;
    private final TravelPlanApiInput input;

    public TravelPlanApiController(TravelPlanService plans, TravelPlanDeleteService deletion,
                                   TravelPlanFinalReadService finalPlans, TravelPlanFinalDeleteService finalDeletion,
                                   ObjectMapper json) {
        this.plans = plans;
        this.deletion = deletion;
        this.finalPlans = finalPlans;
        this.finalDeletion = finalDeletion;
        this.input = new TravelPlanApiInput(json);
    }

    @GetMapping
    ResponseEntity<TravelPlanApiView.Listing> list(@RequestParam(defaultValue = "1") int completedPage,
                                                  @AuthenticationPrincipal CustomUserDetails member) {
        Long userId = member.getId();
        int total = finalPlans.countCompletedPlans(userId);
        int pages = (int) Math.max(1L, (total + LIST_PAGE_SIZE - 1L) / LIST_PAGE_SIZE);
        int page = Math.min(Math.max(completedPage, 1), pages);
        var active = plans.getActivePlans(userId).stream().map(TravelPlanApiView.ActiveRow::from).toList();
        var completed = finalPlans.getCompletedPlans(userId, (page - 1) * LIST_PAGE_SIZE, LIST_PAGE_SIZE)
                .stream().map(TravelPlanApiView.CompletedRow::from).toList();
        return ok(new TravelPlanApiView.Listing(active, completed, new TravelPlanApiView.CompletedPage(page, LIST_PAGE_SIZE, total, pages)));
    }

    @PostMapping
    ResponseEntity<Created> create(HttpServletRequest request, @RequestBody String body,
                                   @AuthenticationPrincipal CustomUserDetails member) {
        var form = input.read(request, body, TravelPlanApiInput.Create.class);
        var id = plans.createPlan(member.getId(), form.title(), date(form.startDate(), "startDate"),
                date(form.endDate(), "endDate"), form.displayName());
        return created(PLANS + "/" + id, new Created(id.toString()));
    }

    @GetMapping(PLAN)
    ResponseEntity<TravelPlanApiView.Detail> detail(@PathVariable String planId, @AuthenticationPrincipal CustomUserDetails member) {
        return ok(TravelPlanApiView.Detail.active(plans.getActivePlanDetail(member.getId(), id(planId, "planId"))));
    }

    @DeleteMapping(PLAN)
    ResponseEntity<Void> delete(@PathVariable String planId, @AuthenticationPrincipal CustomUserDetails member) {
        deletion.deletePlan(member.getId(), id(planId, "planId"));
        return empty();
    }

    @GetMapping(PLAN + "/final")
    ResponseEntity<TravelPlanApiView.Detail> completed(@PathVariable String planId, @AuthenticationPrincipal CustomUserDetails member) {
        var result = finalPlans.getCompletedPlanDetail(member.getId(), id(planId, "planId"));
        return ok(TravelPlanApiView.Detail.completed(result, member.getId()));
    }

    @DeleteMapping(PLAN + "/final")
    ResponseEntity<Void> hideCompleted(@PathVariable String planId, @AuthenticationPrincipal CustomUserDetails member) {
        finalDeletion.deleteForMe(member.getId(), id(planId, "planId"));
        return empty();
    }

    record Created(String id) {}
}
