package com.tascode.codebridge.language.java;

import com.tascode.codebridge.diagnostic.Diagnostic;
import com.tascode.codebridge.diagnostic.Severity;
import com.tascode.codebridge.ir.*;
import com.tascode.codebridge.language.Language;
import com.tascode.codebridge.language.LanguageGenerator;
import java.util.List;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;

/** Generates Java classes containing the supported static-method IR subset. */
public final class JavaGenerator implements LanguageGenerator {
    private final ThreadLocal<Boolean> localScannerForMain = ThreadLocal.withInitial(() -> false);

    @Override public Language language() { return Language.JAVA; }

    @Override public GenerationResult generate(IrNode root) {
        if (!(root instanceof Program program)) {
            return new GenerationResult(null, List.of(Diagnostic.withoutLocation(Severity.ERROR, "CB-GEN-JAVA-ROOT", "Java generation requires a program node.")));
        }
        for (ClassDeclaration type : program.classes()) {
            if (type.modifiers().contains("clang-aggregate")) return new GenerationResult(null, List.of(Diagnostic.at(
                    Severity.ERROR, "CB-GEN-JAVA-AGGREGATE-UNSUPPORTED",
                    "C/C++ value records cannot be translated to Java reference objects without a value and aliasing model.", type.sourceSpan())));
        }
        boolean localScanner = canUseLocalScanner(program);
        localScannerForMain.set(localScanner);
        try {
            return generateProgram(program);
        } finally {
            localScannerForMain.remove();
        }
    }

    private GenerationResult generateProgram(Program program) {
        boolean hasInput = containsIntegerInput(program) || containsCharInput(program);
        StringBuilder out = new StringBuilder();
        if (hasInput) out.append("import java.util.Scanner;\n\n");
        out.append("public class TasCodeGenerated {\n");
        for (GlobalVariableDeclaration global : program.globals()) {
            String visibility = switch (global.visibility()) {
                case "c-internal" -> "private";
                case "c-external" -> "public";
                default -> global.visibility();
            };
            out.append("    ").append(visibility.isBlank() ? "" : visibility + " ").append("static ");
            if (global.readOnly()) out.append("final ");
            out.append(javaType(global.type())).append(" ").append(global.name());
            global.initializer().ifPresent(value -> { out.append(" = "); expression(out, value); });
            out.append(";\n");
        }
        for (ClassDeclaration type : program.classes()) {
            if (type.name().equals("TasCodeGenerated")) return new GenerationResult(null, List.of(Diagnostic.at(
                    Severity.ERROR, "CB-GEN-JAVA-NESTED-NAME-UNSUPPORTED",
                    "The source class name conflicts with the generated Java wrapper name.", type.sourceSpan())));
            if (!type.nestedTypes().isEmpty() || type.superclass().isPresent()
                    || !type.interfaces().isEmpty() || !type.typeParameters().isEmpty()) {
                return new GenerationResult(null, List.of(Diagnostic.at(Severity.ERROR, "CB-GEN-JAVA-CLASS-UNSUPPORTED",
                        "The Java generator cannot yet preserve constructors, inheritance, nested classes, or generics.", type.sourceSpan())));
            }
            out.append("    public static class ").append(type.name()).append(" {\n");
            for (FieldDeclaration field : type.fields()) {
                out.append("        ").append(javaAccess(field.modifiers())).append(' ');
                if (field.modifiers().contains("static")) out.append("static ");
                if (field.modifiers().contains("final")) out.append("final ");
                out.append(javaType(field.type().name())).append(' ').append(field.name());
                field.initializer().ifPresent(value -> { out.append(" = "); expression(out, value); });
                out.append(";\n");
            }
            for (ConstructorDeclaration constructor : type.constructors()) {
                if (!constructor.parameters().isEmpty()) return new GenerationResult(null, List.of(Diagnostic.at(
                        Severity.ERROR, "CB-GEN-JAVA-CONSTRUCTOR-UNSUPPORTED",
                        "The Java generator currently supports only no-argument constructors.", constructor.sourceSpan())));
                out.append("        ").append(javaAccess(constructor.modifiers())).append(' ')
                        .append(type.name()).append("() ");
                block(out, constructor.body(), 2, false);
                out.append('\n');
            }
            for (MethodDeclaration method : type.methods()) {
                if (method.body().isEmpty()) return new GenerationResult(null, List.of(Diagnostic.at(
                        Severity.ERROR, "CB-GEN-JAVA-ABSTRACT-METHOD-UNSUPPORTED",
                        "Abstract methods need an interface or abstract class model.", method.sourceSpan())));
                out.append("        ").append(javaAccess(method.modifiers())).append(' ');
                if (method.modifiers().contains("static")) out.append("static ");
                out.append(javaType(method.returnType().name())).append(' ').append(method.name()).append('(');
                for (int i = 0; i < method.parameters().size(); i++) {
                    if (i > 0) out.append(", ");
                    Parameter parameter = method.parameters().get(i);
                    out.append(javaType(parameter.type())).append(' ').append(parameter.name());
                }
                out.append(") ");
                block(out, method.body().orElseThrow(), 2, false);
                out.append('\n');
            }
            out.append("    }\n\n");
        }
        if (!program.globals().isEmpty()) out.append("\n");
        if (hasInput && !localScannerForMain.get()) out.append("    private static final Scanner CODEBRIDGE_INPUT = new Scanner(System.in).useLocale(java.util.Locale.ROOT);\n");
        if (containsCharInput(program)) out.append("    private static char codeBridgeReadCharOr(char previous) { String next = CODEBRIDGE_INPUT.findWithinHorizon(\"(?s).\", 0); return next == null ? previous : next.charAt(0); }\n");
        try {
            for (FunctionDeclaration function : program.functions()) {
                boolean javaEntryPoint = isJavaEntryPoint(function);
                if (javaEntryPoint) out.append("    public static void main(String[] args) ");
                else {
                    out.append("    public static ").append(javaType(function.returnType())).append(' ').append(function.name()).append('(');
                    for (int i = 0; i < function.parameters().size(); i++) {
                        if (i > 0) out.append(", ");
                        Parameter parameter = function.parameters().get(i);
                        out.append(javaType(parameter.type())).append(' ').append(parameter.name());
                    }
                    out.append(") ");
                }
                block(out, function.body(), 1, javaEntryPoint);
                out.append('\n');
            }
            out.append("}\n");
            return new GenerationResult(out.toString(), List.of());
        } catch (UnsupportedOperationException exception) {
            return new GenerationResult(null, List.of(Diagnostic.withoutLocation(Severity.ERROR, "CB-GEN-JAVA-UNSUPPORTED", exception.getMessage())));
        }
    }

    private String javaType(String type) {
        if (type.endsWith("[]")) return javaType(type.substring(0, type.length() - 2)) + "[]";
        return switch (type) { case "bool", "_Bool" -> "boolean"; case "c-long" -> "long"; case "string", "String" -> "String"; default -> type; };
    }

    private boolean isPrimitive(String type) {
        return java.util.Set.of("boolean", "bool", "_Bool", "byte", "char", "short", "int", "long", "c-long", "float", "double").contains(type);
    }

    private String javaAccess(java.util.Set<String> modifiers) {
        if (modifiers.contains("private")) return "private";
        if (modifiers.contains("protected")) return "protected";
        return "public";
    }

    private boolean isJavaEntryPoint(FunctionDeclaration function) {
        return function.name().equals("main") && function.returnType().equals("int") && function.parameters().isEmpty();
    }

    private void block(StringBuilder out, BlockStatement block, int depth, boolean javaEntryPoint) {
        out.append("{\n");
        List<Statement> statements = flattenSyntheticReadBlocks(block.statements());
        Map<String, String> pendingReadDeclarations = new HashMap<>();
        boolean localScanner = javaEntryPoint && depth == 1 && localScannerForMain.get();
        if (localScanner) out.append("    ".repeat(depth + 1)).append("Scanner input = new Scanner(System.in);\n");
        for (int i = 0; i < statements.size(); i++) {
            Statement current = statements.get(i);
            if (javaEntryPoint && i == statements.size() - 1 && isZeroReturn(current)) continue;
            if (current instanceof VariableDeclaration first && first.initializer().isEmpty() && isPrimitive(first.type())) {
                int end = i;
                while (end + 1 < statements.size() && statements.get(end + 1) instanceof VariableDeclaration next
                        && next.initializer().isEmpty() && next.type().equals(first.type())) end++;
                if (end > i && allAssignedBeforeRead(statements, end + 1, i, end, first.type())) {
                    out.append("    ".repeat(depth + 1)).append(javaType(first.type())).append(' ');
                    for (int j = i; j <= end; j++) {
                        if (j > i) out.append(", ");
                        out.append(((VariableDeclaration) statements.get(j)).name());
                    }
                    out.append(";\n");
                    i = end;
                    continue;
                }
            }
            if (current instanceof VariableDeclaration variable && localScannerForMain.get()
                    && isDefaultInitializer(variable) && i + 1 < statements.size()) {
                CallExpression read = inputAssignment(statements.get(i + 1), variable.name());
                if (read != null && !referencesName(read, variable.name())) {
                    out.append("    ".repeat(depth + 1)).append(javaType(variable.type())).append(' ')
                            .append(variable.name()).append(" = ");
                    expression(out, read);
                    out.append(";\n");
                    i++;
                    continue;
                }
            }
            if (current instanceof VariableDeclaration variable && variable.initializer().isEmpty()
                    && isPrimitive(variable.type()) && canOmitPrimitiveDefault(statements, i + 1, variable.name())) {
                out.append("    ".repeat(depth + 1)).append(javaType(variable.type())).append(' ')
                        .append(variable.name()).append(";\n");
                continue;
            }
            if (current instanceof VariableDeclaration variable && isDefaultInitializer(variable)
                    && findDeferredInputAssignment(statements, i, variable.name()) >= 0) {
                if (localScannerForMain.get()) {
                    pendingReadDeclarations.put(variable.name(), variable.type());
                    continue;
                }
                if (variable.initializer().isEmpty()) {
                    out.append("    ".repeat(depth + 1)).append(javaType(variable.type())).append(' ')
                            .append(variable.name()).append(" = ").append(javaDefault(variable.type())).append(";\n");
                    continue;
                }
            }
            if (current instanceof VariableDeclaration variable && isDefaultInitializer(variable)
                    && i + 1 < statements.size() && statements.get(i + 1) instanceof IfStatement conditional) {
                IfStatement localized = localizeIntoBranch(variable, conditional, statements.subList(i + 2, statements.size()));
                if (localized != null) {
                    out.append("    ".repeat(depth + 1));
                    statement(out, localized, depth + 1, javaEntryPoint);
                    out.append('\n');
                    i++;
                    continue;
                }
            }
            if (current instanceof VariableDeclaration variable && isRemovableUnusedDefault(variable, statements, i)) continue;
            if (current instanceof ExpressionStatement first && i + 1 < statements.size()
                    && isPrintFollowedByNewline(first, statements.get(i + 1))) {
                CallExpression print = (CallExpression) first.expression();
                out.append("    ".repeat(depth + 1)).append("System.out.println(");
                expression(out, print.arguments().getFirst());
                out.append(");\n");
                i++;
                continue;
            }
            String readTarget = inputAssignmentTarget(current);
            if (readTarget != null && pendingReadDeclarations.containsKey(readTarget)) {
                out.append("    ".repeat(depth + 1)).append(javaType(pendingReadDeclarations.remove(readTarget)))
                        .append(' ').append(readTarget).append(" = ");
                expression(out, inputAssignment(current, readTarget));
                out.append(";\n");
                continue;
            }
            out.append("    ".repeat(depth + 1));
            statement(out, current, depth + 1, javaEntryPoint);
            out.append('\n');
        }
        if (localScanner && !hasNonZeroEntryReturn(block)) out.append("    ".repeat(depth + 1)).append("input.close();\n");
        out.append("    ".repeat(depth)).append('}');
    }

    private List<Statement> flattenSyntheticReadBlocks(List<Statement> source) {
        ArrayList<Statement> flattened = new ArrayList<>();
        for (Statement statement : source) {
            if (statement instanceof BlockStatement nested && isSyntheticReadBlock(nested)) flattened.addAll(nested.statements());
            else flattened.add(statement);
        }
        return List.copyOf(flattened);
    }

    private int findDeferredInputAssignment(List<Statement> statements, int declarationIndex, String name) {
        for (int i = declarationIndex + 1; i < statements.size(); i++) {
            Statement candidate = statements.get(i);
            if (name.equals(inputAssignmentTarget(candidate))) return i;
            if (referencesName(candidate, name)) return -1;
            if (candidate instanceof VariableDeclaration || inputAssignmentTarget(candidate) != null) continue;
            return -1;
        }
        return -1;
    }

    private String inputAssignmentTarget(Statement statement) {
        if (statement instanceof BlockStatement nested && nested.statements().size() == 1)
            return inputAssignmentTarget(nested.statements().getFirst());
        if (!(statement instanceof ExpressionStatement expression)
                || !(expression.expression() instanceof AssignmentExpression assignment)
                || !(assignment.target() instanceof NameExpression target)
                || !(assignment.value() instanceof CallExpression call)
                || !call.callee().startsWith("__codebridge_read_")) return null;
        return target.name();
    }

    private CallExpression inputAssignment(Statement statement, String name) {
        if (statement instanceof BlockStatement nested && nested.statements().size() == 1)
            return inputAssignment(nested.statements().getFirst(), name);
        if (!(statement instanceof ExpressionStatement expression)
                || !(expression.expression() instanceof AssignmentExpression assignment)
                || !(assignment.target() instanceof NameExpression target) || !target.name().equals(name)
                || !(assignment.value() instanceof CallExpression call)
                || !call.callee().startsWith("__codebridge_read_")) return null;
        return call;
    }

    private String javaDefault(String type) {
        return switch (type) {
            case "boolean", "bool", "_Bool" -> "false";
            case "char" -> "'\\0'";
            case "float" -> "0.0f";
            case "double" -> "0.0d";
            case "long", "c-long" -> "0L";
            default -> "0";
        };
    }

    private boolean isDefaultInitializer(VariableDeclaration variable) {
        if (variable.initializer().isEmpty()) return true;
        if (!(variable.initializer().orElseThrow() instanceof LiteralExpression literal)) return false;
        Object value = literal.value();
        return value instanceof Number number && number.doubleValue() == 0.0d
                || Boolean.FALSE.equals(value) || Character.valueOf('\0').equals(value);
    }

    private boolean isRemovableUnusedDefault(VariableDeclaration variable, List<Statement> statements, int index) {
        if (variable.initializer().isEmpty() || !isDefaultInitializer(variable)) return false;
        for (int i = index + 1; i < statements.size(); i++)
            if (referencesName(statements.get(i), variable.name())) return false;
        return true;
    }

    private IfStatement localizeIntoBranch(VariableDeclaration variable, IfStatement conditional, List<Statement> following) {
        String name = variable.name();
        if (referencesName(conditional.condition(), name)
                || conditional.elseBranch().map(branch -> referencesName(branch, name)).orElse(false)
                || following.stream().anyMatch(statement -> referencesName(statement, name))) return null;
        Statement rewritten = initializeAtBranchStart(conditional.thenBranch(), variable);
        if (rewritten == null) return null;
        return new IfStatement(conditional.irVersion(), conditional.sourceSpan(), conditional.condition(), rewritten, conditional.elseBranch());
    }

    private Statement initializeAtBranchStart(Statement branch, VariableDeclaration variable) {
        String name = variable.name();
        if (branch instanceof BlockStatement nested && !nested.statements().isEmpty()) {
            Statement first = nested.statements().getFirst();
            if (!(first instanceof ExpressionStatement expression)
                    || !(expression.expression() instanceof AssignmentExpression assignment)
                    || !(assignment.target() instanceof NameExpression target) || !target.name().equals(name)
                    || referencesName(assignment.value(), name)) return null;
            VariableDeclaration initialized = new VariableDeclaration(variable.irVersion(), variable.sourceSpan(),
                    name, variable.type(), java.util.Optional.of(assignment.value()));
            ArrayList<Statement> replacement = new ArrayList<>(nested.statements());
            replacement.set(0, initialized);
            return new BlockStatement(nested.irVersion(), nested.sourceSpan(), replacement);
        }
        if (branch instanceof ExpressionStatement expression
                && expression.expression() instanceof AssignmentExpression assignment
                && assignment.target() instanceof NameExpression target && target.name().equals(name)
                && !referencesName(assignment.value(), name)) {
            return new VariableDeclaration(variable.irVersion(), variable.sourceSpan(), name, variable.type(),
                    java.util.Optional.of(assignment.value()));
        }
        return null;
    }

    private boolean referencesName(Statement statement, String name) {
        if (statement instanceof BlockStatement block) return block.statements().stream().anyMatch(child -> referencesName(child, name));
        if (statement instanceof VariableDeclaration variable) return variable.initializer().map(value -> referencesName(value, name)).orElse(false);
        if (statement instanceof ArrayDeclaration array) return referencesName(array.size(), name);
        if (statement instanceof ExpressionStatement expression) return referencesName(expression.expression(), name);
        if (statement instanceof ReturnStatement returned) return returned.value().map(value -> referencesName(value, name)).orElse(false);
        if (statement instanceof IfStatement conditional) return referencesName(conditional.condition(), name)
                || referencesName(conditional.thenBranch(), name) || conditional.elseBranch().map(child -> referencesName(child, name)).orElse(false);
        if (statement instanceof WhileStatement loop) return referencesName(loop.condition(), name) || referencesName(loop.body(), name);
        if (statement instanceof DoWhileStatement loop) return referencesName(loop.condition(), name) || referencesName(loop.body(), name);
        if (statement instanceof ForStatement loop) return loop.initializer().map(child -> referencesName(child, name)).orElse(false)
                || loop.condition().map(value -> referencesName(value, name)).orElse(false)
                || loop.update().map(value -> referencesName(value, name)).orElse(false) || referencesName(loop.body(), name);
        return false;
    }

    private boolean referencesName(Expression expression, String name) {
        if (expression instanceof CastExpression cast) return referencesName(cast.operand(), name);
        if (expression instanceof NameExpression reference) return reference.name().equals(name);
        if (expression instanceof BinaryExpression binary) return referencesName(binary.left(), name) || referencesName(binary.right(), name);
        if (expression instanceof AssignmentExpression assignment) return referencesName(assignment.target(), name) || referencesName(assignment.value(), name);
        if (expression instanceof UnaryExpression unary) return referencesName(unary.operand(), name);
        if (expression instanceof UpdateExpression update) return update.target().name().equals(name);
        if (expression instanceof ArrayAccessExpression access) return referencesName(access.array(), name) || referencesName(access.index(), name);
        if (expression instanceof CallExpression call) return call.arguments().stream().anyMatch(argument -> referencesName(argument, name));
        return false;
    }

    private boolean isSyntheticReadBlock(BlockStatement block) {
        return !block.statements().isEmpty() && block.statements().stream().allMatch(statement ->
                statement instanceof ExpressionStatement expression
                        && expression.expression() instanceof AssignmentExpression assignment
                        && assignment.value() instanceof CallExpression call
                        && call.callee().startsWith("__codebridge_read_"));
    }

    private boolean isPrintFollowedByNewline(ExpressionStatement first, Statement second) {
        if (!(first.expression() instanceof CallExpression print) || !print.callee().equals("System.out.print")
                || print.arguments().size() != 1 || !(second instanceof ExpressionStatement newlineStatement)
                || !(newlineStatement.expression() instanceof CallExpression newline)
                || !newline.callee().equals("System.out.print") || newline.arguments().size() != 1
                || !(newline.arguments().getFirst() instanceof LiteralExpression literal)) return false;
        return "\n".equals(literal.value());
    }

    private boolean hasNonZeroEntryReturn(BlockStatement block) {
        return block.statements().stream().anyMatch(this::hasNonZeroReturn);
    }

    private boolean hasNonZeroReturn(Statement statement) {
        if (statement instanceof ReturnStatement) return !isZeroReturn(statement);
        if (statement instanceof BlockStatement block) return block.statements().stream().anyMatch(this::hasNonZeroReturn);
        if (statement instanceof IfStatement conditional) return hasNonZeroReturn(conditional.thenBranch())
                || conditional.elseBranch().map(this::hasNonZeroReturn).orElse(false);
        if (statement instanceof WhileStatement loop) return hasNonZeroReturn(loop.body());
        if (statement instanceof DoWhileStatement loop) return hasNonZeroReturn(loop.body());
        if (statement instanceof ForStatement loop) return hasNonZeroReturn(loop.body());
        return false;
    }

    private boolean canUseLocalScanner(Program program) {
        FunctionDeclaration main = program.functions().stream().filter(this::isJavaEntryPoint).findFirst().orElse(null);
        if (main == null || !containsIntegerInput(main.body()) || containsCharInput(program)) return false;
        return program.functions().stream().filter(function -> function != main)
                .noneMatch(function -> containsIntegerInput(function.body()));
    }

    private boolean isZeroReturn(Statement statement) {
        if (!(statement instanceof ReturnStatement returned) || returned.value().isEmpty()) return false;
        Expression value = returned.value().orElseThrow();
        return value instanceof LiteralExpression literal
                && literal.value() instanceof Number number && number.doubleValue() == 0.0d;
    }

    private void statement(StringBuilder out, Statement statement, int depth, boolean javaEntryPoint) {
        if (statement instanceof BlockStatement block) block(out, block, depth, javaEntryPoint);
        else if (statement instanceof ArrayDeclaration array) {
            out.append(javaType(array.elementType())).append("[] ").append(array.name()).append(" = new ")
                    .append(javaType(array.elementType())).append('[');
            expression(out, array.size()); out.append("];");
        } else if (statement instanceof VariableDeclaration variable) {
            out.append(javaType(variable.type())).append(' ').append(variable.name());
            if (variable.initializer().isPresent()) {
                out.append(" = "); expression(out, variable.initializer().orElseThrow());
            } else {
                String defaultValue = switch (variable.type()) {
                    case "int", "long", "short", "byte" -> "0";
                    case "float" -> "0.0f";
                    case "double" -> "0.0d";
                    case "char" -> "'\\0'";
                    case "bool", "_Bool", "boolean" -> "false";
                    default -> null;
                };
                if (defaultValue != null) out.append(" = ").append(defaultValue);
            }
            out.append(';');
        } else if (statement instanceof ExpressionStatement expressionStatement) {
            statementExpression(out, expressionStatement.expression()); out.append(';');
        } else if (statement instanceof ReturnStatement returned) {
            if (javaEntryPoint) {
                if (returned.value().isEmpty() || isZeroReturn(statement)) out.append("return;");
                else { out.append("System.exit("); expression(out, returned.value().orElseThrow()); out.append("); return;"); }
            } else {
                out.append("return"); returned.value().ifPresent(value -> { out.append(' '); expression(out, value); }); out.append(';');
            }
        } else if (statement instanceof BreakStatement) {
            out.append("break;");
        } else if (statement instanceof ContinueStatement) {
            out.append("continue;");
        } else if (statement instanceof ForStatement loop) {
            out.append("for (");
            loop.initializer().ifPresent(initializer -> {
                if (initializer instanceof VariableDeclaration variable) {
                    out.append(javaType(variable.type())).append(' ').append(variable.name());
                    variable.initializer().ifPresent(value -> { out.append(" = "); expression(out, value); });
                } else if (initializer instanceof ExpressionStatement expressionStatement) {
                    expression(out, expressionStatement.expression());
                } else throw new UnsupportedOperationException("Unsupported Java for initializer");
            });
            out.append("; "); loop.condition().ifPresent(value -> expression(out, value));
            out.append("; "); loop.update().ifPresent(value -> statementExpression(out, value));
            out.append(") "); statement(out, loop.body(), depth, javaEntryPoint);
        } else if (statement instanceof IfStatement conditional) {
            out.append("if ("); expression(out, conditional.condition()); out.append(") ");
            statement(out, conditional.thenBranch(), depth, javaEntryPoint);
            conditional.elseBranch().ifPresent(branch -> { out.append(" else "); statement(out, branch, depth, javaEntryPoint); });
        } else if (statement instanceof DoWhileStatement loop) {
            out.append("do "); statement(out, loop.body(), depth, javaEntryPoint);
            out.append(" while ("); expression(out, loop.condition()); out.append(");");
        } else if (statement instanceof WhileStatement loop) {
            out.append("while ("); expression(out, loop.condition()); out.append(") ");
            statement(out, loop.body(), depth, javaEntryPoint);
        } else throw new UnsupportedOperationException("Unsupported Java statement node: " + statement.getClass().getSimpleName());
    }

    /** Leaves a local uninitialized when the following Java control flow assigns it before every read. */
    private boolean canOmitPrimitiveDefault(List<Statement> following, int start, String name) {
        return analyzeFollowing(following, start, name, false).valid();
    }

    private boolean allAssignedBeforeRead(List<Statement> statements, int followingStart,
                                          int declarationStart, int declarationEnd, String type) {
        for (int i = declarationStart; i <= declarationEnd; i++) {
            VariableDeclaration variable = (VariableDeclaration) statements.get(i);
            if (!variable.type().equals(type) || !canOmitPrimitiveDefault(statements, followingStart, variable.name())) return false;
        }
        return true;
    }

    private AssignmentFlow analyzeFollowing(List<Statement> statements, int start, String name, boolean assigned) {
        boolean current = assigned;
        for (int i = start; i < statements.size(); i++) {
            AssignmentFlow flow = analyzeStatement(statements.get(i), name, current);
            if (!flow.valid()) return flow;
            current = flow.assigned();
        }
        return new AssignmentFlow(true, current);
    }

    private AssignmentFlow analyzeStatement(Statement statement, String name, boolean assigned) {
        if (statement instanceof BlockStatement block) return analyzeFollowing(block.statements(), 0, name, assigned);
        if (statement instanceof VariableDeclaration variable) {
            if (variable.name().equals(name)) return new AssignmentFlow(false, assigned);
            return variable.initializer().map(value -> analyzeExpression(value, name, assigned))
                    .orElseGet(() -> new AssignmentFlow(true, assigned));
        }
        if (statement instanceof ArrayDeclaration array) return analyzeExpression(array.size(), name, assigned);
        if (statement instanceof ExpressionStatement expression) return analyzeExpression(expression.expression(), name, assigned);
        if (statement instanceof ReturnStatement returned) return returned.value()
                .map(value -> analyzeExpression(value, name, assigned)).orElseGet(() -> new AssignmentFlow(true, assigned));
        if (statement instanceof IfStatement conditional) {
            AssignmentFlow condition = analyzeExpression(conditional.condition(), name, assigned);
            if (!condition.valid()) return condition;
            AssignmentFlow thenFlow = analyzeStatement(conditional.thenBranch(), name, condition.assigned());
            AssignmentFlow elseFlow = conditional.elseBranch()
                    .map(branch -> analyzeStatement(branch, name, condition.assigned()))
                    .orElse(new AssignmentFlow(true, condition.assigned()));
            return new AssignmentFlow(thenFlow.valid() && elseFlow.valid(), thenFlow.assigned() && elseFlow.assigned());
        }
        if (statement instanceof ForStatement loop) {
            AssignmentFlow beforeLoop = loop.initializer().map(initializer -> analyzeStatement(initializer, name, assigned))
                    .orElse(new AssignmentFlow(true, assigned));
            if (!beforeLoop.valid()) return beforeLoop;
            AssignmentFlow condition = loop.condition().map(value -> analyzeExpression(value, name, beforeLoop.assigned()))
                    .orElse(beforeLoop);
            if (!condition.valid()) return condition;
            AssignmentFlow body = analyzeStatement(loop.body(), name, condition.assigned());
            if (!body.valid()) return body;
            AssignmentFlow update = loop.update().map(value -> analyzeExpression(value, name, body.assigned()))
                    .orElse(body);
            return new AssignmentFlow(update.valid(), condition.assigned()); // the loop may run zero times
        }
        if (statement instanceof WhileStatement loop) {
            AssignmentFlow condition = analyzeExpression(loop.condition(), name, assigned);
            if (!condition.valid()) return condition;
            AssignmentFlow body = analyzeStatement(loop.body(), name, condition.assigned());
            return new AssignmentFlow(body.valid(), assigned); // the loop may run zero times
        }
        if (statement instanceof DoWhileStatement loop) {
            AssignmentFlow body = analyzeStatement(loop.body(), name, assigned);
            return body.valid() ? analyzeExpression(loop.condition(), name, body.assigned()) : body;
        }
        if (referencesName(statement, name)) return new AssignmentFlow(false, assigned);
        return new AssignmentFlow(true, assigned);
    }

    private AssignmentFlow analyzeExpression(Expression expression, String name, boolean assigned) {
        if (expression instanceof NameExpression reference)
            return new AssignmentFlow(!reference.name().equals(name) || assigned, assigned);
        if (expression instanceof AssignmentExpression assignment) {
            if (assignment.target() instanceof NameExpression target && target.name().equals(name)
                    && assignment.value() instanceof CallExpression read
                    && localScannerForMain.get() && !read.callee().equals("__codebridge_read_char")
                    && read.callee().startsWith("__codebridge_read_")
                    && read.arguments().size() == 1 && read.arguments().getFirst() instanceof NameExpression destination
                    && destination.name().equals(name)) return new AssignmentFlow(true, true);
            AssignmentFlow value = analyzeExpression(assignment.value(), name, assigned);
            if (!value.valid()) return value;
            if (assignment.target() instanceof NameExpression target && target.name().equals(name))
                return new AssignmentFlow(true, true);
            return analyzeExpression(assignment.target(), name, value.assigned());
        }
        if (expression instanceof BinaryExpression binary) {
            AssignmentFlow left = analyzeExpression(binary.left(), name, assigned);
            return left.valid() ? analyzeExpression(binary.right(), name, left.assigned()) : left;
        }
        if (expression instanceof CastExpression cast) return analyzeExpression(cast.operand(), name, assigned);
        if (expression instanceof UnaryExpression unary) return analyzeExpression(unary.operand(), name, assigned);
        if (expression instanceof UpdateExpression update)
            return new AssignmentFlow(!update.target().name().equals(name) || assigned, assigned);
        if (expression instanceof ArrayAccessExpression access) {
            AssignmentFlow array = analyzeExpression(access.array(), name, assigned);
            return array.valid() ? analyzeExpression(access.index(), name, array.assigned()) : array;
        }
        if (expression instanceof CallExpression call) {
            boolean current = assigned;
            for (Expression argument : call.arguments()) {
                AssignmentFlow flow = analyzeExpression(argument, name, current);
                if (!flow.valid()) return flow;
                current = flow.assigned();
            }
            return new AssignmentFlow(true, current);
        }
        return new AssignmentFlow(true, assigned);
    }

    private record AssignmentFlow(boolean valid, boolean assigned) { }

    private void statementExpression(StringBuilder out, Expression expression) {
        if (expression instanceof AssignmentExpression assignment) {
            expression(out, assignment.target()); out.append(" = "); expression(out, assignment.value());
        } else if (expression instanceof UpdateExpression update) {
            if (update.prefix()) out.append(update.operator());
            out.append(update.target().name());
            if (!update.prefix()) out.append(update.operator());
        } else expression(out, expression);
    }
    private String characterLiteral(char value) {
        return switch (value) {
            case '\n' -> "'\\n'"; case '\r' -> "'\\r'"; case '\t' -> "'\\t'";
            case '\b' -> "'\\b'"; case '\f' -> "'\\f'"; case '\\' -> "'\\\\'";
            case '\'' -> "'\\''"; case '"' -> "'\"'";
            default -> "'" + value + "'";
        };
    }
    private String quoteString(String value) {
        StringBuilder out = new StringBuilder("\"");
        for (char c : value.toCharArray()) {
            switch (c) {
                case 92 -> out.append("\\\\");
                case '"' -> out.append("\\\"");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                default -> out.append(c);
            }
        }
        return out.append('"').toString();
    }
    private boolean containsCharInput(Program program) {
        return program.functions().stream().anyMatch(function -> containsCharInput(function.body()));
    }
    private boolean containsCharInput(Statement statement) {
        if (statement instanceof BlockStatement block) return block.statements().stream().anyMatch(this::containsCharInput);
        if (statement instanceof ExpressionStatement expression) return containsCharInput(expression.expression());
        if (statement instanceof IfStatement conditional) return containsCharInput(conditional.thenBranch()) || conditional.elseBranch().map(this::containsCharInput).orElse(false);
        if (statement instanceof WhileStatement loop) return containsCharInput(loop.body());
        if (statement instanceof DoWhileStatement loop) return containsCharInput(loop.body());
        if (statement instanceof ForStatement loop) return loop.initializer().map(this::containsCharInput).orElse(false) || containsCharInput(loop.body());
        return false;
    }
    private boolean containsCharInput(Expression expression) {
        if (expression instanceof CallExpression call) return call.callee().equals("__codebridge_read_char") || call.arguments().stream().anyMatch(this::containsCharInput);
        if (expression instanceof AssignmentExpression assignment) return containsCharInput(assignment.target()) || containsCharInput(assignment.value());
        return false;
    }
    private boolean containsIntegerInput(Program program) {
        return program.functions().stream().anyMatch(function -> containsIntegerInput(function.body()));
    }
    private boolean containsIntegerInput(Statement statement) {
        if (statement instanceof BlockStatement block) return block.statements().stream().anyMatch(this::containsIntegerInput);
        if (statement instanceof VariableDeclaration variable) return variable.initializer().map(this::containsIntegerInput).orElse(false);
        if (statement instanceof ExpressionStatement expression) return containsIntegerInput(expression.expression());
        if (statement instanceof ReturnStatement returned) return returned.value().map(this::containsIntegerInput).orElse(false);
        if (statement instanceof IfStatement conditional) return conditional.elseBranch().map(this::containsIntegerInput).orElse(false)
                || containsIntegerInput(conditional.thenBranch());
        if (statement instanceof WhileStatement loop) return containsIntegerInput(loop.body());
        if (statement instanceof DoWhileStatement loop) return containsIntegerInput(loop.body());
        if (statement instanceof ForStatement loop) return loop.initializer().map(this::containsIntegerInput).orElse(false) || containsIntegerInput(loop.body());
        return false;
    }
    private boolean containsIntegerInput(Expression expression) {
        if (expression instanceof CallExpression call) return call.callee().startsWith("__codebridge_read_") || call.arguments().stream().anyMatch(this::containsIntegerInput);
        if (expression instanceof AssignmentExpression assignment) return containsIntegerInput(assignment.target()) || containsIntegerInput(assignment.value());
        return false;
    }
    private void expression(StringBuilder out, Expression expression) {
        expression(out, expression, 0, false);
    }

    private void expression(StringBuilder out, Expression expression, int parentPrecedence, boolean rightChild) {
        int ownPrecedence = precedence(expression);
        boolean parenthesize = ownPrecedence < parentPrecedence
                || (rightChild && ownPrecedence == parentPrecedence && expression instanceof BinaryExpression);
        if (parenthesize) out.append('(');
        if (expression instanceof LiteralExpression literal) {
            if (literal.value() instanceof String value) out.append(quoteString(value));
            else if (literal.value() instanceof Boolean value) out.append(value);
            else if (literal.value() instanceof Character value) out.append(characterLiteral(value));
            else { out.append(literal.value()); if (literal.value() instanceof Long) out.append("L"); if (literal.value() instanceof Float) out.append("f"); }
        } else if (expression instanceof CastExpression cast) {
            out.append("(").append(cast.targetType()).append(") (");
            expression(out, cast.operand(), 0, false);
            out.append(')');
        } else if (expression instanceof NameExpression name) out.append(name.name());
        else if (expression instanceof BinaryExpression binary) {
            int precedence = precedence(binary);
            expression(out, binary.left(), precedence, false);
            out.append(' ').append(binary.operator()).append(' ');
            expression(out, binary.right(), precedence, true);
        } else if (expression instanceof ArrayAccessExpression access) {
            expression(out, access.array()); out.append('['); expression(out, access.index()); out.append(']');
        } else if (expression instanceof AssignmentExpression assignment) {
            expression(out, assignment.target(), precedence(assignment), false); out.append(" = ");
            expression(out, assignment.value(), precedence(assignment), true);
        } else if (expression instanceof UpdateExpression update) {
            if (update.prefix()) out.append(update.operator());
            out.append(update.target().name());
            if (!update.prefix()) out.append(update.operator());
        } else if (expression instanceof UnaryExpression unary) {
            out.append(unary.operator()); expression(out, unary.operand(), precedence(unary), true);
        } else if (expression instanceof CallExpression call) {
            if (call.callee().startsWith("__codebridge_read_")) {
                String scanner = localScannerForMain.get() ? "input" : "CODEBRIDGE_INPUT";
                if (call.callee().equals("__codebridge_read_token_char")) {
                    if (localScannerForMain.get()) out.append(scanner).append(".next().charAt(0)");
                    else {
                        out.append('(').append(scanner).append(".hasNext() ? ").append(scanner).append(".next().charAt(0) : ");
                        expression(out, call.arguments().getFirst()); out.append(')');
                    }
                    return;
                }                if (call.callee().equals("__codebridge_read_char")) {
                    out.append("codeBridgeReadCharOr("); expression(out, call.arguments().getFirst()); out.append(')'); return;
                }
                if (call.callee().equals("__codebridge_read_string")) {
                    if (localScannerForMain.get()) out.append(scanner).append(".next()");
                    else out.append('(').append(scanner).append(".hasNext() ? ").append(scanner).append(".next() : \"\")");
                    return;
                }
                String suffix = switch (call.callee()) { case "__codebridge_read_float" -> "Float"; case "__codebridge_read_double" -> "Double"; default -> "Int"; };
                if (localScannerForMain.get()) out.append(scanner).append(".next").append(suffix).append("()");
                else {
                    out.append('(').append(scanner).append(".hasNext").append(suffix).append("() ? ")
                            .append(scanner).append(".next").append(suffix).append("() : ");
                    expression(out, call.arguments().getFirst()); out.append(')');
                }
                return;
            }
            out.append(call.callee()).append('(');
            for (int i = 0; i < call.arguments().size(); i++) {
                if (i > 0) out.append(", ");
                expression(out, call.arguments().get(i));
            }
            out.append(')');
        } else throw new UnsupportedOperationException("Unsupported Java expression node: " + expression.getClass().getSimpleName());
        if (parenthesize) out.append(')');
    }

    private int precedence(Expression expression) {
        if (expression instanceof AssignmentExpression) return 1;
        if (expression instanceof BinaryExpression binary) return switch (binary.operator()) {
            case "||" -> 2;
            case "&&" -> 3;
            case "|" -> 4;
            case "^" -> 5;
            case "&" -> 6;
            case "==", "!=" -> 7;
            case "<", "<=", ">", ">=" -> 8;
            case "<<", ">>", ">>>" -> 9;
            case "+", "-" -> 10;
            case "*", "/", "%" -> 11;
            default -> 1;
        };
        if (expression instanceof UnaryExpression) return 12;
        if (expression instanceof UpdateExpression) return 13;
        return 14;
    }
}
