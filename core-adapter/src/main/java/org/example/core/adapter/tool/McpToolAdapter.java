package org.example.core.adapter.tool;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import java.util.stream.Collectors;

import io.modelcontextprotocol.client.McpAsyncClient;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.transport.ServerParameters;
import io.modelcontextprotocol.client.transport.StdioClientTransport;
import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.spec.McpError;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.ErrorCodes;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCMessage;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCResponse.JSONRPCError;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import org.example.core.boundary.port.ToolOutcome;
import org.example.core.boundary.port.ToolPort;
import org.example.core.domain.CoreException;
import org.example.core.domain.tool.ToolSchema;
import reactor.core.publisher.Mono;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Инструменты MCP-сервера по stdio (раздел 7 design). Сервер не запустился → {@code CORE-MCP-001}; процесс завершился
 * → {@code Unknown("CORE-MCP-002")} сразу, без ожидания таймаута и без перезапуска. {@code Failed} — только когда
 * точно известно, что эффекта нет; всё неясное — {@code Unknown}.
 */
public final class McpToolAdapter implements ToolPort, AutoCloseable {

    private static final String EXITED = "CORE-MCP-002";
    private static final Duration CLOSE_TIMEOUT = Duration.ofSeconds(5);
    /** Срок вызова задаёт {@link #call}; таймаут SDK не должен сработать раньше. */
    private static final Duration SDK_TIMEOUT = Duration.ofDays(1);

    private final JsonMapper json = JsonMapper.builder().build();
    private final McpAsyncClient client;
    private final CompletableFuture<Void> exited;
    private final Duration startTimeout;

    private McpToolAdapter(McpAsyncClient client, CompletableFuture<Void> exited, Duration startTimeout) {
        this.client = client;
        this.exited = exited;
        this.startTimeout = startTimeout;
    }

    /** Запускает сервер и проводит {@code initialize}. {@code env} добавляется к окружению ядра. */
    public static McpToolAdapter start(List<String> command, Map<String, String> env, Duration startTimeout) {
        WatchedTransport transport = new WatchedTransport(ServerParameters.builder(command.getFirst())
                .args(command.subList(1, command.size())).env(env).build());
        McpAsyncClient client = McpClient.async(transport).requestTimeout(SDK_TIMEOUT)
                .initializationTimeout(startTimeout).build();
        McpToolAdapter adapter = new McpToolAdapter(client, transport.exited, startTimeout);
        try {
            adapter.await(client.initialize(), startTimeout);
            return adapter;
        } catch (RuntimeException e) {
            adapter.close();
            CoreException error = new CoreException("CORE-MCP-001", "MCP server failed to start: " + reason(e));
            error.initCause(e);
            throw error;
        }
    }

    @Override
    public List<ToolSchema> listTools() {
        return await(client.listTools(), startTimeout).tools().stream()
                .map(tool -> new ToolSchema(tool.name(), tool.description(), tool.inputSchema())).toList();
    }

    @Override
    public ToolOutcome call(String tool, Map<String, Object> args, Duration timeout) {
        if (exited.isDone()) {
            return new ToolOutcome.Unknown(EXITED);
        }
        try {
            return classify(await(client.callTool(new CallToolRequest(tool, args)), timeout));
        } catch (McpError e) {
            return isToolNotFound(e.getJsonRpcError())
                    ? new ToolOutcome.Failed("CORE-TOOL-001", error("CORE-TOOL-001", "unknown tool " + tool))
                    : new ToolOutcome.Unknown(reason(e));
        } catch (RuntimeException e) {
            return new ToolOutcome.Unknown(exited.isDone() ? EXITED : reason(e));
        }
    }

    @Override
    public void close() {
        try {
            client.closeGracefully().block(CLOSE_TIMEOUT);
        } catch (RuntimeException ignored) {
            // сервер уже умер или не успел завершиться: его процесс получил TERM, ждать дальше нечего
        }
    }

    /** Ответ сервера или конец его процесса — что раньше; дольше {@code timeout} не ждёт. */
    private <T> T await(Mono<T> reply, Duration timeout) {
        Mono<T> exit = Mono.fromFuture(exited, true)
                .then(Mono.error(() -> new IllegalStateException("MCP server exited")));
        return Mono.firstWithSignal(reply, exit).block(timeout);
    }

    private ToolOutcome classify(CallToolResult result) {
        String text = result.content().stream().filter(TextContent.class::isInstance).map(TextContent.class::cast)
                .map(TextContent::text).collect(Collectors.joining("\n"));
        if (!Boolean.TRUE.equals(result.isError())) {
            return new ToolOutcome.Ok(text);
        }
        String code = code(text);
        return isRefusal(code) ? new ToolOutcome.Failed(code, text) : new ToolOutcome.Unknown(text);
    }

    /** Коды Л6, при которых эффекта точно нет. */
    private static boolean isRefusal(String code) {
        return code.startsWith("WRD-VAL-") || code.startsWith("WRD-STATE-") || code.startsWith("WRD-NF-")
                || code.equals("WRD-SEND-002");
    }

    /** Поле {@code code} ответа {@code {code, error}}; текст без кода — пустая строка. */
    private String code(String text) {
        try {
            JsonNode code = json.readTree(text).path("code");
            return code.isString() ? code.stringValue() : "";
        } catch (JacksonException e) {
            return "";
        }
    }

    private String error(String code, String message) {
        return json.writeValueAsString(json.createObjectNode().put("error_code", code).put("error", message));
    }

    /** {@code -32602} — и «неверные параметры», поэтому нужен ещё текст «Tool not found» (R-13). */
    private static boolean isToolNotFound(JSONRPCError error) {
        return error != null && error.code() == ErrorCodes.INVALID_PARAMS
                && String.valueOf(error.data()).contains("Tool not found");
    }

    private static String reason(Throwable e) {
        Throwable cause = e;
        while (cause.getCause() != null) {
            cause = cause.getCause();
        }
        return cause.getMessage() == null ? cause.toString() : cause.getMessage();
    }

    /** Транспорт, который сообщает о конце процесса сервера: сам SDK ждал бы ответа до таймаута. */
    private static final class WatchedTransport extends StdioClientTransport {

        private final CompletableFuture<Void> exited = new CompletableFuture<>();

        WatchedTransport(ServerParameters params) {
            super(params, McpJsonDefaults.getMapper());
        }

        @Override
        public Mono<Void> connect(Function<Mono<JSONRPCMessage>, Mono<JSONRPCMessage>> handler) {
            return super.connect(handler).doOnError(exited::completeExceptionally)
                    .doOnSuccess(started -> Thread.ofVirtual().name("mcp-exit").start(() -> {
                        awaitForExit();
                        exited.complete(null);
                    }));
        }
    }
}
