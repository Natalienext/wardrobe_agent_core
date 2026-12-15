package org.example.core.adapter.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.example.core.boundary.port.ModelRequest;
import org.example.core.boundary.port.ModelUnavailableException;
import org.example.core.domain.CoreException;
import org.example.core.domain.ModelReply;
import org.example.core.domain.ToolCall;
import org.example.core.domain.Usage;
import org.example.core.domain.window.SystemPrompt;
import org.example.core.domain.window.Window;
import org.example.core.domain.window.Window.Message;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ScriptedModelAdapterTest {

    private static final String USAGE = "\"usage\":{\"input\":10,\"output\":5,\"total\":15}";

    @TempDir
    Path dir;

    private Path script(String content) throws Exception {
        return Files.writeString(dir.resolve("script.json"), content);
    }

    private ScriptedModelAdapter model(String... replies) throws Exception {
        return ScriptedModelAdapter.load(script("{\"replies\":[" + String.join(",", replies) + "]}"));
    }

    /** Окно, в котором уже есть {@code answered} ответов модели. */
    private static ModelRequest after(int answered) {
        List<Message> messages = new ArrayList<>(List.of(new Message.User("добавь тренч")));
        for (int i = 0; i < answered; i++) {
            messages.add(new Message.Assistant("ответ", List.of()));
        }
        return new ModelRequest(new Window(SystemPrompt.load(), messages), List.of());
    }

    @Test
    void replyNumberComesFromWindowSoRestartContinuesScript() throws Exception {
        String first = "{\"calls\":[{\"id\":\"c1\",\"name\":\"wardrobe_search\",\"arguments\":{\"season\":\"SUMMER\"}}],"
                + USAGE + ",\"finish_reason\":\"tool_calls\"}";
        String second = "{\"text\":\"Готово\"," + USAGE + ",\"finish_reason\":\"stop\"}";

        assertThat(model(first, second).complete(after(0))).isEqualTo(new ModelReply("",
                List.of(new ToolCall("c1", "wardrobe_search", "{\"season\":\"SUMMER\"}", Map.of("season", "SUMMER"))),
                new Usage(10, 5, 15), "tool_calls", "scripted"));
        // новый экземпляр — как после рестарта
        assertThat(model(first, second).complete(after(1)).text()).isEqualTo("Готово");
        assertThat(model(first, second).complete(after(0)).calls()).hasSize(1);
    }

    @Test
    void stringArgumentsArePassedVerbatim() throws Exception {
        ModelReply reply = model("{\"calls\":[{\"id\":\"c1\",\"name\":\"t\",\"arguments\":\"{не json\"},"
                + "{\"id\":\"c2\",\"name\":\"t\",\"arguments\":\"{ \\\"id\\\": 5 }\"}]," + USAGE + "}").complete(after(0));

        assertThat(reply.calls()).extracting(ToolCall::argumentsRaw).containsExactly("{не json", "{ \"id\": 5 }");
        assertThat(reply.calls().getFirst().arguments()).isNull();
        assertThat(reply.calls().getLast().arguments()).isEqualTo(Map.of("id", 5));
    }

    @Test
    void endOfScriptIsUnavailableModel() throws Exception {
        assertThatThrownBy(() -> model("{\"text\":\"Готово\"," + USAGE + "}").complete(after(1)))
                .isInstanceOf(ModelUnavailableException.class).hasMessage("model unavailable: script has no reply 2");
    }

    @Test
    void replyWithoutUsageIsMdl002() throws Exception {
        assertThatThrownBy(() -> model("{\"text\":\"Готово\"}").complete(after(0)))
                .isInstanceOfSatisfying(CoreException.class, e -> assertThat(e.code()).isEqualTo("CORE-MDL-002"));
    }

    @Test
    void brokenScriptIsRejectedAtStart() throws Exception {
        for (String content : List.of("{", "{}", "{\"replies\":[{\"calls\":[{\"name\":\"t\",\"arguments\":{}}]}]}",
                "{\"replies\":[{\"calls\":[{\"id\":\"c1\",\"name\":\"t\"}]}]}")) {
            Path file = script(content);
            assertThatThrownBy(() -> ScriptedModelAdapter.load(file)).isInstanceOfSatisfying(CoreException.class,
                    e -> assertThat(e.code()).isEqualTo("CORE-CFG-001"));
        }
        assertThatThrownBy(() -> ScriptedModelAdapter.load(dir.resolve("absent.json")))
                .isInstanceOfSatisfying(CoreException.class, e -> assertThat(e.code()).isEqualTo("CORE-CFG-001"));
    }
}
