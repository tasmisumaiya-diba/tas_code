package com.tascode.codebridge.analysis;

import com.tascode.codebridge.diagnostic.Diagnostic;
import com.tascode.codebridge.diagnostic.Severity;
import com.tascode.codebridge.ir.*;
import com.tascode.codebridge.language.Language;
import java.util.*;

/** Enforces the string subset that can be represented by immutable C string literals. */
public final class StringFeatureAnalyzer {
    public List<Diagnostic> analyze(Program program, Language target) {
        return analyze(program, Language.JAVA, target);
    }

    public List<Diagnostic> analyze(Program program, Language source, Language target) {
        if (target != Language.C) return List.of();
        if (source != Language.CPP) {
            if (!containsString(program)) return List.of();
            return List.of(Diagnostic.at(Severity.ERROR, "CB-UNSUP-STRING-C",
                    "String values are supported for C output only from the restricted C++ read-only string subset.", program.sourceSpan()));
        }

        List<Diagnostic> diagnostics = new ArrayList<>();
        for (FunctionDeclaration function : program.functions()) {
            if (stringType(function.returnType()) || function.parameters().stream().anyMatch(p -> stringType(p.type()))) {
                diagnostics.add(Diagnostic.at(Severity.ERROR, "CB-CPP-C-STRING-SIGNATURE",
                        "C++ std::string function parameters and return values need ownership and lifetime handling that the C subset does not provide.",
                        function.sourceSpan()));
            }
            Map<String, String> locals = new HashMap<>();
            function.parameters().forEach(p -> locals.put(p.name(), p.type()));
            collectLocals(function.body(), locals);
            inspectStatement(function.body(), locals, diagnostics);
        }
        return List.copyOf(diagnostics);
    }

    private void collectLocals(Statement statement, Map<String, String> locals) {
        if (statement instanceof BlockStatement block) block.statements().forEach(s -> collectLocals(s, locals));
        else if (statement instanceof VariableDeclaration variable) locals.put(variable.name(), variable.type());
        else if (statement instanceof ArrayDeclaration array) locals.put(array.name(), array.elementType() + "[]");
        else if (statement instanceof IfStatement conditional) {
            collectLocals(conditional.thenBranch(), locals);
            conditional.elseBranch().ifPresent(s -> collectLocals(s, locals));
        } else if (statement instanceof WhileStatement loop) collectLocals(loop.body(), locals);
        else if (statement instanceof DoWhileStatement loop) collectLocals(loop.body(), locals);
        else if (statement instanceof ForStatement loop) {
            loop.initializer().ifPresent(s -> collectLocals(s, locals));
            collectLocals(loop.body(), locals);
        }
    }

    private void inspectStatement(Statement statement, Map<String, String> locals, List<Diagnostic> diagnostics) {
        if (statement instanceof BlockStatement block) block.statements().forEach(s -> inspectStatement(s, locals, diagnostics));
        else if (statement instanceof VariableDeclaration variable) {
            if (stringType(variable.type()) && variable.initializer().isPresent()
                    && !(variable.initializer().orElseThrow() instanceof LiteralExpression literal && literal.value() instanceof String)) {
                error("CB-CPP-C-STRING-INITIALIZER",
                        "Only an empty or string-literal-initialized std::string can be represented by a read-only C string.",
                        variable.sourceSpan(), diagnostics);
            }
            variable.initializer().ifPresent(e -> inspectExpression(e, stringType(variable.type()), locals, diagnostics));
        } else if (statement instanceof ArrayDeclaration array) {
            if (stringType(array.elementType())) error("CB-CPP-C-STRING-ARRAY",
                    "std::string arrays need per-element storage and initialization; they are not supported for C output.", array.sourceSpan(), diagnostics);
            inspectExpression(array.size(), false, locals, diagnostics);
        } else if (statement instanceof ReturnStatement returned) returned.value().ifPresent(e -> inspectExpression(e, false, locals, diagnostics));
        else if (statement instanceof ExpressionStatement expression) inspectExpression(expression.expression(), false, locals, diagnostics);
        else if (statement instanceof IfStatement conditional) {
            inspectExpression(conditional.condition(), false, locals, diagnostics);
            inspectStatement(conditional.thenBranch(), locals, diagnostics);
            conditional.elseBranch().ifPresent(s -> inspectStatement(s, locals, diagnostics));
        } else if (statement instanceof WhileStatement loop) {
            inspectExpression(loop.condition(), false, locals, diagnostics); inspectStatement(loop.body(), locals, diagnostics);
        } else if (statement instanceof DoWhileStatement loop) {
            inspectStatement(loop.body(), locals, diagnostics); inspectExpression(loop.condition(), false, locals, diagnostics);
        } else if (statement instanceof ForStatement loop) {
            loop.initializer().ifPresent(s -> inspectStatement(s, locals, diagnostics));
            loop.condition().ifPresent(e -> inspectExpression(e, false, locals, diagnostics));
            loop.update().ifPresent(e -> inspectExpression(e, false, locals, diagnostics));
            inspectStatement(loop.body(), locals, diagnostics);
        }
    }

    private void inspectExpression(Expression expression, boolean outputPosition, Map<String, String> locals,
                                   List<Diagnostic> diagnostics) {
        if (expression instanceof LiteralExpression literal && literal.value() instanceof String) {
            if (!outputPosition) error("CB-CPP-C-STRING-OPERATION",
                    "C++ string literals are supported only as read-only string initializers or direct console output.", expression.sourceSpan(), diagnostics);
        } else if (expression instanceof NameExpression name && stringType(locals.getOrDefault(name.name(), ""))) {
            if (!outputPosition) error("CB-CPP-C-STRING-OPERATION",
                    "This std::string use requires copying, mutation, comparison, or lifetime behavior not represented by the C string mapping.", expression.sourceSpan(), diagnostics);
        } else if (expression instanceof BinaryExpression binary) {
            inspectExpression(binary.left(), false, locals, diagnostics);
            inspectExpression(binary.right(), false, locals, diagnostics);
        } else if (expression instanceof UnaryExpression unary) inspectExpression(unary.operand(), false, locals, diagnostics);
        else if (expression instanceof AssignmentExpression assignment) {
            inspectExpression(assignment.target(), false, locals, diagnostics);
            inspectExpression(assignment.value(), false, locals, diagnostics);
        } else if (expression instanceof ArrayAccessExpression access) {
            inspectExpression(access.array(), false, locals, diagnostics);
            inspectExpression(access.index(), false, locals, diagnostics);
        } else if (expression instanceof CallExpression call) {
            boolean directOutput = call.callee().equals("__codebridge_cout") || call.callee().equals("puts") || call.callee().equals("printf");
            for (Expression argument : call.arguments()) {
                boolean stringOutput = directOutput && (argument instanceof LiteralExpression literal && literal.value() instanceof String
                        || argument instanceof NameExpression name && stringType(locals.getOrDefault(name.name(), "")));
                if (argument instanceof CallExpression endl && endl.callee().equals("__codebridge_endl")) continue;
                inspectExpression(argument, stringOutput, locals, diagnostics);
            }
        }
    }

    private boolean containsString(Program program) {
        for (FunctionDeclaration function : program.functions()) {
            if (stringType(function.returnType()) || function.parameters().stream().anyMatch(p -> stringType(p.type()))
                    || containsString(function.body())) return true;
        }
        return false;
    }
    private boolean containsString(Statement statement) {
        if (statement instanceof BlockStatement block) return block.statements().stream().anyMatch(this::containsString);
        if (statement instanceof VariableDeclaration variable) return stringType(variable.type()) || variable.initializer().map(this::containsString).orElse(false);
        if (statement instanceof ArrayDeclaration array) return stringType(array.elementType());
        if (statement instanceof ReturnStatement returned) return returned.value().map(this::containsString).orElse(false);
        if (statement instanceof ExpressionStatement expression) return containsString(expression.expression());
        if (statement instanceof IfStatement conditional) return containsString(conditional.condition()) || containsString(conditional.thenBranch()) || conditional.elseBranch().map(this::containsString).orElse(false);
        if (statement instanceof WhileStatement loop) return containsString(loop.condition()) || containsString(loop.body());
        if (statement instanceof DoWhileStatement loop) return containsString(loop.body()) || containsString(loop.condition());
        if (statement instanceof ForStatement loop) return loop.initializer().map(this::containsString).orElse(false) || loop.condition().map(this::containsString).orElse(false) || loop.update().map(this::containsString).orElse(false) || containsString(loop.body());
        return false;
    }
    private boolean containsString(Expression expression) {
        if (expression instanceof LiteralExpression literal) return literal.value() instanceof String;
        if (expression instanceof BinaryExpression binary) return containsString(binary.left()) || containsString(binary.right());
        if (expression instanceof UnaryExpression unary) return containsString(unary.operand());
        if (expression instanceof AssignmentExpression assignment) return containsString(assignment.target()) || containsString(assignment.value());
        if (expression instanceof ArrayAccessExpression access) return containsString(access.array()) || containsString(access.index());
        if (expression instanceof CallExpression call) {
            if (Set.of("printf", "puts", "scanf", "System.out.printf", "System.out.println", "System.out.print").contains(call.callee())) return false;
            return call.arguments().stream().anyMatch(this::containsString);
        }
        return false;
    }
    private boolean stringType(String type) { return type.equals("string") || type.equals("String"); }
    private void error(String code, String message, IrNode node, List<Diagnostic> diagnostics) {
        diagnostics.add(Diagnostic.at(Severity.ERROR, code, message, node.sourceSpan()));
    }
    private void error(String code, String message, com.tascode.codebridge.diagnostic.SourceSpan span,
                       List<Diagnostic> diagnostics) {
        diagnostics.add(Diagnostic.at(Severity.ERROR, code, message, span));
    }
}
