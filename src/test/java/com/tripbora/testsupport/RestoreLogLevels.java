package com.tripbora.testsupport;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import org.junit.jupiter.api.extension.AfterAllCallback;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.slf4j.LoggerFactory;
import org.springframework.boot.logging.LoggingInitializationContext;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.core.env.StandardEnvironment;

import java.util.HashMap;
import java.util.Map;

/**
 * 테스트 클래스가 바꾼 로그 수준을 끝난 뒤 되돌린다.
 *
 * <p>{@code logging.level.*}로 띄운 Spring Boot 컨텍스트는 JVM 전체의 Logback 수준을 바꾸고 되돌리지 않는다.
 * 그대로 두면 같은 JVM에서 나중에 실행되는 로그 확인 테스트의 결과가 실행 순서에 따라 달라진다.
 */
public final class RestoreLogLevels implements BeforeAllCallback, AfterAllCallback {

    private final Map<String, Level> levels = new HashMap<>();

    @Override
    public void beforeAll(ExtensionContext context) {
        // Boot는 JVM에서 처음 뜰 때 한 번만 Logback을 초기화한다. 그 전의 기본값(root DEBUG)을 기억했다가 되돌리면
        // 이후의 모든 테스트가 DEBUG로 실행되므로, Boot의 초기화를 먼저 끝낸 상태를 기준으로 삼는다.
        LoggingSystem logging = LoggingSystem.get(getClass().getClassLoader());
        logging.beforeInitialize();
        logging.initialize(new LoggingInitializationContext(new StandardEnvironment()), null, null);

        levels.clear();
        for (Logger logger : loggers().getLoggerList()) levels.put(logger.getName(), logger.getLevel());
    }

    @Override
    public void afterAll(ExtensionContext context) {
        // 실행 중 새로 생긴 로거는 기억한 수준이 없으므로 null, 곧 상위 로거를 따르는 상태로 돌아간다.
        for (Logger logger : loggers().getLoggerList()) logger.setLevel(levels.get(logger.getName()));
    }

    private static LoggerContext loggers() {
        return (LoggerContext) LoggerFactory.getILoggerFactory();
    }
}
