package com.tripbora.controller;

import com.tripbora.TripBoraApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.AbstractBeanDefinition;
import org.springframework.context.annotation.ClassPathBeanDefinitionScanner;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.core.MethodIntrospector;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.util.ClassUtils;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.method.ControllerAdviceBean;
import org.springframework.web.method.annotation.ExceptionHandlerMethodResolver;

import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * 컨트롤러마다 어떤 예외를 어느 핸들러가 처리하는지 고정한다.
 *
 * <p>advice 를 다른 패키지로 옮기거나 나누면 적용 대상과 순서가 조용히 달라질 수 있다. Spring 과 같은 순서로
 * 컨트롤러 안의 핸들러를 먼저, 그다음 적용되는 advice 를 차례로 찾는다. 상속한 핸들러는 선언한 클래스로 적는다.
 */
class ExceptionHandlerContractTest {
    private static final Path BASELINE = Path.of("src/test/resources/phase06/exception-handlers.tsv");

    @Test
    void everyControllerKeepsItsExceptionHandlers() throws Exception {
        var expected = Files.readAllLines(BASELINE).stream()
                .filter(line -> !line.startsWith("#") && !line.isBlank()).toList();
        assertThat(rows()).containsExactlyInAnyOrderElementsOf(expected);
    }

    static List<String> rows() throws Exception {
        var controllers = OpenApiMappingContractTest.controllers();
        try (var context = advices()) {
            var advices = new LinkedHashMap<ControllerAdviceBean, ExceptionHandlerMethodResolver>();
            // 등록 순서와 @Order 를 반영한 Spring 의 실제 정렬 결과다.
            for (var advice : ControllerAdviceBean.findAnnotatedBeans(context)) {
                advices.put(advice, new ExceptionHandlerMethodResolver(advice.getBeanType()));
            }
            assertThat(advices).isNotEmpty();
            var exceptions = new TreeSet<Class<? extends Throwable>>(Comparator.comparing(Class::getName));
            controllers.forEach(type -> exceptions.addAll(handled(type)));
            advices.keySet().forEach(advice -> exceptions.addAll(handled(advice.getBeanType())));

            // 대상을 정하지 않은 advice 의 결과는 "*" 에 한 번만 적고, 컨트롤러에는 그와 다른 것만 적는다.
            var defaults = handlers(Object.class, advices, exceptions);
            var rows = new ArrayList<>(rows("*", defaults));
            for (var controller : controllers) {
                var handlers = handlers(controller, advices, exceptions);
                handlers.entrySet().removeIf(entry -> entry.getValue().equals(defaults.get(entry.getKey())));
                rows.addAll(rows(controller.getSimpleName(), handlers));
            }
            return rows;
        }
    }

    private static List<String> rows(String controller, Map<String, String> handlers) {
        var exceptions = new TreeMap<String, List<String>>();
        handlers.forEach((exception, handler) ->
                exceptions.computeIfAbsent(handler, unused -> new ArrayList<>()).add(exception));
        return exceptions.entrySet().stream()
                .map(entry -> controller + "\t" + entry.getKey() + "\t" + String.join(",", entry.getValue())).toList();
    }

    private static Map<String, String> handlers(Class<?> controller,
                                                Map<ControllerAdviceBean, ExceptionHandlerMethodResolver> advices,
                                                Collection<Class<? extends Throwable>> exceptions) {
        var local = new ExceptionHandlerMethodResolver(controller);
        var handlers = new TreeMap<String, String>();
        for (var exception : exceptions) {
            String handler = handler(controller, local, advices, exception);
            if (handler != null) handlers.put(exception.getSimpleName(), handler);
        }
        return handlers;
    }

    private static String handler(Class<?> controller, ExceptionHandlerMethodResolver local,
                                  Map<ControllerAdviceBean, ExceptionHandlerMethodResolver> advices,
                                  Class<? extends Throwable> exception) {
        Method method = local.resolveMethodByExceptionType(exception);
        if (method != null) return "local." + method.getName();
        for (var advice : advices.entrySet()) {
            if (!advice.getKey().isApplicableToBeanType(controller)) continue;
            method = advice.getValue().resolveMethodByExceptionType(exception);
            if (method != null) return method.getDeclaringClass().getSimpleName() + "." + method.getName();
        }
        return null;
    }

    /** 운영 advice 만 실제 스캔 순서로 등록한다. 순서 계산에 객체가 필요해 의존성 없는 mock 을 쓴다. */
    private static GenericApplicationContext advices() {
        var context = new GenericApplicationContext();
        var scanner = new ClassPathBeanDefinitionScanner(context, false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(ControllerAdvice.class));
        scanner.setIncludeAnnotationConfig(false);
        scanner.scan("com.tripbora");
        var production = TripBoraApplication.class.getProtectionDomain().getCodeSource().getLocation();
        for (String name : context.getBeanDefinitionNames()) {
            var definition = (AbstractBeanDefinition) context.getBeanDefinition(name);
            var type = ClassUtils.resolveClassName(definition.getBeanClassName(), null);
            if (production.equals(type.getProtectionDomain().getCodeSource().getLocation())) {
                definition.setInstanceSupplier(() -> mock(type));
            } else {
                context.removeBeanDefinition(name);
            }
        }
        context.refresh();
        return context;
    }

    @SuppressWarnings("unchecked")
    private static List<Class<? extends Throwable>> handled(Class<?> type) {
        var methods = MethodIntrospector.selectMethods(type, (MethodIntrospector.MetadataLookup<ExceptionHandler>)
                method -> AnnotatedElementUtils.findMergedAnnotation(method, ExceptionHandler.class));
        var result = new ArrayList<Class<? extends Throwable>>();
        methods.forEach((method, annotation) -> {
            result.addAll(List.of(annotation.value()));
            if (annotation.value().length == 0) {
                Arrays.stream(method.getParameterTypes()).filter(Throwable.class::isAssignableFrom)
                        .forEach(parameter -> result.add((Class<? extends Throwable>) parameter));
            }
        });
        return result;
    }
}
