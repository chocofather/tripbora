package com.tripbora.config;

import com.tripbora.security.CourseMemberApiSecurity;
import com.tripbora.security.AdminCourseApiSecurity;
import com.tripbora.security.DestinationCatalogApiSecurity;
import com.tripbora.security.TravelInfoApiSecurity;
import com.tripbora.security.CommunityApiSecurity;
import com.tripbora.security.DiaryApiSecurity;
import com.tripbora.security.AccountApiSecurity;
import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.servlet.ModelAndView;

import java.io.IOException;

/** Multipart 파싱은 컨트롤러 진입 전에 실패할 수 있으므로 전역에서 413 안내를 반환한다. */
@ControllerAdvice
public class MultipartLimitExceptionAdvice {

    private static final Logger log = LoggerFactory.getLogger(MultipartLimitExceptionAdvice.class);

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ModelAndView handleMaxUploadSizeExceeded(MaxUploadSizeExceededException exception,
                                                    HttpServletRequest request, HttpServletResponse response)
            throws IOException {
        Object originalPath = request.getAttribute(RequestDispatcher.ERROR_REQUEST_URI);
        log.warn("Multipart request rejected: path={}, contentLength={}, cause={}",
                originalPath instanceof String path ? path : request.getRequestURI(),
                request.getContentLengthLong(),
                exception.getMostSpecificCause().getClass().getSimpleName());
        if (CourseMemberApiSecurity.WRITE_ROUTES.matches(request) || AdminCourseApiSecurity.MULTIPART_ROUTES.matches(request)
                || DestinationCatalogApiSecurity.ADMIN_ROUTES.matches(request)
                || TravelInfoApiSecurity.ADMIN_ROUTES.matches(request)
                || CommunityApiSecurity.MULTIPART.matches(request) || DiaryApiSecurity.ROUTES.matches(request)
                || AccountApiSecurity.PROFILE_UPDATE.matches(request)) {
            CourseMemberApiSecurity.respond(response, CourseMemberApiSecurity.Rejection.PAYLOAD_TOO_LARGE);
            return new ModelAndView();
        }
        ModelAndView view = new ModelAndView("error/413");
        view.setStatus(HttpStatus.PAYLOAD_TOO_LARGE);
        return view;
    }

    @ExceptionHandler(MultipartException.class)
    public ModelAndView handleMalformedCourseMultipart(MultipartException exception, HttpServletRequest request,
                                                       HttpServletResponse response) throws IOException {
        if (!CourseMemberApiSecurity.WRITE_ROUTES.matches(request) && !AdminCourseApiSecurity.MULTIPART_ROUTES.matches(request)
                && !DestinationCatalogApiSecurity.ADMIN_ROUTES.matches(request)
                && !TravelInfoApiSecurity.ADMIN_ROUTES.matches(request)
                && !CommunityApiSecurity.MULTIPART.matches(request)
                && !DiaryApiSecurity.ROUTES.matches(request)
                && !AccountApiSecurity.PROFILE_UPDATE.matches(request)) throw exception;
        CourseMemberApiSecurity.respond(response, CourseMemberApiSecurity.Rejection.INVALID_INPUT);
        return new ModelAndView();
    }
}
