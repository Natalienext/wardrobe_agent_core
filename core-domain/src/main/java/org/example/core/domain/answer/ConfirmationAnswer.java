package org.example.core.domain.answer;

import java.util.Optional;

/** Ответ на подтверждение (решение 4): {@code 1} — да, {@code 2} — нет, иной непустой текст — правка. */
public sealed interface ConfirmationAnswer {

    record Yes() implements ConfirmationAnswer {
    }

    record No() implements ConfirmationAnswer {
    }

    record Edit(String text) implements ConfirmationAnswer {
        public Edit {
            if (text == null || text.isBlank()) {
                throw new IllegalArgumentException("edit text is required");
            }
        }
    }

    /** Пустой ответ — {@link Optional#empty()}: вопрос задаётся снова. */
    static Optional<ConfirmationAnswer> parse(String raw) {
        String text = raw == null ? "" : raw.strip();
        return switch (text) {
            case "" -> Optional.empty();
            case "1" -> Optional.of(new Yes());
            case "2" -> Optional.of(new No());
            default -> Optional.of(new Edit(text));
        };
    }
}
