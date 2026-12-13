package org.example.core.domain.exit;

import org.example.core.domain.CoreException;

/** Лимиты задачи (решения 11, 12); все > 0, иначе {@code CORE-CFG-002}. Умолчаний нет. */
public record Limits(int maxModelCalls, long maxTokens, int maxErrorsInRow, int maxResumes) {

    public Limits {
        positive("CORE_MAX_MODEL_CALLS", maxModelCalls);
        positive("CORE_MAX_TOKENS", maxTokens);
        positive("CORE_MAX_ERRORS_IN_ROW", maxErrorsInRow);
        positive("CORE_MAX_RESUMES", maxResumes);
    }

    private static void positive(String name, long value) {
        if (value <= 0) {
            throw new CoreException("CORE-CFG-002", name + " must be a positive integer");
        }
    }
}
