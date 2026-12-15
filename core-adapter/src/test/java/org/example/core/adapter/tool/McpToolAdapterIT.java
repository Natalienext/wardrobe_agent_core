package org.example.core.adapter.tool;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import org.example.core.adapter.support.L6Process;
import org.example.core.boundary.port.ToolOutcome;
import org.example.core.domain.CoreException;
import org.example.core.domain.tool.ArgumentsCheck;
import org.example.core.domain.tool.ToolSchema;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Настоящий {@code wardrobe-mcp} по stdio и {@code wardrobe-api} на временной базе; отправка — заглушка на 3 с. */
class McpToolAdapterIT {

    private static final Duration START = Duration.ofSeconds(60);
    private static final Duration TIMEOUT = Duration.ofSeconds(20);

    @TempDir
    static Path dir;
    private static L6Process l6;
    private static McpToolAdapter tools;

    @BeforeAll
    static void start() throws Exception {
        l6 = L6Process.startApi(dir, Map.of("WARDROBE_STUB_DELAY_MS", "3000"));
        tools = McpToolAdapter.start(L6Process.mcpCommand(), l6.mcpEnv(), START);
    }

    @AfterAll
    static void stop() {
        if (tools != null) {
            tools.close();
        }
        if (l6 != null) {
            l6.close();
        }
    }

    private static Map<String, Object> item(String key, String type) {
        return Map.of("idempotency_key", key, "description", "тренч бежевый", "type", type,
                "colors", List.of("BEIGE"), "season", "UNIVERSAL");
    }

    private static Map<String, ToolSchema> listed() {
        return tools.listTools().stream().collect(Collectors.toMap(ToolSchema::name, schema -> schema));
    }

    private static Set<ProcessHandle> children() {
        return ProcessHandle.current().children().collect(Collectors.toSet());
    }

    @Test
    void serverProvidesEveryRegisteredTool() {
        List<ToolSchema> listed = tools.listTools();

        new RegistryLoader().loadResource(RegistryLoader.DEFAULT).requireListed(listed);
        new RegistryLoader().loadResource(RegistryLoader.NO_CHECK).requireListed(listed);
        assertThat(listed().get("outfit_send").description()).contains("Telegram");
    }

    @Test
    void successIsOkWithApiJson() {
        assertThat(tools.call("wardrobe_search", Map.of(), TIMEOUT))
                .isInstanceOfSatisfying(ToolOutcome.Ok.class, ok -> assertThat(ok.text()).startsWith("{\"items\":["));
        assertThat(tools.call("wardrobe_add_item", item("it:1", "TRENCH"), TIMEOUT))
                .isInstanceOfSatisfying(ToolOutcome.Ok.class,
                        ok -> assertThat(ok.text()).contains("\"replayed\":false"));
        assertThat(tools.call("wardrobe_add_item", item("it:1", "TRENCH"), TIMEOUT))
                .isInstanceOfSatisfying(ToolOutcome.Ok.class,
                        ok -> assertThat(ok.text()).contains("\"replayed\":true"));
    }

    @Test
    void apiRefusalIsFailedWithCode() {
        assertFailed(tools.call("wardrobe_add_item", item("it:2", "CAPE"), TIMEOUT), "WRD-VAL-003", "TRENCH");
        assertFailed(tools.call("wardrobe_get_item", Map.of("id", 999_999), TIMEOUT), "WRD-NF-001", "999999");
        tools.call("wardrobe_add_item", item("it:3", "TRENCH"), TIMEOUT);
        assertFailed(tools.call("wardrobe_add_item", item("it:3", "COAT"), TIMEOUT), "WRD-STATE-001", "idempotency");
    }

    private static void assertFailed(ToolOutcome outcome, String code, String text) {
        assertThat(outcome).isInstanceOfSatisfying(ToolOutcome.Failed.class, failed -> {
            assertThat(failed.code()).isEqualTo(code);
            assertThat(failed.text()).contains(code, text);
        });
    }

    @Test
    void toolMissingOnServerIsTool001() {
        assertThat(tools.call("no_such_tool", Map.of(), TIMEOUT)).isEqualTo(new ToolOutcome.Failed("CORE-TOOL-001",
                "{\"error_code\":\"CORE-TOOL-001\",\"error\":\"unknown tool no_such_tool\"}"));
    }

    @Test
    void offSchemaArgumentsAreCaughtBeforeServer() {
        ToolSchema addItem = listed().get("wardrobe_add_item");
        Map<String, Object> mistyped = new HashMap<>(item("it:4", "TRENCH"));
        mistyped.put("colors", "BEIGE");

        assertThat(ArgumentsCheck.mismatch(addItem, item("it:4", "TRENCH"))).isEmpty();
        assertThat(ArgumentsCheck.mismatch(addItem, Map.of("description", "тренч"))).isPresent();
        assertThat(ArgumentsCheck.mismatch(addItem, mistyped)).contains("colors must be array");
        assertThat(ArgumentsCheck.mismatch(listed().get("wardrobe_get_item"), Map.of("id", "5")))
                .contains("id must be integer");
        // Без проверки ядра сервер отвечает текстом без кода, и вызов без эффекта стал бы неизвестным исходом
        assertThat(tools.call("wardrobe_add_item", mistyped, TIMEOUT)).isInstanceOf(ToolOutcome.Unknown.class);
    }

    @Test
    void searchFilterOutsideEnumIsCaughtBeforeServer() {
        ToolSchema search = listed().get("wardrobe_search");
        Map<String, Object> outside = Map.of("excludeSeason", List.of("UNIVERSAL"));

        assertThat(ArgumentsCheck.mismatch(search, outside)).hasValueSatisfying(
                detail -> assertThat(detail).startsWith("excludeSeason[0] must be one of: ").contains("SUMMER"));
        assertThat(ArgumentsCheck.mismatch(search, Map.of("excludeSeason", List.of("SUMMER")))).isEmpty();
        // Сам сервер ответил бы текстом без кода (О-57)
        assertThat(tools.call("wardrobe_search", outside, TIMEOUT)).isInstanceOf(ToolOutcome.Unknown.class);
    }

    @Test
    void timeoutIsUnknownAndNextCallWorks() {
        long started = System.nanoTime();

        ToolOutcome outcome = tools.call("outfit_send", Map.of("message_id", "it:5", "text", "образ"),
                Duration.ofMillis(500));

        assertThat(outcome).isInstanceOf(ToolOutcome.Unknown.class);
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(2));
        assertThat(tools.call("wardrobe_search", Map.of(), TIMEOUT)).isInstanceOf(ToolOutcome.Ok.class);
    }

    @Test
    void stoppedApiIsUnknown(@TempDir Path own) throws Exception {
        L6Process stopped = L6Process.startApi(own, Map.of());
        try (McpToolAdapter adapter = McpToolAdapter.start(L6Process.mcpCommand(), stopped.mcpEnv(), START)) {
            assertThat(adapter.call("wardrobe_search", Map.of(), TIMEOUT)).isInstanceOf(ToolOutcome.Ok.class);

            stopped.close();

            assertThat(adapter.call("wardrobe_add_item", item("it:6", "TRENCH"), TIMEOUT))
                    .isInstanceOfSatisfying(ToolOutcome.Unknown.class,
                            unknown -> assertThat(unknown.reason()).contains("WRD-NET-001"));
        } finally {
            stopped.close();
        }
    }

    @Test
    void deadServerIsUnknownAtOnce() throws Exception {
        Set<ProcessHandle> before = children();
        try (McpToolAdapter adapter = McpToolAdapter.start(L6Process.mcpCommand(), l6.mcpEnv(), START)) {
            Set<ProcessHandle> server = new HashSet<>(children());
            server.removeAll(before);
            assertThat(server).hasSize(1);
            CompletableFuture<ToolOutcome> inFlight = CompletableFuture.supplyAsync(() -> adapter.call("outfit_send",
                    Map.of("message_id", "it:7", "text", "образ"), Duration.ofSeconds(60)));
            Thread.sleep(1000);

            server.iterator().next().destroyForcibly();

            assertThat(inFlight.get(5, TimeUnit.SECONDS)).isEqualTo(new ToolOutcome.Unknown("CORE-MCP-002"));
            assertThat(adapter.call("wardrobe_search", Map.of(), TIMEOUT))
                    .isEqualTo(new ToolOutcome.Unknown("CORE-MCP-002"));
        }
    }

    @Test
    void serverThatDoesNotStartIsMcp001() {
        List<String> exits = List.of(L6Process.java(), "-jar", dir.resolve("absent.jar").toString());
        for (List<String> command : List.of(exits, List.of(dir.resolve("absent-command").toString()))) {
            long started = System.nanoTime();

            assertThatThrownBy(() -> McpToolAdapter.start(new ArrayList<>(command), Map.of(), START))
                    .isInstanceOfSatisfying(CoreException.class, e -> assertThat(e.code()).isEqualTo("CORE-MCP-001"))
                    .hasMessageStartingWith("MCP server failed to start: ");
            assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(20));
        }
    }
}
