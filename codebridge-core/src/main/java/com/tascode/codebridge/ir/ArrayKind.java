package com.tascode.codebridge.ir;

/** Source-level array/container semantics retained for target-specific lowering. */
public enum ArrayKind {
    /** Array whose source language or representation is not known by an older frontend. */
    UNSPECIFIED,
    /** C array, including a C variable-length array where permitted by the source compiler. */
    C_ARRAY,
    /** C++ built-in array. */
    CPP_ARRAY,
    /** Java heap array with Java reference and bounds behavior. */
    JAVA_ARRAY,
    /** C++ standard-library vector. */
    CPP_VECTOR
}
