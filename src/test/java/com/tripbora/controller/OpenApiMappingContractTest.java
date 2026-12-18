package com.tripbora.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.MethodIntrospector;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.util.ClassUtils;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/** 전체 건수를 고정하지 않고 OpenAPI가 실제 v1 HTTP 연산을 빠짐없이 설명하는지 검사한다. */
class OpenApiMappingContractTest {
    private static final Set<String> HTTP_METHODS = Set.of(
            "get", "post", "put", "patch", "delete", "head", "options", "trace");
    private static final Pattern CONSTRAINED_VARIABLE =
            Pattern.compile("\\{([^/:{}]+):(?:\\\\.|[^{}\\\\]|\\{[^{}]*})+}");

    @Test
    void allV1MappingsAreDocumentedWithUniqueOperationIds() throws Exception {
        var spec = new ObjectMapper().readTree(Path.of("docs/refactoring/phase04-openapi.json").toFile());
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
        assertThat(documented).isNotEmpty().containsExactlyInAnyOrderElementsOf(springV1Operations());
        assertLocalReferences(spec, spec);
    }

    private static Set<String> springV1Operations() throws ClassNotFoundException {
        var scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(RestController.class));
        var inspector = new MappingInspector();
        var operations = new HashSet<String>();
        for (var candidate : scanner.findCandidateComponents("com.tripbora")) {
            Class<?> controller = ClassUtils.forName(candidate.getBeanClassName(), ClassUtils.getDefaultClassLoader());
            MethodIntrospector.selectMethods(controller,
                            (MethodIntrospector.MetadataLookup<RequestMappingInfo>) method -> inspector.mapping(method, controller))
                    .values().forEach(mapping -> mapping.getPatternValues().stream().filter(OpenApiMappingContractTest::isV1)
                            .forEach(path -> {
                                var methods = mapping.getMethodsCondition().getMethods();
                                assertThat(methods).as("explicit HTTP method for %s", path).isNotEmpty();
                                // OpenAPI는 Spring 경로 변수의 정규식을 경로 문자열에 쓰지 않는다.
                                String template = CONSTRAINED_VARIABLE.matcher(path).replaceAll("{$1}");
                                methods.forEach(method -> operations.add(method.name() + " " + template));
                            }));
        }
        return operations;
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

    private static final class MappingInspector extends RequestMappingHandlerMapping {
        RequestMappingInfo mapping(Method method, Class<?> controller) {
            return getMappingForMethod(method, controller);
        }
    }
}
