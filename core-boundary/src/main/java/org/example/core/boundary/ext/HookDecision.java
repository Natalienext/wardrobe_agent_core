package org.example.core.boundary.ext;

/** Решение hook перед вызовом; {@code text} — ответ как он дан, для {@code confirm_answered}. */
public sealed interface HookDecision {

    String text();

    /** {@code auto} — ответ дал {@link AutoConfirmHook}, а не человек. */
    record Proceed(String text, boolean auto) implements HookDecision {
    }

    record Refuse(String text) implements HookDecision {
    }

    record Edit(String text) implements HookDecision {
    }
}
