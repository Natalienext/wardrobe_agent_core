package org.example.core.boundary.fake;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import org.example.core.boundary.port.ModelPort;
import org.example.core.boundary.port.ModelRequest;
import org.example.core.domain.ModelReply;
import org.example.core.domain.ToolCall;
import org.example.core.domain.Usage;

/** Модель по сценарию: отдаёт ответы по очереди, считает вызовы, умеет бросать отказ. */
public class FakeModel implements ModelPort {

    public final List<ModelRequest> requests = new ArrayList<>();
    private final Deque<Supplier<ModelReply>> script = new ArrayDeque<>();

    public FakeModel then(ModelReply reply) {
        script.add(() -> reply);
        return this;
    }

    public FakeModel thenThrow(RuntimeException error) {
        script.add(() -> {
            throw error;
        });
        return this;
    }

    public FakeModel thenText(String text) {
        return then(new ModelReply(text, List.of(), new Usage(10, 5, 15), "stop", "fake"));
    }

    public FakeModel thenCalls(ToolCall... calls) {
        return then(new ModelReply("", Arrays.asList(calls), new Usage(10, 5, 15), "tool_calls", "fake"));
    }

    public int calls() {
        return requests.size();
    }

    @Override
    public ModelReply complete(ModelRequest request) {
        requests.add(request);
        if (script.isEmpty()) {
            throw new AssertionError("FakeModel: no scripted reply for call " + requests.size());
        }
        return script.poll().get();
    }

    public static ToolCall askUser(String id, String question, String... options) {
        String raw = "{\"question\":\"" + question + "\",\"options\":" + quoted(options) + "}";
        return new ToolCall(id, "ask_user", raw, Map.of("question", question, "options", List.of(options)));
    }

    public static ToolCall call(String id, String name, Map<String, Object> args) {
        return new ToolCall(id, name, "{}", args);
    }

    private static String quoted(String... values) {
        return Arrays.stream(values).map(value -> "\"" + value + "\"").toList().toString();
    }
}
