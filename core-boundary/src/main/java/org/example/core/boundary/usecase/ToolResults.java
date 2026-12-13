package org.example.core.boundary.usecase;

/** Тексты для сообщения {@code tool}, которые формирует само ядро (раздел 14 design: {@code {"error_code","error"}}). */
final class ToolResults {

    private ToolResults() {
    }

    static String error(String code, String message) {
        return "{\"error_code\":" + quote(code) + ",\"error\":" + quote(message) + "}";
    }

    static String quote(String value) {
        StringBuilder out = new StringBuilder("\"");
        for (char c : value.toCharArray()) {
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        return out.append('"').toString();
    }
}
