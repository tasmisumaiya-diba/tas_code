package com.tascode.codebridge.ir;

import com.tascode.codebridge.diagnostic.SourceSpan;
import java.util.Objects;

/** Declaration of a one-dimensional array with an explicit size. */
public record ArrayDeclaration(int irVersion, SourceSpan sourceSpan, String elementType, String name, Expression size,
                               boolean zeroInitialize, ArrayKind kind)
        implements Statement {
    public ArrayDeclaration(int irVersion, SourceSpan sourceSpan, String elementType, String name, Expression size) {
        this(irVersion, sourceSpan, elementType, name, size, false, ArrayKind.UNSPECIFIED);
    }
    public ArrayDeclaration(int irVersion, SourceSpan sourceSpan, String elementType, String name, Expression size,
                            boolean zeroInitialize) {
        this(irVersion, sourceSpan, elementType, name, size, zeroInitialize, ArrayKind.UNSPECIFIED);
    }
    public ArrayDeclaration {
        IrVersions.requireSupported(irVersion);
        Objects.requireNonNull(sourceSpan, "sourceSpan");
        Objects.requireNonNull(elementType, "elementType");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(size, "size");
        Objects.requireNonNull(kind, "kind");
        if (elementType.isBlank() || name.isBlank()) throw new IllegalArgumentException("Array type and name are required");
        IrVersions.requireMatching(irVersion, size);
    }
}
