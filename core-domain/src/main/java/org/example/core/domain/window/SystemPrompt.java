package org.example.core.domain.window;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;

/** Правила агента — только из {@code classpath:prompts/system.md}; конструктора из строки нет (I-9). */
public final class SystemPrompt {

    private static final String RESOURCE = "/prompts/system.md";

    private final String text;

    private SystemPrompt(String text) {
        this.text = text;
    }

    public static SystemPrompt load() {
        try (InputStream in = SystemPrompt.class.getResourceAsStream(RESOURCE)) {
            if (in == null) {
                throw new IllegalStateException("classpath resource " + RESOURCE + " is missing");
            }
            return new SystemPrompt(new String(in.readAllBytes(), StandardCharsets.UTF_8).strip());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public String text() {
        return text;
    }
}
