package com.tripbora.service.comment;

import com.tripbora.dto.GalleryConsentState;
import com.tripbora.dto.ReviewPhotoUploadTerms;
import com.tripbora.model.*;
import com.tripbora.repository.comment.DestinationCommentImageMapper;
import com.tripbora.service.policy.GalleryPolicyService;
import com.tripbora.service.policy.PolicyConsentService;
import com.tripbora.service.policy.SignupPolicyService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Objects;
import java.time.LocalDateTime;

/**
 * 리뷰 사진의 이용조건과 선택 동의를 회원 잠금 아래에서 조율한다.
 * 약관·동의 상태 조회는 policy의 {@link GalleryPolicyService}가 맡는다.
 * 회원의 선택 동의는 가입 때와 같은 append-only 정책 이력으로 보관한다.
 */
@Service
@RequiredArgsConstructor
public class GalleryConsentService {
    private final GalleryPolicyService galleryPolicies;
    private final PolicyConsentService policyConsents;
    private final DestinationCommentImageMapper images;

    @Transactional(readOnly = true)
    public ReviewPhotoUploadTerms uploadTerms() {
        return uploadTerms(null);
    }

    /** 과거 버전은 게시·시행된 동일 종류의 약관만 열람한다. 비활성 버전도 근거 열람은 유지한다. */
    @Transactional(readOnly = true)
    public ReviewPhotoUploadTerms uploadTerms(Long versionId) {
        return galleryPolicies.uploadTerms(versionId);
    }

    public record UploadLicenseGrant(Long policyVersionId, LocalDateTime acceptedAt) {}

    /** 실제 신규 파일 저장 트랜잭션에서만 호출하며 기존 선택 동의 이력은 생성하지 않는다. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public UploadLicenseGrant requireUploadLicense(Long userId, Long expectedVersionId) {
        requireActiveUser(userId);
        GalleryPolicyService.CurrentUploadTerms current = galleryPolicies.currentUploadTerms();
        ReviewPhotoUploadTerms terms = current.terms();
        if (!terms.available() || expectedVersionId == null || !expectedVersionId.equals(terms.policyVersionId()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "사진 업로드 약관이 변경되었거나 본문을 확인할 수 없습니다. 약관을 확인한 뒤 다시 업로드해 주세요.");
        return new UploadLicenseGrant(terms.policyVersionId(), current.checkedAt());
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void applyToNewImage(Long userId, DestinationCommentImage image, Long expectedVersionId) {
        if (!newImage(image)) return;
        applyToNewImage(image, requireUploadLicense(userId, expectedVersionId));
    }

    public void applyToNewImage(DestinationCommentImage image, UploadLicenseGrant grant) {
        if (!newImage(image)) return;
        Objects.requireNonNull(grant, "uploadLicenseGrant");
        Objects.requireNonNull(grant.policyVersionId(), "uploadLicensePolicyId");
        Objects.requireNonNull(grant.acceptedAt(), "uploadLicenseAcceptedAt");
        image.setGalleryStatus("PENDING");
        image.setGalleryLicensePolicyId(grant.policyVersionId());
        image.setGalleryLicenseAcceptedAt(grant.acceptedAt());
    }

    private boolean newImage(DestinationCommentImage image) {
        return image != null && image.getId() == null && "NONE".equals(image.getGalleryStatus())
                && image.getGalleryLicensePolicyId() == null && image.getGalleryLicenseAcceptedAt() == null
                && image.getGalleryConsentId() == null && image.getGalleryConsentAt() == null
                && image.getGalleryConsentVersion() == null && image.getGalleryConsentWithdrawnAt() == null;
    }

    @Transactional
    public GalleryConsentState state(Long userId) {
        requireActiveUser(userId);
        return galleryPolicies.consentState(userId);
    }

    @Transactional
    public PolicyConsentService.LegacyGalleryWithdrawal legacyWithdrawalState(Long userId) {
        requireActiveUser(userId);
        return policyConsents.legacyGalleryWithdrawal(userId);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public GalleryConsentState decide(Long userId, boolean agreed) {
        PolicyVersion shown = galleryPolicies.currentGalleryPolicy();
        return decide(userId, agreed, shown == null ? null : shown.getVersion());
    }

    /** 이 경로는 회원 상태보다 정책 버전을 먼저 확인한다. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public GalleryConsentState decide(Long userId, boolean agreed, String expectedVersion) {
        PolicyVersion policy = galleryPolicies.currentGalleryPolicy();
        galleryPolicies.requireDisplayedPolicy(policy, expectedVersion, policy == null ? null : policy.getId(), agreed);
        PolicyConsentAction action = agreed ? PolicyConsentAction.AGREE : PolicyConsentAction.WITHDRAW;
        withdraw(userId, action, policy.getId(), PolicyConsentSource.MYPAGE, galleryPolicies.displayedLocale(policy));
        return state(userId);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public GalleryConsentState decide(Long userId, String action, String expectedVersion, Long expectedPolicyId) {
        return decide(userId, action, expectedVersion, expectedPolicyId, "MYPAGE");
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public GalleryConsentState decide(Long userId, String action, String expectedVersion, Long expectedPolicyId, String context) {
        if (!List.of("AGREE", "DECLINE", "WITHDRAW", "LATER").contains(action == null ? "" : action))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "동의 결정을 선택해 주세요.");
        if (!List.of("PROMPT", "MYPAGE").contains(context == null ? "" : context))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "동의 화면을 확인해 주세요.");
        requireActiveUser(userId);
        if ("WITHDRAW".equals(action)) {
            var legacy = policyConsents.legacyGalleryWithdrawal(userId);
            if (legacy.hasAgreement() && expectedPolicyId != null && expectedPolicyId.equals(legacy.policyVersionId())
                    && Objects.equals(expectedVersion, legacy.version())) {
                withdraw(userId, PolicyConsentAction.WITHDRAW, expectedPolicyId,
                        PolicyConsentSource.MYPAGE, SignupPolicyService.currentLocaleTag());
                return state(userId);
            }
        }
        PolicyVersion policy = galleryPolicies.currentGalleryPolicy();
        galleryPolicies.requireDisplayedPolicy(policy, expectedVersion, expectedPolicyId, !"WITHDRAW".equals(action));
        GalleryConsentState before = state(userId);
        if (before.basisVersionId() == null)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "현재 사진 활용 정책을 다시 확인해 주세요.");
        if ("LATER".equals(action)) return before;
        PolicyConsentSource source = "PROMPT".equals(context) && before.promptRequired()
                ? PolicyConsentSource.RECONSENT : PolicyConsentSource.MYPAGE;
        withdraw(userId, PolicyConsentAction.valueOf(action), expectedPolicyId, source, galleryPolicies.displayedLocale(policy));
        return state(userId);
    }

    /**
     * 회원을 잠근 뒤 철회 증명과 사진 철회를 decide의 트랜잭션 하나로 처리한다.
     * 이미 철회된 동의는 증명도 사진도 다시 바꾸지 않는다. 종료된 다른 선택은 받지 않는다.
     */
    private void withdraw(Long userId, PolicyConsentAction action, Long expectedVersionId,
                          PolicyConsentSource source, String displayedLocale) {
        if (action != PolicyConsentAction.WITHDRAW)
            throw new ResponseStatusException(HttpStatus.GONE, "사진 활용 선택 동의는 종료되었습니다. 사진 업로드 시 업로드 약관이 적용됩니다.");
        User owner = userId == null ? null : images.lockUser(userId);
        if (owner == null || owner.getStatus() != UserStatus.ACTIVE)
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "활성 회원만 동의를 변경할 수 있습니다.");
        if (policyConsents.recordGalleryWithdrawal(userId, expectedVersionId, source, displayedLocale))
            images.revokeGalleryImages(userId);
    }

    /** 신규 사진 INSERT 전에만 호출한다. 호출자는 users 행을 먼저 잠근다. */
    public void applyToNewImage(Long userId, DestinationCommentImage image) {
        applyToNewImage(userId, image, null);
    }

    /** 회원의 현재 업로드 동의. 개별 사진 심사에는 requirePhotoValid를 사용한다. */
    public void requireValid(Long userId) {
        if (!policyConsents.evaluateCurrent(userId, PolicyType.REVIEW_GALLERY).currentScopeAuthorized()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "회원의 갤러리 활용 동의가 없거나 철회되었습니다.");
        }
    }

    /** PENDING 승인과 APPROVED 유지 모두 원본 사진의 근거를 검사한다. 호출자는 먼저 행을 잠근다. */
    @Transactional(readOnly = true)
    public void requirePhotoValid(Long imageId) {
        if (imageId == null || !images.photoRights(imageId))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "사진의 원본 동의 근거 또는 공개 상태가 변경되었습니다.");
    }

    private void requireActiveUser(Long userId) {
        User user = userId == null ? null : images.lockUser(userId);
        if (user == null || user.getStatus() != UserStatus.ACTIVE) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "활성 회원만 사진 활용 동의를 변경할 수 있습니다.");
        }
    }
}
