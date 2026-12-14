package org.example.core.domain.memory;

/** Ответ памяти на открытие хода. */
public sealed interface TurnOpen {

    record Opened(String turnId) implements TurnOpen {
    }

    /** Ход с этим {@code external_id} уже открывало это же ядро (409 {@code MEM-STATE-008}). */
    record AlreadyExists() implements TurnOpen {
    }

    record Failed(String code, String reason) implements TurnOpen {
    }
}
