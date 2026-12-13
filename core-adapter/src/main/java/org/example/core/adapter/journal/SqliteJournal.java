package org.example.core.adapter.journal;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import org.example.core.boundary.port.JournalPort;
import org.example.core.domain.CoreException;
import org.example.core.domain.TaskId;
import org.example.core.domain.journal.JournalEntry;

/**
 * Журнал в SQLite (раздел 3 design): одно соединение, autocommit, {@code WAL} + {@code synchronous=FULL} — вернулся
 * {@link #append} — запись на диске (R-55, R-58). Правку и удаление запрещают триггеры ({@code CORE-JRN-001}),
 * второй {@code task_received}/{@code run_done}/{@code call_begin}/{@code call_end} — уникальные индексы.
 */
public final class SqliteJournal implements JournalPort, AutoCloseable {

    private static final String SCHEMA = "/journal-schema.sql";

    private final Connection connection;
    private final JournalCodec codec = new JournalCodec();
    private final String journalId;

    private SqliteJournal(Connection connection) throws SQLException {
        this.connection = connection;
        try (Statement statement = connection.createStatement();
                ResultSet rows = statement.executeQuery("SELECT journal_id FROM journal_meta WHERE id = 1")) {
            rows.next();
            this.journalId = rows.getString(1);
        }
    }

    /** Открывает файл журнала, создаёт схему, если её нет. */
    public static SqliteJournal open(Path path) {
        try {
            Connection connection = DriverManager.getConnection(url(path));
            try (Statement statement = connection.createStatement()) {
                for (String sql : statements(schema())) {
                    statement.execute(sql);
                }
            }
            return new SqliteJournal(connection);
        } catch (SQLException e) {
            throw new IllegalStateException("journal " + path + " cannot be opened: " + e.getMessage(), e);
        }
    }

    static String url(Path path) {
        return "jdbc:sqlite:" + path.toAbsolutePath() + "?journal_mode=WAL&synchronous=FULL&busy_timeout=5000";
    }

    @Override
    public void append(JournalEntry entry) {
        JournalCodec.Encoded encoded = codec.encode(entry);
        try (PreparedStatement insert = connection.prepareStatement(
                "INSERT INTO journal (task_id, type, at, payload) VALUES (?, ?, ?, ?)")) {
            insert.setString(1, entry.taskId().value());
            insert.setString(2, encoded.type());
            insert.setString(3, entry.at().toString());
            insert.setString(4, encoded.payload());
            insert.executeUpdate();
        } catch (SQLException e) {
            throw translate(e, entry, encoded.type());
        }
    }

    @Override
    public List<JournalEntry> readTask(TaskId id) {
        List<JournalEntry> entries = new ArrayList<>();
        try (PreparedStatement select = connection.prepareStatement(
                "SELECT seq, task_id, type, at, payload FROM journal WHERE task_id = ? ORDER BY seq")) {
            select.setString(1, id.value());
            try (ResultSet rows = select.executeQuery()) {
                while (rows.next()) {
                    entries.add(codec.decode(rows.getLong(1), rows.getString(2), rows.getString(3),
                            rows.getString(4), rows.getString(5)));
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException("journal read failed: " + e.getMessage(), e);
        }
        return entries;
    }

    @Override
    public List<TaskId> taskIds() {
        List<TaskId> ids = new ArrayList<>();
        try (Statement statement = connection.createStatement(); ResultSet rows = statement.executeQuery(
                "SELECT task_id FROM journal WHERE type = 'task_received' ORDER BY seq")) {
            while (rows.next()) {
                ids.add(new TaskId(rows.getString(1)));
            }
        } catch (SQLException e) {
            throw new IllegalStateException("journal read failed: " + e.getMessage(), e);
        }
        return ids;
    }

    @Override
    public String journalId() {
        return journalId;
    }

    @Override
    public void close() {
        try {
            connection.close();
        } catch (SQLException e) {
            throw new IllegalStateException("journal close failed: " + e.getMessage(), e);
        }
    }

    /**
     * Нарушение ограничения: триггер → {@code CORE-JRN-001}; второй {@code task_received} → {@code CORE-CLI-001}
     * (второй рубеж AC-16); второй {@code run_done}/{@code call_begin}/{@code call_end} → {@code CORE-JRN-003}.
     */
    private static RuntimeException translate(SQLException e, JournalEntry entry, String type) {
        String message = String.valueOf(e.getMessage());
        CoreException error;
        if (message.contains("CORE-JRN-001")) {
            error = new CoreException("CORE-JRN-001", "journal is append-only");
        } else if (message.contains("UNIQUE") && "task_received".equals(type)) {
            error = new CoreException("CORE-CLI-001", "task " + entry.taskId() + " already exists (in journal)");
        } else if (message.contains("UNIQUE")) {
            error = new CoreException("CORE-JRN-003",
                    "journal order broken at " + entry.taskId() + ": second " + type);
        } else {
            return new IllegalStateException("journal append failed: " + message, e);
        }
        error.initCause(e);
        return error;
    }

    private static String schema() {
        try (InputStream in = SqliteJournal.class.getResourceAsStream(SCHEMA)) {
            if (in == null) {
                throw new IllegalStateException("classpath resource " + SCHEMA + " is missing");
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Скрипт по операторам: конец — {@code ;} в конце строки, для триггера — {@code END;}. */
    static List<String> statements(String script) {
        List<String> statements = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (String line : script.split("\\R")) {
            if (line.isBlank()) {
                continue;
            }
            current.append(line).append('\n');
            String text = current.toString().strip();
            boolean trigger = text.toUpperCase().startsWith("CREATE TRIGGER");
            if (trigger ? text.toUpperCase().endsWith("END;") : text.endsWith(";")) {
                statements.add(text);
                current.setLength(0);
            }
        }
        if (!current.toString().isBlank()) {
            throw new IllegalStateException("journal schema ends without ';'");
        }
        return statements;
    }
}
