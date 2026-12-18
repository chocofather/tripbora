package com.tripbora.controller.support.api;

import com.tripbora.dto.FaqCategoryForm;
import com.tripbora.dto.FaqCategoryTranslationForm;
import com.tripbora.dto.FaqForm;
import com.tripbora.dto.FaqTranslationForm;
import com.tripbora.dto.InquiryAnswerForm;
import com.tripbora.dto.NoticeForm;
import com.tripbora.dto.NoticeTranslationForm;
import com.tripbora.model.InquiryStatus;
import com.tripbora.security.CustomUserDetails;
import com.tripbora.service.faq.FaqCategoryService;
import com.tripbora.service.faq.FaqService;
import com.tripbora.service.inquiry.InquiryService;
import com.tripbora.service.notice.NoticeService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

import static com.tripbora.controller.support.api.SupportApiRequest.*;
import static com.tripbora.controller.support.api.SupportApiView.*;
import static com.tripbora.security.SupportApiSecurity.*;

/** 공지·FAQ·문의 관리의 검증, 정화, 저장은 기존 서비스 트랜잭션을 사용한다. */
@RestController
@PreAuthorize("hasRole('ADMIN')")
@RequiredArgsConstructor
public class AdminSupportApiController {
    private static final int PAGE_SIZE = 20;
    private final NoticeService notices;
    private final FaqService faqs;
    private final FaqCategoryService categories;
    private final InquiryService inquiries;
    private final SupportApiRequest input;

    @GetMapping(path = ADMIN_NOTICES, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<List<AdminNoticeItem>> notices() {
        return ok(notices.getAdminList().stream().map(AdminNoticeItem::from).toList());
    }

    @GetMapping(path = ADMIN_NOTICES + "/{noticeId}", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<NoticeForm> notice(@PathVariable String noticeId) {
        return ok(notices.getForm(id(noticeId, "noticeId")));
    }

    @PostMapping(ADMIN_NOTICES)
    public ResponseEntity<Created> createNotice(@RequestBody byte[] body, HttpServletRequest request,
                                                 @AuthenticationPrincipal CustomUserDetails admin) {
        var form = input.read(request, body, NoticeInput.class).toForm();
        return created(ADMIN_NOTICES, notices.create(form, admin.getId()));
    }

    @PutMapping(ADMIN_NOTICES + "/{noticeId}")
    public ResponseEntity<Void> updateNotice(@PathVariable String noticeId, @RequestBody byte[] body,
                                              HttpServletRequest request) {
        notices.update(id(noticeId, "noticeId"), input.read(request, body, NoticeInput.class).toForm());
        return noContent();
    }

    @DeleteMapping(ADMIN_NOTICES + "/{noticeId}")
    public ResponseEntity<Void> deleteNotice(@PathVariable String noticeId, HttpServletRequest request) {
        rejectWriteQuery(request);
        notices.delete(id(noticeId, "noticeId"));
        return noContent();
    }

    @GetMapping(path = ADMIN_FAQS, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<List<AdminFaqItem>> faqs() {
        return ok(faqs.getAdminList().stream().map(AdminFaqItem::from).toList());
    }

    @GetMapping(path = ADMIN_FAQS + "/{faqId}", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<AdminFaqForm> faq(@PathVariable String faqId) {
        return ok(AdminFaqForm.from(faqs.getForm(id(faqId, "faqId"))));
    }

    @PostMapping(ADMIN_FAQS)
    public ResponseEntity<Created> createFaq(@RequestBody byte[] body, HttpServletRequest request,
                                              @AuthenticationPrincipal CustomUserDetails admin) {
        var form = input.read(request, body, FaqInput.class).toForm();
        return created(ADMIN_FAQS, faqs.create(form, admin.getId()));
    }

    @PutMapping(ADMIN_FAQS + "/{faqId}")
    public ResponseEntity<Void> updateFaq(@PathVariable String faqId, @RequestBody byte[] body,
                                           HttpServletRequest request) {
        faqs.update(id(faqId, "faqId"), input.read(request, body, FaqInput.class).toForm());
        return noContent();
    }

    @DeleteMapping(ADMIN_FAQS + "/{faqId}")
    public ResponseEntity<Void> deleteFaq(@PathVariable String faqId, HttpServletRequest request) {
        rejectWriteQuery(request);
        faqs.delete(id(faqId, "faqId"));
        return noContent();
    }

    @GetMapping(path = ADMIN_FAQ_CATEGORIES, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<List<AdminFaqCategory>> categories() {
        return ok(categories.getAdminList().stream().map(AdminFaqCategory::from).toList());
    }

    @GetMapping(path = ADMIN_FAQ_CATEGORIES + "/{categoryId}", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<FaqCategoryForm> category(@PathVariable String categoryId) {
        return ok(categories.getForm(id(categoryId, "categoryId")));
    }

    @PostMapping(ADMIN_FAQ_CATEGORIES)
    public ResponseEntity<Created> createCategory(@RequestBody byte[] body, HttpServletRequest request) {
        return created(ADMIN_FAQ_CATEGORIES, categories.create(input.read(request, body, CategoryInput.class).toForm()));
    }

    @PutMapping(ADMIN_FAQ_CATEGORIES + "/{categoryId}")
    public ResponseEntity<Void> updateCategory(@PathVariable String categoryId, @RequestBody byte[] body,
                                                HttpServletRequest request) {
        categories.update(id(categoryId, "categoryId"), input.read(request, body, CategoryInput.class).toForm());
        return noContent();
    }

    @DeleteMapping(ADMIN_FAQ_CATEGORIES + "/{categoryId}")
    public ResponseEntity<Void> deleteCategory(@PathVariable String categoryId, HttpServletRequest request) {
        rejectWriteQuery(request);
        categories.delete(id(categoryId, "categoryId"));
        return noContent();
    }

    @GetMapping(path = ADMIN_INQUIRIES, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Page<AdminInquiryItem>> inquiries(@RequestParam MultiValueMap<String, String> query) {
        int page = requestedPage(query, "status");
        var status = status(query.getFirst("status"));
        var paging = paging(page, PAGE_SIZE, inquiries.countAdminInquiries(status));
        var rows = inquiries.getAdminInquiries(status, paging.offset(), PAGE_SIZE);
        return ok(new Page<>(rows.stream().map(AdminInquiryItem::from).toList(), paging));
    }

    @GetMapping(path = ADMIN_INQUIRIES + "/{inquiryId}", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<AdminInquiryDetail> inquiry(@PathVariable String inquiryId) {
        return ok(AdminInquiryDetail.from(inquiries.getAdminInquiry(id(inquiryId, "inquiryId"))));
    }

    @PutMapping(ADMIN_INQUIRIES + "/{inquiryId}/answer")
    public ResponseEntity<Void> answer(@PathVariable String inquiryId, @RequestBody byte[] body,
                                        HttpServletRequest request, @AuthenticationPrincipal CustomUserDetails admin) {
        inquiries.saveAnswer(id(inquiryId, "inquiryId"), input.read(request, body, InquiryAnswerForm.class),
                admin.getId());
        return noContent();
    }

    private static InquiryStatus status(String value) {
        if (value == null || "ALL".equals(value)) return null;
        return switch (value) {
            case "PENDING" -> InquiryStatus.PENDING;
            case "ANSWERED" -> InquiryStatus.ANSWERED;
            default -> throw badRequest("지원하지 않는 문의 상태 필터입니다.");
        };
    }

    private record NoticeInput(String title, String content, Boolean pinned, List<NoticeTranslationForm> translations) {
        NoticeForm toForm() {
            if (pinned == null) throw badRequest("공지 상단 고정 여부를 지정해 주세요.");
            var form = new NoticeForm();
            form.setTitle(title);
            form.setContent(content);
            form.setPinned(pinned);
            form.setTranslations(translations);
            return form;
        }
    }

    private record FaqInput(String categoryId, String question, String answer, String orderIndex,
                            Boolean visible, List<FaqTranslationForm> translations) {
        FaqForm toForm() {
            if (visible == null) throw badRequest("FAQ 공개 여부를 지정해 주세요.");
            var form = new FaqForm();
            form.setCategoryId(categoryId == null ? null : id(categoryId, "categoryId"));
            form.setQuestion(question);
            form.setAnswer(answer);
            form.setOrderIndex(orderIndex == null ? null : id(orderIndex, "orderIndex"));
            form.setVisible(visible);
            form.setTranslations(translations);
            return form;
        }
    }

    private record CategoryInput(String categoryName, List<FaqCategoryTranslationForm> translations) {
        FaqCategoryForm toForm() {
            var form = new FaqCategoryForm();
            form.setCategoryName(categoryName);
            form.setTranslations(translations);
            return form;
        }
    }
}
