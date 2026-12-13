package com.tripbora.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** 기간제한 자동 만료 등 주기 작업을 활성화한다. 복제 DEV는 탈퇴 파기 전의 데이터를 보존한다. */
@Configuration
@ConditionalOnProperty(name = "tripbora.scheduling.enabled", havingValue = "true", matchIfMissing = true)
@EnableScheduling
public class SchedulingConfig {
}
