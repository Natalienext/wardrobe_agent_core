package org.example.core.adapter.model;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.example.core.boundary.port.ModelPort;
import org.example.core.boundary.port.ModelRequest;
import org.example.core.boundary.port.ModelUnavailableException;
import org.example.core.domain.CoreException;
import org.example.core.domain.ModelReply;
import org.example.core.domain.ToolCall;
import org.example.core.domain.Usage;
import org.example.core.domain.window.Window;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Модель по сценарию ({@code CORE_MODEL=scripted}): {@code {"replies": [reply, …]}}, ответ — как {@code reply} записи
 * {@code model_response}, но {@code arguments} — объект или строка (строка передаётся дословно). Номер ответа — число
 * ответов модели, которые уже есть в окне, плюс один: своего состояния нет, поэтому после рестарта сценарий идёт
 * дальше, а каждая задача начинает его сначала. Ответы кончились — модель недоступна.
 */
public final class ScriptedModelAdapter implements ModelPort {

    /** {@code usage} может не быть: тогда {@code CORE-MDL-002} при вызове, как у настоящей модели. */
    private record Scripted(String text, List<ToolCall> calls, Usage usage, String finishReason) {
    }

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final List<Scripted> replies;

    private ScriptedModelAdapter(List<Scripted> replies) {
        this.replies = replies;
    }

    /** Файла нет или он не по формату → {@code CORE-CFG-001}. */
    public static ScriptedModelAdapter load(Path script) {
        try {
            JsonNode replies = JSON.readTree(Files.readAllBytes(script)).path("replies");
            if (!replies.isArray()) {
                throw new IllegalArgumentException("replies must be an array");
            }
            List<Scripted> parsed = new ArrayList<>();
            for (JsonNode reply : replies) {
                parsed.add(reply(reply));
            }
            return new ScriptedModelAdapter(List.copyOf(parsed));
        } catch (IOException | JacksonException | IllegalArgumentException e) {
            CoreException error = new CoreException("CORE-CFG-001",
                    "CORE_MODEL_SCRIPT " + script + " is not a model script: " + e.getMessage());
            error.initCause(e);
            throw error;
        }
    }

    @Override
    public ModelReply complete(ModelRequest request) {
        int done = (int) request.window().messages().stream().filter(Window.Message.Assistant.class::isInstance)
                .count();
        if (done >= replies.size()) {
            throw new ModelUnavailableException("script has no reply " + (done + 1));
        }
        Scripted reply = replies.get(done);
        return new ModelReply(reply.text(), reply.calls(), reply.usage(), reply.finishReason(), "scripted");
    }

    private static Scripted reply(JsonNode reply) {
        List<ToolCall> calls = new ArrayList<>();
        for (JsonNode call : reply.path("calls")) {
            JsonNode arguments = call.path("arguments");
            String raw = arguments.isString() ? arguments.stringValue()
                    : arguments.isObject() ? JSON.writeValueAsString(arguments) : null;
            calls.add(new ToolCall(call.path("id").asString(null), call.path("name").asString(null), raw,
                    raw == null ? null : object(raw)));
        }
        JsonNode usage = reply.get("usage");
        return new Scripted(reply.path("text").asString(""), calls,
                usage == null ? null : new Usage(usage.path("input").intValue(), usage.path("output").intValue(),
                        usage.path("total").intValue()),
                reply.path("finish_reason").asString(null));
    }

    /** {@code null} — строка не JSON-объект: вызов пропустит цикл ({@code CORE-TOOL-002}). */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> object(String raw) {
        try {
            return JSON.readValue(raw, Object.class) instanceof Map<?, ?> map ? (Map<String, Object>) map : null;
        } catch (JacksonException e) {
            return null;
        }
    }
}
