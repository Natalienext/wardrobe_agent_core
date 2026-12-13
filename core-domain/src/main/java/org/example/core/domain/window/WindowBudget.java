package org.example.core.domain.window;

import org.example.core.domain.CoreException;

/**
 * Бюджеты окна в оценочных токенах ({@link TokenEstimate}): ход работы — {@code CORE_HISTORY_BUDGET_TOKENS}, память —
 * {@code CORE_MEMORY_BUDGET_TOKENS}. Обязательные настройки без умолчаний; ≤ 0 → {@code CORE-CFG-002}.
 */
public record WindowBudget(int historyTokens, int memoryTokens) {

    public WindowBudget {
        positive("CORE_HISTORY_BUDGET_TOKENS", historyTokens);
        positive("CORE_MEMORY_BUDGET_TOKENS", memoryTokens);
    }

    private static void positive(String name, int value) {
        if (value <= 0) {
            throw new CoreException("CORE-CFG-002", name + " must be a positive integer");
        }
    }
}
