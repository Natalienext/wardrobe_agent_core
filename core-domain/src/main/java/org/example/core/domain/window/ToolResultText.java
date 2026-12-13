package org.example.core.domain.window;

/** Внешний текст результата вызова: попадает в окно только сообщением {@code tool} (I-9). */
public record ToolResultText(String text) {

    public ToolResultText {
        text = text == null ? "" : text;
    }
}
