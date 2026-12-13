package org.example.core.domain.exit;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ExitActionsTest {

    @Test
    void everyReasonHasAction() {
        for (ExitReason reason : ExitReason.values()) {
            assertThat(ExitActions.of(reason)).as(reason.name()).isNotNull();
            assertThat(ExitActions.of(reason).message()).as(reason.name()).isNotBlank();
        }
    }

    @Test
    void codesFollowDesign() {
        assertThat(ExitActions.of(ExitReason.DONE).exitCode()).hasValue(0);
        assertThat(ExitActions.of(ExitReason.MAX_TURNS).exitCode()).hasValue(2);
        assertThat(ExitActions.of(ExitReason.BUDGET).exitCode()).hasValue(2);
        assertThat(ExitActions.of(ExitReason.ERRORS_IN_ROW).exitCode()).hasValue(2);
        assertThat(ExitActions.of(ExitReason.NEEDS_HUMAN).exitCode()).hasValue(4);
        assertThat(ExitActions.of(ExitReason.PARKED).exitCode()).hasValue(3);
        assertThat(ExitActions.of(ExitReason.AUTO_CLOSED).exitCode()).isEmpty();
        assertThat(ExitActions.of(ExitReason.NEEDS_HUMAN).runDone()).isFalse();
        assertThat(ExitActions.of(ExitReason.AUTO_CLOSED).runDone()).isTrue();
    }
}
