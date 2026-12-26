package com.tripbora.controller.travelplan;

import com.tripbora.service.travelplan.TravelPlanValidationException;
import jakarta.servlet.http.HttpSession;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

/** 기존 폼과 JSON API가 같은 세션에서 생성 결과를 공유한다. */
public final class CoursePlanSubmission {
    private static final String ATTRIBUTE = "com.tripbora.controller.travelplan.TravelPlanController.courseSubmissions";
    private static final int TOKEN_LIMIT = 20;

    private CoursePlanSubmission() {}

    public static String issue(HttpSession session, Long userId, Long courseId) {
        synchronized (session) {
            Map<String, Submission> submissions = submissions(session);
            if (submissions.size() >= TOKEN_LIMIT) {
                submissions.remove(submissions.keySet().iterator().next());
            }
            String token = UUID.randomUUID().toString();
            submissions.put(token, new Submission(userId, courseId, null));
            return token;
        }
    }

    /** 검증 또는 저장이 실패하면 토큰에 생성 결과를 기록하지 않는다. */
    public static Long create(HttpSession session, Long userId, Long courseId, String token, Supplier<Long> createPlan) {
        if (session == null) {
            throw expired();
        }
        synchronized (session) {
            Map<String, Submission> submissions = submissions(session);
            Submission submission = submissions.get(token);
            if (submission == null || !userId.equals(submission.userId()) || !courseId.equals(submission.courseId())) {
                throw expired();
            }
            if (submission.planId() != null) {
                return submission.planId();
            }
            Long planId = createPlan.get();
            submissions.put(token, new Submission(userId, courseId, planId));
            return planId;
        }
    }

    private static TravelPlanValidationException expired() {
        return new TravelPlanValidationException("sourceCourseId", "코스 가져오기 화면이 만료되었습니다. 코스에서 다시 시작해 주세요.");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Submission> submissions(HttpSession session) {
        var submissions = (Map<String, Submission>) session.getAttribute(ATTRIBUTE);
        if (submissions == null) {
            submissions = new LinkedHashMap<>();
            session.setAttribute(ATTRIBUTE, submissions);
        }
        return submissions;
    }

    private record Submission(Long userId, Long courseId, Long planId) {}
}
