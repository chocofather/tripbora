package com.tripbora.controller.support.api;

import com.tripbora.service.faq.FaqService;
import com.tripbora.service.notice.NoticeService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Set;

import static com.tripbora.controller.support.api.SupportApiRequest.*;
import static com.tripbora.controller.support.api.SupportApiView.*;
import static com.tripbora.security.SupportApiSecurity.FAQS;
import static com.tripbora.security.SupportApiSecurity.NOTICES;

/** 기존 공지의 조회 집계·번역과 FAQ의 공개 필터를 사용한다. */
@RestController
@RequiredArgsConstructor
public class PublicSupportApiController {
    private static final int PAGE_SIZE = 10;
    private final NoticeService notices;
    private final FaqService faqs;

    @GetMapping(path = NOTICES, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Page<NoticeItem>> notices(@RequestParam MultiValueMap<String, String> query) {
        int page = requestedPage(query);
        var paging = paging(page, PAGE_SIZE, notices.countPublicList());
        var rows = notices.getPublicList(paging.offset(), PAGE_SIZE);
        var language = language();
        notices.localizePublicList(rows, language);
        return localized(new Page<>(rows.stream().map(NoticeItem::from).toList(), paging), language);
    }

    @GetMapping(path = NOTICES + "/{noticeId}", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<NoticeDetail> notice(@PathVariable String noticeId,
                                                @RequestParam MultiValueMap<String, String> query) {
        validateQuery(query, Set.of());
        var row = notices.getPublicDetail(id(noticeId, "noticeId"));
        var language = language();
        notices.localizePublicDetail(row, language);
        return localized(NoticeDetail.from(row), language);
    }

    @GetMapping(path = FAQS, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<FaqBrowse> faqs(@RequestParam MultiValueMap<String, String> query) {
        validateQuery(query, Set.of("category"));
        var language = language();
        var rows = faqs.getPublicList();
        faqs.localizePublicList(rows, language);
        var categories = faqs.getPublicCategoryFilters(rows, language);
        var selected = FaqService.selectPublicCategory(query.getFirst("category"), categories);
        var items = rows.stream().filter(row -> selected == null || selected.equals(row.getCategoryId()))
                .map(FaqItem::from).toList();
        return localized(new FaqBrowse(items, categories.stream().map(FaqFilter::from).toList(),
                selected == null ? null : selected.toString(), !rows.isEmpty()), language);
    }

}
