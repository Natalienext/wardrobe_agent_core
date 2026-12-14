package org.example.core.domain.recovery;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Ответ инструмента проверки {@code {"message_id", "status": sent|not_sent|unknown, "attempts"}}. */
public enum CheckStatus {
    SENT, NOT_SENT, UNKNOWN;

    private static final Pattern STATUS = Pattern.compile("\"status\"\\s*:\\s*\"([^\"]*)\"");

    /** Всё, кроме ровно одного поля {@code status} с известным значением, — {@code UNKNOWN}: спросить человека. */
    public static CheckStatus parse(String json) {
        Matcher matcher = STATUS.matcher(json == null ? "" : json);
        if (!matcher.find()) {
            return UNKNOWN;
        }
        String value = matcher.group(1);
        if (matcher.find()) {
            return UNKNOWN;
        }
        return switch (value) {
            case "sent" -> SENT;
            case "not_sent" -> NOT_SENT;
            default -> UNKNOWN;
        };
    }
}
