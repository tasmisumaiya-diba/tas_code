package com.tascode.codebridge.ir;

import com.tascode.codebridge.diagnostic.SourceSpan;
import java.util.Objects;
import java.util.Set;

/** A scalar value conversion, including conversions inserted by the source compiler. */
public record CastExpression(int irVersion, SourceSpan sourceSpan, String targetType,
                             Expression operand, boolean implicit) implements Expression {
    public CastExpression {
        IrVersions.requireSupported(irVersion);
        Objects.requireNonNull(sourceSpan);
        Objects.requireNonNull(operand);
        if (!Set.of("int", "float", "double").contains(targetType))
            throw new IllegalArgumentException("Unsupported scalar conversion target: " + targetType);
        IrVersions.requireMatching(irVersion, operand);
    }
}
