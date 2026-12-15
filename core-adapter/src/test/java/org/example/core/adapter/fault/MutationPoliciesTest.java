package org.example.core.adapter.fault;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;

import org.example.core.adapter.journal.SqliteJournal;
import org.example.core.domain.TaskId;
import org.example.core.domain.answer.HumanAnswer;
import org.example.core.domain.journal.JournalEntry;
import org.example.core.domain.journal.JournalEntry.CallBegin;
import org.example.core.domain.recovery.ClassRecoveryPolicy;
import org.example.core.domain.recovery.RecoveryDecision;
import org.example.core.domain.recovery.RecoveryPolicy;
import org.example.core.domain.tool.ToolClass;
import org.example.core.domain.tool.ToolSpec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MutationPoliciesTest {

    private static final TaskId TASK = new TaskId("t-42");
    private static final Instant NOW = Instant.parse("2026-12-14T10:00:00Z");
    private static final ToolSpec SEARCH = new ToolSpec("wardrobe_search", ToolClass.READ, Optional.empty(), false,
            null, true);
    private static final ToolSpec ADD = new ToolSpec("wardrobe_add_item", ToolClass.WRITE_KEYED, Optional.empty(),
            true, "idempotency_key", true);
    private static final ToolSpec SEND = send("outfit_send_check");
    private static final ToolSpec SEND_NO_CHECK = send(ToolSpec.NO_CHECK);

    @TempDir
    Path dir;

    private static ToolSpec send(String check) {
        return new ToolSpec("outfit_send", ToolClass.IRREVERSIBLE, Optional.of(check), true, "message_id", true);
    }

    private static CallBegin begin(ToolSpec spec) {
        return new CallBegin(TASK, NOW, 1, "c1", spec.name(), spec.cls(), Map.of(),
                spec.keyParam() == null ? null : "t-42:1");
    }

    @Test
    void newKeyMutationChangesOnlyKeyOfRetry() {
        try (SqliteJournal journal = SqliteJournal.open(dir.resolve("journal.db"))) {
            journal.append(new JournalEntry.TaskReceived(TASK, NOW, "добавь тренч", "cli:run", "u1", "core-t-42"));
            journal.append(begin(ADD));
            journal.append(new JournalEntry.RunResumed(TASK, NOW, 1, JournalEntry.ResumeAfter.CRASH));
            RecoveryPolicy mutated = new NewKeyRecoveryPolicy(new ClassRecoveryPolicy(), journal);

            assertThat(mutated.decide(ADD, begin(ADD), Optional.empty()))
                    .isEqualTo(new RecoveryDecision.Retry("t-42:1:m1"));
            assertThat(mutated.decide(SEARCH, begin(SEARCH), Optional.empty()))
                    .isEqualTo(new RecoveryDecision.Retry(null));
            assertThat(mutated.decide(SEND, begin(SEND), Optional.empty()))
                    .isEqualTo(new RecoveryDecision.Check("outfit_send_check", "t-42:1"));
        }
    }

    @Test
    void blindRetryMutationSkipsCheckAndHuman() {
        RecoveryPolicy mutated = new BlindRetryRecoveryPolicy(new ClassRecoveryPolicy());
        RecoveryDecision retry = new RecoveryDecision.Retry("t-42:1");

        assertThat(mutated.decide(SEND, begin(SEND), Optional.empty())).isEqualTo(retry);
        assertThat(mutated.decide(SEND_NO_CHECK, begin(SEND_NO_CHECK), Optional.empty())).isEqualTo(retry);
        assertThat(mutated.onLiveUnknown(SEND, begin(SEND), 0)).isEqualTo(retry);
        assertThat(mutated.onLiveUnknown(SEND, begin(SEND), 1)).isEqualTo(new RecoveryDecision.GiveUp());
        assertThat(mutated.decide(ADD, begin(ADD), Optional.empty())).isEqualTo(retry);
        assertThat(mutated.decide(SEND, begin(SEND), Optional.of(HumanAnswer.SKIP)))
                .isEqualTo(new RecoveryDecision.ApplyHuman(HumanAnswer.SKIP));
    }
}
