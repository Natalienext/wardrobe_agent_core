package org.example.core.adapter.model;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.example.core.boundary.port.ModelPort;
import org.example.core.boundary.port.ModelRequest;
import org.example.core.boundary.port.ModelUnavailableException;
import org.example.core.domain.ModelReply;
import org.example.core.domain.ToolCall;
import org.example.core.domain.Usage;
import org.example.core.domain.tool.ToolSchema;
import org.example.core.domain.window.Window;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.request.json.JsonObjectSchema;
import dev.langchain4j.model.chat.request.json.JsonRawSchema;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.openai.OpenAiChatModel;
import dev.langchain4j.model.openai.OpenAiChatResponseMetadata;
import dev.langchain4j.model.output.TokenUsage;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Модель через OpenRouter ({@code CORE_MODEL=openrouter}): {@code OpenAiChatModel} из LangChain4j, один запрос — один
 * ответ, инструменты исполняет ядро. Ретраи (сеть, 429, 5xx) — внутри {@code OpenAiChatModel}; после них —
 * {@code CORE-MDL-001}. Ответ без usage — {@code CORE-MDL-002} (конструктор {@link ModelReply}).
 */
public final class OpenAiModelAdapter implements ModelPort {

    public static final String OPENROUTER = "https://openrouter.ai/api/v1";

    private static final Duration TIMEOUT = Duration.ofSeconds(120);
    private static final int MAX_RETRIES = 2;
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final ChatModel model;

    public OpenAiModelAdapter(String baseUrl, String apiKey, String modelName) {
        this(baseUrl, apiKey, modelName, MAX_RETRIES);
    }

    OpenAiModelAdapter(String baseUrl, String apiKey, String modelName, int maxRetries) {
        this.model = OpenAiChatModel.builder().baseUrl(baseUrl).apiKey(apiKey).modelName(modelName).timeout(TIMEOUT)
                .maxRetries(maxRetries).build();
    }

    @Override
    public ModelReply complete(ModelRequest request) {
        ChatRequest chat = ChatRequest.builder().messages(messages(request.window()))
                .toolSpecifications(request.tools().stream().map(OpenAiModelAdapter::specification).toList()).build();
        ChatResponse response;
        try {
            response = model.chat(chat);
        } catch (RuntimeException e) {
            throw unavailable(String.valueOf(e.getMessage()), e);
        }
        return reply(response);
    }

    private static ModelReply reply(ChatResponse response) {
        List<ToolCall> calls = new ArrayList<>();
        for (ToolExecutionRequest call : response.aiMessage().toolExecutionRequests()) {
            String raw = call.arguments() == null ? "" : call.arguments();
            try {
                calls.add(new ToolCall(call.id(), call.name(), raw, object(raw)));
            } catch (IllegalArgumentException e) {
                throw unavailable("unreadable reply: " + e.getMessage(), e);
            }
        }
        return new ModelReply(response.aiMessage().text(), calls, usage(response.tokenUsage()),
                finishReason(response), response.metadata().modelName());
    }

    private static Usage usage(TokenUsage usage) {
        if (usage == null || usage.inputTokenCount() == null || usage.outputTokenCount() == null
                || usage.totalTokenCount() == null) {
            return null;
        }
        return new Usage(usage.inputTokenCount(), usage.outputTokenCount(), usage.totalTokenCount());
    }

    /** Из сырого тела: {@code FinishReason} LangChain4j теряет {@code error} — он стал бы {@code null} (R-44). */
    private static String finishReason(ChatResponse response) {
        String body = ((OpenAiChatResponseMetadata) response.metadata()).rawHttpResponse().body();
        return JSON.readTree(body).path("choices").path(0).path("finish_reason").asString(null);
    }

    private static List<ChatMessage> messages(Window window) {
        List<ChatMessage> messages = new ArrayList<>();
        messages.add(SystemMessage.from(window.system().text()));
        for (Window.Message message : window.messages()) {
            messages.add(switch (message) {
                case Window.Message.User user -> UserMessage.from(user.text());
                case Window.Message.Assistant assistant -> assistant(assistant);
                case Window.Message.Tool tool -> ToolExecutionResultMessage.builder().id(tool.toolCallId())
                        .text(tool.text()).build();
                case Window.Message.Memory memory -> UserMessage.from(memory.text());
            });
        }
        return messages;
    }

    private static AiMessage assistant(Window.Message.Assistant assistant) {
        List<ToolExecutionRequest> calls = assistant.calls().stream().map(call -> ToolExecutionRequest.builder()
                .id(call.id()).name(call.name()).arguments(call.argumentsRaw()).build()).toList();
        boolean onlyCalls = assistant.text().isEmpty() && !calls.isEmpty();
        return AiMessage.builder().text(onlyCalls ? null : assistant.text()).toolExecutionRequests(calls).build();
    }

    /** Схема каждого параметра уходит как есть ({@code JsonRawSchema}): enum, описания и пределы не теряются. */
    private static ToolSpecification specification(ToolSchema tool) {
        JsonNode schema = JSON.valueToTree(tool.parameters());
        JsonObjectSchema.Builder parameters = JsonObjectSchema.builder();
        for (Map.Entry<String, JsonNode> property : schema.path("properties").properties()) {
            parameters.addProperty(property.getKey(), JsonRawSchema.from(property.getValue().toString()));
        }
        List<String> required = new ArrayList<>();
        schema.path("required").forEach(name -> required.add(name.asString()));
        return ToolSpecification.builder().name(tool.name()).description(tool.description())
                .parameters(parameters.required(required).build()).build();
    }

    private static ModelUnavailableException unavailable(String reason, RuntimeException cause) {
        ModelUnavailableException error = new ModelUnavailableException(reason);
        error.initCause(cause);
        return error;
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
