package org.example.core.adapter.journal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.example.core.adapter.journal.JournalCodecTest.NOW;
import static org.example.core.adapter.journal.JournalCodecTest.TASK;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Map;

import org.example.core.domain.CoreException;
import org.example.core.domain.TaskId;
import org.example.core.domain.exit.ExitReason;
import org.example.core.domain.journal.JournalEntry;
import org.example.core.domain.journal.JournalEntry.CallStatus;
import org.example.core.domain.journal.JournalEntry.DecidedBy;
import org.example.core.domain.tool.ToolClass;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SqliteJournalTest {

    @TempDir
    Path dir;

    private Path file() {
        return dir.resolve("journal.db");
    }

    private static JournalEntry.TaskReceived received(String task) {
        return new JournalEntry.TaskReceived(new TaskId(task), NOW, "собери образ", "cli:run", "u1", "core-" + task);
    }

    private static JournalEntry.CallBegin begin(int callNo) {
        return new JournalEntry.CallBegin(TASK, NOW, callNo, "c" + callNo, "wardrobe_search", ToolClass.READ, Map.of(),
                null);
    }

    private static JournalEntry.CallEnd end(int callNo) {
        return new JournalEntry.CallEnd(TASK, NOW, callNo, CallStatus.OK, "{}", null, DecidedBy.TOOL, false);
    }

    private static void assertCode(String code, Runnable action) {
        assertThatThrownBy(action::run)
                .isInstanceOfSatisfying(CoreException.class, e -> assertThat(e.code()).isEqualTo(code));
    }

    private void raw(String sql) throws SQLException {
        try (Connection connection = DriverManager.getConnection(SqliteJournal.url(file()));
                Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    @Test
    void entriesSurviveReopen() {
        List<JournalEntry> all = JournalCodecTest.allTypes();
        try (SqliteJournal journal = SqliteJournal.open(file())) {
            all.forEach(journal::append);
        }

        try (SqliteJournal journal = SqliteJournal.open(file())) {
            assertThat(journal.readTask(TASK)).containsExactlyElementsOf(all);
        }
    }

    @Test
    void tasksAreListedInReceivedOrderAndReadSeparately() {
        try (SqliteJournal journal = SqliteJournal.open(file())) {
            journal.append(received("t-2"));
            journal.append(received("t-1"));
            journal.append(new JournalEntry.RunStopped(new TaskId("t-2"), NOW, "model_unavailable", "CORE-MDL-001"));

            assertThat(journal.taskIds()).containsExactly(new TaskId("t-2"), new TaskId("t-1"));
            assertThat(journal.readTask(new TaskId("t-2"))).hasSize(2);
            assertThat(journal.readTask(new TaskId("t-1"))).containsExactly(received("t-1"));
            assertThat(journal.readTask(new TaskId("t-3"))).isEmpty();
        }
    }

    @Test
    void updateIsRejected() throws SQLException {
        try (SqliteJournal journal = SqliteJournal.open(file())) {
            journal.append(received("t-42"));
        }

        assertThatThrownBy(() -> raw("UPDATE journal SET payload = '{}'"))
                .isInstanceOf(SQLException.class).hasMessageContaining("CORE-JRN-001 journal is append-only");
        try (SqliteJournal journal = SqliteJournal.open(file())) {
            assertThat(journal.readTask(TASK)).containsExactly(received("t-42"));
        }
    }

    @Test
    void deleteIsRejected() {
        try (SqliteJournal journal = SqliteJournal.open(file())) {
            journal.append(received("t-42"));
        }

        assertThatThrownBy(() -> raw("DELETE FROM journal"))
                .isInstanceOf(SQLException.class).hasMessageContaining("CORE-JRN-001 journal is append-only");
        try (SqliteJournal journal = SqliteJournal.open(file())) {
            assertThat(journal.readTask(TASK)).hasSize(1);
        }
    }

    @Test
    void secondTaskReceivedIsRejected() {
        try (SqliteJournal journal = SqliteJournal.open(file())) {
            journal.append(received("t-42"));

            assertCode("CORE-CLI-001", () -> journal.append(received("t-42")));
            assertThat(journal.readTask(TASK)).hasSize(1);
        }
    }

    @Test
    void secondCallBeginAndCallEndWithSameNumberAreRejected() {
        try (SqliteJournal journal = SqliteJournal.open(file())) {
            journal.append(received("t-42"));
            journal.append(begin(1));
            journal.append(end(1));

            assertCode("CORE-JRN-003", () -> journal.append(begin(1)));
            assertCode("CORE-JRN-003", () -> journal.append(end(1)));
            journal.append(begin(2));
            journal.append(new JournalEntry.RunDone(TASK, NOW, ExitReason.DONE, "итог", List.of(), List.of()));
            assertCode("CORE-JRN-003", () -> journal.append(
                    new JournalEntry.RunDone(TASK, NOW, ExitReason.DONE, "ещё", List.of(), List.of())));
            assertThat(journal.readTask(TASK)).hasSize(5);
        }
    }

    @Test
    void journalIdIsStable() {
        String first;
        try (SqliteJournal journal = SqliteJournal.open(file())) {
            first = journal.journalId();
        }

        try (SqliteJournal journal = SqliteJournal.open(file())) {
            assertThat(journal.journalId()).isEqualTo(first).matches("[0-9a-f]{32}");
        }
        try (SqliteJournal other = SqliteJournal.open(dir.resolve("other.db"))) {
            assertThat(other.journalId()).isNotEqualTo(first);
        }
    }

    @Test
    void connectionUsesWalAndFullSync() throws SQLException {
        SqliteJournal.open(file()).close();

        try (Connection connection = DriverManager.getConnection(SqliteJournal.url(file()));
                Statement statement = connection.createStatement()) {
            assertThat(pragma(statement, "journal_mode")).isEqualTo("wal");
            assertThat(pragma(statement, "synchronous")).isEqualTo("2");
            assertThat(pragma(statement, "busy_timeout")).isEqualTo("5000");
        }
    }

    @Test
    void unreadablePayloadIsJrn002() throws SQLException {
        SqliteJournal.open(file()).close();
        raw("INSERT INTO journal (task_id, type, at, payload) VALUES ('t-42', 'task_received', '"
                + NOW + "', '{\"text\":5,\"source\":\"cli:run\"}')");

        try (SqliteJournal journal = SqliteJournal.open(file())) {
            assertThatThrownBy(() -> journal.readTask(TASK)).isInstanceOfSatisfying(CoreException.class, e -> {
                assertThat(e.code()).isEqualTo("CORE-JRN-002");
                assertThat(e.getMessage()).isEqualTo("journal entry 1 unreadable");
            });
        }
    }

    @Test
    void schemaScriptSplitsTriggersWhole() {
        List<String> statements = SqliteJournal.statements("CREATE TABLE a (x);\nCREATE TRIGGER t BEFORE DELETE ON a\n"
                + "  BEGIN SELECT RAISE(ABORT, 'no'); END;\n");

        assertThat(statements).containsExactly("CREATE TABLE a (x);",
                "CREATE TRIGGER t BEFORE DELETE ON a\n  BEGIN SELECT RAISE(ABORT, 'no'); END;");
    }

    private static String pragma(Statement statement, String name) throws SQLException {
        try (ResultSet rows = statement.executeQuery("PRAGMA " + name)) {
            rows.next();
            return rows.getString(1);
        }
    }
}
