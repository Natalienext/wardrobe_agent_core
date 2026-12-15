package org.example.core.adapter.fault;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.example.core.boundary.port.ToolOutcome;
import org.example.core.boundary.port.ToolPort;
import org.example.core.domain.tool.ToolSchema;

/** Падение после ответа инструмента: эффект уже есть, {@code call_end} ещё не записан. */
public final class KillingToolPort implements ToolPort {

    private final ToolPort delegate;
    private final KillSwitch kill;

    public KillingToolPort(ToolPort delegate, KillSwitch kill) {
        this.delegate = delegate;
        this.kill = kill;
    }

    @Override
    public List<ToolSchema> listTools() {
        return delegate.listTools();
    }

    @Override
    public ToolOutcome call(String tool, Map<String, Object> args, Duration timeout) {
        ToolOutcome outcome = delegate.call(tool, args, timeout);
        kill.reached(KillSwitch.Point.AFTER_EFFECT, tool);
        return outcome;
    }
}
