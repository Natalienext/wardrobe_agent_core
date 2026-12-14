package org.example.core.boundary.port;

import org.example.core.domain.memory.Recall;
import org.example.core.domain.memory.TurnClose;
import org.example.core.domain.memory.TurnOpen;

/** Память Л8. Отказ — значение {@code Failed}, а не исключение: задача идёт и без памяти (AC-13). */
public interface MemoryPort {

    TurnOpen openTurn(String externalId, String userText);

    TurnClose closeTurn(String externalId, String assistantText);

    Recall recall(String query);
}
