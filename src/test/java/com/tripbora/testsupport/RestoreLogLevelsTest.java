package com.tripbora.testsupport;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import static org.assertj.core.api.Assertions.assertThat;

class RestoreLogLevelsTest {

    @Test
    void restoresRootExplicitInheritedAndNewLoggers() {
        Logger root = logger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        Logger explicit = logger("restore-log-levels.explicit");
        Logger inherited = logger("restore-log-levels.inherited");
        Level explicitBefore = explicit.getLevel();
        explicit.setLevel(Level.WARN);
        var extension = new RestoreLogLevels();

        try {
            extension.beforeAll(null);
            Level rootBefore = root.getLevel();
            // Boot 초기화가 처음 실행됐다면 수준이 지워지므로 기준 상태를 다시 만든다.
            explicit.setLevel(Level.WARN);
            extension.beforeAll(null);

            root.setLevel(Level.OFF);
            explicit.setLevel(Level.ERROR);
            inherited.setLevel(Level.ERROR);
            Logger created = logger("restore-log-levels.created");
            created.setLevel(Level.ERROR);
            extension.afterAll(null);

            assertThat(root.getLevel()).isEqualTo(rootBefore).isNotEqualTo(Level.OFF);
            assertThat(explicit.getLevel()).isEqualTo(Level.WARN);
            assertThat(inherited.getLevel()).isNull();
            assertThat(created.getLevel()).isNull();
        } finally {
            explicit.setLevel(explicitBefore);
        }
    }

    private static Logger logger(String name) {
        return (Logger) LoggerFactory.getLogger(name);
    }
}
