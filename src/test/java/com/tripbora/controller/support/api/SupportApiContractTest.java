package com.tripbora.controller.support.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tripbora.config.CustomLoginSuccessHandler;
import com.tripbora.config.CustomLogoutSuccessHandler;
import com.tripbora.config.MissingEmailAccountFilterConfig;
import com.tripbora.config.RestrictedAccountFilterConfig;
import com.tripbora.config.SecurityConfig;
import com.tripbora.config.WithdrawalPendingAccountFilterConfig;
import com.tripbora.config.i18n.I18nConfig;
import com.tripbora.dto.FaqListItemDto;
import com.tripbora.dto.InquiryDetailDto;
import com.tripbora.dto.InquiryListItemDto;
import com.tripbora.dto.NoticeDetailDto;
import com.tripbora.dto.NoticeListItemDto;
import com.tripbora.model.Faq;
import com.tripbora.model.FaqCategory;
import com.tripbora.model.Inquiry;
import com.tripbora.model.InquiryAnswer;
import com.tripbora.model.InquiryStatus;
import com.tripbora.model.InquiryType;
import com.tripbora.model.Notice;
import com.tripbora.model.NoticeTranslation;
import com.tripbora.model.User;
import com.tripbora.model.UserRole;
import com.tripbora.model.UserStatus;
import com.tripbora.repository.faq.FaqMapper;
import com.tripbora.repository.inquiry.InquiryMapper;
import com.tripbora.repository.notice.NoticeMapper;
import com.tripbora.repository.user.UserMapper;
import com.tripbora.security.CustomUserDetails;
import com.tripbora.service.faq.FaqCategoryLocalizationService;
import com.tripbora.service.faq.FaqCategoryService;
import com.tripbora.service.faq.FaqLocalizationService;
import com.tripbora.service.faq.FaqService;
import com.tripbora.service.inquiry.InquiryService;
import com.tripbora.service.notice.NoticeLocalizationService;
import com.tripbora.service.notice.NoticeService;
import com.tripbora.service.post.PostContentSanitizer;
import com.tripbora.service.user.CustomUserDetailsService;
import com.tripbora.service.user.MissingEmailRegistrationService;
import com.tripbora.service.user.UserSanctionService;
import com.tripbora.service.user.WithdrawalGraceService;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.StreamSupport;

import static com.tripbora.security.SupportApiSecurity.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest({PublicSupportApiController.class, MemberInquiryApiController.class, AdminSupportApiController.class})
@Import({SecurityConfig.class, I18nConfig.class, SupportApiRequest.class, InquiryService.class, NoticeService.class,
        NoticeLocalizationService.class, PostContentSanitizer.class, FaqService.class, FaqCategoryService.class,
        FaqLocalizationService.class, FaqCategoryLocalizationService.class, CustomUserDetailsService.class,
        RestrictedAccountFilterConfig.class,
        WithdrawalPendingAccountFilterConfig.class, MissingEmailAccountFilterConfig.class})
class SupportApiContractTest {
    private static final long ADMIN = 7L;
    private static final long MEMBER = 11L;
    private static final long ID = 9007199254740993L;
    private static final String MINE = INQUIRIES + "/" + ID;
    private static final String ADMIN_INQUIRY = ADMIN_INQUIRIES + "/" + ID;
    private static final String INQUIRY_BODY = "{\"inquiryType\":\"OTHER\",\"subject\":\" Subject \","
            + "\"content\":\" Text \"}";
    private static final String NOTICE_BODY = "{\"title\":\"Announcement\","
            + "\"content\":\"<p>Announcement</p>\",\"pinned\":true}";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired RequestMappingHandlerMapping mappings;
    @MockitoBean CustomLoginSuccessHandler login;
    @MockitoBean CustomLogoutSuccessHandler logout;
    @MockitoBean UserMapper users;
    @MockitoBean FaqMapper faqs;
    @MockitoBean NoticeMapper notices;
    @MockitoBean InquiryMapper inquiries;
    @MockitoBean UserSanctionService sanctions;
    @MockitoBean WithdrawalGraceService withdrawal;
    @MockitoBean MissingEmailRegistrationService missingEmail;

    @BeforeEach
    void activeMembers() {
        when(users.findStatusById(ADMIN)).thenReturn(UserStatus.ACTIVE);
        when(users.findStatusById(MEMBER)).thenReturn(UserStatus.ACTIVE);
        when(withdrawal.resolveAccess(anyLong(), isNull())).thenReturn(WithdrawalGraceService.Outcome.NOT_PENDING);
    }

    @Test
    void protectedReadsRequireTheExistingMemberSessionAndAdminAuthority() throws Exception {
        for (String path : List.of(INQUIRIES, MINE, MINE + "/edit", ADMIN_NOTICES,
                ADMIN_FAQS, ADMIN_FAQ_CATEGORIES, ADMIN_INQUIRIES)) {
            mvc.perform(get(path)).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        }
        for (String path : List.of(ADMIN_NOTICES, ADMIN_FAQS, ADMIN_FAQ_CATEGORIES, ADMIN_INQUIRIES)) {
            mvc.perform(get(path).with(user(member()))).andExpect(status().isForbidden());
        }
        mvc.perform(get(INQUIRIES).with(user("unbound").roles("ADMIN"))).andExpect(status().isUnauthorized());
        verifyNoInteractions(notices, faqs, inquiries);
    }

    @Test
    void memberAndAdminWritesRequireCsrfAndRoleBeforeReachingServices() throws Exception {
        mvc.perform(post(INQUIRIES).with(user(member())).contentType(MediaType.APPLICATION_JSON).content(INQUIRY_BODY))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("INVALID_CSRF"));
        mvc.perform(put(MINE).with(user(member())).contentType(MediaType.APPLICATION_JSON).content(INQUIRY_BODY))
                .andExpect(status().isForbidden());
        mvc.perform(delete(MINE).with(user(member())).with(csrf().useInvalidToken())).andExpect(status().isForbidden());
        for (String path : List.of(ADMIN_NOTICES, ADMIN_FAQS, ADMIN_FAQ_CATEGORIES)) {
            mvc.perform(post(path).with(user(admin())).contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("INVALID_CSRF"));
            mvc.perform(post(path).with(user(member())).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
        }
        mvc.perform(put(ADMIN_INQUIRY + "/answer").with(user(member())).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"Text\"}"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(faqs, notices, inquiries);
    }

    @Test
    void existingAccountIsolationAlsoBlocksSupportRequests() throws Exception {
        when(users.findStatusById(MEMBER)).thenReturn(UserStatus.RESTRICTED);
        mvc.perform(get(INQUIRIES).with(user(member()))).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCOUNT_RESTRICTED"));
        when(users.findStatusById(MEMBER)).thenReturn(UserStatus.WITHDRAWAL_PENDING);
        when(withdrawal.resolveAccess(MEMBER, null)).thenReturn(WithdrawalGraceService.Outcome.IN_GRACE);
        mvc.perform(get(INQUIRIES).with(user(member()))).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("WITHDRAWAL_PENDING"));
        when(users.findStatusById(MEMBER)).thenReturn(UserStatus.ACTIVE);
        when(withdrawal.resolveAccess(MEMBER, null)).thenReturn(WithdrawalGraceService.Outcome.NOT_PENDING);
        when(missingEmail.requiresEmailRegistration(MEMBER)).thenReturn(true);
        mvc.perform(get(INQUIRIES).with(user(member()))).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("EMAIL_VERIFICATION_REQUIRED"));
        verifyNoInteractions(inquiries);
    }

    @Test
    void jsonPathsDoNotOverwriteLoginReturnAddress() throws Exception {
        var session = new MockHttpSession();
        mvc.perform(get("/support/inquiries").session(session).accept(MediaType.TEXT_HTML))
                .andExpect(redirectedUrl("/login?redirect=/support/inquiries"));
        String key = "SPRING_SECURITY_SAVED_REQUEST";
        Object savedPage = session.getAttribute(key);
        assertThat(savedPage).isNotNull();
        mvc.perform(get(INQUIRIES).session(session).accept(MediaType.TEXT_HTML)).andExpect(status().isUnauthorized());
        mvc.perform(get(ADMIN_NOTICES).session(session).accept(MediaType.TEXT_HTML)).andExpect(status().isUnauthorized());
        assertThat(session.getAttribute(key)).isSameAs(savedPage);
    }

    @Test
    void noticeUsesExistingPagingLocaleAndSanitizerAndCountsOnlyDetailVisit() throws Exception {
        var row = new NoticeListItemDto();
        row.setId(ID);
        row.setPinned(true);
        row.setTitle("원문");
        var translation = new NoticeTranslation();
        translation.setNoticeId(ID);
        translation.setLanguageCode("en");
        translation.setTitle("Translation");
        translation.setContent("<p>English</p><script>unsafe</script>");
        when(notices.countPublicList()).thenReturn(11L);
        when(notices.findPublicList(10L, 10)).thenReturn(List.of(row));
        when(notices.findTranslationsByNoticeIds(List.of(ID))).thenReturn(List.of(translation));
        mvc.perform(get(NOTICES).param("page", "30").cookie(new Cookie("TRIPBORA_LOCALE", "en")))
                .andExpect(status().isOk()).andExpect(header().string("Content-Language", "en"))
                .andExpect(jsonPath("$.paging.page").value(2))
                .andExpect(jsonPath("$.items[0].id").value(Long.toString(ID)))
                .andExpect(jsonPath("$.items[0].title").value("Translation"))
                .andExpect(jsonPath("$.items[0].pinned").value(true));
        verify(notices, never()).incrementPublicViews(anyLong());
        var detail = new NoticeDetailDto();
        detail.setId(ID);
        detail.setTitle("원문");
        detail.setContent("<p>원문</p>");
        detail.setViews(41);
        when(notices.incrementPublicViews(ID)).thenReturn(1);
        when(notices.findPublicDetailById(ID)).thenReturn(detail);
        when(notices.findTranslationsByNoticeId(ID)).thenReturn(List.of(translation));
        mvc.perform(get(NOTICES + "/" + ID).cookie(new Cookie("TRIPBORA_LOCALE", "en")))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store, private"))
                .andExpect(jsonPath("$.content").value("<p>English</p>")).andExpect(jsonPath("$.views").value(41));
        verify(notices).incrementPublicViews(ID);
        mvc.perform(get(NOTICES + "/999")).andExpect(status().isNotFound());
    }

    @Test
    void faqKeepsExistingCategoryFallbackAndDoesNotReadAdminQuestions() throws Exception {
        var category = new FaqCategory();
        category.setId(ID);
        category.setCategoryName("여행");
        var emptyCategory = new FaqCategory();
        emptyCategory.setId(2L);
        emptyCategory.setCategoryName("기타");
        var row = new FaqListItemDto();
        row.setId(4L);
        row.setCategoryId(ID);
        row.setCategoryName("여행");
        row.setQuestion("질문");
        row.setAnswer("답변");
        when(faqs.findPublicList()).thenReturn(List.of(row));
        when(faqs.findCategories()).thenReturn(List.of(emptyCategory, category));
        mvc.perform(get(FAQS).param("category", "2")).andExpect(status().isOk())
                .andExpect(jsonPath("$.categories[0].id").value(Long.toString(ID)))
                .andExpect(jsonPath("$.selectedCategoryId").value("2")).andExpect(jsonPath("$.items").isEmpty())
                .andExpect(jsonPath("$.hasPublicFaqs").value(true));
        mvc.perform(get(FAQS).param("category", "unavailable")).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].answer").value("답변"))
                .andExpect(jsonPath("$.items[0].visible").doesNotHaveJsonPath());
        verify(faqs, never()).findAdminList();
    }

    @Test
    void memberCanCreateAndReadOwnInquiryWithoutInternalAuthorFields() throws Exception {
        when(inquiries.insertInquiry(any())).thenAnswer(invocation -> {
            Inquiry inquiry = invocation.getArgument(0);
            assertThat(inquiry.getUserId()).isEqualTo(MEMBER);
            assertThat(inquiry.getStatus()).isEqualTo(InquiryStatus.PENDING);
            assertThat(inquiry.getSubject()).isEqualTo("Subject");
            inquiry.setId(ID);
            return 1;
        });
        mvc.perform(post(INQUIRIES).with(user(member())).with(csrf().asHeader())
                        .contentType(MediaType.APPLICATION_JSON).content(INQUIRY_BODY))
                .andExpect(status().isCreated()).andExpect(header().string("Location", MINE))
                .andExpect(jsonPath("$.id").value(Long.toString(ID)));
        var row = new InquiryListItemDto();
        row.setId(ID);
        row.setUserId(MEMBER);
        when(inquiries.countMyInquiries(MEMBER)).thenReturn(11L);
        when(inquiries.findMyInquiries(MEMBER, 10L, 10)).thenReturn(List.of(row));
        mvc.perform(get(INQUIRIES).param("page", "4").with(user(member())))
                .andExpect(status().isOk()).andExpect(jsonPath("$.paging.page").value(2))
                .andExpect(jsonPath("$.items[0].userId").doesNotHaveJsonPath());
        var detail = inquiryDetail(InquiryStatus.ANSWERED);
        detail.setUserId(MEMBER);
        detail.setAnswerId(43L);
        detail.setAnswerContent("Answer");
        when(inquiries.findMyInquiryById(ID, MEMBER)).thenReturn(detail);
        mvc.perform(get(MINE).with(user(member()))).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store, private"))
                .andExpect(jsonPath("$.answer.content").value("Answer"))
                .andExpect(jsonPath("$.answer.id").doesNotHaveJsonPath())
                .andExpect(jsonPath("$.userId").doesNotHaveJsonPath());
    }

    @Test
    void missingOrOtherOwnersInquiryUsesTheSameNotFoundContract() throws Exception {
        mvc.perform(get(MINE).with(user(member()))).andExpect(status().isNotFound());
        mvc.perform(get(MINE + "/edit").with(user(member()))).andExpect(status().isNotFound());
        mvc.perform(put(MINE).with(user(member())).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(INQUIRY_BODY))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
        mvc.perform(delete(MINE).with(user(member())).with(csrf())).andExpect(status().isNotFound());
        verify(inquiries, times(3)).findMyInquiryById(ID, MEMBER);
        verify(inquiries).deletePendingMyInquiry(ID, MEMBER);
        verify(inquiries, never()).findAdminInquiryById(anyLong());
    }

    @Test
    void memberCanEditPendingInquiryAndCannotEditOrDeleteAnsweredOne() throws Exception {
        var editable = new Inquiry();
        editable.setInquiryType(InquiryType.OTHER);
        editable.setSubject("Subject");
        when(inquiries.findEditableMyInquiry(ID, MEMBER)).thenReturn(editable);
        when(inquiries.updatePendingMyInquiry(any())).thenReturn(1, 0);
        mvc.perform(get(MINE + "/edit").with(user(member()))).andExpect(status().isOk())
                .andExpect(jsonPath("$.subject").value("Subject"));
        mvc.perform(put(MINE).with(user(member())).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(INQUIRY_BODY))
                .andExpect(status().isNoContent());
        when(inquiries.findEditableMyInquiry(ID, MEMBER)).thenReturn(null);
        when(inquiries.findMyInquiryById(ID, MEMBER)).thenReturn(inquiryDetail(InquiryStatus.ANSWERED));
        mvc.perform(put(MINE).with(user(member())).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(INQUIRY_BODY))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("INQUIRY_STATE_CONFLICT"));
        mvc.perform(get(MINE + "/edit").with(user(member()))).andExpect(status().isConflict());
        when(inquiries.deletePendingMyInquiry(ID, MEMBER)).thenReturn(0, 1);
        mvc.perform(delete(MINE).with(user(member())).with(csrf())).andExpect(status().isNotFound());
        mvc.perform(delete(MINE).with(user(member())).with(csrf())).andExpect(status().isNoContent());
    }

    @Test
    void adminInspectionDoesNotIncreaseViewsAndNoticeWritePreservesUnsubmittedTranslations() throws Exception {
        var item = new NoticeListItemDto();
        item.setId(ID);
        item.setUpdatedAt(Timestamp.from(Instant.parse("2026-01-02T03:04:05Z")));
        when(notices.findAdminList()).thenReturn(List.of(item));
        mvc.perform(get(ADMIN_NOTICES).with(user(admin())))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].updatedAt").value("2026-01-02T03:04:05Z"));
        var notice = new Notice();
        notice.setTitle("Title");
        notice.setContent("<p>Notice</p>");
        when(notices.findById(ID)).thenReturn(notice);
        when(notices.findByIdForUpdate(ID)).thenReturn(notice);
        when(notices.updateNotice(notice)).thenReturn(1);
        mvc.perform(get(ADMIN_NOTICES + "/" + ID).with(user(admin())))
                .andExpect(status().isOk()).andExpect(jsonPath("$.translations.length()").value(5))
                .andExpect(jsonPath("$.translations[0].languageCode").value("ko"));
        mvc.perform(put(ADMIN_NOTICES + "/" + ID).with(user(admin())).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(NOTICE_BODY))
                .andExpect(status().isNoContent());
        verify(notices).findTranslationsByNoticeId(ID);
        verify(notices, never()).deleteTranslation(anyLong(), anyString());
        verify(notices, never()).incrementPublicViews(anyLong());
        verify(notices).updateNotice(argThat(row -> row.isPinned() && row.getTitle().equals("Announcement")));
    }

    @Test
    void faqAdminRequiresVisibilityAndRejectsCategoryDeletionInUse() throws Exception {
        mvc.perform(put(ADMIN_FAQS + "/" + ID).with(user(admin())).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"categoryId\":\"2\",\"question\":\"Question\",\"answer\":\"Answer\",\"orderIndex\":\"1\"}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_INPUT"));
        verifyNoInteractions(faqs);
        when(faqs.findCategoryById(ID)).thenReturn(new FaqCategory());
        when(faqs.countFaqsByCategoryId(ID)).thenReturn(2);
        mvc.perform(delete(ADMIN_FAQ_CATEGORIES + "/" + ID).with(user(admin())).with(csrf()))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("FAQ_CATEGORY_IN_USE"));
        verify(faqs, never()).deleteCategory(anyLong());
    }

    @Test
    void adminFaqAndCategoryCommandsReuseExistingVisibilityAndTranslationStorage() throws Exception {
        var category = new FaqCategory();
        category.setId(2L);
        category.setCategoryName("Travel");
        when(faqs.findCategoryById(2L)).thenReturn(category);
        when(faqs.insertCategory(any())).thenAnswer(invocation -> {
            FaqCategory created = invocation.getArgument(0);
            created.setId(2L);
            return 1;
        });
        mvc.perform(post(ADMIN_FAQ_CATEGORIES).with(user(admin())).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"categoryName\":\"Travel\"}"))
                .andExpect(status().isCreated()).andExpect(header().string("Location", ADMIN_FAQ_CATEGORIES + "/2"));
        when(faqs.updateCategory(category)).thenReturn(1);
        mvc.perform(put(ADMIN_FAQ_CATEGORIES + "/2").with(user(admin())).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"categoryName\":\"Places\",\"translations\":[{\"languageCode\":\"en\",\"categoryName\":\"Places\"}]}"))
                .andExpect(status().isNoContent());
        verify(faqs).insertCategoryTranslation(argThat(row -> "en".equals(row.getLanguageCode())
                && "Places".equals(row.getCategoryName())));
        mvc.perform(get(ADMIN_FAQ_CATEGORIES + "/2").with(user(admin()))).andExpect(status().isOk())
                .andExpect(jsonPath("$.categoryName").value("Places"));
        String body = """
                {"categoryId":"2","orderIndex":"3","visible":false,"question":"Question","answer":"Answer",
                 "translations":[{"languageCode":"ja","question":"Translated"}]}
                """;
        when(faqs.insertFaq(any())).thenAnswer(invocation -> {
            Faq faq = invocation.getArgument(0);
            assertThat(faq.getUserId()).isEqualTo(ADMIN);
            assertThat(faq.getIsVisible()).isFalse();
            assertThat(faq.getOrderIndex()).isEqualTo(3L);
            faq.setId(ID);
            return 1;
        });
        mvc.perform(post(ADMIN_FAQS).with(user(admin())).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.id").value(Long.toString(ID)));
        verify(faqs).insertTranslation(argThat(row -> "ja".equals(row.getLanguageCode())
                && "Translated".equals(row.getQuestion())));
        var stored = new Faq();
        stored.setCategoryId(2L);
        stored.setOrderIndex(3L);
        stored.setIsVisible(false);
        when(faqs.findById(ID)).thenReturn(stored);
        when(faqs.findByIdForUpdate(ID)).thenReturn(stored);
        when(faqs.updateFaq(stored)).thenReturn(1);
        mvc.perform(get(ADMIN_FAQS + "/" + ID).with(user(admin())))
                .andExpect(status().isOk()).andExpect(jsonPath("$.categoryId").value("2"));
        mvc.perform(put(ADMIN_FAQS + "/" + ID).with(user(admin())).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isNoContent());
        when(faqs.deleteFaq(ID)).thenReturn(1);
        mvc.perform(delete(ADMIN_FAQS + "/" + ID).with(user(admin())).with(csrf())).andExpect(status().isNoContent());
        when(faqs.deleteCategory(2L)).thenReturn(1);
        mvc.perform(delete(ADMIN_FAQ_CATEGORIES + "/2").with(user(admin())).with(csrf())).andExpect(status().isNoContent());
    }

    @Test
    void adminNoticeCreationCarriesSessionActorAndExistingDeletion() throws Exception {
        when(notices.insertNotice(any())).thenAnswer(invocation -> {
            Notice notice = invocation.getArgument(0);
            assertThat(notice.getUserId()).isEqualTo(ADMIN);
            notice.setId(ID);
            return 1;
        });
        mvc.perform(post(ADMIN_NOTICES).with(user(admin())).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content(NOTICE_BODY))
                .andExpect(status().isCreated()).andExpect(header().string("Location", ADMIN_NOTICES + "/" + ID));
        when(notices.findByIdForUpdate(ID)).thenReturn(new Notice());
        when(notices.deleteNotice(ID)).thenReturn(1);
        mvc.perform(delete(ADMIN_NOTICES + "/" + ID).with(user(admin())).with(csrf())).andExpect(status().isNoContent());
        verify(notices).deleteNotice(ID);
    }

    @Test
    void adminAnswerUsesExistingLockAndTransitionAndRejectsClosedInquiry() throws Exception {
        var inquiry = new Inquiry();
        inquiry.setStatus(InquiryStatus.PENDING);
        when(inquiries.findByIdForUpdate(ID)).thenReturn(inquiry);
        when(inquiries.insertAnswer(any())).thenAnswer(invocation -> {
            InquiryAnswer answer = invocation.getArgument(0);
            assertThat(answer.getUserId()).isEqualTo(ADMIN);
            assertThat(answer.getContent()).isEqualTo("Reply");
            return 1;
        });
        when(inquiries.updateInquiryStatus(ID, InquiryStatus.ANSWERED)).thenReturn(1);
        mvc.perform(put(ADMIN_INQUIRY + "/answer").with(user(admin())).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"content\":\" Reply \"}"))
                .andExpect(status().isNoContent());
        var order = inOrder(inquiries);
        order.verify(inquiries).findByIdForUpdate(ID);
        order.verify(inquiries).insertAnswer(any());
        order.verify(inquiries).updateInquiryStatus(ID, InquiryStatus.ANSWERED);
        inquiry.setStatus(InquiryStatus.CANCELLED);
        mvc.perform(put(ADMIN_INQUIRY + "/answer").with(user(admin())).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"Text\"}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("INQUIRY_STATE_CONFLICT"));
        verify(inquiries).insertAnswer(any());
    }

    @Test
    void badRequestsDoNotLeakPayloadOrReachTheMappers() throws Exception {
        for (String body : List.of("null", "{\"inquiryType\":1}", "{\"userId\":1}",
                "{\"subject\":\"payload-fixture\",\"subject\":\"duplicate\"}", "{} {}")) {
            mvc.perform(post(INQUIRIES).with(user(member())).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest()).andExpect(content().string(not(containsString("payload-fixture"))));
        }
        mvc.perform(post(INQUIRIES).with(user(member())).with(csrf()).contentType(MediaType.TEXT_PLAIN).content("fixture"))
                .andExpect(status().isUnsupportedMediaType());
        mvc.perform(get(NOTICES + "/9223372036854775808")).andExpect(status().isBadRequest());
        mvc.perform(get(NOTICES).param("page", "0")).andExpect(status().isBadRequest());
        mvc.perform(get(ADMIN_INQUIRIES).param("status", "CANCELLED").with(user(admin())))
                .andExpect(status().isBadRequest());
        mvc.perform(delete(MINE).queryParam("ownerId", "11").with(user(member())).with(csrf().asHeader()))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(inquiries, notices, faqs);
    }

    @Test
    void supportOpenApiMatchesSpringMethodsAndRequiresSessionAndCsrfWhereApplicable() throws Exception {
        var doc = json.readTree(Path.of("docs/refactoring/phase04-openapi.json").toFile());
        var declared = new HashSet<String>();
        doc.path("paths").fields().forEachRemaining(path -> path.getValue().fields().forEachRemaining(method -> {
            var operation = method.getValue();
            if (StreamSupport.stream(operation.path("tags").spliterator(), false)
                    .noneMatch(tag -> "Support".equals(tag.asText()) || "AdminSupport".equals(tag.asText()))) return;
            declared.add(method.getKey().toUpperCase(Locale.ROOT) + " " + path.getKey());
            boolean needsSession = path.getKey().startsWith("/admin/") || path.getKey().startsWith(INQUIRIES);
            boolean write = !"get".equals(method.getKey());
            var security = operation.path("security").path(0);
            assertThat(security.has("WebSession")).isEqualTo(needsSession);
            assertThat(security.has("SupportCsrf")).isEqualTo(write);
        }));
        var controllerTypes = Set.of(PublicSupportApiController.class, MemberInquiryApiController.class,
                AdminSupportApiController.class);
        var spring = new HashSet<String>();
        mappings.getHandlerMethods().forEach((mapping, handler) -> {
            if (controllerTypes.contains(handler.getBeanType())) {
                mapping.getMethodsCondition().getMethods().forEach(method ->
                        mapping.getPatternValues().forEach(path -> spring.add(method.name() + " " + path)));
            }
        });
        assertThat(spring).hasSize(27).isEqualTo(declared);
    }

    private static InquiryDetailDto inquiryDetail(InquiryStatus status) {
        var detail = new InquiryDetailDto();
        detail.setId(ID);
        detail.setStatus(status);
        detail.setSubject("Subject");
        detail.setContent("Text");
        detail.setInquiryType(InquiryType.OTHER);
        return detail;
    }

    private static CustomUserDetails member() {
        return principal(MEMBER, UserRole.USER);
    }

    private static CustomUserDetails admin() {
        return principal(ADMIN, UserRole.ADMIN);
    }

    private static CustomUserDetails principal(long id, UserRole role) {
        var account = new User();
        account.setId(id);
        account.setUserRole(role);
        return new CustomUserDetails(account);
    }
}
