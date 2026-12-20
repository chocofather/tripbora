package com.tripbora.testsupport;

import com.tripbora.repository.user.UserMapper;
import com.tripbora.service.user.PublicProfileService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Lazy;

/** 웹 슬라이스에서도 기존 Mapper fixture를 사용해 공통 헤더의 실제 조회 서비스를 연결한다. */
@TestConfiguration(proxyBeanMethods = false)
public class HeaderProfileWebMvcConfiguration {
    @Bean
    @Lazy
    @ConditionalOnMissingBean(PublicProfileService.class)
    PublicProfileService headerProfileService(UserMapper userMapper) {
        return new PublicProfileService(userMapper);
    }
}
