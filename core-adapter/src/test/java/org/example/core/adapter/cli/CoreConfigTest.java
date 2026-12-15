package org.example.core.adapter.cli;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.example.core.adapter.fault.KillSwitch;
import org.example.core.domain.CoreException;
import org.example.core.domain.exit.Limits;
import org.example.core.domain.window.WindowBudget;
import org.junit.jupiter.api.Test;

class CoreConfigTest {

    private static final List<String> NUMBERS = List.of("CORE_MAX_MODEL_CALLS", "CORE_MAX_TOKENS",
            "CORE_MAX_ERRORS_IN_ROW", "CORE_HISTORY_BUDGET_TOKENS", "CORE_MEMORY_BUDGET_TOKENS");
    private static final Map<String, String> REQUIRED = Map.ofEntries(Map.entry("CORE_JOURNAL_PATH", "/j/journal.db"),
            Map.entry("CORE_USER_ID", "u1"), Map.entry("CORE_MEMORY_URL", "http://localhost:8090"),
            Map.entry("CORE_MCP_COMMAND", "java -jar \"/my apps/wardrobe-mcp.jar\""),
            Map.entry("API_URL", "http://localhost:8080"), Map.entry("CORE_MODEL", "scripted"),
            Map.entry("CORE_MODEL_SCRIPT", "/s/script.json"), Map.entry("CORE_MAX_MODEL_CALLS", "7"),
            Map.entry("CORE_MAX_TOKENS", "5000000000"), Map.entry("CORE_MAX_ERRORS_IN_ROW", "2"),
            Map.entry("CORE_HISTORY_BUDGET_TOKENS", "900"), Map.entry("CORE_MEMORY_BUDGET_TOKENS", "80"));

    private static Map<String, String> with(String name, String value) {
        Map<String, String> env = new HashMap<>(REQUIRED);
        env.put(name, value);
        return env;
    }

    private static void assertError(Map<String, String> env, String code, String message) {
        assertThatThrownBy(() -> CoreConfig.from(env)).isInstanceOfSatisfying(CoreException.class,
                e -> assertThat(e.code()).isEqualTo(code)).hasMessage(message);
    }

    @Test
    void everyRequiredSettingIsNamedWhenMissing() {
        for (String name : REQUIRED.keySet()) {
            Map<String, String> env = new HashMap<>(REQUIRED);
            env.remove(name);
            assertError(env, "CORE-CFG-001", name + " is required");
            assertError(with(name, " "), "CORE-CFG-001", name + " is required");
        }
    }

    @Test
    void limitMustBePositiveInteger() {
        for (String name : NUMBERS) {
            for (String value : List.of("0", "-1", "много", "1.5", "99999999999999999999")) {
                assertError(with(name, value), "CORE-CFG-002", name + " must be a positive integer");
            }
        }
        assertError(with("CORE_MAX_MODEL_CALLS", "4294967297"), "CORE-CFG-002",
                "CORE_MAX_MODEL_CALLS must be a positive integer");
        assertError(with("CORE_MAX_RESUMES", "0"), "CORE-CFG-002", "CORE_MAX_RESUMES must be a positive integer");
        assertError(with("CORE_TOOL_TIMEOUT_MS", "0"), "CORE-CFG-002",
                "CORE_TOOL_TIMEOUT_MS must be a positive integer");
    }

    @Test
    void onlyOptionalSettingsHaveDefaults() {
        CoreConfig config = CoreConfig.from(REQUIRED);

        assertThat(config.limits()).isEqualTo(new Limits(7, 5_000_000_000L, 2, 5));
        assertThat(config.budget()).isEqualTo(new WindowBudget(900, 80));
        assertThat(config.recallTimeout()).isEqualTo(Duration.ofSeconds(1));
        assertThat(config.toolTimeout()).isEqualTo(Duration.ofSeconds(20));
        assertThat(config.autoConfirm()).isFalse();
        assertThat(config.registryFile()).isEmpty();
        assertThat(config.eventsLog()).isEmpty();
        assertThat(config.kill()).isEmpty();
        assertThat(config.mutation()).isEmpty();
    }

    @Test
    void mcpCommandKeepsQuotedPathWhole() {
        assertThat(CoreConfig.from(REQUIRED).mcpCommand())
                .containsExactly("java", "-jar", "/my apps/wardrobe-mcp.jar");
    }

    @Test
    void unknownModelIsRejected() {
        assertError(with("CORE_MODEL", "gpt"), "CORE-CFG-001", "CORE_MODEL must be one of: openrouter, scripted");
    }

    @Test
    void openRouterNeedsNameAndKeyAndHidesKey() {
        Map<String, String> env = with("CORE_MODEL", "openrouter");
        env.remove("CORE_MODEL_SCRIPT");
        assertError(env, "CORE-CFG-001", "CORE_MODEL_NAME is required");
        env.put("CORE_MODEL_NAME", "deepseek/deepseek-v4.1-flash");
        assertError(env, "CORE-CFG-001", "OPENROUTER_API_KEY is required");
        env.put("OPENROUTER_API_KEY", "test-key");

        CoreConfig config = CoreConfig.from(env);

        assertThat(config.model())
                .isEqualTo(new CoreConfig.Model.OpenRouter("deepseek/deepseek-v4.1-flash", "test-key"));
        assertThat(config.toString()).contains("deepseek/deepseek-v4.1-flash").doesNotContain("test-key");
    }

    @Test
    void killPointNeedsToolAndMarker() {
        Map<String, String> env = with("CORE_KILL_AT", "after_effect");
        assertError(env, "CORE-CFG-001", "CORE_KILL_TOOL is required");
        env.put("CORE_KILL_TOOL", "outfit_send");
        assertError(env, "CORE-CFG-001", "CORE_KILL_MARKER is required");
        env.put("CORE_KILL_MARKER", "/m/killed");
        assertThat(CoreConfig.from(env).kill())
                .contains(new KillSwitch(KillSwitch.Point.AFTER_EFFECT, "outfit_send", Path.of("/m/killed")));
        assertError(with("CORE_KILL_AT", "later"), "CORE-CFG-001",
                "CORE_KILL_AT must be one of: after_begin, after_effect, after_end");
        assertError(with("CORE_MUTATION", "none"), "CORE-CFG-001",
                "CORE_MUTATION must be one of: new_key_on_retry, blind_retry_irreversible");
    }

    @Test
    void answerNeedsOnlyJournalPath() {
        assertThat(CoreConfig.journal(Map.of("CORE_JOURNAL_PATH", "j.db"))).isEqualTo(Path.of("j.db"));
    }
}
