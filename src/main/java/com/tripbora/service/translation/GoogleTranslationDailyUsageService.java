package com.tripbora.service.translation;

import com.tripbora.repository.translation.GoogleTranslationDailyUsageMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;

@Service
public class GoogleTranslationDailyUsageService implements TranslationDailyUsageGate {
    private final GoogleTranslationDailyUsageMapper usageMapper;
    private final TranslationProperties properties;
    private final TranslationIpSubjectHasher ipSubjectHasher;
    private final Clock clock;

    @Autowired
    public GoogleTranslationDailyUsageService(GoogleTranslationDailyUsageMapper usageMapper,
                                              TranslationProperties properties,
                                              TranslationIpSubjectHasher ipSubjectHasher) {
        this(usageMapper, properties, ipSubjectHasher, Clock.systemUTC());
    }

    GoogleTranslationDailyUsageService(GoogleTranslationDailyUsageMapper usageMapper,
                                       TranslationProperties properties,
                                       TranslationIpSubjectHasher ipSubjectHasher,
                                       Clock clock) {
        this.usageMapper = usageMapper;
        this.properties = properties;
        this.ipSubjectHasher = ipSubjectHasher;
        this.clock = clock;
    }

    @Transactional
    @Override
    public void reserve(String sourceText, String ipAddress, Long userId) {
        long characters = sourceText.codePointCount(0, sourceText.length());
        Instant currentInstant = clock.instant();
        LocalDate usageDate = GoogleTranslationUsageDate.from(currentInstant);
        Timestamp now = Timestamp.from(currentInstant);

        if (userId != null) {
            reserveUser(usageDate, userId, characters, now);
            return;
        }
        reserveIp(usageDate, ipSubjectHasher.hash(ipAddress), characters, now);
    }

    /** 최종 탈퇴 파기의 트랜잭션에서만 호출한다. IP 집계는 회원에 묶이지 않으므로 지우지 않는다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void deleteMemberUsage(Long userId) {
        usageMapper.deleteAllByUserId(userId);
    }

    private void reserveUser(LocalDate usageDate, Long userId, long characters, Timestamp now) {
        usageMapper.insertUserDayIfAbsent(usageDate, userId, now);
        if (usageMapper.reserveUserIfWithinLimit(
                usageDate, userId, characters,
                properties.authenticatedDailyCharacterLimit(), now) != 1) {
            throw new TranslationDailyLimitException();
        }
    }

    private void reserveIp(LocalDate usageDate, byte[] ipHash, long characters, Timestamp now) {
        usageMapper.insertIpDayIfAbsent(usageDate, ipHash, now);
        if (usageMapper.reserveIpIfWithinLimit(
                usageDate, ipHash, characters,
                properties.anonymousDailyCharacterLimit(), now) != 1) {
            throw new TranslationDailyLimitException();
        }
    }
}
