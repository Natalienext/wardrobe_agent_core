package org.example.core.boundary.usecase;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.example.core.boundary.ext.CoreEvent;
import org.example.core.boundary.ext.CoreObserver;
import org.example.core.boundary.port.JournalPort;
import org.example.core.boundary.port.MemoryPort;
import org.example.core.boundary.port.ModelPort;
import org.example.core.boundary.port.ModelRequest;
import org.example.core.boundary.port.UserPort;
import org.example.core.domain.CoreException;
import org.example.core.domain.ModelReply;
import org.example.core.domain.NextAction;
import org.example.core.domain.TaskId;
import org.example.core.domain.TaskState;
import org.example.core.domain.ToolCall;
import org.example.core.domain.answer.DialogAnswer;
import org.example.core.domain.answer.HumanAnswer;
import org.example.core.domain.exit.ExitActions;
import org.example.core.domain.exit.ExitPolicy;
import org.example.core.domain.exit.ExitReason;
import org.example.core.domain.journal.JournalEntry;
import org.example.core.domain.journal.JournalEntry.SkipReason;
import org.example.core.domain.memory.Recall;
import org.example.core.domain.tool.ArgumentsCheck;
import org.example.core.domain.tool.ToolClass;
import org.example.core.domain.tool.ToolRegistry;
import org.example.core.domain.tool.ToolSpec;
import org.example.core.domain.tool.ToolSchema;
import org.example.core.domain.window.HistoryItem;
import org.example.core.domain.window.MemoryText;
import org.example.core.domain.window.SystemPrompt;
import org.example.core.domain.window.Window;
import org.example.core.domain.window.WindowBudget;

/** Цикл задачи: журнал → {@code TaskState.nextAction()} → исполнить → записать, пока задача не кончится. */
public class StepLoop {

    /** Чем кончился цикл: причина выхода или остановка без {@code run_done} (модель недоступна, код 5). */
    public sealed interface Outcome {

        record Finished(ExitReason reason) implements Outcome {
        }

        record Stopped(String code) implements Outcome {
        }
    }

    private static final int MAX_QUESTION = 1000;
    private static final int MAX_OPTIONS = 5;

    private final JournalPort journal;
    private final ModelPort model;
    private final MemoryPort memory;
    private final UserPort user;
    private final ToolRegistry registry;
    private final List<ToolSchema> modelTools;
    private final ExitPolicy policy;
    private final WindowBudget budget;
    private final FinishTask finishTask;
    private final ExecuteCall executeCall;
    private final RecoverCall recoverCall;
    private final TurnOps turnOps;
    private final CoreObserver observer;
    private final SystemPrompt prompt;
    private final Clock clock;

    /** {@code listedTools} — ответ {@code tools/list} сервера; модель видит его пересечение с реестром. */
    public StepLoop(JournalPort journal, ModelPort model, MemoryPort memory, UserPort user, ToolRegistry registry,
            List<ToolSchema> listedTools, ExitPolicy policy, WindowBudget budget, FinishTask finishTask,
            ExecuteCall executeCall, RecoverCall recoverCall, TurnOps turnOps, CoreObserver observer,
            SystemPrompt prompt, Clock clock) {
        this.journal = journal;
        this.model = model;
        this.memory = memory;
        this.user = user;
        this.registry = registry;
        this.modelTools = registry.forModel(listedTools);
        this.policy = policy;
        this.budget = budget;
        this.finishTask = finishTask;
        this.executeCall = executeCall;
        this.recoverCall = recoverCall;
        this.turnOps = turnOps;
        this.observer = observer;
        this.prompt = prompt;
        this.clock = clock;
    }

    public Outcome run(TaskId taskId) {
        while (true) {
            TaskState state = TaskState.from(journal.readTask(taskId));
            switch (state.nextAction(policy)) {
                case NextAction.Done done -> {
                    return new Outcome.Finished(state.runDone().orElseThrow().reason());
                }
                case NextAction.Finish finish -> {
                    finishTask.finish(state, finish.reason());
                    return new Outcome.Finished(finish.reason());
                }
                case NextAction.OpenTurn open -> turnOps.openMain(taskId, open.userText(), false);
                case NextAction.CallModel callModel -> {
                    Optional<Outcome> stopped = callModel(taskId, state);
                    if (stopped.isPresent()) {
                        return stopped.get();
                    }
                }
                case NextAction.WaitHuman wait -> {
                    if (!askHuman(wait.waiting())) {
                        return new Outcome.Finished(policy.onHumanDeferred());
                    }
                }
                case NextAction.Recover recover -> recoverCall.recover(recover.openCall(), recover.answer());
                case NextAction.AskConfirmAgain again -> executeCall.askAgain(again.confirm());
                case NextAction.AskQuestionAgain again -> askUntilAnswered(again.question());
                case NextAction.HandleCall handle -> handleCall(taskId, state, handle.call(), handle.confirmed());
                case NextAction.SkipRecorded skip -> executeCall.skipRecorded(taskId, skip.call(), skip.answer());
            }
        }
    }

    /**
     * Вопрос об исходе отправки (решение 25): принимаются только {@code 1/2/3}, иное — вопрос снова. Enter или нет
     * терминала — {@code false} и подсказка {@code core answer}; ответ — {@code human_answer{via: chat}}.
     */
    boolean askHuman(JournalEntry.WaitingHuman waiting) {
        String question = "Задача " + waiting.taskId() + ": неизвестно, дошло ли сообщение:\n" + waiting.messageText();
        HumanAnswer.ChatReply reply = new HumanAnswer.ChatReply.Invalid();
        while (user.interactive() && reply instanceof HumanAnswer.ChatReply.Invalid) {
            reply = HumanAnswer.parseChat(user.ask(question
                    + "\n1 — дошло, 2 — отправить ещё раз, 3 — не отправлять, Enter — отвечу позже"));
        }
        if (reply instanceof HumanAnswer.ChatReply.Answered answered) {
            journal.append(new JournalEntry.HumanAnswered(waiting.taskId(), clock.instant(), waiting.callNo(),
                    answered.answer(), JournalEntry.Via.CHAT));
            return true;
        }
        user.show(ExitActions.of(policy.onHumanDeferred()).message().formatted(question
                + "\nОтветить: core answer " + waiting.taskId() + " sent|retry|skip, затем core resume"));
        return false;
    }

    private Optional<Outcome> callModel(TaskId taskId, TaskState state) {
        int step = (int) state.entries().stream().filter(JournalEntry.ModelResponse.class::isInstance).count() + 1;
        ModelReply reply;
        try {
            Window window = Window.assemble(prompt, state.taskText(), HistoryItem.of(state.entries()),
                    recall(taskId, state), budget);
            reply = model.complete(new ModelRequest(window, modelTools));
        } catch (CoreException e) {
            if (!"CORE-MDL-001".equals(e.code()) && !"CORE-MDL-002".equals(e.code())) {
                throw e;
            }
            journal.append(new JournalEntry.RunStopped(taskId, clock.instant(), "model_unavailable", e.code()));
            user.show(e.code() + ": " + e.getMessage());
            Observers.notify(observer, new CoreEvent.TaskStopped(taskId, "model_unavailable"));
            return Optional.of(new Outcome.Stopped(e.code()));
        }
        journal.append(new JournalEntry.ModelResponse(taskId, clock.instant(), step, reply));
        Observers.notify(observer, new CoreEvent.ModelCalled(taskId, step, reply.usage(), reply.finishReason()));
        return Optional.empty();
    }

    /** Факты на один шаг; отказ памяти — событие, и модель зовётся без неё (AC-13). */
    private MemoryText recall(TaskId taskId, TaskState state) {
        long started = clock.millis();
        return switch (memory.recall(state.recallQuery())) {
            case Recall.Ok ok -> MemoryText.of(ok.text());
            case Recall.Failed failed -> {
                Observers.notify(observer, new CoreEvent.MemoryFailed(taskId, "recall", failed.code(),
                        failed.reason(), clock.millis() - started));
                yield MemoryText.none();
            }
        };
    }

    private void handleCall(TaskId taskId, TaskState state, ToolCall call, boolean confirmed) {
        ModelReply reply = state.lastReply().orElseThrow();
        if (reply.cut()) {
            skip(taskId, call, SkipReason.TRUNCATED,
                    ToolResults.error("CORE-MDL-003", "reply cut: finish_reason " + reply.finishReason()));
            return;
        }
        Optional<ToolSpec> spec = registry.lookupForModel(call.name());
        if (spec.isEmpty()) {
            skip(taskId, call, SkipReason.UNKNOWN_TOOL,
                    ToolResults.error("CORE-TOOL-001", "unknown tool " + call.name()));
            return;
        }
        if (call.arguments() == null) {
            skip(taskId, call, SkipReason.INVALID_ARGS, invalidArgs(call, "arguments are not a JSON object"));
            return;
        }
        if (spec.get().cls() == ToolClass.DIALOG) {
            askUser(taskId, call);
            return;
        }
        Optional<String> mismatch = modelTools.stream().filter(schema -> schema.name().equals(call.name()))
                .findFirst().flatMap(schema -> ArgumentsCheck.mismatch(schema, call.arguments()));
        if (mismatch.isPresent()) {
            skip(taskId, call, SkipReason.INVALID_ARGS, invalidArgs(call, mismatch.get()));
            return;
        }
        executeCall.execute(taskId, state, call, spec.get(), confirmed);
    }

    private void askUser(TaskId taskId, ToolCall call) {
        Map<String, Object> args = call.arguments();
        if (!(args.get("question") instanceof String question) || question.isBlank()
                || question.length() > MAX_QUESTION) {
            skip(taskId, call, SkipReason.INVALID_ARGS, invalidArgs(call, "question must be a string 1..1000 chars"));
            return;
        }
        List<String> options = new ArrayList<>();
        Object rawOptions = args.get("options");
        if (rawOptions != null) {
            if (!(rawOptions instanceof List<?> list) || list.size() > MAX_OPTIONS
                    || !list.stream().allMatch(String.class::isInstance)) {
                skip(taskId, call, SkipReason.INVALID_ARGS, invalidArgs(call, "options must be up to 5 strings"));
                return;
            }
            list.forEach(option -> options.add((String) option));
        }
        JournalEntry.QuestionAsked asked = new JournalEntry.QuestionAsked(taskId, clock.instant(), call.id(),
                question, options);
        journal.append(asked);
        askUntilAnswered(asked);
    }

    /** Показывает записанный вопрос, пока ответ не станет непустым, и пишет {@code user_reply}. */
    private void askUntilAnswered(JournalEntry.QuestionAsked asked) {
        StringBuilder text = new StringBuilder(asked.question());
        for (int i = 0; i < asked.options().size(); i++) {
            text.append('\n').append(i + 1).append(" — ").append(asked.options().get(i));
        }
        Optional<DialogAnswer> answer = Optional.empty();
        while (answer.isEmpty()) {
            answer = DialogAnswer.parse(user.ask(text.toString()), asked.options());
        }
        journal.append(new JournalEntry.UserReply(asked.taskId(), clock.instant(), asked.toolCallId(),
                answer.get().raw(), answer.get().option().orElse(null)));
    }

    private void skip(TaskId taskId, ToolCall call, SkipReason reason, String text) {
        journal.append(new JournalEntry.CallSkipped(taskId, clock.instant(), call.id(), call.name(), reason, text));
    }

    private static String invalidArgs(ToolCall call, String detail) {
        return ToolResults.error("CORE-TOOL-002", "invalid arguments for " + call.name() + ": " + detail);
    }
}
