package org.example.core.domain.memory;

/** Шаг с ходами памяти для законченной задачи — результат {@code TaskState.turnOps()} (раздел 2 design). */
public sealed interface TurnOp {

    /** Ход задачи не открылся ни разу: одна поздняя попытка (решение 24). */
    record LateOpenMain(String userText) implements TurnOp {
    }

    record CloseMain(String assistantText) implements TurnOp {
    }

    /** Свободный текст остальных реплик — одним дополнительным ходом (решение 13). */
    record OpenReplies(String userText) implements TurnOp {
    }

    record CloseReplies(String assistantText) implements TurnOp {
    }
}
