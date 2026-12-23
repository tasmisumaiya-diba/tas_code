# Clang parser migration

The default conversion route remains the existing C/C++ subset parser. The optional `clangLowering` route analyzes the original source with Clang, preprocesses the supported single-file subset, lowers the semantic model to shared IR, then uses the same conversion pipeline. `clangPreflight` only checks the source and still uses the default parser.

## Migration decision

The first candidates are scalar free functions, local scalar variables, arithmetic, comparisons, conditionals, loops, recursion and fixed local scalar arrays. `ClangParserParityTest` compares the default and Clang routes for representative programs in C → C++, C → Java, C++ → C and C++ → Java. Both generated programs are compiled and executed in Docker and compared with the source using stdout and exit code. These examples do not establish equivalence for every program in those feature families. The examples currently exercise exit codes with empty stdout.

Keep the default route until its existing regression corpus is classified and each eligible case passes the live parity gate. In particular, do not automatically retry an unsupported Clang result with the subset parser. A fallback could conceal a semantic rejection. Console format strings and stream operations, macros and includes, pointer/reference behavior, object lifetime, overloads, and target-specific numeric behavior need separate coverage. The fixed-array example passed, but broader array cases still need coverage.

Unscoped enums and static scalar globals are tested separately as Clang-only candidates because the legacy parser rejects several of these cases. Java targets still reject native enums. No default routing change has been made.

The full Maven suite passed on the Docker-enabled host with `CODEBRIDGE_REQUIRE_CLANG_TESTS=true`. The 24 migration tests passed with no skips, including explicit rejection checks for native enums targeting Java.

## Running the gate

Build `tascode-clang-frontend:1` and make `gcc:14` and `eclipse-temurin:21-jdk` available locally. From PowerShell in the project folder run

```powershell
$env:CODEBRIDGE_REQUIRE_CLANG_TESTS = 'true'
.\mvnw.cmd -o -pl codebridge-integration-tests -am '-Dtest=ClangParserParityTest' '-Dsurefire.failIfNoSpecifiedTests=false' test
Remove-Item Env:\CODEBRIDGE_REQUIRE_CLANG_TESTS
```

Without the environment variable, missing Docker or images can skip the live gate. With it, unavailable dependencies fail the test. Run the full Maven suite as well before changing the default route.
