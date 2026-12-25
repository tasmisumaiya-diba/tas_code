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

    @Test void runtimeExceptionHierarchyToCpp() {
        String source = """
                public class Main {
                    public static void main(String[] args) {
                        try {
                            throw new IllegalArgumentException("bad input");
                        } catch (IllegalStateException e) {
                            System.out.println("state");
                        } catch (RuntimeException e) {
                            System.out.println("runtime");
                        }
                    }
                }
                """;
        var result = CodeBridge.createPipeline().convert(Language.JAVA, Language.CPP, source);
        assertTrue(result.successful(), result.diagnostics().toString());
        String output = result.output().orElseThrow();
        assertTrue(output.contains("catch (const CodeBridgeJavaRuntimeException&"), output);
        assertCompiles(Language.CPP, output);
        compareWhenAvailable(source, Language.CPP, output, "");
        var c = CodeBridge.createPipeline().convert(Language.JAVA, Language.C, source);
        assertFalse(c.successful());
        assertTrue(c.diagnostics().stream().anyMatch(d -> d.code().equals("CB-JAVA-EXCEPTIONS-TARGET")));
    }

    @Test void integerListsToCpp() {
        String source = """
                import java.util.List;
                import java.util.ArrayList;
                public class Main {
                    public static void main(String[] args) {
                        List<Integer> values = new ArrayList<>();
                        values.add(7);
                        values.add(9);
                        int first = values.get(0);
                        System.out.println(first);
                        System.out.println(values.size());
                        try {
                            int missing = values.get(5);
                        } catch (IndexOutOfBoundsException e) {
                            System.out.println("out of bounds");
                        }
                    }
                }
                """;
        var result = CodeBridge.createPipeline().convert(Language.JAVA, Language.CPP, source);
        assertTrue(result.successful(), result.diagnostics().toString());
        String output = result.output().orElseThrow();
        assertTrue(output.contains("vector<int>"), output);
        assertCompiles(Language.CPP, output);
        compareWhenAvailable(source, Language.CPP, output, "");
        var c = CodeBridge.createPipeline().convert(Language.JAVA, Language.C, source);
        assertFalse(c.successful());
    }

    @Test void integerListMutationAndLookupToCpp() {
        String source = """
                import java.util.ArrayList;
                import java.util.List;
                public class Main {
                    public static void main(String[] args) {
                        List<Integer> values = new ArrayList<>();
                        values.add(10);
                        values.add(1, 20);
                        values.add(2, 30);
                        values.add(3, 30);
                        int previous = values.set(1, 30);
                        boolean contains = values.contains(30);
                        int firstIndex = values.indexOf(30);
                        int lastIndex = values.lastIndexOf(30);
                        int removed = values.remove(0);
                        System.out.println(previous);
                        System.out.println(contains);
                        System.out.println(firstIndex);
                        System.out.println(lastIndex);
                        System.out.println(removed);
                        System.out.println(values.get(0));
                        values.clear();
                        System.out.println(values.isEmpty());
                    }
                }
                """;
        var result = CodeBridge.createPipeline().convert(Language.JAVA, Language.CPP, source);
        assertTrue(result.successful(), result.diagnostics().toString());
        String output = result.output().orElseThrow();
        assertTrue(output.contains("codeBridgeJavaListSet"), output);
        assertTrue(output.contains("codeBridgeJavaListRemove"), output);
        assertTrue(output.contains("codeBridgeJavaListContains"), output);
        assertTrue(output.contains("codeBridgeJavaListInsert"), output);
        assertCompiles(Language.CPP, output);
        compareWhenAvailable(source, Language.CPP, output, "");
    }

    @Test void rejectsEscapingIntegerList() {
        var result = CodeBridge.createPipeline().convert(Language.JAVA, Language.CPP, """
                import java.util.List;
                import java.util.ArrayList;
                public class Main {
                    public static void main(String[] args) {
                        List<Integer> values = new ArrayList<>();
                        List<Integer> alias = values;
                    }
                }
                """);
        assertFalse(result.successful());
        assertTrue(result.diagnostics().stream().anyMatch(d -> d.code().equals("CB-JAVA-LIST-UNSUPPORTED")));
    }

    @Test void localInterfaceAndAbstractClassDispatchToCpp() {
        String source = """
                interface Shape { int value(); }
                abstract class Base implements Shape { public abstract int value(); }
                public class Main extends Base {
                    @Override public int value() { return 42; }
                    public static void main(String[] args) {
                        Shape shape = new Main();
                        Base base = new Main();
                        System.out.println(shape.value());
                        System.out.println(base.value());
                    }
                }
                """;
        var result = CodeBridge.createPipeline().convert(Language.JAVA, Language.CPP, source);
        assertTrue(result.successful(), result.diagnostics().toString());
        String output = result.output().orElseThrow();
        assertTrue(output.contains("virtual int value()"), output);
        assertTrue(output.contains("shape->value()"), output);
        assertCompiles(Language.CPP, output);
        compareWhenAvailable(source, Language.CPP, output, "");
    }

    @Test void primitiveStateAndParameterizedConstructorsWorkInHierarchy() {
        String source = """
                interface Value { int value(); }
                abstract class Base implements Value {
                    protected int base = 4;
                    public Base() { this.base = 4; }
                    public abstract int value();
                }
                public class Main extends Base {
                    private int extra;
                    public Main() { this.extra = 0; }
                    public Main(int extra) { this.extra = extra; }
                    @Override public int value() { return base + extra; }
                    public static void main(String[] args) {
                        Value defaultValue = new Main();
                        Value value = new Main(38);
                        System.out.println(defaultValue.value());
                        System.out.println(value.value());
                    }
                }
                """;
        var result = CodeBridge.createPipeline().convert(Language.JAVA, Language.CPP, source);
        assertTrue(result.successful(), result.diagnostics().toString());
        String output = result.output().orElseThrow();
        assertTrue(output.contains("Main()"), output);
        assertTrue(output.contains("Main(int extra)"), output);
        assertTrue(output.contains("make_shared<Main>()"), output);
        assertTrue(output.contains("make_shared<Main>(38)"), output);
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
