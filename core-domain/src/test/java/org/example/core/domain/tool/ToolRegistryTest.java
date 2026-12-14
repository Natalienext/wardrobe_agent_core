package org.example.core.domain.tool;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.example.core.domain.Fixtures.assertCode;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;

class ToolRegistryTest {

    private static ToolSpec read(String name) {
        return new ToolSpec(name, ToolClass.READ, Optional.empty(), false, null, true);
    }

    private static ToolSpec send(String check) {
        return new ToolSpec("outfit_send", ToolClass.IRREVERSIBLE, Optional.ofNullable(check), true, "message_id",
                true);
    }

    private static ToolSpec hiddenCheck() {
        return new ToolSpec("outfit_send_check", ToolClass.CHECK, Optional.empty(), false, null, false);
    }

    @Test
    void keyParamIsCutFromSchema() {
        ToolRegistry registry = new ToolRegistry(List.of(read("wardrobe_search"), send("outfit_send_check"),
                hiddenCheck()));
        ToolSchema listedSend = new ToolSchema("outfit_send", "Отправить образ", Map.of("type", "object",
                "properties", Map.of("message_id", Map.of("type", "string"), "text", Map.of("type", "string")),
                "required", List.of("message_id", "text")));
        List<ToolSchema> listed = List.of(new ToolSchema("wardrobe_search", "Поиск", Map.of()), listedSend,
                new ToolSchema("outfit_send_check", "Проверка", Map.of()), new ToolSchema("wardrobe_delete", "", Map.of()));

        List<ToolSchema> forModel = registry.forModel(listed);

        assertThat(forModel).extracting(ToolSchema::name)
                .containsExactly("wardrobe_search", "outfit_send", ToolRegistry.ASK_USER);
        ToolSchema send = forModel.get(1);
        assertThat(((Map<?, ?>) send.parameters().get("properties")).keySet().stream().map(Object::toString).toList()).containsOnly("text");
        assertThat(((List<?>) send.parameters().get("required")).stream().map(Object::toString).toList()).containsExactly("text");
        assertThat(send.description()).isEqualTo("Отправить образ");
        assertThat(((Map<?, ?>) listedSend.parameters().get("properties")).keySet().stream().map(Object::toString).toList()).contains("message_id");
    }

    @Test
    void irreversibleWithoutCheckFieldIsRejected() {
        assertCode("CORE-REG-001", () -> send(null));
        assertThatThrownBy(() -> send(null)).hasMessageStartingWith("registry: outfit_send check");
        assertThat(send("none").check()).contains("none");
    }

    @Test
    void missingClassIsRejected() {
        assertCode("CORE-REG-001", () -> new ToolSpec("wardrobe_search", null, Optional.empty(), false, null, true));
    }

    @Test
    void checkOnReadIsRejected() {
        assertCode("CORE-REG-001",
                () -> new ToolSpec("wardrobe_search", ToolClass.READ, Optional.of("none"), false, null, true));
    }

    @Test
    void keyedClassesNeedKeyParamAndConfirm() {
        assertCode("CORE-REG-001", () -> new ToolSpec("wardrobe_add_item", ToolClass.WRITE_KEYED, Optional.empty(),
                true, null, true));
        assertCode("CORE-REG-001", () -> new ToolSpec("wardrobe_add_item", ToolClass.WRITE_KEYED, Optional.empty(),
                false, "idempotency_key", true));
        assertCode("CORE-REG-001", () -> new ToolSpec("outfit_send", ToolClass.IRREVERSIBLE, Optional.of("none"),
                false, "message_id", true));
    }

    @Test
    void checkMustNameCheckTool() {
        assertCode("CORE-REG-001", () -> new ToolRegistry(List.of(send("wardrobe_search"), read("wardrobe_search"))));
        assertCode("CORE-REG-001", () -> new ToolRegistry(List.of(send("outfit_send_check"))));
        assertThat(new ToolRegistry(List.of(send("outfit_send_check"), hiddenCheck())).lookupForModel("outfit_send"))
                .isPresent();
    }

    @Test
    void hiddenCheckToolIsNotCallableByModel() {
        ToolRegistry registry = new ToolRegistry(List.of(send("outfit_send_check"), hiddenCheck()));

        assertThat(registry.lookupForModel("outfit_send_check")).isEmpty();
    }

    @Test
    void unknownNameIsNotCallableByModel() {
        assertThat(new ToolRegistry(List.of(read("wardrobe_search"))).lookupForModel("wardrobe_delete")).isEmpty();
    }

    @Test
    void registeredToolMissingOnServerIsReg002() {
        ToolRegistry registry = new ToolRegistry(List.of(send("outfit_send_check"), hiddenCheck()));
        ToolSchema listedSend = new ToolSchema("outfit_send", "", Map.of());
        ToolSchema listedCheck = new ToolSchema("outfit_send_check", "", Map.of());

        registry.requireListed(List.of(listedSend, listedCheck, new ToolSchema("wardrobe_delete", "", Map.of())));
        assertCode("CORE-REG-002", () -> registry.requireListed(List.of(listedSend)));
        assertThatThrownBy(() -> registry.requireListed(List.of(listedSend)))
                .hasMessage("registry: outfit_send_check not provided by MCP server");
    }

    @Test
    void askUserIsBuiltIn() {
        ToolRegistry registry = new ToolRegistry(List.of());

        assertThat(registry.lookupForModel("ask_user")).map(ToolSpec::cls).contains(ToolClass.DIALOG);
        assertCode("CORE-REG-001", () -> new ToolRegistry(List.of(read("ask_user"))));
        assertCode("CORE-REG-001", () -> new ToolRegistry(List.of(read("wardrobe_search"), read("wardrobe_search"))));
    }
}
