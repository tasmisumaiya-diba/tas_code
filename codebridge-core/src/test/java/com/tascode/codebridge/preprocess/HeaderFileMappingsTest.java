package com.tascode.codebridge.preprocess;

import com.tascode.codebridge.language.Language;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class HeaderFileMappingsTest {
    private final HeaderFileMappings mappings = new HeaderFileMappings();

    @Test void sameLanguageKeepsRecognizedHeadersAndDeduplicates() {
        assertEquals(List.of("stdio.h", "string.h"), mappings.map(Language.C, Language.C,
                List.of("stdio.h", "stdio.h", "string.h")));
    }

    @Test void cToCppDropsBuiltinBoolHeaderAndKeepsHeadersForPreservedCFunctions() {
        assertEquals(List.of("stdio.h", "math.h"), mappings.map(Language.C, Language.CPP,
                List.of("stdio.h", "stdbool.h", "math.h")));
    }

    @Test void cppToCMapsEquivalentCRuntimeHeadersAndDropsLoweredCppOnlyHeaders() {
        assertEquals(List.of("stdio.h", "stdint.h", "math.h"), mappings.map(Language.CPP, Language.C,
                List.of("iostream", "cstdio", "cstdint", "vector", "cmath")));
    }

    @Test void standardHeadersCanBeRemovedForJavaTargetsAndCppSubsetIsExplicit() {
        assertEquals(List.of(), mappings.map(Language.CPP, Language.JAVA, List.of("iostream", "vector", "algorithm")));
        assertTrue(mappings.supportsInput(Language.CPP, "algorithm"));
        assertTrue(mappings.supportsInput(Language.C, "stdint.h"));
    }

    @Test void gnuCppUmbrellaHeaderIsRecognizedButNotForwardedToOtherLanguages() {
        assertTrue(mappings.supportsInput(Language.CPP, "bits/stdc++.h"));
        assertEquals(List.of(), mappings.map(Language.CPP, Language.C, List.of("bits/stdc++.h")));
        assertEquals(List.of(), mappings.map(Language.CPP, Language.JAVA, List.of("bits/stdc++.h")));
    }
}
