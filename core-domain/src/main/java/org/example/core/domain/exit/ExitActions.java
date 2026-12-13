package org.example.core.domain.exit;

import java.util.OptionalInt;

/** Действие на каждую причину выхода (раздел 5 design); {@code switch} без {@code default}. */
public final class ExitActions {

    /**
     * {@code runDone} — пишется ли {@code run_done}; {@code exitCode} пуст, когда код берётся по новой задаче;
     * {@code message} — шаблон для пользователя ({@code %s} — число или текст).
     */
    public record ExitAction(boolean runDone, OptionalInt exitCode, String message) {
    }

    private ExitActions() {
    }

    public static ExitAction of(ExitReason reason) {
        return switch (reason) {
            case DONE -> new ExitAction(true, OptionalInt.of(0), "%s");
            case MAX_TURNS -> new ExitAction(true, OptionalInt.of(2), "Остановился: %s вызовов модели без вашего ответа");
            case BUDGET -> new ExitAction(true, OptionalInt.of(2), "Остановился: исчерпан бюджет токенов");
            case ERRORS_IN_ROW -> new ExitAction(true, OptionalInt.of(2), "Остановился: %s ошибок подряд");
            case NEEDS_HUMAN -> new ExitAction(false, OptionalInt.of(4), "%s");
            case PARKED -> new ExitAction(true, OptionalInt.of(3), "Задача остановлена после подъёмов: %s");
            case AUTO_CLOSED -> new ExitAction(true, OptionalInt.empty(),
                    "Задача %s закрыта автоматически, исход отправки неизвестен");
        };
    }
}
