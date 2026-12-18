package com.tripbora.controller.support.api;

import com.tripbora.dto.InquiryForm;
import com.tripbora.security.CustomUserDetails;
import com.tripbora.service.inquiry.InquiryService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import static com.tripbora.controller.support.api.SupportApiRequest.*;
import static com.tripbora.controller.support.api.SupportApiView.*;
import static com.tripbora.security.SupportApiSecurity.INQUIRIES;

/** 문의 작성자와 편집 가능 상태는 기존 회원 문의 서비스가 확인한다. */
@RestController
@RequestMapping(INQUIRIES)
@RequiredArgsConstructor
public class MemberInquiryApiController {
    private static final int PAGE_SIZE = 10;
    private final InquiryService inquiries;
    private final SupportApiRequest input;

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Page<InquiryItem>> list(@RequestParam MultiValueMap<String, String> query,
                                                   @AuthenticationPrincipal CustomUserDetails member) {
        int page = requestedPage(query);
        var paging = paging(page, PAGE_SIZE, inquiries.countMyInquiries(member.getId()));
        var items = inquiries.getMyInquiries(member.getId(), paging.offset(), PAGE_SIZE)
                .stream().map(InquiryItem::from).toList();
        return ok(new Page<>(items, paging));
    }

    @GetMapping(path = "/{inquiryId}", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<InquiryDetail> detail(@PathVariable String inquiryId,
                                                 @AuthenticationPrincipal CustomUserDetails member) {
        return ok(InquiryDetail.from(inquiries.getMyInquiry(id(inquiryId, "inquiryId"), member.getId())));
    }

    @GetMapping(path = "/{inquiryId}/edit", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<InquiryForm> edit(@PathVariable String inquiryId,
                                             @AuthenticationPrincipal CustomUserDetails member) {
        return ok(inquiries.getEditableMyInquiry(id(inquiryId, "inquiryId"), member.getId()));
    }

    @PostMapping
    public ResponseEntity<Created> create(@RequestBody byte[] body, HttpServletRequest request,
                                           @AuthenticationPrincipal CustomUserDetails member) {
        return created(INQUIRIES, inquiries.create(input.read(request, body, InquiryForm.class), member.getId()));
    }

    @PutMapping("/{inquiryId}")
    public ResponseEntity<Void> update(@PathVariable String inquiryId, @RequestBody byte[] body,
                                       HttpServletRequest request, @AuthenticationPrincipal CustomUserDetails member) {
        inquiries.updatePendingMyInquiry(id(inquiryId, "inquiryId"), input.read(request, body, InquiryForm.class),
                member.getId());
        return noContent();
    }

    @DeleteMapping("/{inquiryId}")
    public ResponseEntity<Void> delete(@PathVariable String inquiryId, HttpServletRequest request,
                                       @AuthenticationPrincipal CustomUserDetails member) {
        rejectWriteQuery(request);
        inquiries.deletePendingMyInquiry(id(inquiryId, "inquiryId"), member.getId());
        return noContent();
    }
}
