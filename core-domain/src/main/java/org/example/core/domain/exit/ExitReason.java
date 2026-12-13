package org.example.core.domain.exit;

/** Причина конца задачи; создаёт только {@code ExitPolicy}. */
public enum ExitReason {
    DONE, MAX_TURNS, BUDGET, ERRORS_IN_ROW, NEEDS_HUMAN, PARKED, AUTO_CLOSED
}
