package org.example.core.adapter.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class L6ProcessTest {

    @TempDir
    Path home;

    @Test
    void missingJarFailsWithHowToBuild() throws Exception {
        assertThatThrownBy(() -> L6Process.jar(home, "wardrobe-mcp", "wardrobe-mcp.jar"))
                .isInstanceOf(AssertionError.class).hasMessageContaining("соберите Л6: `mvn package` в mcp_hermes");

        Path jar = Files.createDirectories(home.resolve("wardrobe-mcp/target")).resolve("wardrobe-mcp.jar");
        Files.createFile(jar);
        assertThat(L6Process.jar(home, "wardrobe-mcp", "wardrobe-mcp.jar")).isEqualTo(jar);
    }
}
