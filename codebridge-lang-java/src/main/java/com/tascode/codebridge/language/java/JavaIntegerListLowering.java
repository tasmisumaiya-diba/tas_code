package com.tascode.codebridge.language.java;

import com.tascode.codebridge.diagnostic.Diagnostic;
import com.tascode.codebridge.diagnostic.Severity;
import com.tascode.codebridge.diagnostic.SourceSpan;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Normalizes a closed, local ArrayList<Integer> subset after javac attribution. */
final class JavaIntegerListLowering {
    private static final Pattern DECLARATION = Pattern.compile(
            "\\b(?:List|ArrayList)\\s*<\\s*Integer\\s*>\\s+([A-Za-z_$][\\w$]*)\\s*=\\s*new\\s+ArrayList\\s*<\\s*(?:Integer\\s*)?>\\s*\\(\\s*\\)\\s*;");
    private static final Pattern IMPORT = Pattern.compile("\\bimport\\s+java\\.util\\.(?:List|ArrayList)\\s*;");
    record Result(String source, List<Diagnostic> diagnostics) { }
    private record Edit(int start, int end, String replacement) { }

    static Result lower(String source, String syntax, JavaFrontendModel model) {
        if (!model.imports().contains("java.util.List") && !model.imports().contains("java.util.ArrayList"))
            return new Result(source, List.of());
        List<Edit> edits = new ArrayList<>();
        Matcher imports = IMPORT.matcher(syntax);
        while (imports.find()) edits.add(new Edit(imports.start(), imports.end(), ""));
        Matcher declarations = DECLARATION.matcher(syntax);
        Set<String> names = new HashSet<>();
        while (declarations.find()) {
            String name = declarations.group(1);
            if (!names.add(name)) return unsupported(source, "Shadowed list names are not supported.");
            edits.add(new Edit(declarations.start(), declarations.end(),
                    "__codebridge_int_list " + name + " = __codebridge_list_create();"));
            Pattern use = Pattern.compile("\\b" + Pattern.quote(name) + "\\b");
            Matcher uses = use.matcher(syntax);
            while (uses.find()) {
                if (uses.start() >= declarations.start() && uses.end() <= declarations.end()) continue;
                Matcher operation = Pattern.compile("\\s*\\.\\s*(add|get|set|remove|contains|indexOf|lastIndexOf|clear|size|isEmpty)\\s*\\(")
                        .matcher(syntax.substring(uses.end()));
                if (!operation.lookingAt()) return unsupported(source, "List aliases and escaping references are unsupported.");
                String method = operation.group(1);
                int open = uses.end() + operation.end() - 1;
                String marker = switch (method) {
                    case "add" -> "__codebridge_list_add";
                    case "get" -> "__codebridge_list_get";
                    case "set" -> "__codebridge_list_set";
                    case "remove" -> "__codebridge_list_remove";
                    case "contains" -> "__codebridge_list_contains";
                    case "indexOf" -> "__codebridge_list_index_of";
                    case "lastIndexOf" -> "__codebridge_list_last_index_of";
                    case "clear" -> "__codebridge_list_clear";
                    case "size" -> "__codebridge_list_size";
                    default -> "__codebridge_list_empty";
                };
                boolean noArgument = method.equals("size") || method.equals("isEmpty") || method.equals("clear");
                edits.add(new Edit(uses.start(), open + 1, marker + "(" + name + (noArgument ? "" : ", ")));
            }
        }
        if (names.isEmpty()) return unsupported(source, "Only local List<Integer> or ArrayList<Integer> initialized with an empty ArrayList are supported.");
        if (model.types().getFirst().members().stream().anyMatch(m -> m.kind().equals("METHOD")
                && !m.name().equals("<init>") && !m.modifiers().contains("static")))
            return unsupported(source, "Integer lists currently require static methods.");
        edits.sort(java.util.Comparator.comparingInt(Edit::start));
        StringBuilder result = new StringBuilder();
        int cursor = 0;
        for (Edit edit : edits) {
            if (edit.start() < cursor) return unsupported(source, "Overlapping list expressions are unsupported.");
            result.append(source, cursor, edit.start()).append(edit.replacement());
            cursor = edit.end();
        }
        return new Result(result.append(source.substring(cursor)).toString(), List.of());
    }

    private static Result unsupported(String source, String message) {
        return new Result(source, List.of(Diagnostic.at(Severity.ERROR, "CB-JAVA-LIST-UNSUPPORTED",
                message, SourceSpan.point(1, 1))));
    }
}
