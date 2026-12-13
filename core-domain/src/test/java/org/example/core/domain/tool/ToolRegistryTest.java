package org.example.core.domain.tool;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.example.core.domain.Fixtures.assertCode;

import java.util.List;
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
    void askUserIsBuiltIn() {
        ToolRegistry registry = new ToolRegistry(List.of());

        assertThat(registry.lookupForModel("ask_user")).map(ToolSpec::cls).contains(ToolClass.DIALOG);
        assertCode("CORE-REG-001", () -> new ToolRegistry(List.of(read("ask_user"))));
        assertCode("CORE-REG-001", () -> new ToolRegistry(List.of(read("wardrobe_search"), read("wardrobe_search"))));
    }
}
