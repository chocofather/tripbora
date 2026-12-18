package com.tripbora.controller.support.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.tripbora.dto.FaqCategoryFilterDto;
import com.tripbora.dto.FaqCategoryListItemDto;
import com.tripbora.dto.FaqForm;
import com.tripbora.dto.FaqListItemDto;
import com.tripbora.dto.FaqTranslationForm;
import com.tripbora.dto.InquiryDetailDto;
import com.tripbora.dto.InquiryListItemDto;
import com.tripbora.dto.NoticeDetailDto;
import com.tripbora.dto.NoticeListItemDto;
import com.tripbora.model.InquiryStatus;
import com.tripbora.model.InquiryType;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;

/** 회원·관리자 화면에서 읽는 값을 REST의 공개 범위에 맞춰 반환한다. */
final class SupportApiView {
    private SupportApiView() {}

    record Page<T>(List<T> items, SupportApiRequest.Paging paging) {}

    record NoticeItem(String id, String title, boolean pinned, int views, Instant createdAt) {
        static NoticeItem from(NoticeListItemDto row) {
            return new NoticeItem(idText(row.getId()), row.getTitle(), row.isPinned(), row.getViews(),
                    instant(row.getCreatedAt()));
        }
    }

    record NoticeDetail(String id, String title, String content, int views, Instant createdAt) {
        static NoticeDetail from(NoticeDetailDto row) {
            return new NoticeDetail(idText(row.getId()), row.getTitle(), row.getContent(), row.getViews(),
                    instant(row.getCreatedAt()));
        }
    }

    record AdminNoticeItem(String id, String title, boolean pinned, int views, Instant createdAt, Instant updatedAt) {
        static AdminNoticeItem from(NoticeListItemDto row) {
            return new AdminNoticeItem(idText(row.getId()), row.getTitle(), row.isPinned(), row.getViews(),
                    instant(row.getCreatedAt()), instant(row.getUpdatedAt()));
        }
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    record FaqItem(String id, String question, String answer, String categoryId, String categoryName,
                   String categoryBadge) {
        static FaqItem from(FaqListItemDto row) {
            return new FaqItem(idText(row.getId()), row.getQuestion(), row.getAnswer(), idText(row.getCategoryId()),
                    row.getCategoryName(), row.getCategoryBadge());
        }
    }

    record FaqFilter(String id, String name) {
        static FaqFilter from(FaqCategoryFilterDto row) {
            return new FaqFilter(idText(row.id()), row.name());
        }
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    record FaqBrowse(List<FaqItem> items, List<FaqFilter> categories, String selectedCategoryId, boolean hasPublicFaqs) {}

    @JsonInclude(JsonInclude.Include.ALWAYS)
    record AdminFaqItem(String id, String question, String categoryId, String categoryName, String orderIndex,
                        boolean visible) {
        static AdminFaqItem from(FaqListItemDto row) {
            return new AdminFaqItem(idText(row.getId()), row.getQuestion(), idText(row.getCategoryId()),
                    row.getCategoryName(), idText(row.getOrderIndex()), row.isVisible());
        }
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    record AdminFaqForm(String categoryId, String question, String answer, String orderIndex,
                        boolean visible, List<FaqTranslationForm> translations) {
        static AdminFaqForm from(FaqForm form) {
            return new AdminFaqForm(idText(form.getCategoryId()), form.getQuestion(), form.getAnswer(),
                    idText(form.getOrderIndex()), form.isVisible(), form.getTranslations());
        }
    }

    record AdminFaqCategory(String id, String categoryName, int faqCount) {
        static AdminFaqCategory from(FaqCategoryListItemDto row) {
            return new AdminFaqCategory(idText(row.getId()), row.getCategoryName(), row.getFaqCount());
        }
    }

    record InquiryItem(String id, InquiryType inquiryType, String subject, InquiryStatus status, Instant createdAt) {
        static InquiryItem from(InquiryListItemDto row) {
            return new InquiryItem(idText(row.getId()), row.getInquiryType(), row.getSubject(), row.getStatus(),
                    instant(row.getCreatedAt()));
        }
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    record InquiryDetail(String id, InquiryType inquiryType, String subject, String content, InquiryStatus status,
                         Instant createdAt, Instant updatedAt, Answer answer) {
        static InquiryDetail from(InquiryDetailDto row) {
            return new InquiryDetail(idText(row.getId()), row.getInquiryType(), row.getSubject(), row.getContent(),
                    row.getStatus(), instant(row.getCreatedAt()), instant(row.getUpdatedAt()), Answer.from(row));
        }
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Answer(String content, Instant createdAt, Instant updatedAt) {
        static Answer from(InquiryDetailDto row) {
            if (!row.hasAnswer()) return null;
            return new Answer(row.getAnswerContent(), instant(row.getAnswerCreatedAt()), instant(row.getAnswerUpdatedAt()));
        }
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    record AdminInquiryItem(InquiryItem inquiry, String userDisplayName) {
        static AdminInquiryItem from(InquiryListItemDto row) {
            return new AdminInquiryItem(InquiryItem.from(row), row.getUserDisplayName());
        }
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    record AdminInquiryDetail(InquiryDetail inquiry, String userDisplayName) {
        static AdminInquiryDetail from(InquiryDetailDto row) {
            return new AdminInquiryDetail(InquiryDetail.from(row), row.getUserDisplayName());
        }
    }

    private static String idText(Long id) {
        return id == null ? null : id.toString();
    }

    private static Instant instant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
