package org.example.core.adapter.journal;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.example.core.domain.CoreException;
import org.example.core.domain.ModelReply;
import org.example.core.domain.TaskId;
import org.example.core.domain.ToolCall;
import org.example.core.domain.Usage;
import org.example.core.domain.answer.ConfirmationAnswer;
import org.example.core.domain.answer.HumanAnswer;
import org.example.core.domain.exit.ExitReason;
import org.example.core.domain.journal.JournalEntry;
import org.example.core.domain.journal.JournalEntry.CallBegin;
import org.example.core.domain.journal.JournalEntry.CallEnd;
import org.example.core.domain.journal.JournalEntry.CallSkipped;
import org.example.core.domain.journal.JournalEntry.ConfirmAnswered;
import org.example.core.domain.journal.JournalEntry.ConfirmAsked;
import org.example.core.domain.journal.JournalEntry.HumanAnswered;
import org.example.core.domain.journal.JournalEntry.ModelResponse;
import org.example.core.domain.journal.JournalEntry.QuestionAsked;
import org.example.core.domain.journal.JournalEntry.ReminderShown;
import org.example.core.domain.journal.JournalEntry.RunDone;
import org.example.core.domain.journal.JournalEntry.RunResumed;
import org.example.core.domain.journal.JournalEntry.RunStopped;
import org.example.core.domain.journal.JournalEntry.TaskReceived;
import org.example.core.domain.journal.JournalEntry.TurnClosed;
import org.example.core.domain.journal.JournalEntry.TurnOpenFailed;
import org.example.core.domain.journal.JournalEntry.TurnOpened;
import org.example.core.domain.journal.JournalEntry.UserReply;
import org.example.core.domain.journal.JournalEntry.WaitingHuman;
import org.example.core.domain.tool.ToolClass;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Запись журнала ↔ строка таблицы {@code journal}: тип и {@code payload} (JSON раздела 3 design). Из domain-record,
 * без объектов LangChain4j; аргументы вызовов модели хранятся строкой дословно (R-76, Д3). Нечитаемый payload →
 * {@code CORE-JRN-002}.
 */
public final class JournalCodec {

    /** Строка для вставки: тип записи и payload. */
    public record Encoded(String type, String payload) {
    }

    private final JsonMapper json = JsonMapper.builder().build();

    public Encoded encode(JournalEntry entry) {
        Map<String, Object> p = new LinkedHashMap<>();
        String type = switch (entry) {
            case TaskReceived e -> {
                p.put("text", e.text());
                p.put("source", e.source());
                p.put("user_id", e.userId());
                p.put("session_id", e.sessionId());
                yield "task_received";
            }
            case TurnOpened e -> {
                p.put("kind", name(e.kind()));
                p.put("external_id", e.externalId());
                p.put("turn_id", e.turnId());
                p.put("recovered", e.recovered());
                p.put("late", e.late());
                yield "turn_opened";
            }
            case TurnOpenFailed e -> {
                p.put("kind", name(e.kind()));
                p.put("late", e.late());
                p.put("code", e.code());
                p.put("reason", e.reason());
                yield "turn_open_failed";
            }
            case ModelResponse e -> {
                p.put("step", e.step());
                p.put("reply", reply(e.reply()));
                yield "model_response";
            }
            case ConfirmAsked e -> {
                p.put("tool_call_id", e.toolCallId());
                p.put("tool", e.tool());
                p.put("shown", e.shown());
                yield "confirm_asked";
            }
            case ConfirmAnswered e -> {
                p.put("tool_call_id", e.toolCallId());
                p.put("text", e.text());
                p.put("answer", switch (e.answer()) {
                    case ConfirmationAnswer.Yes yes -> "yes";
                    case ConfirmationAnswer.No no -> "no";
                    case ConfirmationAnswer.Edit edit -> "edit";
                });
                if (e.answer() instanceof ConfirmationAnswer.Edit edit && !edit.text().equals(e.text())) {
                    p.put("edit_text", edit.text());
                }
                p.put("auto", e.auto());
                yield "confirm_answered";
            }
            case CallBegin e -> {
                p.put("call_no", e.callNo());
                p.put("tool_call_id", e.toolCallId());
                p.put("tool", e.tool());
                p.put("class", e.toolClass().name());
                p.put("arguments", e.arguments());
                p.put("idempotency_key", e.idempotencyKey());
                yield "call_begin";
            }
            case CallEnd e -> {
                p.put("call_no", e.callNo());
                p.put("status", name(e.status()));
                p.put("result", e.result());
                p.put("error_code", e.errorCode());
                p.put("decided_by", name(e.decidedBy()));
                p.put("retried", e.retried());
                yield "call_end";
            }
            case CallSkipped e -> {
                p.put("tool_call_id", e.toolCallId());
                p.put("tool", e.tool());
                p.put("reason", name(e.reason()));
                p.put("text", e.text());
                yield "call_skipped";
            }
            case QuestionAsked e -> {
                p.put("tool_call_id", e.toolCallId());
                p.put("question", e.question());
                p.put("options", e.options());
                yield "question_asked";
            }
            case UserReply e -> {
                p.put("tool_call_id", e.toolCallId());
                p.put("text", e.text());
                p.put("option", e.option());
                yield "user_reply";
            }
            case WaitingHuman e -> {
                p.put("call_no", e.callNo());
                p.put("tool", e.tool());
                p.put("message_id", e.messageId());
                p.put("check", e.check());
                p.put("message_text", e.messageText());
                yield "waiting_human";
            }
            case HumanAnswered e -> {
                p.put("call_no", e.callNo());
                p.put("answer", name(e.answer()));
                p.put("via", name(e.via()));
                yield "human_answer";
            }
            case ReminderShown e -> {
                p.put("during_task", e.duringTask().value());
                yield "reminder_shown";
            }
            case RunResumed e -> {
                p.put("resume_no", e.resumeNo());
                p.put("after", name(e.after()));
                yield "run_resumed";
            }
            case RunStopped e -> {
                p.put("reason", e.reason());
                p.put("code", e.code());
                yield "run_stopped";
            }
            case RunDone e -> {
                p.put("reason", name(e.reason()));
                p.put("final_text", e.finalText());
                p.put("done_calls", e.doneCalls());
                p.put("uncertain_calls", e.uncertainCalls());
                yield "run_done";
            }
            case TurnClosed e -> {
                p.put("kind", name(e.kind()));
                p.put("outcome", name(e.outcome()));
                p.put("note", e.note());
                yield "turn_closed";
            }
        };
        return new Encoded(type, json.writeValueAsString(p));
    }

    /** Строка журнала → запись; {@code seq} — для сообщения {@code CORE-JRN-002}. */
    public JournalEntry decode(long seq, String taskId, String type, String at, String payload) {
        try {
            Map<String, Object> p = map(json.readValue(payload, Map.class));
            TaskId task = new TaskId(taskId);
            Instant time = Instant.parse(at);
            return switch (type) {
                case "task_received" -> new TaskReceived(task, time, str(p, "text"), str(p, "source"),
                        str(p, "user_id"), str(p, "session_id"));
                case "turn_opened" -> new TurnOpened(task, time, enumOf(JournalEntry.TurnKind.class, p, "kind"),
                        str(p, "external_id"), str(p, "turn_id"), bool(p, "recovered"), bool(p, "late"));
                case "turn_open_failed" -> new TurnOpenFailed(task, time,
                        enumOf(JournalEntry.TurnKind.class, p, "kind"), bool(p, "late"), str(p, "code"),
                        str(p, "reason"));
                case "model_response" -> new ModelResponse(task, time, num(p, "step"), reply(map(p.get("reply"))));
                case "confirm_asked" -> new ConfirmAsked(task, time, str(p, "tool_call_id"), str(p, "tool"),
                        str(p, "shown"));
                case "confirm_answered" -> new ConfirmAnswered(task, time, str(p, "tool_call_id"), str(p, "text"),
                        confirmation(p), bool(p, "auto"));
                case "call_begin" -> new CallBegin(task, time, num(p, "call_no"), str(p, "tool_call_id"),
                        str(p, "tool"), ToolClass.valueOf(str(p, "class")), map(p.get("arguments")),
                        str(p, "idempotency_key"));
                case "call_end" -> new CallEnd(task, time, num(p, "call_no"),
                        enumOf(JournalEntry.CallStatus.class, p, "status"), str(p, "result"), str(p, "error_code"),
                        enumOf(JournalEntry.DecidedBy.class, p, "decided_by"), bool(p, "retried"));
                case "call_skipped" -> new CallSkipped(task, time, str(p, "tool_call_id"), str(p, "tool"),
                        enumOf(JournalEntry.SkipReason.class, p, "reason"), str(p, "text"));
                case "question_asked" -> new QuestionAsked(task, time, str(p, "tool_call_id"), str(p, "question"),
                        strings(p.get("options")));
                case "user_reply" -> new UserReply(task, time, str(p, "tool_call_id"), str(p, "text"),
                        str(p, "option"));
                case "waiting_human" -> new WaitingHuman(task, time, num(p, "call_no"), str(p, "tool"),
                        str(p, "message_id"), str(p, "check"), str(p, "message_text"));
                case "human_answer" -> new HumanAnswered(task, time, num(p, "call_no"),
                        enumOf(HumanAnswer.class, p, "answer"), enumOf(JournalEntry.Via.class, p, "via"));
                case "reminder_shown" -> new ReminderShown(task, time, new TaskId(str(p, "during_task")));
                case "run_resumed" -> new RunResumed(task, time, num(p, "resume_no"),
                        enumOf(JournalEntry.ResumeAfter.class, p, "after"));
                case "run_stopped" -> new RunStopped(task, time, str(p, "reason"), str(p, "code"));
                case "run_done" -> new RunDone(task, time, enumOf(ExitReason.class, p, "reason"),
                        str(p, "final_text"), ints(p.get("done_calls")), ints(p.get("uncertain_calls")));
                case "turn_closed" -> new TurnClosed(task, time, enumOf(JournalEntry.TurnKind.class, p, "kind"),
                        enumOf(JournalEntry.TurnOutcome.class, p, "outcome"), str(p, "note"));
                default -> throw new IllegalArgumentException("unknown type " + type);
            };
        } catch (RuntimeException e) {
            throw unreadable(seq, e);
        }
    }

    private static CoreException unreadable(long seq, Exception cause) {
        CoreException error = new CoreException("CORE-JRN-002", "journal entry " + seq + " unreadable");
        error.initCause(cause);
        return error;
    }

    private static Map<String, Object> reply(ModelReply reply) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("text", reply.text());
        List<Map<String, Object>> calls = new ArrayList<>();
        for (ToolCall call : reply.calls()) {
            Map<String, Object> c = new LinkedHashMap<>();
            c.put("id", call.id());
            c.put("name", call.name());
            c.put("arguments", call.argumentsRaw());
            calls.add(c);
        }
        r.put("calls", calls);
        r.put("usage", Map.of("input", reply.usage().input(), "output", reply.usage().output(),
                "total", reply.usage().total()));
        r.put("finish_reason", reply.finishReason());
        r.put("model", reply.model());
        return r;
    }

    private ModelReply reply(Map<String, Object> r) {
        List<ToolCall> calls = new ArrayList<>();
        for (Object item : (List<?>) r.get("calls")) {
            Map<String, Object> c = map(item);
            String raw = str(c, "arguments");
            calls.add(new ToolCall(str(c, "id"), str(c, "name"), raw, argumentsOf(raw)));
        }
        Map<String, Object> usage = map(r.get("usage"));
        return new ModelReply(str(r, "text"), calls,
                usage == null ? null : new Usage(num(usage, "input"), num(usage, "output"), num(usage, "total")),
                str(r, "finish_reason"), str(r, "model"));
    }

    /** Разобранные аргументы — только для JSON-объекта; иначе {@code null}, как у адаптера модели. */
    private Map<String, Object> argumentsOf(String raw) {
        try {
            Object value = json.readValue(raw, Object.class);
            return value instanceof Map<?, ?> ? map(value) : null;
        } catch (JacksonException e) {
            return null;
        }
    }

    private static ConfirmationAnswer confirmation(Map<String, Object> p) {
        return switch (str(p, "answer")) {
            case "yes" -> new ConfirmationAnswer.Yes();
            case "no" -> new ConfirmationAnswer.No();
            case "edit" -> new ConfirmationAnswer.Edit(p.containsKey("edit_text") ? str(p, "edit_text")
                    : str(p, "text"));
            default -> throw new IllegalArgumentException("unknown confirmation " + p.get("answer"));
        };
    }

    private static String name(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }

    private static <E extends Enum<E>> E enumOf(Class<E> type, Map<String, Object> p, String field) {
        return Enum.valueOf(type, str(p, field).toUpperCase(Locale.ROOT));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object value) {
        return (Map<String, Object>) value;
    }

    private static String str(Map<String, Object> p, String field) {
        Object value = p.get(field);
        if (value != null && !(value instanceof String)) {
            throw new IllegalArgumentException(field + " is not a string");
        }
        return (String) value;
    }

    private static int num(Map<String, Object> p, String field) {
        return ((Number) p.get(field)).intValue();
    }

    private static boolean bool(Map<String, Object> p, String field) {
        return (Boolean) p.get(field);
    }

    private static List<String> strings(Object value) {
        return value == null ? null : ((List<?>) value).stream().map(String.class::cast).toList();
    }

    private static List<Integer> ints(Object value) {
        return value == null ? null : ((List<?>) value).stream().map(item -> ((Number) item).intValue()).toList();
    }
}
