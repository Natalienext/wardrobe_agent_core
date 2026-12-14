package org.example.core.boundary.usecase;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import org.example.core.boundary.port.JournalPort;
import org.example.core.boundary.port.UserPort;
import org.example.core.domain.CoreException;
import org.example.core.domain.TaskId;
import org.example.core.domain.TaskState;
import org.example.core.domain.exit.ExitActions;
import org.example.core.domain.exit.ExitPolicy;
import org.example.core.domain.exit.ExitPolicy.Mode;
import org.example.core.domain.exit.ExitPolicy.StartDecision;
import org.example.core.domain.exit.ExitReason;
import org.example.core.domain.journal.JournalEntry;

/**
 * Старт и подъём (раздел 6 design): {@code core run} и {@code core resume}. Шаги 2–6: проверка новой задачи,
 * недоделанные ходы памяти законченных задач, незаконченные задачи в порядке {@code task_received} через
 * {@code ExitPolicy.onStart}, новая задача, напоминания ждущим задачам. Код выхода запуска — по последней задаче, которая шла в этом запуске (решение 28).
 */
public class StartUseCase {

    /** Задача, которая шла в этом запуске, и чем кончился её цикл. */
    public record TaskRun(TaskId taskId, StepLoop.Outcome outcome) {
    }

    /** Итог запуска; {@code exitCode} — по последней задаче, 0 — если задач не было. */
    public record Result(List<TaskRun> tasks) {

        public Result {
            tasks = List.copyOf(tasks);
        }

        public int exitCode() {
            if (tasks.isEmpty()) {
                return 0;
            }
            return switch (tasks.getLast().outcome()) {
                case StepLoop.Outcome.Finished finished -> ExitActions.of(finished.reason()).exitCode().orElse(0);
                case StepLoop.Outcome.Stopped stopped -> MODEL_UNAVAILABLE;
            };
        }
    }

    /** Модель недоступна ({@code CORE-MDL-001/002}): задача не кончилась (раздел 5). */
    public static final int MODEL_UNAVAILABLE = 5;

    private final JournalPort journal;
    private final StepLoop loop;
    private final FinishTask finishTask;
    private final TurnOps turnOps;
    private final ExitPolicy policy;
    private final UserPort user;
    private final String userId;
    private final Clock clock;

    public StartUseCase(JournalPort journal, StepLoop loop, FinishTask finishTask, TurnOps turnOps, ExitPolicy policy,
            UserPort user, String userId, Clock clock) {
        this.journal = journal;
        this.loop = loop;
        this.finishTask = finishTask;
        this.turnOps = turnOps;
        this.policy = policy;
        this.user = user;
        this.userId = userId;
        this.clock = clock;
    }

    /** {@code core run --task-id <id> "<текст>"}: id и текст проверяются до любой записи (AC-16). */
    public Result run(String rawTaskId, String text) {
        TaskId taskId = new TaskId(rawTaskId);
        JournalEntry.TaskReceived received = new JournalEntry.TaskReceived(taskId, clock.instant(), text, "cli:run",
                userId, "core-" + taskId.value());
        List<JournalEntry> existing = journal.readTask(taskId);
        if (!existing.isEmpty()) {
            throw new CoreException("CORE-CLI-001", "task " + taskId + " already exists (" + status(existing) + ")");
        }
        finishTurns();
        List<TaskRun> runs = resumeUnfinished(Mode.RUN);
        journal.append(received);
        runs.add(new TaskRun(taskId, loop.run(taskId)));
        if (user.interactive()) {
            remind(taskId, runs);
        }
        return new Result(runs);
    }

    /**
     * Шаг 6 (решения 10, 27): каждой ждущей задаче без напоминания — {@code reminder_shown} и вопрос; ответ
     * продолжает задачу в этом же процессе, без {@code run_resumed} (решение 23).
     */
    private void remind(TaskId duringTask, List<TaskRun> runs) {
        for (TaskId taskId : journal.taskIds()) {
            TaskState state = TaskState.from(journal.readTask(taskId));
            Optional<JournalEntry.WaitingHuman> waiting = state.waitingHuman();
            if (waiting.isEmpty() || state.reminderShown()) {
                continue;
            }
            journal.append(new JournalEntry.ReminderShown(taskId, clock.instant(), duringTask));
            if (loop.askHuman(waiting.get())) {
                runs.add(new TaskRun(taskId, loop.run(taskId)));
            }
        }
    }

    /** {@code core resume}: без новой задачи. */
    public Result resume() {
        finishTurns();
        return new Result(resumeUnfinished(Mode.RESUME));
    }

    /** Шаг 3: ходы памяти законченных задач, не закрытые из-за падения или отказа Л8 (решения 13, 14, 24). */
    private void finishTurns() {
        journal.taskIds().forEach(turnOps::run);
    }

    private List<TaskRun> resumeUnfinished(Mode mode) {
        List<TaskRun> runs = new ArrayList<>();
        for (TaskId taskId : journal.taskIds()) {
            TaskState state = TaskState.from(journal.readTask(taskId));
            if (state.runDone().isPresent()) {
                continue;
            }
            switch (policy.onStart(state, mode)) {
                case StartDecision.Skip skip -> {
                }
                case StartDecision.Finish finish -> {
                    if (finish.reason() == ExitReason.AUTO_CLOSED) {
                        state.openCall().ifPresent(this::closeUnanswered);
                    }
                    finishTask.finish(state, finish.reason());
                    runs.add(new TaskRun(taskId, new StepLoop.Outcome.Finished(finish.reason())));
                }
                case StartDecision.Resume resume -> {
                    if (resume.lift()) {
                        journal.append(new JournalEntry.RunResumed(taskId, clock.instant(), state.resumeCount() + 1,
                                resume.after()));
                    }
                    runs.add(new TaskRun(taskId, loop.run(taskId)));
                }
            }
        }
        return runs;
    }

    /** Автозакрытие: вызов без ответа человека закрывается, отправка не повторяется (AC-7). */
    private void closeUnanswered(JournalEntry.CallBegin call) {
        journal.append(new JournalEntry.CallEnd(call.taskId(), clock.instant(), call.callNo(),
                JournalEntry.CallStatus.INTERRUPTED, "interrupted; ответа человека нет, исход неизвестен", null,
                JournalEntry.DecidedBy.AUTO_CLOSED, false));
    }

    private static String status(List<JournalEntry> entries) {
        return TaskState.from(entries).runDone()
                .map(done -> "done: " + done.reason().name().toLowerCase(Locale.ROOT))
                .orElse("unfinished");
    }
}
