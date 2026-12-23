package com.tascode.codebridge;

import com.tascode.codebridge.frontend.clang.ClangIrLowerer;
import com.tascode.codebridge.frontend.clang.ClangSemanticFrontend;
import com.tascode.codebridge.language.Language;
import com.tascode.codebridge.preprocess.CPreprocessor;
import com.tascode.codebridge.validation.DockerSandboxExecutionService;
import com.tascode.codebridge.validation.OutputEquivalenceService;
import com.tascode.codebridge.validation.SandboxExecutionStatus;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import static org.junit.jupiter.api.Assertions.*;

/** Live migration gate for the common native function subset. */
class ClangParserParityTest {
    static Stream<Arguments> cases() {
        List<String> programs = List.of(
                "int add(int a, int b) { return a + b; } int main() { return add(2, 3); }",
                "int main() { int sum = 0; for (int i = 0; i < 5; i++) { if (i > 1) sum = sum + i; } return sum; }",
                "int fact(int n) { if (n <= 1) return 1; return n * fact(n - 1); } int main() { return fact(4); }",
                "int main() { int values[3]; values[0] = 2; values[1] = 5; return values[0] + values[1]; }"
        );
        return Stream.of(Language.C, Language.CPP).flatMap(from -> Stream.of(
                from == Language.C ? Language.CPP : Language.C, Language.JAVA)
                .flatMap(to -> programs.stream().map(source -> Arguments.of(from, to, source))));
    }

    static Stream<Arguments> declarationCases() {
        return Stream.of(Language.C, Language.CPP).flatMap(from -> Stream.of(
                from == Language.C ? Language.CPP : Language.C, Language.JAVA).flatMap(to -> Stream.of(
                Arguments.of(from, to, "enum Mode { OFF = 0, ON = 2 }; int main() { return ON; }", true),
                Arguments.of(from, to, "static int total = 3; int main() { return total; }", false))));
    }

    @ParameterizedTest(name = "Clang declarations {0} to {1}: {2}")
    @MethodSource("declarationCases")
    void clangDeclarationsRemainOptIn(Language from, Language to, String source, boolean enumeration) {
        var semantic = new ClangSemanticFrontend().analyze(from, source);
        boolean unavailable = semantic.diagnostics().stream().anyMatch(d ->
                d.code().equals("CB-CLANG-DOCKER-UNAVAILABLE") || d.code().equals("CB-CLANG-IMAGE-UNAVAILABLE"));
        if (!Boolean.parseBoolean(System.getenv("CODEBRIDGE_REQUIRE_CLANG_TESTS")))
            Assumptions.assumeFalse(unavailable, semantic.diagnostics().toString());
        assertTrue(semantic.successful(), semantic.diagnostics().toString());
        var preprocessed = new CPreprocessor().process(from, source);
        assertTrue(preprocessed.successful(), preprocessed.diagnostics().toString());
        var lowered = new ClangIrLowerer().lower(semantic.model().orElseThrow(), preprocessed.source(), preprocessed.includes());
        assertTrue(lowered.successful(), lowered.diagnostics().toString());
        var result = CodeBridge.createPipeline().convertIr(from, to, lowered.program());
        if (enumeration && to == Language.JAVA) {
            assertFalse(result.successful(), "Java enum identity differs from native integer enums");
            return;
        }
        assertTrue(result.successful(), result.diagnostics().toString());
        var comparison = new OutputEquivalenceService(new DockerSandboxExecutionService())
                .compare(from, source, to, result.output().orElseThrow(), "");
        var run = comparison.sourceExecution().orElseThrow();
        if (!Boolean.parseBoolean(System.getenv("CODEBRIDGE_REQUIRE_CLANG_TESTS"))) {
            Assumptions.assumeFalse(run.status() == SandboxExecutionStatus.DOCKER_UNAVAILABLE
                    || run.status() == SandboxExecutionStatus.IMAGE_UNAVAILABLE, run.message());
            comparison.targetExecution().ifPresent(target -> Assumptions.assumeFalse(
                    target.status() == SandboxExecutionStatus.DOCKER_UNAVAILABLE
                            || target.status() == SandboxExecutionStatus.IMAGE_UNAVAILABLE, target.message()));
        }
        assertEquals(java.util.Optional.of(true), comparison.matches(), comparison.message());
    }

    @ParameterizedTest(name = "{0} to {1}: {2}")
    @MethodSource("cases")
    void nativeFunctionSubsetMatchesBothPaths(Language from, Language to, String source) {
        var semantic = new ClangSemanticFrontend().analyze(from, source);
        boolean unavailable = semantic.diagnostics().stream().anyMatch(d ->
                d.code().equals("CB-CLANG-DOCKER-UNAVAILABLE") || d.code().equals("CB-CLANG-IMAGE-UNAVAILABLE"));
        if (!Boolean.parseBoolean(System.getenv("CODEBRIDGE_REQUIRE_CLANG_TESTS")))
            Assumptions.assumeFalse(unavailable, semantic.diagnostics().toString());
        assertTrue(semantic.successful(), semantic.diagnostics().toString());
        var preprocessed = new CPreprocessor().process(from, source);
        assertTrue(preprocessed.successful(), preprocessed.diagnostics().toString());
        var lowered = new ClangIrLowerer().lower(semantic.model().orElseThrow(), preprocessed.source(), preprocessed.includes());
        assertTrue(lowered.successful(), lowered.diagnostics().toString());
        var pipeline = CodeBridge.createPipeline();
        var legacy = pipeline.convert(from, to, source);
        var clang = pipeline.convertIr(from, to, lowered.program());
        assertTrue(legacy.successful(), legacy.diagnostics().toString());
        assertTrue(clang.successful(), clang.diagnostics().toString());
        var equivalence = new OutputEquivalenceService(new DockerSandboxExecutionService());
        for (String generated : List.of(legacy.output().orElseThrow(), clang.output().orElseThrow())) {
            var comparison = equivalence.compare(from, source, to, generated, "");
            var run = comparison.sourceExecution().orElseThrow();
            boolean missingImage = run.status() == SandboxExecutionStatus.DOCKER_UNAVAILABLE
                    || run.status() == SandboxExecutionStatus.IMAGE_UNAVAILABLE;
            if (!Boolean.parseBoolean(System.getenv("CODEBRIDGE_REQUIRE_CLANG_TESTS")))
                Assumptions.assumeFalse(missingImage, run.message());
            if (!Boolean.parseBoolean(System.getenv("CODEBRIDGE_REQUIRE_CLANG_TESTS")) && comparison.targetExecution().isPresent()) {
                var target = comparison.targetExecution().orElseThrow();
                Assumptions.assumeFalse(target.status() == SandboxExecutionStatus.DOCKER_UNAVAILABLE
                        || target.status() == SandboxExecutionStatus.IMAGE_UNAVAILABLE, target.message());
            }
            assertEquals(java.util.Optional.of(true), comparison.matches(), comparison.message());
        }
    }
}
