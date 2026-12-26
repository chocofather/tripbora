package com.tripbora.architecture;

import com.tripbora.TripBoraApplication;
import net.bytebuddy.jar.asm.ClassReader;
import net.bytebuddy.jar.asm.ClassWriter;
import net.bytebuddy.jar.asm.commons.ClassRemapper;
import net.bytebuddy.jar.asm.commons.Remapper;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;

/** Phase 06에서 합의한 업무 소유권을 컴파일된 프로덕션 타입에 대조한다. */
class ModuleBoundaryTest {
    private static final Path BASELINE = Path.of("src/test/resources/phase06/module-boundaries.tsv");
    private static final String ROOT = "com.tripbora.";

    private static final Map<String, String> LEGACY_FEATURES = Map.ofEntries(
            Map.entry("category", "reference"), Map.entry("amenity", "reference"),
            Map.entry("user", "identity"), Map.entry("email", "identity"),
            Map.entry("destination", "catalog"), Map.entry("info", "catalog"),
            Map.entry("course", "course"), Map.entry("travelinfo", "travelinfo"), Map.entry("event", "travelinfo"),
            Map.entry("board", "community"), Map.entry("post", "community"), Map.entry("comment", "community"),
            Map.entry("community", "community"), Map.entry("bookmark", "community"), Map.entry("moderation", "community"),
            Map.entry("notice", "support"), Map.entry("faq", "support"), Map.entry("inquiry", "support"),
            Map.entry("support", "support"), Map.entry("search", "discovery"), Map.entry("recommend", "discovery"),
            Map.entry("discovery", "discovery"), Map.entry("kto", "ingestion"), Map.entry("wikidata", "ingestion"),
            Map.entry("pixabay", "ingestion"), Map.entry("destinationimport", "ingestion"),
            Map.entry("policy", "policy"), Map.entry("diary", "diary"), Map.entry("travelplan", "travelplan"),
            Map.entry("admin", "operations"), Map.entry("seo", "web"),
            Map.entry("file", "files"), Map.entry("holiday", "calendar"), Map.entry("translation", "translation"));

    private static final Map<String, Set<String>> DOMAIN_DEPENDENCIES = Map.ofEntries(
            Map.entry("reference", Set.of()), Map.entry("policy", Set.of()),
            Map.entry("identity", Set.of("policy")),
            Map.entry("catalog", Set.of("reference", "identity")),
            Map.entry("course", Set.of("catalog", "reference", "identity")),
            Map.entry("travelinfo", Set.of("reference", "catalog", "identity")),
            Map.entry("community", Set.of("identity", "policy", "catalog", "course", "travelinfo")),
            Map.entry("diary", Set.of("identity", "policy")),
            Map.entry("travelplan", Set.of("identity", "catalog", "course")),
            Map.entry("support", Set.of("identity", "reference")),
            Map.entry("discovery", Set.of("catalog", "course", "travelinfo", "community", "reference")),
            Map.entry("ingestion", Set.of("catalog", "travelinfo", "reference", "identity")));

    private static final Set<String> SHARED = Set.of("files", "calendar", "translation", "shared");
    private static final Set<String> SHARED_TYPES = Set.of(
            "config.i18n.SupportedLanguage", "security.CustomUserDetails", "security.ClientIpResolver",
            "security.CourseMemberApiSecurity", "web.ApiProblem", "web.ApiRequest",
            "web.PublicContentResponse", "web.StrictApiJson",
            "seo.SeoModel", "seo.SeoStructuredData", "seo.SeoTextUtils", "service.post.PostContentSanitizer",
            // 위 타입의 계산만 돕는다. 업무나 웹 설정을 알지 못한다.
            "security.IpAddresses", "security.TrustedProxies", "seo.SeoSiteUrl");
    private static final Set<String> ENTRY_POINTS = Set.of("web", "destination-read-web", "operations", "backfill");

    @Test
    void existingExceptionsAreTrackedAndNewViolationsAreRejected() throws Exception {
        var actual = violations(productionDependencies());
        var expected = Files.readAllLines(BASELINE).stream()
                .filter(line -> !line.startsWith("#") && !line.isBlank()).toList();
        assertThat(expected).doesNotHaveDuplicates();
        assertThat(difference(actual, Set.copyOf(expected))).as("새 모듈 경계 위반").isEmpty();
        assertThat(difference(Set.copyOf(expected), actual)).as("제거하거나 이관할 기존 예외").isEmpty();
    }

    @Test
    void legitimateReadsAndSameModulePersistenceAreAllowed() {
        var legitimate = Set.of(
                new Edge("service.course.CourseReader", "service.destination.DestinationImageService"),
                new Edge("service.diary.DiaryReader", "repository.diary.DiaryMapper"),
                new Edge("controller.admin.AdminReader", "service.user.UserService"),
                new Edge("travelplan.application.ImportCourse", "course.contract.CourseReader"),
                new Edge("web.destination.DestinationCardQuery", "service.destination.DestinationLocalizationService"),
                new Edge("web.destination.DestinationCardQuery", "service.comment.DestinationCommentService"));
        assertThat(violations(legitimate)).isEmpty();
    }

    @Test
    void rejectsNewInternalAccessAndNewModuleEdgesInsideAnExistingCycle() {
        var old = Set.of(
                new Edge("service.destination.DestinationService", "service.course.CourseService"),
                new Edge("service.course.CourseService", "service.comment.CommentService"),
                new Edge("service.comment.CommentService", "service.destination.DestinationService"));
        var current = new HashSet<>(old);
        current.add(new Edge("service.course.CourseReader", "repository.destination.DestinationMapper"));
        current.add(new Edge("controller.course.PublicController", "repository.course.CourseMapper"));
        current.add(new Edge("course.application.CourseReader", "catalog.application.CatalogReader"));
        current.add(new Edge("service.diary.DiaryWriter", "controller.post.PostController"));
        current.add(new Edge("service.destination.DestinationService", "web.destination.DestinationCardQuery"));
        assertThat(difference(violations(current), violations(old))).contains(
                "cycle\tcourse\tcatalog",
                "persistence\tservice.course.CourseReader\trepository.destination.DestinationMapper",
                "persistence\tcontroller.course.PublicController\trepository.course.CourseMapper",
                "internal\tcourse.application.CourseReader\tcatalog.application.CatalogReader",
                "web-adapter\tservice.diary.DiaryWriter\tcontroller.post.PostController",
                "direction\tservice.destination.DestinationService\tweb.destination.DestinationCardQuery");
    }

    @Test
    void compiledReferencesIncludeGenericSignaturesAnnotationsAndMethodBodies() throws IOException {
        var edges = new HashSet<Edge>();
        String source = "architecture.ModuleBoundaryTest$ReferenceFixture";
        try (var input = getClass().getResourceAsStream("ModuleBoundaryTest$ReferenceFixture.class")) {
            readEdges(new ClassReader(Objects.requireNonNull(input)), edges);
        }
        assertThat(edges).contains(
                new Edge(source, "architecture.ModuleBoundaryTest$GenericParameter"),
                new Edge(source, "architecture.ModuleBoundaryTest$AnnotationValue"),
                new Edge(source, "architecture.ModuleBoundaryTest$BodyReference"));
    }

    private static Set<String> difference(Set<String> left, Set<String> right) {
        var result = new TreeSet<>(left);
        result.removeAll(right);
        return result;
    }

    static Set<String> violations(Set<Edge> edges) {
        var result = new TreeSet<String>();
        var graph = new HashMap<String, Set<String>>();
        for (var edge : edges) {
            var source = owner(edge.source());
            var target = owner(edge.target());
            if (target == null) continue;
            if (isPersistence(edge.target()) && (!target.equals(source) || isWebAdapter(edge.source()))) {
                result.add(edge.row("persistence"));
            }
            if (isWebAdapter(edge.target()) && (!isWebAdapter(edge.source()) || !target.equals(source))
                    && (source == null || !ENTRY_POINTS.contains(source))) {
                result.add(edge.row("web-adapter"));
            }
            if (!target.equals(source) && isModernModule(edge.target(), target)
                    && !edge.target().startsWith(target + ".contract.")) {
                result.add(edge.row("internal"));
            }
            if (source == null || source.equals(target)) continue;
            graph.computeIfAbsent(source, unused -> new TreeSet<>()).add(target);
            if (!allowedDirection(source, target)) {
                result.add(edge.row("direction"));
            }
        }
        // 양 끝이 기존 순환에 속해도 새 방향의 간선은 기존 예외에 포함되지 않는다.
        graph.forEach((source, targets) -> targets.forEach(target -> {
            if (reaches(graph, target, source)) result.add("cycle\t" + source + "\t" + target);
        }));
        return result;
    }

    private static boolean allowedDirection(String source, String target) {
        return ENTRY_POINTS.contains(source)
                || SHARED.contains(target)
                || DOMAIN_DEPENDENCIES.getOrDefault(source, Set.of()).contains(target);
    }

    private static boolean reaches(Map<String, Set<String>> graph, String start, String end) {
        var remaining = new ArrayDeque<String>();
        var visited = new HashSet<String>();
        remaining.add(start);
        while (!remaining.isEmpty()) {
            var node = remaining.removeFirst();
            if (node.equals(end)) return true;
            if (visited.add(node)) remaining.addAll(graph.getOrDefault(node, Set.of()));
        }
        return false;
    }

    static Set<Edge> productionDependencies() throws Exception {
        var classes = Path.of(TripBoraApplication.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        var edges = new HashSet<Edge>();
        try (var files = Files.walk(classes.resolve("com"))) {
            for (var path : files.filter(file -> file.toString().endsWith(".class")).toList()) {
                readEdges(new ClassReader(Files.readAllBytes(path)), edges);
            }
        }
        return edges;
    }

    private static void readEdges(ClassReader reader, Set<Edge> edges) {
        var source = localName(reader.getClassName());
        if (source == null) return;
        // Mockito가 사용하는 ASM 재사용. Remapper는 선언·제네릭·annotation과 메서드 본문의 타입을 방문한다.
        var references = new Remapper() {
            @Override
            public String map(String internalName) {
                String target = localName(internalName);
                if (target != null && !source.equals(target)) edges.add(new Edge(source, target));
                return internalName;
            }
        };
        var visitor = new ClassRemapper(new ClassWriter(0), references) {
            // InnerClasses/Nest 메타데이터의 목록 자체는 업무 의존이 아니다.
            @Override public void visitInnerClass(String name, String outer, String inner, int access) { }
            @Override public void visitNestHost(String host) { }
            @Override public void visitNestMember(String member) { }
        };
        reader.accept(visitor, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
    }

    private static String localName(String internalName) {
        String name = internalName.replace('/', '.');
        if (name.startsWith(ROOT)) return name.substring(ROOT.length());
        return name.startsWith("com.tripborabackfill.") ? "backfill." + name.substring(name.lastIndexOf('.') + 1) : null;
    }

    private static String owner(String type) {
        String topLevel = type.split("\\$", 2)[0];
        if (SHARED_TYPES.contains(topLevel)) return "shared";
        // 기능명이 실제 데이터 소유 책임과 다른 기존 타입을 명시한다.
        if (topLevel.equals("service.destination.DestinationBookmarkService")
                || topLevel.startsWith("service.course.CourseComment")
                || topLevel.startsWith("repository.course.CourseComment")
                || topLevel.startsWith("controller.course.CourseComment")) return "community";
        var parts = type.split("\\.", 3);
        return switch (parts[0]) {
            case "controller" -> parts.length == 3 ? featureOwner(parts[1]) : "web";
            case "service", "repository" -> parts.length == 3 ? featureOwner(parts[1]) : null;
            // 조회 조합은 카탈로그와 커뮤니티 위에 두고, 공통 웹 인프라와 별도 방향으로 검사한다.
            case "web" -> type.startsWith("web.destination.") ? "destination-read-web" : "web";
            case "api", "config", "security", "seo" -> "web";
            case "operations", "backfill" -> parts[0];
            case "dto" -> parts.length == 3 ? LEGACY_FEATURES.get(parts[1]) : null;
            default -> DOMAIN_DEPENDENCIES.containsKey(parts[0]) ? parts[0] : null;
        };
    }

    private static String featureOwner(String feature) {
        String owner = LEGACY_FEATURES.get(feature);
        if (owner == null) throw new IllegalArgumentException("업무 소유권을 지정해야 할 기능: " + feature);
        return owner;
    }

    private static boolean isModernModule(String type, String owner) {
        return DOMAIN_DEPENDENCIES.containsKey(owner) && type.startsWith(owner + ".");
    }

    private static boolean isPersistence(String type) {
        return type.startsWith("repository.") || type.matches("[^.]+\\.persistence\\..+");
    }

    private static boolean isWebAdapter(String type) {
        return type.startsWith("controller.") || type.matches("[^.]+\\.(api|web)\\..+")
                || (type.startsWith("web.destination.") && type.endsWith("Controller"));
    }

    record Edge(String source, String target) {
        String row(String rule) {
            return rule + "\t" + source + "\t" + target;
        }
    }

    @Retention(RetentionPolicy.CLASS)
    private @interface ReferenceAnnotation {
        Class<?> value();
    }

    @ReferenceAnnotation(AnnotationValue.class)
    private static class ReferenceFixture {
        List<GenericParameter> values;

        Object create() {
            return new BodyReference();
        }
    }

    private static class GenericParameter { }
    private static class AnnotationValue { }
    private static class BodyReference { }
}
