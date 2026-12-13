package org.example.core.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.example.core.domain.Fixtures.assertCode;

import org.junit.jupiter.api.Test;

class TaskIdTest {

    @Test
    void validIdIsAccepted() {
        assertThat(new TaskId("t-42").value()).isEqualTo("t-42");
        assertThat(new TaskId("A.b_c-9").toString()).isEqualTo("A.b_c-9");
        assertThat(new TaskId("x".repeat(64)).value()).hasSize(64);
    }

    @Test
    void idOutsideTemplateIsCli005() {
        assertCode("CORE-CLI-005", () -> new TaskId(""));
        assertCode("CORE-CLI-005", () -> new TaskId(null));
        assertCode("CORE-CLI-005", () -> new TaskId("t 42"));
        assertCode("CORE-CLI-005", () -> new TaskId("t:42"));
        assertCode("CORE-CLI-005", () -> new TaskId("x".repeat(65)));
    }
}
