package org.example.core.adapter.journal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.example.core.adapter.journal.JournalCodecTest.NOW;
import static org.example.core.adapter.journal.JournalCodecTest.TASK;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.example.core.domain.journal.JournalEntry;
import org.example.core.domain.tool.ToolClass;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class JournalDurabilityIT {

    @TempDir
    Path dir;

    static JournalEntry.TaskReceived received() {
        return new JournalEntry.TaskReceived(TASK, NOW, "добавь бежевый тренч", "cli:run", "u1", "core-t-42");
    }

    static JournalEntry.CallBegin begin() {
        return new JournalEntry.CallBegin(TASK, NOW, 1, "c1", "wardrobe_add_item", ToolClass.WRITE_KEYED,
                Map.of("idempotency_key", "t-42:1"), "t-42:1");
    }

    /** Дочерний JVM: пишет две записи и сразу {@code halt}, без закрытия соединения и без shutdown hook. */
    public static final class Writer {
        public static void main(String[] args) {
            SqliteJournal journal = SqliteJournal.open(Path.of(args[0]));
            journal.append(received());
            journal.append(begin());
            Runtime.getRuntime().halt(137);
        }
    }

    @Test
    void entrySurvivesHalt() throws Exception {
        Path file = dir.resolve("journal.db");
        Process child = new ProcessBuilder(ChildJvm.java(), "-cp", System.getProperty("java.class.path"),
                Writer.class.getName(), file.toString()).redirectErrorStream(true).start();
        assertThat(child.waitFor(60, TimeUnit.SECONDS)).isTrue();
        String output = new String(child.getInputStream().readAllBytes(), StandardCharsets.UTF_8);

        assertThat(child.exitValue()).as(output).isEqualTo(137);
        try (SqliteJournal journal = SqliteJournal.open(file)) {
            assertThat(journal.readTask(TASK)).containsExactly(received(), begin());
        }
    }
}
