package org.example.core.boundary.fake;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.example.core.boundary.port.ToolOutcome;
import org.example.core.boundary.port.ToolPort;
import org.example.core.domain.tool.ToolSchema;

/**
 * Инструменты по сценарию: считает эффекты, повтор с тем же {@code idempotency_key} отдаёт прежний результат без
 * нового эффекта (как API Л6), {@code Unknown} — по сценарию. {@code beforeEffect} видит состояние в момент вызова.
 */
public class FakeToolPort implements ToolPort {

    public record Invocation(String tool, Map<String, Object> args) {
    }

    public final List<Invocation> invocations = new ArrayList<>();
    public final List<ToolSchema> listed = new ArrayList<>();
    public int effects;
    public Runnable beforeEffect = () -> {
    };
    /** После эффекта, до возврата результата: исключение здесь — падение ядра до {@code call_end}. */
    public Runnable afterEffect = () -> {
    };
    private final Deque<ToolOutcome> script = new ArrayDeque<>();
    private final Map<Object, ToolOutcome> byKey = new HashMap<>();

    public FakeToolPort then(ToolOutcome outcome) {
        script.add(outcome);
        return this;
    }

    @Override
    public List<ToolSchema> listTools() {
        return List.copyOf(listed);
    }

    @Override
    public ToolOutcome call(String tool, Map<String, Object> args, Duration timeout) {
        invocations.add(new Invocation(tool, Map.copyOf(args)));
        Object key = args.get("idempotency_key");
        if (key != null && byKey.containsKey(key)) {
            return byKey.get(key);
        }
        beforeEffect.run();
        ToolOutcome outcome = script.isEmpty() ? new ToolOutcome.Ok("{\"ok\":true}") : script.poll();
        if (outcome instanceof ToolOutcome.Ok) {
            effects++;
            if (key != null) {
                byKey.put(key, outcome);
            }
            afterEffect.run();
        }
        return outcome;
    }
}
