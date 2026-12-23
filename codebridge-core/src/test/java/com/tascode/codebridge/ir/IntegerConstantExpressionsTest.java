package com.tascode.codebridge.ir;

import com.tascode.codebridge.diagnostic.SourceSpan;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class IntegerConstantExpressionsTest {
    private static final SourceSpan SPAN = SourceSpan.point(1, 1);
    private Expression number(int value) { return new LiteralExpression(1, SPAN, value); }
    private Expression binary(String operator, Expression left, Expression right) {
        return new BinaryExpression(1, SPAN, operator, left, right);
    }

    @Test void evaluatesOnlyRepresentableIntegerArithmetic() {
        assertEquals(51, IntegerConstantExpressions.evaluate(binary("+", number(50), number(1))).orElseThrow());
        assertEquals(6, IntegerConstantExpressions.evaluate(binary("*", number(2), number(3))).orElseThrow());
        assertTrue(IntegerConstantExpressions.evaluate(binary("/", number(1), number(0))).isEmpty());
        assertTrue(IntegerConstantExpressions.evaluate(binary("+", number(Integer.MAX_VALUE), number(1))).isEmpty());
        assertTrue(IntegerConstantExpressions.evaluate(new NameExpression(1, SPAN, "size")).isEmpty());
    }
}
