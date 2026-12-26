package com.tripbora.controller.diary;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;

import java.util.regex.Pattern;

/**
 * PIN 을 풀고 나서 돌아갈 자리.
 *
 * <p>주소로 실어 나르지 않고 세션에 한 번만 담는다. 게다가 /diaries/{번호} 로 시작하는 내부 경로만
 * 담고 꺼낼 때도 다시 확인하므로 바깥 주소로 튈 길이 없다.
 */
final class DiaryPinReturnTarget {

    /** 돌아갈 자리를 담아 두는 자리. 책장이 한 번 읽고 지운다. 로그인 중인 세션에 남아 있을 수 있어 이름을 바꾸지 않는다. */
    static final String SESSION_KEY = "diaryPinPendingTarget";
    /** 담을 수 있는 주소. 내부의 그 다이어리 경로 하나뿐이다. */
    private static final Pattern INTERNAL_TARGET =
            Pattern.compile("^/diaries/\\d+(/[A-Za-z0-9/_-]*)?(\\?[A-Za-z0-9=&_%.\\-]*)?$");

    private DiaryPinReturnTarget() {
    }

    /** 지금 열려던 주소를 담는다. 내부 다이어리 경로가 아니면 세션도 만들지 않는다. */
    static void remember(HttpServletRequest request) {
        String query = request.getQueryString();
        String uri = query == null || query.isBlank()
                ? request.getRequestURI()
                : request.getRequestURI() + "?" + query;
        if (INTERNAL_TARGET.matcher(uri).matches()) {
            request.getSession(true).setAttribute(SESSION_KEY, uri);
        }
    }

    /** 담아 둔 자리를 한 번만 꺼낸다. (읽고 나면 세션에서 지운다) */
    static String take(HttpSession session) {
        if (session == null) {
            return null;
        }
        Object target = session.getAttribute(SESSION_KEY);
        session.removeAttribute(SESSION_KEY);
        return target instanceof String value && INTERNAL_TARGET.matcher(value).matches()
                ? value : null;
    }
}
