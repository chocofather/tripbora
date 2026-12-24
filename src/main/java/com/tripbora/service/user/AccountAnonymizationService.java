package com.tripbora.service.user;

import org.springframework.stereotype.Service;

import java.util.UUID;

/** 최종 탈퇴한 회원 행에 남길 익명화 값을 만든다. */
@Service
public class AccountAnonymizationService {

    public String anonymizedEmail(Long userId) {
        String random = UUID.randomUUID().toString().replace("-", "");
        return "withdrawn-" + userId + "-" + random + "@example.invalid";
    }

    public String anonymizedNickname() {
        return "탈퇴" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
    }
}