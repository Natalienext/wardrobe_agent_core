CREATE TABLE IF NOT EXISTS journal_meta (id INTEGER PRIMARY KEY CHECK (id = 1), journal_id TEXT NOT NULL);
INSERT OR IGNORE INTO journal_meta VALUES (1, lower(hex(randomblob(16))));
CREATE TABLE IF NOT EXISTS journal (
  seq     INTEGER PRIMARY KEY AUTOINCREMENT,
  task_id TEXT NOT NULL,
  type    TEXT NOT NULL CHECK (type IN ('task_received','turn_opened','turn_open_failed','model_response',
          'call_begin','call_end','call_skipped','question_asked','user_reply','confirm_asked','confirm_answered',
          'waiting_human','human_answer','reminder_shown','run_resumed','run_stopped','run_done','turn_closed')),
  at      TEXT NOT NULL,
  payload TEXT NOT NULL CHECK (json_valid(payload)));
CREATE UNIQUE INDEX IF NOT EXISTS ux_task  ON journal(task_id) WHERE type = 'task_received';
CREATE UNIQUE INDEX IF NOT EXISTS ux_done  ON journal(task_id) WHERE type = 'run_done';
CREATE UNIQUE INDEX IF NOT EXISTS ux_begin ON journal(task_id, json_extract(payload,'$.call_no')) WHERE type = 'call_begin';
CREATE UNIQUE INDEX IF NOT EXISTS ux_end   ON journal(task_id, json_extract(payload,'$.call_no')) WHERE type = 'call_end';
CREATE TRIGGER IF NOT EXISTS journal_no_update BEFORE UPDATE ON journal
  BEGIN SELECT RAISE(ABORT, 'CORE-JRN-001 journal is append-only'); END;
CREATE TRIGGER IF NOT EXISTS journal_no_delete BEFORE DELETE ON journal
  BEGIN SELECT RAISE(ABORT, 'CORE-JRN-001 journal is append-only'); END;
