package com.tascode.codebridge.ir;

import java.util.OptionalLong;

/** Evaluates a conservative subset of integer constant expressions. */
public final class IntegerConstantExpressions {
    private IntegerConstantExpressions() {}

    public static OptionalLong evaluate(Expression expression) {
        OptionalLong result = evaluateInteger(expression);
        return result.isPresent() && result.getAsLong() >= Integer.MIN_VALUE && result.getAsLong() <= Integer.MAX_VALUE
                ? result : OptionalLong.empty();
    }

    private static OptionalLong evaluateInteger(Expression expression) {
        try {
            if (expression instanceof LiteralExpression literal) {
                if (literal.value() instanceof Integer value) return OptionalLong.of(value);
                if (literal.value() instanceof Long value) return OptionalLong.of(value);
            }
            if (expression instanceof UnaryExpression unary) {
                OptionalLong operand = evaluate(unary.operand());
                if (operand.isEmpty()) return OptionalLong.empty();
                return switch (unary.operator()) {
                    case "+" -> operand;
                    case "-" -> OptionalLong.of(Math.negateExact(operand.getAsLong()));
                    default -> OptionalLong.empty();
                };
            }
            if (expression instanceof BinaryExpression binary) {
                OptionalLong left = evaluate(binary.left()), right = evaluate(binary.right());
                if (left.isEmpty() || right.isEmpty()) return OptionalLong.empty();
                long a = left.getAsLong(), b = right.getAsLong();
                return switch (binary.operator()) {
                    case "+" -> OptionalLong.of(Math.addExact(a, b));
                    case "-" -> OptionalLong.of(Math.subtractExact(a, b));
                    case "*" -> OptionalLong.of(Math.multiplyExact(a, b));
                    case "/" -> b == 0 || a == Long.MIN_VALUE && b == -1 ? OptionalLong.empty() : OptionalLong.of(a / b);
                    case "%" -> b == 0 || a == Long.MIN_VALUE && b == -1 ? OptionalLong.empty() : OptionalLong.of(a % b);
                    default -> OptionalLong.empty();
                };
            }
        } catch (ArithmeticException overflow) {
            return OptionalLong.empty();
        }
        return OptionalLong.empty();
    }
}
