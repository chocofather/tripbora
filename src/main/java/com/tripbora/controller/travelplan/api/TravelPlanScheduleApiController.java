package com.tripbora.controller.travelplan.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tripbora.security.CustomUserDetails;
import com.tripbora.service.travelplan.TravelPlanService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

import static com.tripbora.controller.travelplan.api.TravelPlanApiInput.id;
import static com.tripbora.controller.travelplan.api.TravelPlanApiResponse.empty;
import static com.tripbora.controller.travelplan.api.TravelPlanApiResponse.ok;
import static com.tripbora.security.TravelPlanApiSecurity.*;

/** 일정 변경은 기존 낙관적 잠금, 대안 처리와 커밋 후 알림 경계를 공유한다. */
@RestController
@RequestMapping(path = PLANS, produces = MediaType.APPLICATION_JSON_VALUE)
public class TravelPlanScheduleApiController {
    private final TravelPlanService plans;
    private final TravelPlanApiInput input;

    public TravelPlanScheduleApiController(TravelPlanService plans, ObjectMapper json) {
        this.plans = plans;
        this.input = new TravelPlanApiInput(json);
    }

    @GetMapping(DAY)
    ResponseEntity<TravelPlanApiView.DayDetail> day(@PathVariable String planId, @PathVariable String dayId,
                                                   @AuthenticationPrincipal CustomUserDetails member) {
        long id = id(dayId, "dayId");
        var detail = plans.getActivePlanDetail(member.getId(), id(planId, "planId"));
        var day = detail.getDays().stream().filter(candidate -> candidate.getId().equals(id)).findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "여행계획을 찾을 수 없습니다."));
        return ok(new TravelPlanApiView.DayDetail(TravelPlanApiView.Plan.from(detail.getPlan()), detail.getCurrentMember().getRole(),
                TravelPlanApiView.Day.from(day, detail.getItemsByDayId().getOrDefault(id, List.of()), detail.getAlternativesByItemId())));
    }

    @PutMapping(DAY + "/title")
    ResponseEntity<DayTitle> title(@PathVariable String planId, @PathVariable String dayId, HttpServletRequest request,
                                   @RequestBody String body, @AuthenticationPrincipal CustomUserDetails member) {
        var form = input.read(request, body, TravelPlanApiInput.DayTitle.class);
        var saved = plans.updateDayTitle(member.getId(), id(planId, "planId"), id(dayId, "dayId"), form.title(), form.titleVersion());
        return ok(new DayTitle(saved.getTitle(), saved.getTitleVersion()));
    }

    @PostMapping(DAY + "/items")
    ResponseEntity<ItemCreated> add(@PathVariable String planId, @PathVariable String dayId, HttpServletRequest request,
                                    @RequestBody String body, @AuthenticationPrincipal CustomUserDetails member) {
        var form = input.read(request, body, TravelPlanApiInput.AddItem.class);
        long plan = id(planId, "planId");
        long day = id(dayId, "dayId");
        Long user = member.getId();
        if (form.emptyCard()) {
            Long before = form.beforeItemId() == null ? null : id(form.beforeItemId(), "beforeItemId");
            return ok(new ItemCreated(plans.addEmptyTypedItem(user, plan, day, form.itemType(), before).toString()));
        }
        if (form.beforeItemId() != null) throw TravelPlanApiInput.invalid("beforeItemId", "빈 일정 카드에만 삽입 위치를 지정할 수 있습니다.");
        if (form.details() == null && form.itemType() == null && form.startTime() == null) {
            plans.addItem(user, plan, day, form.content());
        } else {
            plans.addTypedItem(user, plan, day, form.content(), form.itemType(), form.startTime(), form.details());
        }
        return empty();
    }

    @PutMapping(ITEM)
    ResponseEntity<Void> replace(@PathVariable String planId, @PathVariable String dayId, @PathVariable String itemId,
                                  HttpServletRequest request, @RequestBody String body,
                                  @AuthenticationPrincipal CustomUserDetails member) {
        var form = input.read(request, body, TravelPlanApiInput.UpdateItem.class);
        long plan = id(planId, "planId");
        long day = id(dayId, "dayId");
        long item = id(itemId, "itemId");
        Long user = member.getId();
        if (form.details() != null) {
            plans.updateTypedItem(user, plan, day, item, form.content(), form.version(), form.itemType(), form.startTime(), form.details());
        } else if (form.itemType() == null && form.startTime() == null) {
            plans.updateItem(user, plan, day, item, form.content(), form.version());
        } else {
            plans.updateTypedItem(user, plan, day, item, form.content(), form.version(), form.itemType(), form.startTime());
        }
        return empty();
    }

    @DeleteMapping(ITEM)
    ResponseEntity<Void> delete(@PathVariable String planId, @PathVariable String dayId, @PathVariable String itemId,
                                 @AuthenticationPrincipal CustomUserDetails member) {
        plans.deleteItem(member.getId(), id(planId, "planId"), id(dayId, "dayId"), id(itemId, "itemId"));
        return empty();
    }

    @DeleteMapping(ITEM + "/group")
    ResponseEntity<Void> deleteGroup(@PathVariable String planId, @PathVariable String dayId, @PathVariable String itemId,
                                      @AuthenticationPrincipal CustomUserDetails member) {
        plans.deleteItemGroup(member.getId(), id(planId, "planId"), id(dayId, "dayId"), id(itemId, "itemId"));
        return empty();
    }

    @PostMapping(ITEM + "/alternatives")
    ResponseEntity<Void> addAlternative(@PathVariable String planId, @PathVariable String dayId, @PathVariable String itemId,
                                         HttpServletRequest request, @RequestBody String body,
                                         @AuthenticationPrincipal CustomUserDetails member) {
        var form = input.read(request, body, TravelPlanApiInput.AddAlternative.class);
        plans.addAlternative(member.getId(), id(planId, "planId"), id(dayId, "dayId"), id(itemId, "itemId"),
                form.conditionLabel(), form.content());
        return empty();
    }

    @PutMapping(ALTERNATIVE)
    ResponseEntity<Void> updateAlternative(@PathVariable String planId, @PathVariable String dayId,
                                            @PathVariable String itemId, @PathVariable String alternativeId,
                                            HttpServletRequest request, @RequestBody String body,
                                            @AuthenticationPrincipal CustomUserDetails member) {
        var form = input.read(request, body, TravelPlanApiInput.UpdateAlternative.class);
        plans.updateAlternative(member.getId(), id(planId, "planId"), id(dayId, "dayId"), id(itemId, "itemId"),
                id(alternativeId, "alternativeId"), form.conditionLabel(), form.content(), form.version());
        return empty();
    }

    @DeleteMapping(ALTERNATIVE)
    ResponseEntity<Void> deleteAlternative(@PathVariable String planId, @PathVariable String dayId,
                                            @PathVariable String itemId, @PathVariable String alternativeId,
                                            @AuthenticationPrincipal CustomUserDetails member) {
        plans.deleteAlternative(member.getId(), id(planId, "planId"), id(dayId, "dayId"), id(itemId, "itemId"),
                id(alternativeId, "alternativeId"));
        return empty();
    }

    @PostMapping(ITEM + "/move-up")
    ResponseEntity<Void> moveUp(@PathVariable String planId, @PathVariable String dayId, @PathVariable String itemId,
                                 HttpServletRequest request, @RequestBody String body,
                                 @AuthenticationPrincipal CustomUserDetails member) {
        var form = input.read(request, body, TravelPlanApiInput.Version.class);
        plans.moveItemUp(member.getId(), id(planId, "planId"), id(dayId, "dayId"), id(itemId, "itemId"), form.version());
        return empty();
    }

    @PostMapping(ITEM + "/move-down")
    ResponseEntity<Void> moveDown(@PathVariable String planId, @PathVariable String dayId, @PathVariable String itemId,
                                   HttpServletRequest request, @RequestBody String body,
                                   @AuthenticationPrincipal CustomUserDetails member) {
        var form = input.read(request, body, TravelPlanApiInput.Version.class);
        plans.moveItemDown(member.getId(), id(planId, "planId"), id(dayId, "dayId"), id(itemId, "itemId"), form.version());
        return empty();
    }

    @PostMapping(ITEM + "/move")
    ResponseEntity<Void> move(@PathVariable String planId, @PathVariable String dayId, @PathVariable String itemId,
                               HttpServletRequest request, @RequestBody String body,
                               @AuthenticationPrincipal CustomUserDetails member) {
        var form = input.read(request, body, TravelPlanApiInput.Move.class);
        plans.moveItemToDay(member.getId(), id(planId, "planId"), id(dayId, "dayId"), id(itemId, "itemId"),
                id(form.targetDayId(), "targetDayId"), form.version());
        return empty();
    }

    record DayTitle(String title, Integer titleVersion) {}
    record ItemCreated(String itemId) {}
}
