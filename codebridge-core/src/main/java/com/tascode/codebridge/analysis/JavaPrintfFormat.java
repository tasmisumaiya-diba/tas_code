package com.tascode.codebridge.analysis;

import java.util.List;
import java.util.Set;

/** Translates the explicitly supported Java Formatter subset to a C printf format. */
public final class JavaPrintfFormat {
    private JavaPrintfFormat() { }

    public static String toNative(String format, List<String> types) {
        StringBuilder result = new StringBuilder();
        int argument = 0;
        for (int i = 0; i < format.length(); i++) {
            char ch = format.charAt(i);
            if (ch != '%') { result.append(ch); continue; }
            if (++i == format.length()) throw new IllegalArgumentException("Incomplete format conversion.");
            char conversion = format.charAt(i);
            if (conversion == '%') { result.append("%%"); continue; }
            if (conversion == 'n') { result.append('\n'); continue; }
            String precision = "";
            if (conversion == '.') {
                int start = ++i;
                while (i < format.length() && Character.isDigit(format.charAt(i))) i++;
                if (start == i || i == format.length() || i - start > 3)
                    throw new IllegalArgumentException("Invalid or excessive precision.");
                precision = "." + format.substring(start, i);
                conversion = format.charAt(i);
            }
            if (argument >= types.size()) throw new IllegalArgumentException("Too few format arguments.");
            String type = types.get(argument++);
            boolean valid = switch (conversion) {
                case 'd' -> precision.isEmpty() && Set.of("byte", "short", "int", "long").contains(type);
                case 'f' -> Set.of("float", "double").contains(type);
                case 's' -> precision.isEmpty() && type.equals("string");
                case 'c' -> precision.isEmpty() && type.equals("char");
                default -> false;
            };
            if (!valid) throw new IllegalArgumentException("Unsupported conversion or argument type for %" + conversion + ".");
            result.append('%').append(precision);
            if (conversion == 'd' && type.equals("long")) result.append("ll");
            result.append(conversion);
        }
        if (argument != types.size()) throw new IllegalArgumentException("Unused format arguments are outside the supported subset.");
        return result.toString();
    }
}
