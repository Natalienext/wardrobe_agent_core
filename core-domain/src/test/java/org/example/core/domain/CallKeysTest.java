package org.example.core.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class CallKeysTest {

    @Test
    void keyIsTaskIdColonCallNo() {
        assertThat(CallKeys.derive(new TaskId("t-42"), 2)).isEqualTo("t-42:2");
    }

    @Test
    void callNoBelowOneIsRejected() {
        assertThatThrownBy(() -> CallKeys.derive(new TaskId("t-42"), 0))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
