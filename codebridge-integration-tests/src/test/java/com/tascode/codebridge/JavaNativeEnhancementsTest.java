package com.tascode.codebridge;

import com.tascode.codebridge.language.Language;
import com.tascode.codebridge.validation.CompilerValidationService;
import com.tascode.codebridge.validation.DockerSandboxExecutionService;
import com.tascode.codebridge.validation.OutputEquivalenceService;
import com.tascode.codebridge.validation.SandboxExecutionStatus;
import com.tascode.codebridge.validation.ValidationStatus;
import java.util.Optional;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class JavaNativeEnhancementsTest {
    @Test void primitiveScannerAndFormattedOutputToC() {
        String source = """
                import java.util.Scanner;
                public class Main {
                    public static void main(String[] args) {
                        Scanner input = new Scanner(System.in);
                        int a = input.nextInt();
                        short b = input.nextShort();
                        long c = input.nextLong();
                        double d = input.nextDouble();
                        System.out.printf("%d %d %d %.2f%n", a, b, c, d);
                        input.close();
                    }
                }
                """;
        var result = CodeBridge.createPipeline().convert(Language.JAVA, Language.C, source);
        assertTrue(result.successful(), result.diagnostics().toString());
        String output = result.output().orElseThrow();
        assertTrue(output.contains("%d") && output.contains("%hd") && output.contains("%lld"), output);
        assertTrue(output.contains("%.2f"), output);
        assertCompiles(Language.C, output);
        compareWhenAvailable(source, Language.C, output, "2 30 5000000000 1.25\n");
    }

    @Test void primitiveFieldConstructorsToCpp() {
        String source = """
                public class Point {
                    public int x;
                    public int y;
                    public Point(int x, int y) { this.x = x; this.y = y; }
                    public static void main(String[] args) {
                        Point p = new Point(2, 3);
                        System.out.println(p.x + p.y);
                    }
                }
                """;
        var result = CodeBridge.createPipeline().convert(Language.JAVA, Language.CPP, source);
        assertTrue(result.successful(), result.diagnostics().toString());
        String output = result.output().orElseThrow();
        assertTrue(output.contains("Point(int x, int y)"), output);
        assertTrue(output.contains("this->x = x"), output);
        assertCompiles(Language.CPP, output);
        compareWhenAvailable(source, Language.CPP, output, "");
    }

    @Test void rejectsUnsupportedFormatAndConstructorBehavior() {
        var format = CodeBridge.createPipeline().convert(Language.JAVA, Language.C,
                "public class Main { public static void main(String[] args) { System.out.printf(\"%b\", true); } }");
        assertFalse(format.successful());
        assertTrue(format.diagnostics().stream().anyMatch(d -> d.code().equals("CB-IO-FORMAT-UNSUPPORTED")));
        var constructor = CodeBridge.createPipeline().convert(Language.JAVA, Language.CPP,
                "public class Point { public int x; public Point(int x) { this.x = Math.abs(x); } }");
        assertFalse(constructor.successful());
        assertTrue(constructor.diagnostics().stream().anyMatch(d -> d.code().equals("CB-JAVA-CONSTRUCTOR-UNSUPPORTED")));
    }

    @Test void integerConstructorExpressionsToCpp() {
        String source = """
                public class Point {
                    public int x;
                    public int y;
                    public Point(int x, int y) {
                        this.x = x + 1;
                        this.y = (x - y) * 2;
                    }
                    public static void main(String[] args) {
                        Point p = new Point(4, 2);
                        System.out.println(p.x);
                        System.out.println(p.y);
                    }
                }
                """;
        var result = CodeBridge.createPipeline().convert(Language.JAVA, Language.CPP, source);
        assertTrue(result.successful(), result.diagnostics().toString());
        String output = result.output().orElseThrow();
        assertCompiles(Language.CPP, output);
        compareWhenAvailable(source, Language.CPP, output, "");
    }

    @Test void stringInstanceMethodsAndConsoleOutputToCpp() {
        String source = """
                public class Greeter {
                    public String echo(String name) {
                        System.out.println(name);
                        return name;
                    }
                    public static void main(String[] args) {
                        Greeter greeter = new Greeter();
                        String result = greeter.echo("hello");
                        System.out.println(result);
                    }
                }
                """;
        var result = CodeBridge.createPipeline().convert(Language.JAVA, Language.CPP, source);
        assertTrue(result.successful(), result.diagnostics().toString());
        String output = result.output().orElseThrow();
        assertTrue(output.contains("#include <string>"), output);
        assertCompiles(Language.CPP, output);
        compareWhenAvailable(source, Language.CPP, output, "");
    }

    private void assertCompiles(Language language, String source) {
        var result = new CompilerValidationService().validate(language, source);
        Assumptions.assumeTrue(result.status() != ValidationStatus.COMPILER_UNAVAILABLE, "Compiler unavailable");
        assertTrue(result.successful(), result.diagnostics().toString() + "\n" + source);
    }

    private void compareWhenAvailable(String source, Language target, String output, String input) {
        var comparison = new OutputEquivalenceService(new DockerSandboxExecutionService())
                .compare(Language.JAVA, source, target, output, input);
        var run = comparison.sourceExecution().orElseThrow();
        Assumptions.assumeTrue(run.status() != SandboxExecutionStatus.DOCKER_UNAVAILABLE
                && run.status() != SandboxExecutionStatus.IMAGE_UNAVAILABLE, run.message());
        assertEquals(Optional.of(true), comparison.matches(), comparison.message());
    }
}
