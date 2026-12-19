package com.tripbora.controller;

import com.tripbora.TripBoraApplication;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.MethodIntrospector;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.http.HttpEntity;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.simp.annotation.SubscribeMapping;
import org.springframework.stereotype.Controller;
import org.springframework.util.ClassUtils;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/** 명세의 연산과 Spring 매핑을 대조하고 Phase 06의 HTTP·STOMP 계약을 고정한다. */
class OpenApiMappingContractTest {
    private static final Path OPEN_API = Path.of("docs/refactoring/phase04-openapi.json");
    private static final Path MAPPINGS = Path.of("src/test/resources/phase06/spring-mappings.tsv");
    private static final Set<String> HTTP_METHODS = Set.of(
            "get", "post", "put", "patch", "delete", "head", "options", "trace");
    private static final Pattern CONSTRAINED_VARIABLE =
            Pattern.compile("\\{([^/:{}]+):(?:\\\\.|[^{}\\\\]|\\{[^{}]*})+}");

    @Test
    void allV1MappingsAreDocumentedWithUniqueOperationIds() throws Exception {
        var spec = new ObjectMapper().readTree(OPEN_API.toFile());
        var documented = new HashSet<String>();
        var ids = new HashSet<String>();
        spec.path("paths").fields().forEachRemaining(path -> path.getValue().fields().forEachRemaining(entry -> {
            if (!HTTP_METHODS.contains(entry.getKey())) return;
            String operation = entry.getKey().toUpperCase(Locale.ROOT) + " " + path.getKey();
            String id = entry.getValue().path("operationId").asText();
            assertThat(id).as(operation).isNotBlank();
            assertThat(ids.add(id)).as("duplicate operationId %s", id).isTrue();
            if (isV1(path.getKey())) documented.add(operation);
        }));
        assertThat(documented).hasSize(233).containsExactlyInAnyOrderElementsOf(springV1Operations());
        assertLocalReferences(spec, spec);
        // 명세와 Controller를 같이 수정해도 동결한 명세 변경이 드러난다. Git의 줄바꿈 변환은 무시한다.
        String normalized = Files.readString(OPEN_API).replace("\r\n", "\n");
        var digest = MessageDigest.getInstance("SHA-256").digest(normalized.getBytes(StandardCharsets.UTF_8));
        assertThat(HexFormat.of().formatHex(digest)).as("OpenAPI 0.5.10").isEqualTo("2951b8bbc77c46ca12af53132067f726df8adcefe06c322e5aa57805eb162384");
    }

    @Test
    void httpVariantsAndStompRoutesMatchPhase06Baseline() throws Exception {
        var expected = Files.readAllLines(MAPPINGS).stream()
                .filter(line -> !line.startsWith("#") && !line.isBlank()).toList();
        var unmatched = new ArrayList<>(expected);
        var added = mappingRows().stream().filter(row -> !unmatched.remove(row)).toList();
        assertThat(added).as("추가 또는 변경된 매핑. 사라진 매핑 %s", unmatched).isEmpty();
        assertThat(unmatched).as("사라지거나 변경된 매핑").isEmpty();
    }

    static List<String> mappingRows() throws ClassNotFoundException {
        var rows = new ArrayList<String>();
        for (var route : httpMappings()) {
            var method = route.method();
            var mapping = route.mapping();
            boolean body = HttpEntity.class.isAssignableFrom(method.getReturnType())
                    || AnnotatedElementUtils.hasAnnotation(route.controller(), ResponseBody.class)
                    || AnnotatedElementUtils.hasAnnotation(method, ResponseBody.class);
            var status = AnnotatedElementUtils.findMergedAnnotation(method, ResponseStatus.class);
            if (status == null) status = AnnotatedElementUtils.findMergedAnnotation(route.controller(), ResponseStatus.class);
            String responseStatus = status == null ? "-" : (status.code().value() + " " + status.reason()).stripTrailing();
            var requestBody = Arrays.stream(method.getParameters())
                    .map(parameter -> parameter.getAnnotation(RequestBody.class))
                    .filter(Objects::nonNull).map(annotation -> annotation.required() ? "required" : "optional")
                    .toList();
            for (var path : mapping.getPatternValues()) {
                rows.add(String.join("\t", "HTTP", path, values(mapping.getMethodsCondition().getMethods()),
                        values(mapping.getParamsCondition().getExpressions()),
                        values(mapping.getHeadersCondition().getExpressions()),
                        values(mapping.getConsumesCondition().getExpressions()),
                        values(mapping.getProducesCondition().getExpressions()),
                        values(requestBody), body ? "body" : "mvc", responseStatus));
            }
        }
        for (var controller : controllers()) {
            var prefix = AnnotatedElementUtils.findMergedAnnotation(controller, MessageMapping.class);
            var prefixes = prefix == null ? List.of() : List.of(prefix.value());
            MethodIntrospector.selectMethods(controller, (MethodIntrospector.MetadataLookup<MessageMapping>)
                    method -> AnnotatedElementUtils.findMergedAnnotation(method, MessageMapping.class))
                    .values().forEach(mapping -> rows.add(String.join("\t", "STOMP", "MESSAGE",
                            values(prefixes), values(List.of(mapping.value())))));
            MethodIntrospector.selectMethods(controller, (MethodIntrospector.MetadataLookup<SubscribeMapping>)
                    method -> AnnotatedElementUtils.findMergedAnnotation(method, SubscribeMapping.class))
                    .values().forEach(mapping -> rows.add(String.join("\t", "STOMP", "SUBSCRIBE",
                            values(prefixes), values(List.of(mapping.value())))));
        }
        // 같은 외부 조건의 핸들러가 추가되거나 사라져도 잡기 위해 List의 중복을 보존한다.
        return rows.stream().sorted().toList();
    }

    private static String values(Collection<?> values) {
        return values.stream().map(Object::toString).sorted().toList().toString();
    }

    private static Set<String> springV1Operations() throws ClassNotFoundException {
        var operations = new HashSet<String>();
        for (var route : httpMappings()) {
            var mapping = route.mapping();
            for (var path : mapping.getPatternValues()) {
                if (!isV1(path)) continue;
                var methods = mapping.getMethodsCondition().getMethods();
                assertThat(methods).as("explicit HTTP method for %s", path).isNotEmpty();
                // OpenAPI 경로는 Spring 경로 변수의 정규식을 생략한다.
                String template = CONSTRAINED_VARIABLE.matcher(path).replaceAll("{$1}");
                methods.forEach(method -> operations.add(method.name() + " " + template));
            }
        }
        return operations;
    }

    private static List<HttpMapping> httpMappings() throws ClassNotFoundException {
        var inspector = new MappingInspector();
        var routes = new ArrayList<HttpMapping>();
        for (var controller : controllers()) {
            MethodIntrospector.selectMethods(controller, (MethodIntrospector.MetadataLookup<RequestMappingInfo>)
                    method -> inspector.getMappingForMethod(method, controller))
                    .forEach((method, mapping) -> routes.add(new HttpMapping(controller, method, mapping)));
        }
        return routes;
    }

    private static List<Class<?>> controllers() throws ClassNotFoundException {
        var scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(Controller.class));
        var controllers = new ArrayList<Class<?>>();
        var loader = ClassUtils.getDefaultClassLoader();
        var production = TripBoraApplication.class.getProtectionDomain().getCodeSource().getLocation();
        for (var candidate : scanner.findCandidateComponents("com.tripbora")) {
            var controller = Class.forName(candidate.getBeanClassName(), false, loader);
            if (production.equals(controller.getProtectionDomain().getCodeSource().getLocation())) {
                controllers.add(controller);
            }
        }
        return controllers;
    }

    private static boolean isV1(String path) {
        return path.startsWith("/api/v1/") || path.startsWith("/admin/api/v1/");
    }

    private static void assertLocalReferences(JsonNode root, JsonNode node) {
        String reference = node.path("$ref").asText();
        if (reference.startsWith("#/")) {
            assertThat(root.at(reference.substring(1)).isMissingNode()).as(reference).isFalse();
        }
        node.forEach(child -> assertLocalReferences(root, child));
    }

    private record HttpMapping(Class<?> controller, Method method, RequestMappingInfo mapping) { }

    private static final class MappingInspector extends RequestMappingHandlerMapping {
        @Override
        public RequestMappingInfo getMappingForMethod(Method method, Class<?> controller) {
            return super.getMappingForMethod(method, controller);
        }
    }
}
