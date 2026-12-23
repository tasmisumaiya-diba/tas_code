package com.tascode.codebridge.preprocess;

import com.tascode.codebridge.ir.Program;
import com.tascode.codebridge.language.Language;
import java.io.IOException;
import java.io.InputStream;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Properties;

/** Data-driven standard-header recognition and mapping for the converter's supported subset. */
public final class HeaderFileMappings {
    private static final Properties MAPPINGS = load();

    public boolean supportsInput(Language language, String header) {
        return Boolean.parseBoolean(MAPPINGS.getProperty("supported." + language.name() + "." + header, "false"));
    }

    public List<String> map(Language source, Language target, List<String> headers) {
        LinkedHashSet<String> result = new LinkedHashSet<>();
        for (String header : headers) {
            String mapped = MAPPINGS.getProperty("map." + source.name() + "." + target.name() + "." + header);
            if (mapped == null) {
                if (source == target && supportsInput(source, header)) result.add(header);
                continue;
            }
            if (!mapped.equals("-")) {
                for (String item : mapped.split(",")) if (!item.isBlank()) result.add(item.strip());
            }
        }
        return List.copyOf(result);
    }

    public Program map(Program program, Language source, Language target) {
        List<String> mapped = map(source, target, program.includes());
        if (mapped.equals(program.includes())) return program;
        return new Program(program.irVersion(), program.sourceSpan(), program.functions(), mapped,
                program.globals(), program.enums(), program.classes());
    }

    private static Properties load() {
        Properties properties = new Properties();
        try (InputStream stream = HeaderFileMappings.class.getResourceAsStream("/codebridge/mappings/header-files.properties")) {
            if (stream == null) throw new IllegalStateException("Header mapping data is missing.");
            properties.load(stream);
            return properties;
        } catch (IOException exception) {
            throw new ExceptionInInitializerError(exception);
        }
    }
}
