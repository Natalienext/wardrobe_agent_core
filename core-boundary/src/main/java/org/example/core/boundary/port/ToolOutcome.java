package org.example.core.boundary.port;

/** Исход вызова инструмента. */
public sealed interface ToolOutcome {

    record Ok(String text) implements ToolOutcome {
    }

    /** Исход известен: эффекта нет. */
    record Failed(String code, String text) implements ToolOutcome {
    }

    /** Таймаут, сеть, 5xx, сервер умер: был ли эффект — неизвестно. */
    record Unknown(String reason) implements ToolOutcome {
    }
}
