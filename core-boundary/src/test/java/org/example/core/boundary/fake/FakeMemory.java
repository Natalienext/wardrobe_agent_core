package org.example.core.boundary.fake;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

import org.example.core.boundary.port.MemoryPort;
import org.example.core.domain.memory.Recall;
import org.example.core.domain.memory.TurnClose;
import org.example.core.domain.memory.TurnOpen;

/**
 * Память по правилам Л8: у пользователя один открытый ход, новый делает прежний {@code abandoned}; повтор открытия —
 * {@code AlreadyExists}, закрытие не открытого — {@code NotOpen}. Отказ — по условиям {@code failOpen}/{@code failClose}.
 */
public class FakeMemory implements MemoryPort {

    private static final String DOWN = "CORE-MEM-001";

    /** Статус хода по {@code external_id}: {@code open}, {@code pending}, {@code abandoned}. */
    public final Map<String, String> turns = new LinkedHashMap<>();
    public final Map<String, String> userTexts = new LinkedHashMap<>();
    public final Map<String, String> assistantTexts = new LinkedHashMap<>();
    /** Успешные открытия и закрытия по порядку: {@code open <id>}, {@code close <id>}. */
    public final List<String> log = new ArrayList<>();
    public final List<String> queries = new ArrayList<>();
    public Predicate<String> failOpen = id -> false;
    public Predicate<String> failClose = id -> false;
    public Recall recall = new Recall.Ok("", 0);
    /** После того как память закрыла ход, до возврата: исключение здесь — падение ядра до {@code turn_closed}. */
    public Runnable afterClose = () -> {
    };

    /** Вся память недоступна. */
    public FakeMemory down() {
        failOpen = id -> true;
        failClose = id -> true;
        recall = new Recall.Failed(DOWN, "memory recall failed: timeout");
        return this;
    }

    @Override
    public TurnOpen openTurn(String externalId, String userText) {
        if (failOpen.test(externalId)) {
            return new TurnOpen.Failed(DOWN, "memory open_turn failed: timeout");
        }
        if (turns.containsKey(externalId)) {
            return new TurnOpen.AlreadyExists();
        }
        turns.replaceAll((id, status) -> status.equals("open") ? "abandoned" : status);
        turns.put(externalId, "open");
        userTexts.put(externalId, userText);
        log.add("open " + externalId);
        return new TurnOpen.Opened("t-00" + turns.size());
    }

    @Override
    public TurnClose closeTurn(String externalId, String assistantText) {
        if (failClose.test(externalId)) {
            return new TurnClose.Failed(DOWN, "memory close_turn failed: timeout");
        }
        String status = turns.get(externalId);
        if (status == null) {
            return new TurnClose.NotFound();
        }
        if (!status.equals("open")) {
            return new TurnClose.NotOpen(status);
        }
        turns.put(externalId, "pending");
        assistantTexts.put(externalId, assistantText);
        log.add("close " + externalId);
        afterClose.run();
        return new TurnClose.Closed();
    }

    @Override
    public Recall recall(String query) {
        queries.add(query);
        return recall;
    }
}
