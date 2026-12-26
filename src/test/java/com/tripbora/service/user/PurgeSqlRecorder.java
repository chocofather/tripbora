package com.tripbora.service.user;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.reflection.ParamNameResolver;
import org.apache.ibatis.session.Configuration;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.type.filter.AssignableTypeFilter;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.util.ClassUtils;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 계정 파기처럼 여러 표를 지우는 서비스를 DB 연결 없이 실제 Spring 트랜잭션 프록시로 조립하고 실행하는 SQL을 넘겨준다.
 *
 * <p>필요한 구현은 생성자를 따라가며 찾고, Mapper 호출은 Mapper XML의 실제 SQL로 바꾼다.
 * 어느 서비스나 모듈이 SQL을 소유하는지는 알지 못하므로 책임을 옮겨도 그대로 쓸 수 있다.
 */
public final class PurgeSqlRecorder {
    private static final Configuration MYBATIS = mybatis();
    private static final Pattern STATEMENT =
            Pattern.compile("^(SELECT|INSERT|UPDATE|DELETE)\\b(?:.*?\\b(?:FROM|INTO)\\b|)\\s+(\\w+)");

    private final List<String> transactionEvents;
    private final Sql sql;

    /** @param transactionEvents 트랜잭션의 begin, commit, rollback을 순서대로 남길 목록 */
    public PurgeSqlRecorder(List<String> transactionEvents, Sql sql) {
        this.transactionEvents = transactionEvents;
        this.sql = sql;
    }

    AnnotationConfigApplicationContext context(Class<?>... services) {
        return context(Map.of(), services);
    }

    /** @param properties 조립할 서비스가 추가로 요구하는 설정값 */
    public AnnotationConfigApplicationContext context(Map<String, Object> properties, Class<?>... services) {
        var context = new AnnotationConfigApplicationContext();
        context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("service-test", properties));
        context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("purge-test", Map.of(
                "translation.monthly-character-limit", "1",
                "translation.daily-character-limit.authenticated", "1",
                "translation.daily-character-limit.anonymous", "1")));
        context.getBeanFactory().setConversionService(
                org.springframework.boot.convert.ApplicationConversionService.getSharedInstance());
        context.register(TransactionConfiguration.class);
        context.registerBean("transactionManager", RecordingTransactionManager.class,
                () -> new RecordingTransactionManager(transactionEvents));
        var seen = new HashSet<Class<?>>();
        for (Class<?> service : services) register(context, service, seen);
        context.refresh();
        return context;
    }

    /** 생성자를 따라가며 실제 구현은 그대로, Mapper만 기록용으로 등록한다. */
    private void register(AnnotationConfigApplicationContext context, Class<?> type, Set<Class<?>> seen) {
        if (type.isInterface() && !type.isAnnotationPresent(Mapper.class)) type = onlyImplementation(type);
        if (!seen.add(type)) return;
        if (type.isAnnotationPresent(Mapper.class)) {
            registerMapper(context, type);
            return;
        }
        context.register(type);
        Constructor<?>[] constructors = type.getDeclaredConstructors();
        Constructor<?> constructor = constructors.length == 1 ? constructors[0]
                : Arrays.stream(constructors).filter(item -> item.isAnnotationPresent(Autowired.class))
                .findFirst().orElseThrow();
        for (Class<?> dependency : constructor.getParameterTypes()) {
            if (dependency.getName().startsWith("com.tripbora.")) register(context, dependency, seen);
        }
    }

    /** 운영 컴포넌트 스캔과 같은 범위에서 찾는다. 구현이 없거나 둘 이상이면 어느 쪽이 주입될지 정할 수 없다. */
    private static Class<?> onlyImplementation(Class<?> contract) {
        var scanner = new ClassPathScanningCandidateComponentProvider(true);
        scanner.addExcludeFilter((reader, factory) -> !new AssignableTypeFilter(contract).match(reader, factory));
        var found = scanner.findCandidateComponents("com.tripbora");
        assertThat(found).as("%s의 구현", contract).hasSize(1);
        return ClassUtils.resolveClassName(found.iterator().next().getBeanClassName(), contract.getClassLoader());
    }

    private <T> void registerMapper(AnnotationConfigApplicationContext context, Class<T> type) {
        String resource = "mapper/" + type.getSimpleName() + ".xml";
        if (!MYBATIS.hasMapper(type)) {
            try (InputStream input = getClass().getClassLoader().getResourceAsStream(resource)) {
                new XMLMapperBuilder(input, MYBATIS, resource, MYBATIS.getSqlFragments()).parse();
            } catch (IOException exception) {
                throw new IllegalStateException(resource, exception);
            }
        }
        Object proxy = Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                (self, method, arguments) -> method.getDeclaringClass() == Object.class
                        ? objectMethod(self, type, method, arguments)
                        : sql.run(method.getName(), statement(type, method, arguments), arguments));
        context.registerBean(type, () -> type.cast(proxy));
    }

    /** 실제 SQL을 "DELETE diaries"처럼 종류와 대상 표로 줄인다. */
    private static String statement(Class<?> type, Method method, Object[] arguments) {
        Object parameters = new ParamNameResolver(MYBATIS, method).getNamedParams(arguments);
        String sql = MYBATIS.getMappedStatement(type.getName() + "." + method.getName())
                .getBoundSql(parameters).getSql();
        Matcher matcher = STATEMENT.matcher(sql.replaceAll("\\s+", " ").strip());
        assertThat(matcher.find()).as(sql).isTrue();
        return matcher.group(1) + " " + matcher.group(2);
    }

    private static Object objectMethod(Object self, Class<?> type, Method method, Object[] arguments) {
        return switch (method.getName()) {
            case "equals" -> self == arguments[0];
            case "hashCode" -> System.identityHashCode(self);
            default -> "recording " + type.getSimpleName();
        };
    }

    private static Configuration mybatis() {
        var configuration = new Configuration();
        configuration.getTypeAliasRegistry().registerAliases("com.tripbora.model");
        return configuration;
    }

    /** SQL 한 건을 기록하고 Mapper가 돌려줄 값을 정한다. 실패를 만들려면 예외를 던진다. */
    public interface Sql {
        Object run(String mapperMethod, String statement, Object[] arguments);
    }

    @org.springframework.context.annotation.Configuration(proxyBeanMethods = false)
    @EnableTransactionManagement(proxyTargetClass = true) // Spring Boot의 기본 프록시 방식
    static class TransactionConfiguration {
    }

    /** 이미 시작한 트랜잭션에는 참여만 허용해, 위임한 명령이 별도로 커밋하지 못하게 한다. */
    private static class RecordingTransactionManager extends AbstractPlatformTransactionManager {
        private final List<String> events;
        private boolean active;

        RecordingTransactionManager(List<String> events) { this.events = events; }

        @Override protected Object doGetTransaction() { return new Object(); }

        @Override protected boolean isExistingTransaction(Object transaction) { return active; }

        @Override protected void doBegin(Object transaction, TransactionDefinition definition) {
            assertThat(definition.getPropagationBehavior()).isEqualTo(TransactionDefinition.PROPAGATION_REQUIRED);
            // 기록이 시작을 실패시키면 트랜잭션이 열리지 않은 채로 남아야 한다.
            events.add("begin");
            active = true;
        }

        @Override protected void doCommit(DefaultTransactionStatus status) { events.add("commit"); }

        @Override protected void doRollback(DefaultTransactionStatus status) { events.add("rollback"); }

        @Override protected void doSetRollbackOnly(DefaultTransactionStatus status) {
            // 바깥 트랜잭션이 같은 예외로 되돌리므로 별도 상태가 필요 없다.
        }

        @Override protected void doCleanupAfterCompletion(Object transaction) { active = false; }
    }
}
