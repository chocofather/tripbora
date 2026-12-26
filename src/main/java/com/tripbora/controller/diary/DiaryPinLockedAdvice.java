package com.tripbora.controller.diary;

import com.tripbora.service.diary.DiaryPinLockedException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;

/**
 * 잠긴 다이어리를 주소창으로 열었을 때의 안내.
 *
 * <p>주소를 직접 치면 403 오류 화면만 뜨는 것이 아니라 책장으로 보낸 뒤 PIN 입력을 띄운다.
 * 풀고 나면 원래 열려던 자리({@link DiaryPinReturnTarget})로 이어서 간다.
 *
 * <p>바꾸는 것은 화면 이동(HTML GET)뿐이다. POST 나 fetch 요청은 예전 그대로 403 이 나간다 —
 * 잠금을 막는 힘은 그대로 두고 사람이 보는 길만 부드럽게 한다.
 *
 * <p>PIN 예외는 {@code ResponseStatusException} 이기도 해서 다른 advice 의 일반 처리보다 먼저 와야 한다.
 * JSON 으로 응답하는 일기 API 의 advice 만 이보다 앞선다.
 */
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
@ControllerAdvice
public class DiaryPinLockedAdvice {

    /**
     * @return 책장으로 보내는 redirect. 어느 다이어리를 풀어야 하는지만 주소에 남긴다.
     *         (그 번호는 이미 사용자 본인의 것이라 감출 값이 아니다)
     */
    @ExceptionHandler(DiaryPinLockedException.class)
    public String locked(DiaryPinLockedException exception,
                         HttpServletRequest request) throws DiaryPinLockedException {
        if (!isHtmlNavigation(request)) {
            // POST/AJAX 는 기존 정책 그대로 403 이다.
            throw exception;
        }

        DiaryPinReturnTarget.remember(request);
        return "redirect:/diaries?locked=" + exception.getDiaryId();
    }

    /** 사람이 화면을 여는 요청인지. (fetch 로 부르는 요청과 가른다) */
    private boolean isHtmlNavigation(HttpServletRequest request) {
        if (!HttpMethod.GET.matches(request.getMethod())) {
            return false;
        }
        if (request.getHeader("X-Requested-With") != null) {
            return false;
        }
        String accept = request.getHeader(HttpHeaders.ACCEPT);
        return accept != null && accept.contains(MediaType.TEXT_HTML_VALUE);
    }
}
