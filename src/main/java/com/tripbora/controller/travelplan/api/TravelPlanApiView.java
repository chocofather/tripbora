package com.tripbora.controller.travelplan.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.tripbora.dto.TravelPlanDetailDto;
import com.tripbora.dto.TravelPlanFinalDetailDto;
import com.tripbora.dto.TravelPlanFinalListItemDto;
import com.tripbora.dto.TravelPlanListItemDto;
import com.tripbora.dto.TravelPlanMemberDto;
import com.tripbora.dto.TravelPlanMembersDto;
import com.tripbora.dto.TravelPlanPastMemberDto;
import com.tripbora.model.TravelPlan;
import com.tripbora.model.TravelPlanDay;
import com.tripbora.model.TravelPlanItem;
import com.tripbora.model.TravelPlanItemAlternative;
import com.tripbora.model.TravelPlanItemDetails;
import com.tripbora.model.TravelPlanItemType;
import com.tripbora.model.TravelPlanRole;
import com.tripbora.model.TravelPlanStatus;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;

/** 화면에 필요한 방 내부 정보만 투영한다. 회원과 최종본의 계정 식별자는 응답에서 제외한다. */
final class TravelPlanApiView {
    private TravelPlanApiView() {}

    record Listing(List<ActiveRow> active, List<CompletedRow> completed, CompletedPage completedPage) {}
    record CompletedPage(int page, int pageSize, int totalItems, int totalPages) {}

    record ActiveRow(String id, String title, LocalDate startDate, LocalDate endDate, String representativeImageUrl,
                     TravelPlanRole role, int memberCount, int dayCount, Instant lastActivityAt) {
        static ActiveRow from(TravelPlanListItemDto row) {
            return new ActiveRow(TravelPlanApiView.id(row.getTravelPlanId()), row.getTitle(), row.getStartDate(), row.getEndDate(),
                    row.getRepresentativeImageUrl(), row.getRole(), row.getMemberCount(), row.getDayCount(), instant(row.getLastActivityAt()));
        }
    }

    record CompletedRow(String id, String title, LocalDate startDate, LocalDate endDate, String representativeImageUrl,
                        TravelPlanRole role, int memberCount, Instant finalizedAt) {
        static CompletedRow from(TravelPlanFinalListItemDto row) {
            return new CompletedRow(TravelPlanApiView.id(row.getTravelPlanId()), row.getTitle(), row.getStartDate(), row.getEndDate(),
                    row.getRepresentativeImageUrl(), row.getRole(), row.getMemberCount(), instant(row.getFinalizedAt()));
        }
    }

    record Plan(String id, String title, LocalDate startDate, LocalDate endDate, String representativeImageUrl,
                TravelPlanStatus status, Instant finalizedAt) {
        static Plan from(TravelPlan plan) {
            return new Plan(TravelPlanApiView.id(plan.getId()), plan.getTitle(), plan.getStartDate(), plan.getEndDate(),
                    plan.getRepresentativeImageUrl(), plan.getStatus(), instant(plan.getFinalizedAt()));
        }
    }

    record Detail(Plan plan, List<Day> days, Members membership) {
        static Detail active(TravelPlanDetailDto detail) {
            return new Detail(Plan.from(detail.getPlan()), schedule(detail), Members.active(detail.getCurrentMember().getRole(),
                    detail.getMembers(), detail.getPastMembers(), detail.getMemberLimit()));
        }

        static Detail completed(TravelPlanFinalDetailDto snapshot, Long userId) {
            var planner = snapshot.toPlannerDetail();
            var members = snapshot.getMembers().stream().map(member -> new Member(id(member.getId()), member.getDisplayName(),
                    member.getRole(), userId.equals(member.getUserId()))).toList();
            var role = members.stream().filter(Member::currentUser).map(Member::role).findFirst().orElse(null);
            return new Detail(Plan.from(planner.getPlan()), schedule(planner),
                    new Members(role, members, List.of(), members.size(), planner.getMemberLimit()));
        }

        private static List<Day> schedule(TravelPlanDetailDto detail) {
            return detail.getDays().stream().map(day -> Day.from(day, detail.getItemsByDayId().getOrDefault(day.getId(), List.of()),
                    detail.getAlternativesByItemId())).toList();
        }
    }

    record DayDetail(Plan plan, TravelPlanRole viewerRole, Day day) {}

    record Members(TravelPlanRole viewerRole, List<Member> members, List<PastMember> pastMembers,
                   int memberCount, int memberLimit) {
        static Members from(TravelPlanMembersDto result) {
            return active(result.getCurrentMember().getRole(), result.getMembers(), result.getPastMembers(), result.getMemberLimit());
        }

        private static Members active(TravelPlanRole role, List<TravelPlanMemberDto> current,
                                      List<TravelPlanPastMemberDto> past, int limit) {
            var members = current.stream().map(row -> new Member(id(row.getMemberId()), row.getDisplayName(), row.getRole(),
                    row.isCurrentUser())).toList();
            var pastMembers = role == TravelPlanRole.OWNER ? past.stream().map(row -> new PastMember(id(row.getMemberId()),
                    row.getDisplayName(), row.isRejoinAllowed())).toList() : List.<PastMember>of();
            return new Members(role, members, pastMembers, members.size(), limit);
        }
    }

    record Member(String id, String displayName, TravelPlanRole role, boolean currentUser) {}
    record PastMember(String id, String displayName, boolean rejoinAllowed) {}

    record Day(String id, Integer dayNumber, LocalDate date, String title,
               @JsonInclude(JsonInclude.Include.NON_NULL) Integer titleVersion, List<Item> items) {
        static Day from(TravelPlanDay day, List<TravelPlanItem> items, Map<Long, List<TravelPlanItemAlternative>> alternatives) {
            return new Day(TravelPlanApiView.id(day.getId()), day.getDayNumber(), day.getPlanDate(), day.getTitle(), day.getTitleVersion(),
                    items.stream().map(item -> Item.from(item, alternatives.getOrDefault(item.getId(), List.of()))).toList());
        }
    }

    record Item(String id, String content, TravelPlanItemType itemType, LocalTime startTime, TravelPlanItemDetails details,
                Integer displayOrder, String createdByMemberId,
                @JsonInclude(JsonInclude.Include.NON_NULL) Integer version, List<Alternative> alternatives) {
        static Item from(TravelPlanItem item, List<TravelPlanItemAlternative> alternatives) {
            return new Item(TravelPlanApiView.id(item.getId()), item.getContent(), item.getItemType(), item.getStartTime(), item.getDetails(),
                    item.getDisplayOrder(), TravelPlanApiView.id(item.getCreatedByMemberId()), item.getVersion(),
                    alternatives.stream().map(Alternative::from).toList());
        }
    }

    record Alternative(String id, Integer alternativeOrder, String conditionLabel, String content, String createdByMemberId,
                       @JsonInclude(JsonInclude.Include.NON_NULL) Integer version) {
        static Alternative from(TravelPlanItemAlternative row) {
            return new Alternative(TravelPlanApiView.id(row.getId()), row.getAlternativeOrder(), row.getConditionLabel(), row.getContent(),
                    TravelPlanApiView.id(row.getCreatedByMemberId()), row.getVersion());
        }
    }

    static String id(Long value) { return value == null ? null : value.toString(); }
    private static Instant instant(Timestamp value) { return value == null ? null : value.toInstant(); }
}
