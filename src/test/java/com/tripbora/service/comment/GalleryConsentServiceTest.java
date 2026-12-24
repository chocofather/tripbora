package com.tripbora.service.comment;

import com.tripbora.model.*;
import com.tripbora.repository.comment.DestinationCommentImageMapper;
import com.tripbora.repository.policy.PolicyMapper;
import com.tripbora.repository.policy.UserPolicyConsentMapper;
import com.tripbora.service.policy.GalleryPolicyService;
import com.tripbora.service.policy.PolicyConsentPersistenceException;
import com.tripbora.service.policy.PolicyConsentService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.web.server.ResponseStatusException;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class GalleryConsentServiceTest {
    @Test void originalLegacyGrantCanBeWithdrawnWithoutAnyActiveGalleryPolicyAndOnlyOnce() {
        active(7L);
        PolicyVersion old = new PolicyVersion();
        old.setId(17L); old.setPolicyType("REVIEW_GALLERY"); old.setVersion("legacy-v1"); old.setRequiresConsent(true);
        when(policies.findVersionById(17L)).thenReturn(old);
        UserPolicyConsent grant = new UserPolicyConsent();
        grant.setId(1L); grant.setUserId(7L); grant.setPolicyVersionId(17L);
        grant.setAgreed(true); grant.setDecisionAction(PolicyConsentAction.AGREE);
        grant.setCreatedAt(Timestamp.valueOf(now.minusDays(1))); grant.setDecisionWallTime(now.minusDays(1));
        when(consents.findLatestAgreementForType(eq(7L), eq("REVIEW_GALLERY"), any())).thenReturn(grant);
        var saved = new java.util.concurrent.atomic.AtomicReference<UserPolicyConsent>();
        when(consents.insertConsent(any())).thenAnswer(call -> {
            UserPolicyConsent withdrawal = call.getArgument(0);
            withdrawal.setId(2L); withdrawal.setCreatedAt(Timestamp.valueOf(now)); withdrawal.setDecisionWallTime(now);
            saved.set(withdrawal); return 1;
        });
        when(consents.findLatestStopForType(eq(7L), eq("REVIEW_GALLERY"), any())).thenAnswer(call -> saved.get());
        when(consents.findLatestForType(eq(7L), eq("REVIEW_GALLERY"), any())).thenAnswer(call -> saved.get());
        var initial = service.legacyWithdrawalState(7L);
        assertThat(initial.canWithdraw()).isTrue();
        var result = service.decide(7L, "WITHDRAW", "legacy-v1", 17L);
        assertThat(result.agreed()).isFalse();
        assertThat(result.decisionAction()).isEqualTo(PolicyConsentAction.WITHDRAW);
        assertThat(service.legacyWithdrawalState(7L).withdrawn()).isTrue();
        service.decide(7L, "WITHDRAW", "legacy-v1", 17L);
        verify(consents, times(1)).insertConsent(any());
        verify(images, times(1)).revokeGalleryImages(7L);
        assertThat(grant.getDecisionAction()).isEqualTo(PolicyConsentAction.AGREE);
        assertThat(grant.getCreatedAt()).isEqualTo(Timestamp.valueOf(now.minusDays(1)));
    }
    @Mock PolicyMapper policies;
    @Mock UserPolicyConsentMapper consents;
    @Mock DestinationCommentImageMapper images;
    GalleryConsentService service;
    PolicyVersion version;
    final LocalDateTime now = LocalDateTime.of(2026, 11, 6, 12, 30, 0, 123456000);

    @BeforeEach void setup() {
        PolicyConsentService policyConsents = new PolicyConsentService(policies, consents);
        service = new GalleryConsentService(new GalleryPolicyService(policies, policyConsents), policyConsents, images);
        version = new PolicyVersion();
        version.setId(50L); version.setPolicyType("PHOTO_UPLOAD_NOTICE");
        version.setVersion("20261106-v1"); version.setActive(true);
        version.setPublishedAt(now.minusDays(1)); version.setEffectiveAt(now.minusDays(1));
        lenient().when(policies.databaseWallTime()).thenReturn(now);
        lenient().when(policies.findActiveVersions(eq(List.of("PHOTO_UPLOAD_NOTICE")), any())).thenReturn(List.of(version));
        lenient().when(policies.findVersionById(50L)).thenReturn(version);
        PolicyTranslation text = new PolicyTranslation();
        text.setPolicyVersionId(50L); text.setLocale("ko"); text.setTitle("리뷰 사진 업로드 약관");
        text.setContent("<p>리뷰가 공개되어 있는 동안 서비스 내에서 사진을 활용합니다.</p><script>unsafe()</script>");
        lenient().when(policies.findTranslations(eq(List.of(50L)), anyString(), eq("ko"))).thenReturn(List.of(text));
    }

    private void active(Long id) {
        User user = new User(); user.setId(id); user.setStatus(UserStatus.ACTIVE);
        when(images.lockUser(id)).thenReturn(user);
    }

    private void conflict(Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(ResponseStatusException.class,
                failure -> assertThat(failure.getStatusCode().value()).isEqualTo(409));
    }

    @Test void canonicalPhotoRightsDenialCannotBeReplacedByMemberConsent() {
        assertThatThrownBy(() -> service.requirePhotoValid(30L)).isInstanceOf(ResponseStatusException.class);
        when(images.photoRights(30L)).thenReturn(true);
        assertThatCode(() -> service.requirePhotoValid(30L)).doesNotThrowAnyException();
        assertThatThrownBy(() -> service.requirePhotoValid(null)).isInstanceOf(ResponseStatusException.class);
        verifyNoInteractions(policies, consents);
    }

    @Test void publicTermsUseActualVersionAndSanitizedHtmlWithoutMemberConsent() {
        var terms = service.uploadTerms();
        assertThat(terms.available()).isTrue();
        assertThat(terms.policyVersionId()).isEqualTo(50L);
        assertThat(terms.version()).isEqualTo("20261106-v1");
        assertThat(terms.contentHtml()).contains("<p>", "서비스 내").doesNotContain("script", "unsafe()");
        assertThat(terms.policyUrl()).isEqualTo("/review-photo-terms?versionId=50");
        verifyNoInteractions(consents, images);
    }

    @Test void fallbackRecordsTheLanguageActuallyDisplayed() {
        Locale original = LocaleContextHolder.getLocale();
        try {
            LocaleContextHolder.setLocale(Locale.JAPANESE);
            assertThat(service.uploadTerms().locale()).isEqualTo("ko");
        } finally { LocaleContextHolder.setLocale(original); }
    }

    @Test void newAndPreviouslyWithdrawnMembersReceiveTheSamePerUploadLicense() {
        // 회원별 과거 AGREE/DECLINE/WITHDRAW 조회 자체를 하지 않는다.
        for (long id : List.of(7L, 8L)) {
            active(id);
            var grant = service.requireUploadLicense(id, 50L);
            DestinationCommentImage image = new DestinationCommentImage();
            service.applyToNewImage(image, grant);
            assertThat(image.getGalleryStatus()).isEqualTo("PENDING");
            assertThat(image.getGalleryLicensePolicyId()).isEqualTo(50L);
            assertThat(image.getGalleryLicenseAcceptedAt()).isEqualTo(now);
            assertThat(image.getGalleryConsentId()).isNull();
            assertThat(image.getGalleryConsentAt()).isNull();
            assertThat(image.getGalleryConsentVersion()).isNull();
            assertThat(image.getGalleryConsentWithdrawnAt()).isNull();
        }
        verify(images).lockUser(7L); verify(images).lockUser(8L);
        verifyNoInteractions(consents);
    }

    @Test void missingOrStaleExpectedVersionNeverSilentlyCreatesNonePhoto() {
        active(7L);
        conflict(() -> service.requireUploadLicense(7L, null));
        conflict(() -> service.requireUploadLicense(7L, 49L));
        DestinationCommentImage image = new DestinationCommentImage();
        conflict(() -> service.applyToNewImage(7L, image));
        assertThat(image.getGalleryStatus()).isEqualTo("NONE");
        assertThat(image.getGalleryLicensePolicyId()).isNull();
        verifyNoInteractions(consents);
    }

    @Test void inactiveOrMissingCurrentTermsCannotGrantNewUploads() {
        active(7L); version.setActive(false);
        assertThat(service.uploadTerms().available()).isFalse();
        conflict(() -> service.requireUploadLicense(7L, 50L));
        version.setActive(true);
        when(policies.findActiveVersions(anyList(), any())).thenReturn(List.of());
        assertThat(service.uploadTerms().available()).isFalse();
        conflict(() -> service.requireUploadLicense(7L, 50L));
        verifyNoInteractions(consents);
    }

    @Test void aMemberConsentPolicyCannotBeMistakenForUploadLicenseTerms() {
        active(7L);
        version.setRequiresConsent(true);
        assertThat(service.uploadTerms().available()).isFalse();
        conflict(() -> service.requireUploadLicense(7L, 50L));
        version.setRequiresConsent(false);
        version.setRequired(true);
        assertThat(service.uploadTerms().available()).isFalse();
        conflict(() -> service.requireUploadLicense(7L, 50L));
        verifyNoInteractions(consents);
    }

    @Test void emptySanitizedTextCannotGrantNewUploads() {
        active(7L);
        PolicyTranslation empty = new PolicyTranslation(); empty.setPolicyVersionId(50L);
        empty.setLocale("ko"); empty.setTitle("업로드 약관"); empty.setContent("<script>unsafe()</script>");
        when(policies.findTranslations(anyList(), anyString(), eq("ko"))).thenReturn(List.of(empty));
        assertThat(service.uploadTerms().available()).isFalse();
        conflict(() -> service.requireUploadLicense(7L, 50L));
        verifyNoInteractions(consents);
    }

    @Test void inactiveUsersCannotCreateUploadLicenseEvenWithCurrentVersion() {
        assertThatThrownBy(() -> service.requireUploadLicense(7L, 50L))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        failure -> assertThat(failure.getStatusCode().value()).isEqualTo(403));
        verifyNoInteractions(consents);
    }

    @Test void existingNoneAndEverySavedStatusKeepTheirOriginalSnapshot() {
        for (String status : List.of("NONE", "PENDING", "APPROVED", "REJECTED", "REVOKED")) {
            DestinationCommentImage image = new DestinationCommentImage();
            image.setId(80L); image.setGalleryStatus(status);
            image.setGalleryConsentId(100L); image.setGalleryConsentVersion("legacy-v1");
            image.setGalleryConsentAt(Timestamp.valueOf(now.minusDays(10)));
            service.applyToNewImage(7L, image, 50L);
            assertThat(image.getGalleryStatus()).isEqualTo(status);
            assertThat(image.getGalleryConsentId()).isEqualTo(100L);
            assertThat(image.getGalleryConsentVersion()).isEqualTo("legacy-v1");
            assertThat(image.getGalleryConsentAt()).isEqualTo(Timestamp.valueOf(now.minusDays(10)));
            assertThat(image.getGalleryLicensePolicyId()).isNull();
        }
        verifyNoInteractions(images, consents);
    }

    @Test void legacySnapshotsAndAlreadyLicensedObjectsAreNeverOverwritten() {
        DestinationCommentImage legacy = new DestinationCommentImage(); legacy.setGalleryConsentVersion("old");
        service.applyToNewImage(7L, legacy, 50L);
        assertThat(legacy.getGalleryStatus()).isEqualTo("NONE");
        assertThat(legacy.getGalleryLicensePolicyId()).isNull();
        DestinationCommentImage licensed = new DestinationCommentImage();
        licensed.setGalleryLicensePolicyId(49L); licensed.setGalleryLicenseAcceptedAt(now.minusDays(1));
        service.applyToNewImage(7L, licensed, 50L);
        assertThat(licensed.getGalleryLicensePolicyId()).isEqualTo(49L);
        assertThat(licensed.getGalleryLicenseAcceptedAt()).isEqualTo(now.minusDays(1));
        verifyNoInteractions(images, consents);
    }

    @Test void historicalTermsRemainReadableAfterDeactivation() {
        version.setActive(false);
        assertThat(service.uploadTerms(50L).available()).isTrue();
        verifyNoInteractions(images, consents);
    }

    @Test void historicalLookupRejectsDifferentTypeDraftAndFuturePolicies() {
        version.setPolicyType("TERMS_OF_SERVICE"); notFound();
        version.setPolicyType("PHOTO_UPLOAD_NOTICE"); version.setPublishedAt(null); notFound();
        version.setPublishedAt(now.plusDays(1)); notFound();
        version.setPublishedAt(now.minusDays(1)); version.setEffectiveAt(now.plusDays(1)); notFound();
    }

    @Test void legacyFalseRequestChecksThePolicyVersionBeforeTheMember() {
        galleryPolicy();
        rejected(() -> service.decide(7L, false, "old"), 409,
                "사진 활용 정책이 변경되었거나 본문을 확인할 수 없습니다. 새 정책을 확인한 뒤 다시 선택해 주세요.");
        verifyNoInteractions(images, consents);
        rejected(() -> service.decide(7L, false, "gallery-v2"), 403, "활성 회원만 동의를 변경할 수 있습니다.");
        verifyNoInteractions(consents);
    }

    @Test void explicitWithdrawalChecksTheMemberBeforeThePolicyVersion() {
        rejected(() -> service.decide(7L, "WITHDRAW", "old", 39L), 403, "활성 회원만 사진 활용 동의를 변경할 수 있습니다.");
        verifyNoInteractions(policies, consents);
        active(7L); galleryPolicy();
        rejected(() -> service.decide(7L, "WITHDRAW", "old", 39L), 409,
                "사진 활용 정책이 변경되었거나 본문을 확인할 수 없습니다. 새 정책을 확인한 뒤 다시 선택해 주세요.");
        nothingChanged();
    }

    @Test void uploadLicenseReadsTheDatabaseClockOnceAfterLockingTheMember() {
        active(7L);
        service.requireUploadLicense(7L, 50L);
        assertThat(databaseCalls()).containsExactly("lockUser", "databaseWallTime", "findActiveVersions", "findTranslations");
    }

    @Test void bothWithdrawalRequestsKeepTheirDatabaseCallOrder() {
        active(7L); galleryPolicy(); agreedTo(40L);
        when(consents.insertConsent(any())).thenReturn(1);
        String[] recordAndReadState = {
                "lockUser", "databaseWallTime", "findActiveVersions", "findLatestAgreementForType", "findLatestStopForType",
                "insertConsent", "revokeGalleryImages",
                "lockUser", "databaseWallTime", "findActiveVersions", "findLatestForBasis", "findLatestStopForType",
                "findLatestAgreementOnOtherBasis", "findVersionById", "databaseWallTime", "findLatestForType", "findTranslations"};
        service.decide(7L, false, "gallery-v2");
        assertThat(databaseCalls().subList(0, 3)).containsExactly("databaseWallTime", "findActiveVersions", "findTranslations");
        assertThat(databaseCalls().subList(3, databaseCalls().size())).containsExactly(recordAndReadState);
        clearInvocations(policies, consents, images);
        service.decide(7L, "WITHDRAW", "gallery-v2", 40L);
        assertThat(databaseCalls().subList(0, 5)).containsExactly("lockUser", "databaseWallTime",
                "findLatestAgreementForType", "findLatestStopForType", "findVersionById");
        assertThat(databaseCalls().subList(5, databaseCalls().size())).containsExactly(recordAndReadState);
    }

    @Test void eachRequestRunsInOneTransactionWithItsOriginalIsolation() {
        active(7L); galleryPolicy(); agreedTo(40L);
        when(consents.insertConsent(any())).thenReturn(1);
        when(images.photoRights(30L)).thenReturn(true);
        RecordingTransactions transactions = new RecordingTransactions();
        GalleryConsentService proxy = transactional(transactions);
        proxy.requireUploadLicense(7L, 50L);
        proxy.decide(7L, false, "gallery-v2");
        proxy.decide(7L, "WITHDRAW", "gallery-v2", 40L);
        proxy.state(7L);
        proxy.legacyWithdrawalState(7L);
        proxy.uploadTerms(50L);
        proxy.requirePhotoValid(30L);
        assertThat(transactions.begun).containsExactly("READ_COMMITTED", "READ_COMMITTED", "READ_COMMITTED",
                "DEFAULT", "DEFAULT", "DEFAULT readOnly", "DEFAULT readOnly");
        assertThat(transactions.commits).isEqualTo(7);
        when(images.revokeGalleryImages(7L)).thenThrow(new IllegalStateException("revocation failed"));
        assertThatThrownBy(() -> proxy.decide(7L, false, "gallery-v2")).isInstanceOf(IllegalStateException.class);
        assertThat(transactions.rollbacks).isEqualTo(1);
        assertThat(transactions.commits).isEqualTo(7);
    }

    @Test void retiredOptionalChoicesNeverCreateNewHistory() {
        galleryPolicy(); galleryText();
        rejected(() -> service.decide(7L, true, "gallery-v2"), 410, RETIRED);
        verifyNoInteractions(consents, images);
        active(7L);
        for (String action : List.of("AGREE", "DECLINE"))
            rejected(() -> service.decide(7L, action, "gallery-v2", 40L), 410, RETIRED);
        nothingChanged();
    }

    @Test void retiredDeclineCannotWriteAnotherOptionalConsentOrChangePhotos() {
        active(7L); galleryPolicy(); galleryText();
        rejected(() -> service.decide(7L, "DECLINE", "gallery-v2", 40L), 410, RETIRED);
        // 종료된 선택은 상태 확인용 잠금 두 번 이후 철회 절차로 들어가지 않는다.
        verify(images, times(2)).lockUser(7L);
        nothingChanged();
    }

    @Test void explicitWithdrawalAppendsEventAndRevokesPhotos() {
        active(7L); galleryPolicy(); agreedTo(40L);
        when(consents.insertConsent(any())).thenReturn(1);
        service.decide(7L, "WITHDRAW", "gallery-v2", 40L);
        verify(consents).insertConsent(argThat(c -> !c.isAgreed() && c.getDecisionAction() == PolicyConsentAction.WITHDRAW
                && c.getPolicyVersionId().equals(40L) && c.getUserId().equals(7L)));
        verify(images).revokeGalleryImages(7L);
    }

    @Test void repeatedLegacyWithdrawalIsSuppressedWithoutChangingPhotosAgain() {
        active(7L); galleryPolicy(); agreedTo(40L);
        UserPolicyConsent withdrawal = new UserPolicyConsent();
        withdrawal.setId(4L); withdrawal.setUserId(7L); withdrawal.setPolicyVersionId(40L);
        withdrawal.setDecisionAction(PolicyConsentAction.WITHDRAW);
        when(consents.findLatestStopForType(eq(7L), eq("REVIEW_GALLERY"), any())).thenReturn(withdrawal);
        service.decide(7L, false, "gallery-v2");
        service.decide(7L, "WITHDRAW", "gallery-v2", 40L);
        nothingChanged();
    }

    @Test void staleVersionAndInactiveOwnerCannotWrite() {
        galleryPolicy();
        rejected(() -> service.decide(7L, false, "gallery-v2"), 403, "활성 회원만 동의를 변경할 수 있습니다.");
        verifyNoInteractions(consents);
        active(7L);
        conflict(() -> service.decide(7L, "WITHDRAW", "gallery-v1", 39L));
        nothingChanged();
    }

    @Test void aUserWithoutAnAgreementCannotRevokePhotos() {
        active(7L); galleryPolicy();
        rejected(() -> service.decide(7L, false, "gallery-v2"), 409, "현재 사진 활용 정책을 다시 확인해 주세요.");
        nothingChanged();
    }

    @Test void failedEventInsertStopsBeforePhotoRevocation() {
        active(7L); galleryPolicy(); agreedTo(40L);
        assertThatThrownBy(() -> service.decide(7L, false, "gallery-v2"))
                .isInstanceOf(PolicyConsentPersistenceException.class);
        verify(images, never()).revokeGalleryImages(any());
    }

    @Test void photoRevocationFailureRollsBackTheDecisionTransaction() {
        active(7L); galleryPolicy(); agreedTo(40L);
        when(consents.insertConsent(any())).thenReturn(1);
        when(images.revokeGalleryImages(7L)).thenThrow(new IllegalStateException("revocation failed"));
        RecordingTransactions transactions = new RecordingTransactions();
        GalleryConsentService proxy = transactional(transactions);
        assertThatThrownBy(() -> proxy.decide(7L, "WITHDRAW", "gallery-v2", 40L)).isInstanceOf(IllegalStateException.class);
        verify(consents).insertConsent(any());
        assertThat(transactions.begun).containsExactly("READ_COMMITTED");
        assertThat(transactions.rollbacks).isEqualTo(1);
        assertThat(transactions.commits).isZero();
    }

    @Test void proofAndPhotoRevocationShareTheCallersTransaction() {
        active(7L); galleryPolicy(); agreedTo(40L);
        RecordingTransactions transactions = new RecordingTransactions();
        List<String> writes = new java.util.ArrayList<>();
        when(consents.insertConsent(any())).thenAnswer(call -> { writes.add("proof:" + transactions.state()); return 1; });
        when(images.revokeGalleryImages(7L)).thenAnswer(call -> { writes.add("photos:" + transactions.state()); return 2; });
        transactional(transactions).decide(7L, false, "gallery-v2");
        assertThat(writes).containsExactly("proof:begun=1 commits=0 active=true", "photos:begun=1 commits=0 active=true");
        assertThat(transactions.state()).isEqualTo("begun=1 commits=1 active=false");
    }

    private static final String RETIRED = "사진 활용 선택 동의는 종료되었습니다. 사진 업로드 시 업로드 약관이 적용됩니다.";

    private void nothingChanged() {
        verify(consents, never()).insertConsent(any());
        verify(images, never()).revokeGalleryImages(any());
    }

    private void galleryText() {
        PolicyTranslation text = new PolicyTranslation();
        text.setPolicyVersionId(40L); text.setLocale("ko"); text.setTitle("사진 활용 동의"); text.setContent("<p>과거 선택 동의</p>");
        when(policies.findTranslations(eq(List.of(40L)), anyString(), eq("ko"))).thenReturn(List.of(text));
    }

    private void galleryPolicy() {
        PolicyVersion gallery = new PolicyVersion();
        gallery.setId(40L); gallery.setPolicyType("REVIEW_GALLERY"); gallery.setVersion("gallery-v2");
        gallery.setActive(true); gallery.setRequiresConsent(true);
        gallery.setPublishedAt(now.minusDays(2)); gallery.setEffectiveAt(now.minusDays(2));
        when(policies.findActiveVersions(eq(List.of("REVIEW_GALLERY")), any())).thenReturn(List.of(gallery));
        lenient().when(policies.findVersionById(40L)).thenReturn(gallery);
    }

    private void agreedTo(Long versionId) {
        UserPolicyConsent grant = new UserPolicyConsent();
        grant.setId(1L); grant.setUserId(7L); grant.setPolicyVersionId(versionId);
        grant.setAgreed(true); grant.setDecisionAction(PolicyConsentAction.AGREE);
        grant.setCreatedAt(Timestamp.valueOf(now.minusDays(1))); grant.setDecisionWallTime(now.minusDays(1));
        when(consents.findLatestAgreementForType(eq(7L), eq("REVIEW_GALLERY"), any())).thenReturn(grant);
    }

    private void rejected(Runnable action, int status, String reason) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(ResponseStatusException.class, failure -> {
            assertThat(failure.getStatusCode().value()).isEqualTo(status);
            assertThat(failure.getReason()).isEqualTo(reason);
        });
    }

    private List<String> databaseCalls() {
        return java.util.stream.Stream.of(policies, consents, images)
                .flatMap(mapper -> mockingDetails(mapper).getInvocations().stream())
                .sorted(java.util.Comparator.comparingInt(org.mockito.invocation.Invocation::getSequenceNumber))
                .map(call -> call.getMethod().getName()).toList();
    }

    private GalleryConsentService transactional(RecordingTransactions transactions) {
        PolicyConsentService policyConsents = proxy(new PolicyConsentService(policies, consents), transactions);
        return proxy(new GalleryConsentService(proxy(new GalleryPolicyService(policies, policyConsents), transactions),
                policyConsents, images), transactions);
    }

    @SuppressWarnings("unchecked")
    private <T> T proxy(T target, RecordingTransactions transactions) {
        var advice = new org.springframework.transaction.interceptor.TransactionInterceptor();
        advice.setTransactionManager(transactions);
        advice.setTransactionAttributeSource(new org.springframework.transaction.annotation.AnnotationTransactionAttributeSource());
        var factory = new org.springframework.aop.framework.ProxyFactory(target);
        factory.addAdvice(advice);
        return (T) factory.getProxy();
    }

    /** 실제로 시작된 트랜잭션만 기록하고, 안쪽 호출은 기존 트랜잭션에 참여시킨다. */
    private static class RecordingTransactions extends org.springframework.transaction.support.AbstractPlatformTransactionManager {
        final List<String> begun = new java.util.ArrayList<>();
        int commits;
        int rollbacks;
        private boolean active;
        String state() { return "begun=" + begun.size() + " commits=" + commits + " active=" + active; }
        @Override protected Object doGetTransaction() { return new Object(); }
        @Override protected boolean isExistingTransaction(Object tx) { return active; }
        @Override protected void doBegin(Object tx, org.springframework.transaction.TransactionDefinition definition) {
            active = true;
            String isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED.value()
                    == definition.getIsolationLevel() ? "READ_COMMITTED"
                    : definition.getIsolationLevel() == -1 ? "DEFAULT" : "OTHER";
            begun.add(isolation + (definition.isReadOnly() ? " readOnly" : ""));
        }
        @Override protected void doSetRollbackOnly(org.springframework.transaction.support.DefaultTransactionStatus status) { }
        @Override protected void doCommit(org.springframework.transaction.support.DefaultTransactionStatus status) { active = false; commits++; }
        @Override protected void doRollback(org.springframework.transaction.support.DefaultTransactionStatus status) { active = false; rollbacks++; }
    }

    private void notFound() {
        assertThatThrownBy(() -> service.uploadTerms(50L)).isInstanceOfSatisfying(ResponseStatusException.class,
                failure -> assertThat(failure.getStatusCode().value()).isEqualTo(404));
    }
}
