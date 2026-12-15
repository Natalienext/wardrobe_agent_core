package org.example.core.adapter.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.example.core.boundary.port.ModelRequest;
import org.example.core.boundary.port.ModelUnavailableException;
import org.example.core.domain.CoreException;
import org.example.core.domain.ModelReply;
import org.example.core.domain.ToolCall;
import org.example.core.domain.Usage;
import org.example.core.domain.tool.ToolRegistry;
import org.example.core.domain.tool.ToolSchema;
import org.example.core.domain.window.MemoryText;
import org.example.core.domain.window.SystemPrompt;
import org.example.core.domain.window.ToolResultText;
import org.example.core.domain.window.Window;
import org.example.core.domain.window.Window.Message;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpServer;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** {@code openrouter-reply.json} — настоящий ответ OpenRouter (2026-12-15), его отдаёт локальный сервер. */
class OpenAiModelAdapterTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final ModelRequest TASK = new ModelRequest(
            new Window(SystemPrompt.load(), List.of(new Message.User("что надеть?"))), List.of());

    private final AtomicInteger requests = new AtomicInteger();
    private HttpServer server;
    private volatile int status = 200;
    private volatile String body;
    private volatile String received;
    private volatile String authorization;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/api/v1/chat/completions", exchange -> {
            requests.incrementAndGet();
            received = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            authorization = exchange.getRequestHeaders().getFirst("Authorization");
            byte[] reply = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, reply.length);
            exchange.getResponseBody().write(reply);
            exchange.close();
        });
        server.start();
        body = recorded();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private static String recorded() throws IOException {
        try (var in = OpenAiModelAdapterTest.class.getResourceAsStream("/openrouter-reply.json")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private void replace(String part, String by) {
        assertThat(body).contains(part);
        body = body.replace(part, by);
    }

    private ModelReply complete(ModelRequest request) {
        return new OpenAiModelAdapter(url(), "test-key", "deepseek/deepseek-v4.1-flash", 0).complete(request);
    }

    private String url() {
        return "http://localhost:" + server.getAddress().getPort() + "/api/v1";
    }

    private void assertUnavailable(String reason) {
        assertThatThrownBy(() -> complete(TASK)).isInstanceOf(ModelUnavailableException.class)
                .hasMessageStartingWith("model unavailable: ").hasMessageContaining(reason)
                .hasMessageNotContaining("test-key");
    }

    @Test
    void recordedReplyBecomesModelReply() {
        ModelReply reply = complete(TASK);

        assertThat(reply.calls()).containsExactly(
                new ToolCall("call_20050ae998d448d993e20ef400cff706", "wardrobe_search",
                        "{\"color\": \"BEIGE\", \"season\": \"AUTUMN\"}", Map.of("color", "BEIGE", "season", "AUTUMN")),
                new ToolCall("call_6b9243c8b80b442b970e6c9f69642f5e", "wardrobe_search", "{\"season\": \"WINTER\"}",
                        Map.of("season", "WINTER")));
        assertThat(reply.usage()).isEqualTo(new Usage(416, 173, 589));
        assertThat(reply.finishReason()).isEqualTo("tool_calls");
        assertThat(reply.model()).isEqualTo("deepseek/deepseek-v4.1-flash");
        assertThat(reply.text()).startsWith("Ищу параллельно");
    }

    @Test
    void brokenArgumentsAreKeptVerbatimWithoutObject() {
        replace("{\\\"season\\\": \\\"WINTER\\\"}", "{\\\"season\\\": WIN");

        ToolCall broken = complete(TASK).calls().getLast();

        assertThat(broken.argumentsRaw()).isEqualTo("{\"season\": WIN");
        assertThat(broken.arguments()).isNull();
    }

    @Test
    void replyWithoutUsageIsMdl002() {
        replace("\"usage\":", "\"other\":");

        assertThatThrownBy(() -> complete(TASK)).isInstanceOfSatisfying(CoreException.class,
                e -> assertThat(e.code()).isEqualTo("CORE-MDL-002"));
    }

    @Test
    void everyFinishReasonIsPassedAsIs() throws IOException {
        for (String reason : List.of("stop", "length", "content_filter", "error")) {
            body = recorded();
            replace("\"finish_reason\": \"tool_calls\"", "\"finish_reason\": \"" + reason + "\"");
            ModelReply reply = complete(TASK);
            assertThat(reply.finishReason()).isEqualTo(reason);
            assertThat(reply.cut()).isEqualTo(!reason.equals("stop"));
        }
    }

    @Test
    void windowAndSchemasAreSentAsIs() {
        ToolCall call = new ToolCall("c1", "wardrobe_search", "{ \"season\":\"AUTUMN\" }", Map.of("season", "AUTUMN"));
        Window window = new Window(SystemPrompt.load(), List.of(new Message.User("что надеть?"),
                new Message.Assistant("", List.of(call)), new Message.Tool("c1", new ToolResultText("{\"items\":[]}")),
                new Message.Memory(MemoryText.of("не носит чёрное"))));
        ToolSchema search = new ToolSchema("wardrobe_search", "поиск", Map.of("type", "object", "properties",
                Map.of("season", Map.of("type", "string", "description", "сезон", "enum", List.of("AUTUMN", "WINTER")),
                        "colors", Map.of("type", "array", "items", Map.of("type", "string"), "maxItems", 3))));

        complete(new ModelRequest(window, List.of(search, ToolRegistry.askUserSchema())));

        JsonNode sent = JSON.readTree(received);
        assertThat(authorization).isEqualTo("Bearer test-key");
        assertThat(sent.path("model").asString()).isEqualTo("deepseek/deepseek-v4.1-flash");
        JsonNode messages = sent.path("messages");
        assertThat(messages.valueStream().map(message -> message.path("role").asString()))
                .containsExactly("system", "user", "assistant", "tool", "user");
        assertThat(messages.path(0).path("content").asString()).isEqualTo(SystemPrompt.load().text());
        assertThat(messages.path(2).path("tool_calls").path(0).path("id").asString()).isEqualTo("c1");
        assertThat(messages.path(2).path("tool_calls").path(0).path("function").path("arguments").asString())
                .isEqualTo("{ \"season\":\"AUTUMN\" }");
        assertThat(messages.path(3).path("tool_call_id").asString()).isEqualTo("c1");
        assertThat(messages.path(3).path("content").asString()).isEqualTo("{\"items\":[]}");
        assertThat(messages.path(4).path("content").asString()).contains("не носит чёрное");
        JsonNode tools = sent.path("tools");
        assertThat(tools.path(0).path("function").path("name").asString()).isEqualTo("wardrobe_search");
        assertThat(tools.path(0).path("function").path("parameters").path("properties"))
                .isEqualTo(JSON.valueToTree(search.parameters().get("properties")));
        JsonNode askUser = tools.path(1).path("function").path("parameters");
        assertThat(askUser.path("properties"))
                .isEqualTo(JSON.valueToTree(ToolRegistry.askUserSchema().parameters().get("properties")));
        assertThat(askUser.path("required").toString()).isEqualTo("[\"question\"]");
    }

    @Test
    void refusedRequestIsUnavailableModelWithoutRetry() {
        status = 401;
        body = "{\"error\":{\"message\":\"No auth credentials found\",\"code\":401}}";

        // с ретраями по умолчанию: отказ в доступе не повторяется
        assertThatThrownBy(() -> new OpenAiModelAdapter(url(), "test-key", "m").complete(TASK))
                .isInstanceOf(ModelUnavailableException.class).hasMessageContaining("No auth credentials found")
                .hasMessageNotContaining("test-key");
        assertThat(requests).hasValue(1);
    }

    @Test
    void replyWithoutChoicesOrCallIdIsUnavailableModel() throws IOException {
        body = "{\"error\":{\"message\":\"Provider returned error\",\"code\":502}}";
        assertUnavailable("Provider returned error");

        body = recorded();
        replace("\"id\": \"call_6b9243c8b80b442b970e6c9f69642f5e\",", "");
        assertUnavailable("tool call id is required");
    }
}
