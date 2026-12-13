package org.example.core.adapter.journal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.example.core.domain.CoreException;
import org.example.core.domain.ModelReply;
import org.example.core.domain.TaskId;
import org.example.core.domain.ToolCall;
import org.example.core.domain.Usage;
import org.example.core.domain.answer.ConfirmationAnswer;
import org.example.core.domain.answer.HumanAnswer;
import org.example.core.domain.exit.ExitReason;
import org.example.core.domain.journal.JournalEntry;
import org.example.core.domain.journal.JournalEntry.CallStatus;
import org.example.core.domain.journal.JournalEntry.DecidedBy;
import org.example.core.domain.journal.JournalEntry.ResumeAfter;
import org.example.core.domain.journal.JournalEntry.SkipReason;
import org.example.core.domain.journal.JournalEntry.TurnKind;
import org.example.core.domain.journal.JournalEntry.TurnOutcome;
import org.example.core.domain.journal.JournalEntry.Via;
import org.example.core.domain.tool.ToolClass;
import org.junit.jupiter.api.Test;

class JournalCodecTest {

    static final Instant NOW = Instant.parse("2026-12-13T10:00:00.123Z");
    static final TaskId TASK = new TaskId("t-42");

    private final JournalCodec codec = new JournalCodec();

    /** По записи каждого из 18 типов раздела 3. */
    static List<JournalEntry> allTypes() {
        String raw = "{ \"season\" :\"SUMMER\",\n \"n\": 2 }";
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("season", "SUMMER");
        args.put("n", 2);
        ModelReply reply = new ModelReply("", List.of(new ToolCall("call_a1", "wardrobe_search", raw, args),
                new ToolCall("call_a2", "wardrobe_search", "не json", null)), new Usage(100, 20, 120), "tool_calls",
                "deepseek");
        return List.of(
                new JournalEntry.TaskReceived(TASK, NOW, "добавь бежевый тренч", "cli:run", "u1", "core-t-42"),
                new JournalEntry.TurnOpened(TASK, NOW, TurnKind.MAIN, "9f:t-42", "t-007", false, false),
                new JournalEntry.TurnOpenFailed(TASK, NOW, TurnKind.REPLIES, true, "CORE-MEM-001", "timeout"),
                new JournalEntry.ModelResponse(TASK, NOW, 3, reply),
                new JournalEntry.ConfirmAsked(TASK, NOW, "call_b2", "wardrobe_add_item", "Добавить: тренч…"),
                new JournalEntry.ConfirmAnswered(TASK, NOW, "call_b2", "цвет песочный",
                        new ConfirmationAnswer.Edit("цвет песочный"), false),
                new JournalEntry.CallBegin(TASK, NOW, 2, "call_b2", "wardrobe_add_item", ToolClass.WRITE_KEYED,
                        Map.of("idempotency_key", "t-42:2", "colors", List.of("BEIGE")), "t-42:2"),
                new JournalEntry.CallEnd(TASK, NOW, 2, CallStatus.OK, "{\"id\":1001}", null, DecidedBy.TOOL, false),
                new JournalEntry.CallSkipped(TASK, NOW, "call_c3", "wardrobe_delete", SkipReason.UNKNOWN_TOOL,
                        "{\"error_code\":\"CORE-TOOL-001\"}"),
                new JournalEntry.QuestionAsked(TASK, NOW, "call_d4", "Какого цвета тренч?",
                        List.of("бежевый", "чёрный")),
                new JournalEntry.UserReply(TASK, NOW, "call_d4", "1", "бежевый"),
                new JournalEntry.WaitingHuman(TASK, NOW, 5, "outfit_send", "t-43:5", "unknown", "Образ: …"),
                new JournalEntry.HumanAnswered(TASK, NOW, 5, HumanAnswer.SENT, Via.CLI),
                new JournalEntry.ReminderShown(TASK, NOW, new TaskId("t-44")),
                new JournalEntry.RunResumed(TASK, NOW, 2, ResumeAfter.HUMAN_ANSWER),
                new JournalEntry.RunStopped(TASK, NOW, "model_unavailable", "CORE-MDL-001"),
                new JournalEntry.RunDone(TASK, NOW, ExitReason.PARKED, "", List.of(1, 2), List.of(3)),
                new JournalEntry.TurnClosed(TASK, NOW, TurnKind.MAIN, TurnOutcome.ALREADY_CLOSED, null));
    }

    private JournalEntry roundTrip(JournalEntry entry) {
        JournalCodec.Encoded encoded = codec.encode(entry);
        return codec.decode(1, entry.taskId().value(), encoded.type(), entry.at().toString(), encoded.payload());
    }

    @Test
    void everyTypeSurvivesRoundTrip() {
        List<JournalEntry> entries = allTypes();

        assertThat(entries).allSatisfy(entry -> assertThat(roundTrip(entry)).isEqualTo(entry));
        Set<String> types = entries.stream().map(entry -> codec.encode(entry).type()).collect(Collectors.toSet());
        assertThat(types).hasSize(18);
    }

    @Test
    void argumentsRawIsStoredVerbatim() {
        JournalEntry.ModelResponse response = (JournalEntry.ModelResponse) allTypes().get(3);

        String payload = codec.encode(response).payload();
        JournalEntry.ModelResponse back = (JournalEntry.ModelResponse) roundTrip(response);

        assertThat(payload).contains("\"arguments\":\"{ \\\"season\\\" :\\\"SUMMER\\\",\\n \\\"n\\\": 2 }\"");
        assertThat(back.reply().calls().getFirst().argumentsRaw()).isEqualTo("{ \"season\" :\"SUMMER\",\n \"n\": 2 }");
        assertThat(back.reply().calls().getFirst().arguments()).containsEntry("n", 2);
        assertThat(back.reply().calls().get(1).argumentsRaw()).isEqualTo("не json");
        assertThat(back.reply().calls().get(1).arguments()).isNull();
    }

    @Test
    void payloadUsesDesignFieldNames() {
        assertThat(codec.encode(allTypes().get(6)).payload()).contains("\"call_no\":2", "\"class\":\"WRITE_KEYED\"",
                "\"idempotency_key\":\"t-42:2\"");
        assertThat(codec.encode(allTypes().get(7)).payload()).contains("\"status\":\"ok\"", "\"decided_by\":\"tool\"");
        assertThat(codec.encode(allTypes().get(16)).payload()).contains("\"reason\":\"parked\"",
                "\"done_calls\":[1,2]", "\"uncertain_calls\":[3]");
    }

    @Test
    void unreadablePayloadIsJrn002() {
        assertJrn002(() -> codec.decode(7, "t-42", "call_end", NOW.toString(), "{}"));
        assertJrn002(() -> codec.decode(7, "t-42", "call_end", NOW.toString(), "не json"));
        assertJrn002(() -> codec.decode(7, "t-42", "task_received", NOW.toString(), "{\"text\":\"\",\"source\":\"x\"}"));
        assertJrn002(() -> codec.decode(7, "t-42", "model_response", NOW.toString(),
                "{\"step\":1,\"reply\":{\"text\":\"\",\"calls\":[]}}"));
        assertJrn002(() -> codec.decode(7, "t-42", "call_skipped", NOW.toString(),
                "{\"tool_call_id\":\"c\",\"tool\":\"x\",\"reason\":\"bored\"}"));
    }

    private static void assertJrn002(Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(CoreException.class, e -> {
            assertThat(e.code()).isEqualTo("CORE-JRN-002");
            assertThat(e.getMessage()).isEqualTo("journal entry 7 unreadable");
        });
    }
}
