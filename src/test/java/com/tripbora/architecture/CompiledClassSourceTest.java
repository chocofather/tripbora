package com.tripbora.architecture;

import com.tripbora.TripBoraApplication;
import net.bytebuddy.jar.asm.ClassReader;
import net.bytebuddy.jar.asm.ClassVisitor;
import net.bytebuddy.jar.asm.ClassWriter;
import net.bytebuddy.jar.asm.Opcodes;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 소스를 옮기거나 지운 뒤에도 출력 폴더에 남은 클래스를 찾는다.
 *
 * <p>Gradle의 출력 폴더를 바꿔 가며 빌드하면 옛 클래스가 남아 {@link ModuleBoundaryTest}가 거짓으로 실패하거나
 * 지운 테스트가 계속 실행될 수 있다. 여기서는 경로만 알리고 파일은 지우지 않는다.
 * 소스 파일은 그대로 있고 그 안의 중첩 클래스만 지운 경우는 찾지 못한다.
 */
class CompiledClassSourceTest {

    @Test
    void everyProductionClassHasItsSource() throws Exception {
        assertNoLeftovers(outputOf(TripBoraApplication.class), Path.of("src/main/java"));
    }

    @Test
    void everyTestClassHasItsSource() throws Exception {
        assertNoLeftovers(outputOf(CompiledClassSourceTest.class), Path.of("src/test/java"));
    }

    @Test
    void reportsClassesWithoutSourceAndLeavesEveryFileInPlace(@TempDir Path directory) throws IOException {
        Path sources = directory.resolve("src");
        Path classes = directory.resolve("classes");
        Files.createDirectories(sources.resolve("app/moved"));
        Files.writeString(sources.resolve("app/Kept.java"), "");
        Files.writeString(sources.resolve("app/moved/Moved.java"), "");
        write(classes, "app/Kept", "Kept.java");
        write(classes, "app/Kept$Nested", "Kept.java");
        // 다른 이름의 파일에 함께 선언한 최상위 클래스는 남은 클래스가 아니다.
        write(classes, "app/Secondary", "Kept.java");
        write(classes, "app/moved/Moved", "Moved.java");
        write(classes, "app/Moved", "Moved.java");
        write(classes, "app/Moved$Nested", "Moved.java");
        write(classes, "app/WithoutDebugInfo", null);
        write(classes, "app/KEPT2", "kept.java");

        assertThat(classesWithoutSource(classes, sources)).containsExactly(
                Path.of("app/KEPT2.class"), Path.of("app/Moved$Nested.class"), Path.of("app/Moved.class"),
                Path.of("app/WithoutDebugInfo.class"));
        try (var files = Files.walk(classes)) {
            assertThat(files.filter(Files::isRegularFile)).hasSize(8);
        }
    }

    private static void assertNoLeftovers(Path classes, Path sources) throws IOException {
        assertThat(classesWithoutSource(classes, sources))
                .as("소스가 없는 잔존 클래스. 자동으로 지우지 않는다. 확인할 폴더: %s", classes)
                .isEmpty();
    }

    /** {@code classes} 기준의 상대 경로를 이름순으로 돌려준다. */
    static List<Path> classesWithoutSource(Path classes, Path sources) throws IOException {
        // Windows처럼 대소문자를 구분하지 않는 파일 시스템에서도 이름을 정확히 비교하도록 실제 목록과 대조한다.
        Set<String> existing = new HashSet<>();
        try (var files = Files.walk(sources)) {
            files.filter(file -> file.toString().endsWith(".java"))
                    .forEach(file -> existing.add(sources.relativize(file).toString().replace('\\', '/')));
        }
        assertThat(existing).as("소스 폴더가 비어 있다: %s", sources).isNotEmpty();
        var leftovers = new ArrayList<Path>();
        try (var files = Files.walk(classes)) {
            for (Path file : files.filter(path -> path.toString().endsWith(".class")).toList()) {
                if (!existing.contains(sourceOf(file))) leftovers.add(classes.relativize(file));
            }
        }
        leftovers.sort(Comparator.comparing(Path::toString));
        return leftovers;
    }

    private static String sourceOf(Path file) throws IOException {
        var reader = new ClassReader(Files.readAllBytes(file));
        String name = reader.getClassName();
        var source = new String[]{null};
        reader.accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public void visitSource(String sourceFile, String debug) {
                source[0] = sourceFile;
            }
        }, ClassReader.SKIP_CODE | ClassReader.SKIP_FRAMES);
        String directory = name.substring(0, name.lastIndexOf('/') + 1);
        // 디버그 정보 없이 컴파일했다면 최상위 클래스 이름으로 소스를 찾는다.
        return directory + (source[0] != null ? source[0]
                : name.substring(directory.length()).split("\\$", 2)[0] + ".java");
    }

    private static Path outputOf(Class<?> type) throws Exception {
        return Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI());
    }

    private static void write(Path classes, String name, String source) throws IOException {
        var writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, name, null, "java/lang/Object", null);
        if (source != null) writer.visitSource(source, null);
        writer.visitEnd();
        Path file = classes.resolve(name + ".class");
        Files.createDirectories(file.getParent());
        Files.write(file, writer.toByteArray());
    }
}
