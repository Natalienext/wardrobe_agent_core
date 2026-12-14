package org.example.core.adapter.tool;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;

import org.example.core.domain.CoreException;
import org.example.core.domain.tool.ToolClass;
import org.example.core.domain.tool.ToolRegistry;
import org.example.core.domain.tool.ToolSpec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RegistryLoaderTest {

    private static final String SEARCH = "{\"name\":\"wardrobe_search\",\"class\":\"READ\",\"confirm\":false,"
            + "\"visible\":true}";

    @TempDir
    Path dir;

    private final RegistryLoader loader = new RegistryLoader();

    private ToolRegistry load(String content) throws Exception {
        return loader.load(Files.writeString(dir.resolve("registry.json"), content));
    }

    private void assertInvalid(String tools, String message) {
        assertThatThrownBy(() -> load("{\"tools\":[" + tools + "]}"))
                .isInstanceOfSatisfying(CoreException.class, e -> assertThat(e.code()).isEqualTo("CORE-REG-001"))
                .hasMessageContaining(message);
    }

    @Test
    void bothBundledRegistriesAreRead() {
        ToolRegistry registry = loader.loadResource(RegistryLoader.DEFAULT);
        ToolRegistry noCheck = loader.loadResource(RegistryLoader.NO_CHECK);

        assertThat(registry.lookupForModel("outfit_send").flatMap(ToolSpec::check)).contains("outfit_send_check");
        assertThat(noCheck.lookupForModel("outfit_send").flatMap(ToolSpec::check)).contains("none");
        assertThat(registry.lookupForModel("wardrobe_search")).map(ToolSpec::cls).contains(ToolClass.READ);
        assertThat(registry.lookupForModel("wardrobe_get_item")).map(ToolSpec::cls).contains(ToolClass.READ);
        assertThat(registry.lookupForModel("wardrobe_add_item")).hasValueSatisfying(spec -> {
            assertThat(spec.cls()).isEqualTo(ToolClass.WRITE_KEYED);
            assertThat(spec.keyParam()).isEqualTo("idempotency_key");
            assertThat(spec.confirm()).isTrue();
        });
        assertThat(registry.lookupForModel("outfit_send_check")).isEmpty();
    }

    @Test
    void registryFileIsReadByPath() throws Exception {
        assertThat(load("{\"tools\":[" + SEARCH + "]}").lookupForModel("wardrobe_search")).isPresent();
    }

    @Test
    void brokenRuleIsReg001() {
        assertInvalid("{\"name\":\"outfit_send\",\"class\":\"IRREVERSIBLE\",\"confirm\":true,"
                + "\"keyParam\":\"message_id\",\"visible\":true}", "outfit_send check is required");
        assertInvalid("{\"name\":\"wardrobe_search\",\"confirm\":false,\"visible\":true}", "class is required");
        assertInvalid("{\"name\":\"wardrobe_search\",\"class\":\"READS\",\"confirm\":false,\"visible\":true}",
                "class is unknown: READS");
    }

    @Test
    void missingFlagAndUnknownFieldHaveNoDefaults() {
        assertInvalid("{\"name\":\"wardrobe_search\",\"class\":\"READ\",\"confirm\":false}", "visible is required");
        assertInvalid("{\"name\":\"wardrobe_search\",\"class\":\"READ\",\"visible\":true}", "confirm is required");
        assertInvalid(SEARCH.replace("}", ",\"chek\":\"none\"}"), "chek is unknown");
    }

    @Test
    void unreadableFileIsReg001() {
        assertThatThrownBy(() -> loader.load(dir.resolve("absent.json"))).isInstanceOf(CoreException.class)
                .hasMessageContaining("absent.json file is not readable");
        assertThatThrownBy(() -> load("не json")).isInstanceOf(CoreException.class)
                .hasMessageContaining("is not JSON");
        assertThatThrownBy(() -> load("{}")).isInstanceOf(CoreException.class)
                .hasMessageContaining("tools must be an array");
    }
}
