package com.tripbora.controller.travelplan.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tripbora.dto.TravelPlanInvitePreviewDto;
import com.tripbora.model.TravelPlanRole;
import com.tripbora.security.CustomUserDetails;
import com.tripbora.service.travelplan.TravelPlanInvitationService;
import com.tripbora.service.travelplan.TravelPlanMemberService;
import com.tripbora.service.travelplan.TravelPlanService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;

import static com.tripbora.controller.travelplan.api.TravelPlanApiInput.id;
import static com.tripbora.controller.travelplan.api.TravelPlanApiResponse.empty;
import static com.tripbora.controller.travelplan.api.TravelPlanApiResponse.ok;
import static com.tripbora.security.TravelPlanApiSecurity.*;

/** 방장, 참여자 및 초대 링크의 접근·상태 전이는 기존 서비스가 처리한다. */
@RestController
@RequestMapping(path = PLANS, produces = MediaType.APPLICATION_JSON_VALUE)
public class TravelPlanPeopleApiController {
    private final TravelPlanService plans;
    private final TravelPlanMemberService members;
    private final TravelPlanInvitationService invitations;
    private final TravelPlanApiInput input;

    public TravelPlanPeopleApiController(TravelPlanService plans, TravelPlanMemberService members,
                                        TravelPlanInvitationService invitations, ObjectMapper json) {
        this.plans = plans;
        this.members = members;
        this.invitations = invitations;
        this.input = new TravelPlanApiInput(json);
    }

    @GetMapping(PLAN + "/members")
    ResponseEntity<TravelPlanApiView.Members> members(@PathVariable String planId, @AuthenticationPrincipal CustomUserDetails actor) {
        var result = plans.getActivePlanMembers(actor.getId(), id(planId, "planId"));
        return ok(TravelPlanApiView.Members.from(result));
    }

    @DeleteMapping(PLAN + "/members/me")
    ResponseEntity<Void> leave(@PathVariable String planId, @AuthenticationPrincipal CustomUserDetails actor) {
        members.leave(actor.getId(), id(planId, "planId"));
        return empty();
    }

    @DeleteMapping(MEMBER)
    ResponseEntity<Void> remove(@PathVariable String planId, @PathVariable String memberId,
                                @AuthenticationPrincipal CustomUserDetails actor) {
        members.removeMember(actor.getId(), id(planId, "planId"), id(memberId, "memberId"));
        return empty();
    }

    @PostMapping(MEMBER + "/allow-rejoin")
    ResponseEntity<Void> allowRejoin(@PathVariable String planId, @PathVariable String memberId,
                                     @AuthenticationPrincipal CustomUserDetails actor) {
        members.allowRejoin(actor.getId(), id(planId, "planId"), id(memberId, "memberId"));
        return empty();
    }

    @PostMapping(MEMBER + "/transfer-owner")
    ResponseEntity<Void> transfer(@PathVariable String planId, @PathVariable String memberId,
                                   @AuthenticationPrincipal CustomUserDetails actor) {
        members.transferOwnership(actor.getId(), id(planId, "planId"), id(memberId, "memberId"));
        return empty();
    }

    @GetMapping(INVITATION)
    ResponseEntity<Invitation> invitation(@PathVariable String planId, @AuthenticationPrincipal CustomUserDetails actor) {
        long plan = id(planId, "planId");
        Long user = actor.getId();
        if (plans.getActivePlanMembers(user, plan).getCurrentMember().getRole() != TravelPlanRole.OWNER) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        return ok(new Invitation(invitations.hasActiveInvitation(user, plan),
                invitations.findActiveInviteToken(user, plan).map(Invitation::linkTo).orElse(null)));
    }

    @PostMapping(INVITATION)
    ResponseEntity<Invitation> create(@PathVariable String planId, @AuthenticationPrincipal CustomUserDetails actor) {
        return ok(Invitation.from(invitations.createInvitation(actor.getId(), id(planId, "planId"))));
    }

    @PostMapping(INVITATION + "/regenerate")
    ResponseEntity<Invitation> regenerate(@PathVariable String planId, @AuthenticationPrincipal CustomUserDetails actor) {
        return ok(Invitation.from(invitations.regenerateInvitation(actor.getId(), id(planId, "planId"))));
    }

    @DeleteMapping(INVITATION)
    ResponseEntity<Void> disable(@PathVariable String planId, @AuthenticationPrincipal CustomUserDetails actor) {
        invitations.disableInvitation(actor.getId(), id(planId, "planId"));
        return empty();
    }

    @GetMapping(INVITE)
    ResponseEntity<Preview> preview(@PathVariable String token, @AuthenticationPrincipal CustomUserDetails actor) {
        var result = invitations.resolvePreview(actor == null ? null : actor.getId(), token)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        return ok(Preview.from(result));
    }

    @PostMapping(INVITE + "/join")
    ResponseEntity<TravelPlanApiController.Created> join(@PathVariable String token, HttpServletRequest request,
                                                         @RequestBody String body, @AuthenticationPrincipal CustomUserDetails actor) {
        var form = input.read(request, body, TravelPlanApiInput.Join.class);
        var plan = invitations.join(actor.getId(), token, form.displayName());
        return ok(new TravelPlanApiController.Created(plan.toString()));
    }

    record Invitation(boolean active, String link) {
        static Invitation from(String token) { return new Invitation(true, linkTo(token)); }
        static String linkTo(String token) { return "/travel-plans/invitations/" + token; }
    }

    record Preview(String planId, String title, LocalDate startDate, LocalDate endDate, String representativeImageUrl,
                   int memberCount, int memberLimit, String ownerDisplayName, boolean alreadyMember,
                   boolean joinBlocked, boolean rejoinAvailable, String rejoinDisplayName, boolean full, int dayCount) {
        static Preview from(TravelPlanInvitePreviewDto preview) {
            return new Preview(preview.getTravelPlanId().toString(), preview.getTitle(), preview.getStartDate(),
                    preview.getEndDate(), preview.getRepresentativeImageUrl(), preview.getMemberCount(), preview.getMemberLimit(),
                    preview.getOwnerDisplayName(), preview.isAlreadyMember(), preview.isJoinBlocked(),
                    preview.isRejoinAvailable(), preview.getRejoinDisplayName(), preview.isFull(), preview.getDayCount());
        }
    }
}
