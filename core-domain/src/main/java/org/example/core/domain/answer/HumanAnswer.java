package org.example.core.domain.answer;

import org.example.core.domain.CoreException;

/** Ответ человека про отправку с неизвестным исходом (решения 9, 25). */
public enum HumanAnswer {
    SENT, RETRY, SKIP;

    /** Разбор ответа в чате: только {@code 1/2/3}; Enter — «отвечу позже»; иное — вопрос снова. */
    public sealed interface ChatReply {

        record Answered(HumanAnswer answer) implements ChatReply {
        }

        record Later() implements ChatReply {
        }

        record Invalid() implements ChatReply {
        }
    }

    /** {@code core answer}: {@code sent/retry/skip/1/2/3}, иначе {@code CORE-CLI-004}. */
    public static HumanAnswer parseCli(String raw) {
        String text = raw == null ? "" : raw.strip();
        return switch (text) {
            case "sent", "1" -> SENT;
            case "retry", "2" -> RETRY;
            case "skip", "3" -> SKIP;
            default -> throw new CoreException("CORE-CLI-004", "answer must be sent, retry or skip");
        };
    }

    public static ChatReply parseChat(String raw) {
        String text = raw == null ? "" : raw.strip();
        return switch (text) {
            case "" -> new ChatReply.Later();
            case "1" -> new ChatReply.Answered(SENT);
            case "2" -> new ChatReply.Answered(RETRY);
            case "3" -> new ChatReply.Answered(SKIP);
            default -> new ChatReply.Invalid();
        };
    }
}
