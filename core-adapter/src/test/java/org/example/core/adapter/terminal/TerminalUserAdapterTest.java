package org.example.core.adapter.terminal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;

import org.example.core.domain.CoreException;
import org.junit.jupiter.api.Test;

class TerminalUserAdapterTest {

    private final ByteArrayOutputStream out = new ByteArrayOutputStream();

    private TerminalUserAdapter user(String input) {
        return new TerminalUserAdapter(new ByteArrayInputStream(input.getBytes(StandardCharsets.UTF_8)),
                new PrintStream(out, true, StandardCharsets.UTF_8), false);
    }

    @Test
    void answersAreReadLineByLineAndEnterIsEmpty() {
        TerminalUserAdapter user = user("бежевый\n\n1");

        assertThat(user.ask("Какого цвета?")).isEqualTo("бежевый");
        assertThat(user.ask("Ещё?")).isEmpty();
        assertThat(user.ask("Добавить?")).isEqualTo("1");
        assertThat(out.toString(StandardCharsets.UTF_8)).contains("Какого цвета?", "Добавить?");
    }

    @Test
    void closedInputIsNotEnter() {
        assertThatThrownBy(() -> user("").ask("Какого цвета?")).isInstanceOfSatisfying(CoreException.class,
                e -> assertThat(e.code()).isEqualTo("CORE-CLI-008"));
    }
}
