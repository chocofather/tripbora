package com.tripbora.service.policy;

import com.tripbora.dto.GalleryConsentState;
import com.tripbora.dto.ReviewPhotoUploadTerms;
import com.tripbora.model.*;
import com.tripbora.repository.policy.PolicyMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Objects;
import java.time.LocalDateTime;

/**
 * 사진 업로드 약관과 갤러리 선택 동의의 정책 조회.
 * 회원 잠금과 사진 변경은 community가 맡으므로 여기서는 사진을 조회하거나 수정하지 않는다.
 */
@Service
@RequiredArgsConstructor
public class GalleryPolicyService {
    private final PolicyMapper policies;
    private final PolicyConsentService policyConsents;

    /** 과거 버전은 게시·시행된 동일 종류의 약관만 열람한다. 비활성 버전도 근거 열람은 유지한다. */
    @Transactional(readOnly = true)
    public ReviewPhotoUploadTerms uploadTerms(Long versionId) {
        LocalDateTime now = Objects.requireNonNull(policies.databaseWallTime(), "databaseClock");
        PolicyVersion policy = versionId == null ? currentUploadPolicy(now) : policies.findVersionById(versionId);
        if (versionId != null && !publishedUploadPolicy(policy, now))
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return uploadTerms(policy, now);
    }

    /** 약관과 그 판정에 사용한 DB 시각. 사진의 수락 시각도 같은 값으로 저장해야 한다. */
    public record CurrentUploadTerms(ReviewPhotoUploadTerms terms, LocalDateTime checkedAt) {}

    /** 업로드 이용조건 확인용. 호출자는 회원을 먼저 잠근 뒤 한 번만 호출한다. */
    @Transactional(readOnly = true)
    public CurrentUploadTerms currentUploadTerms() {
        LocalDateTime now = Objects.requireNonNull(policies.databaseWallTime(), "databaseClock");
        return new CurrentUploadTerms(uploadTerms(currentUploadPolicy(now), now), now);
    }

    private PolicyVersion currentUploadPolicy(LocalDateTime now) {
        List<PolicyVersion> active = policies.findActiveVersions(List.of(PolicyType.PHOTO_UPLOAD_NOTICE.name()), now);
        return active == null ? null : active.stream().filter(v -> v != null && v.isActive()
                && !v.isRequiresConsent() && !v.isRequired()
                && publishedUploadPolicy(v, now)).findFirst().orElse(null);
    }

    private boolean publishedUploadPolicy(PolicyVersion policy, LocalDateTime now) {
        return policy != null && policy.getId() != null && PolicyType.PHOTO_UPLOAD_NOTICE.name().equals(policy.getPolicyType())
                && policy.getVersion() != null && !policy.getVersion().isBlank()
                && policy.getPublishedAt() != null && !policy.getPublishedAt().isAfter(now)
                && policy.getEffectiveAt() != null && !policy.getEffectiveAt().isAfter(now);
    }

    private ReviewPhotoUploadTerms uploadTerms(PolicyVersion policy, LocalDateTime now) {
        PolicyText text = publishedUploadPolicy(policy, now) ? policyText(policy) : null;
        return new ReviewPhotoUploadTerms(text != null, policy == null ? null : policy.getId(),
                policy == null ? null : policy.getVersion(), text == null ? null : text.title(),
                text == null ? null : text.html(), text == null ? null : text.locale(),
                policy == null ? "/review-photo-terms" : "/review-photo-terms?versionId=" + policy.getId());
    }

    /** 회원의 선택 동의 상태. 활성 회원 확인과 잠금은 호출자가 먼저 수행한다. */
    @Transactional(readOnly = true)
    public GalleryConsentState consentState(Long userId) {
        PolicyConsentEvaluation evaluation = policyConsents.evaluateCurrent(userId, PolicyType.REVIEW_GALLERY);
        PolicyVersion policy = evaluation.currentVersionId() == null ? null : policies.findVersionById(evaluation.currentVersionId());
        UserPolicyConsent latest = policyConsents.latestGalleryDecision(userId);
        // 조회 결과를 저장하지 않는다. 다른 탭의 결정도 다음 GET에서 곧바로 반영한다.
        UserPolicyConsent decision = latest == null ? evaluation.currentDecision() : latest;
        PolicyVersion previous = decision == null ? null : policies.findVersionById(decision.getPolicyVersionId());
        PolicyText text = policy == null ? null : policyText(policy);
        boolean prompt = false;
        if (policy != null && text != null && evaluation.currentBasisVersionId() != null
                && !evaluation.currentScopeAuthorized() && evaluation.currentDecision() == null) {
            if (decision == null) prompt = true;
            else if (previous != null) {
                PolicyVersion basis = policies.findVersionById(evaluation.currentBasisVersionId());
                Long oldBasis = previous.getConsentBasisVersionId() == null ? previous.getId() : previous.getConsentBasisVersionId();
                prompt = basis != null && basis.isRequiresReconsent()
                        && !evaluation.currentBasisVersionId().equals(oldBasis);
            }
        }
        PolicyConsentStatus status = prompt && decision != null ? PolicyConsentStatus.NEW_CONSENT_REQUIRED : evaluation.status();
        return new GalleryConsentState(decision != null, evaluation.currentScopeAuthorized(),
                policy == null ? null : policy.getVersion(), text == null ? null : text.text(),
                evaluation.currentVersionId(), evaluation.currentBasisVersionId(), text == null ? null : text.title(), null,
                status, prompt, previous == null ? null : previous.getVersion(),
                decision == null ? null : decision.getDecisionAction(),
                decision == null ? null : decision.getDecisionWallTime());
    }

    @Transactional(readOnly = true)
    public PolicyVersion currentGalleryPolicy() {
        List<PolicyVersion> active = policies.findActiveVersions(List.of(PolicyType.REVIEW_GALLERY.name()),
                Objects.requireNonNull(policies.databaseWallTime(), "databaseClock"));
        return active == null || active.isEmpty() ? null : active.get(0);
    }

    /** 회원이 화면에서 확인한 정책이 현재 정책과 같은지 검사한다. 철회에는 본문을 요구하지 않는다. */
    @Transactional(readOnly = true)
    public void requireDisplayedPolicy(PolicyVersion policy, String expectedVersion, Long expectedPolicyId, boolean requireText) {
        if (policy == null || expectedPolicyId == null || !expectedPolicyId.equals(policy.getId())
                || expectedVersion == null || !Objects.equals(expectedVersion, policy.getVersion()) || (requireText && policyText(policy) == null))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "사진 활용 정책이 변경되었거나 본문을 확인할 수 없습니다. 새 정책을 확인한 뒤 다시 선택해 주세요.");
    }

    @Transactional(readOnly = true)
    public String displayedLocale(PolicyVersion policy) {
        PolicyText text = policyText(policy);
        // 본문 장애 때문에 철회 자체를 막지 않는다. 새 동의에는 이 fallback을 사용하지 않는다.
        return text == null ? SignupPolicyService.currentLocaleTag() : text.locale();
    }

    private record PolicyText(String title, String text, String html, String locale) {}

    private PolicyText policyText(PolicyVersion policy) {
        String locale = SignupPolicyService.currentLocaleTag();
        List<PolicyTranslation> translations = policies.findTranslations(List.of(policy.getId()), locale, "ko");
        if (translations == null || translations.isEmpty()) return null;
        PolicyTranslation translation = translations.stream().filter(t -> locale.equals(t.getLocale())).findFirst()
                .orElseGet(() -> translations.stream().filter(t -> "ko".equals(t.getLocale())).findFirst().orElse(null));
        if (translation == null) return null;
        String safe = PolicyContent.toSafeHtml(translation.getContent());
        String body = safe == null ? "" : org.jsoup.Jsoup.parseBodyFragment(safe).text();
        if (translation.getTitle() == null || translation.getTitle().isBlank() || body.isBlank()) return null;
        String title = org.jsoup.Jsoup.parseBodyFragment(translation.getTitle()).text();
        if (title.isBlank()) return null;
        return new PolicyText(title, title + "\n" + body, safe, translation.getLocale());
    }
}
