package com.tripbora.service.user;

import com.tripbora.dto.PublicUserProfileDto;
import com.tripbora.repository.user.UserMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.Set;

@Service
@RequiredArgsConstructor
public class PublicProfileService {

    private static final String DEFAULT_PROFILE_IMAGE = "/images/default.png";
    private static final Set<String> LEGACY_DEFAULT_IMAGES = Set.of(
            "uploads/default.png",
            "/uploads/default.png",
            "images/default.png",
            "/images/default.png",
            "images/default-profile.png",
            "/images/default-profile.png"
    );

    private final UserMapper userMapper;

    /** 공통 헤더가 사용하는 프로필 사진 필드만 조회한다. */
    public String findHeaderProfileImage(Long userId) {
        return userMapper.findProfileImageById(userId);
    }

    @Transactional(readOnly = true)
    public PublicUserProfileDto getPublicProfile(Long userId) {
        PublicUserProfileDto profile = userId == null ? null : userMapper.findPublicProfileById(userId);
        if (profile == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "회원을 찾을 수 없습니다.");
        }
        profile.setProfileImage(normalizeProfileImage(profile.getProfileImage()));
        return profile;
    }

    String normalizeProfileImage(String profileImage) {
        if (profileImage == null) {
            return DEFAULT_PROFILE_IMAGE;
        }

        String normalized = profileImage.trim();
        if (normalized.isEmpty() || LEGACY_DEFAULT_IMAGES.contains(normalized)) {
            return DEFAULT_PROFILE_IMAGE;
        }
        if (normalized.startsWith("uploads/")) {
            normalized = "/" + normalized;
        }
        return normalized.startsWith("/uploads/") ? normalized : DEFAULT_PROFILE_IMAGE;
    }
}
