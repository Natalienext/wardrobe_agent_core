package org.example.core.domain.answer;

import java.util.List;
import java.util.Optional;

/** Ответ на {@code ask_user}: цифра 1..n заменяется текстом варианта, иначе {@code option} пусто. */
public record DialogAnswer(String raw, Optional<String> option) {

    public DialogAnswer {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("dialog answer is empty");
        }
        option = option == null ? Optional.empty() : option;
    }

    /** Пустой ответ — {@link Optional#empty()}: вопрос задаётся снова. */
    public static Optional<DialogAnswer> parse(String raw, List<String> options) {
        String text = raw == null ? "" : raw.strip();
        if (text.isEmpty()) {
            return Optional.empty();
        }
        Optional<String> option = Optional.empty();
        if (text.matches("\\d{1,2}")) {
            int n = Integer.parseInt(text);
            if (n >= 1 && n <= options.size()) {
                option = Optional.of(options.get(n - 1));
            }
        }
        return Optional.of(new DialogAnswer(text, option));
    }
}
