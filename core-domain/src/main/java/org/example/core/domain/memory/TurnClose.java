package org.example.core.domain.memory;

/** Ответ памяти на закрытие хода; всё, кроме {@link Failed}, — окончательно, повтора нет. */
public sealed interface TurnClose {

    record Closed() implements TurnClose {
    }

    /** Ход уже не открыт (409 {@code MEM-STATE-007}); {@code status} — {@code pending}, {@code done}, {@code abandoned}… */
    record NotOpen(String status) implements TurnClose {
    }

    record NotFound() implements TurnClose {
    }

    /** Ход чужого пользователя (409 {@code MEM-STATE-002}). */
    record Foreign() implements TurnClose {
    }

    /** Закрыт ли ход — неизвестно: повтор при следующем старте. */
    record Failed(String code, String reason) implements TurnClose {
    }
}
