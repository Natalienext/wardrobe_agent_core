package org.example.core.adapter.cli;

import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import org.example.core.adapter.fault.BlindRetryRecoveryPolicy;
import org.example.core.adapter.fault.KillingJournal;
import org.example.core.adapter.fault.KillingToolPort;
import org.example.core.adapter.fault.NewKeyRecoveryPolicy;
import org.example.core.adapter.journal.JournalLock;
import org.example.core.adapter.journal.SqliteJournal;
import org.example.core.adapter.memory.HttpMemoryAdapter;
import org.example.core.adapter.model.OpenAiModelAdapter;
import org.example.core.adapter.model.ScriptedModelAdapter;
import org.example.core.adapter.observer.EventLogObserver;
import org.example.core.adapter.terminal.TerminalUserAdapter;
import org.example.core.adapter.tool.McpToolAdapter;
import org.example.core.adapter.tool.RegistryLoader;
import org.example.core.boundary.ext.AutoConfirmHook;
import org.example.core.boundary.ext.BeforeCallHook;
import org.example.core.boundary.ext.CoreObserver;
import org.example.core.boundary.ext.UserConfirmHook;
import org.example.core.boundary.port.JournalPort;
import org.example.core.boundary.port.MemoryPort;
import org.example.core.boundary.port.ModelPort;
import org.example.core.boundary.port.ToolPort;
import org.example.core.boundary.port.UserPort;
import org.example.core.boundary.usecase.AnswerUseCase;
import org.example.core.boundary.usecase.ExecuteCall;
import org.example.core.boundary.usecase.FinishTask;
import org.example.core.boundary.usecase.RecoverCall;
import org.example.core.boundary.usecase.StartUseCase;
import org.example.core.boundary.usecase.StepLoop;
import org.example.core.boundary.usecase.TurnOps;
import org.example.core.domain.CoreException;
import org.example.core.domain.exit.ExitPolicy;
import org.example.core.domain.recovery.ClassRecoveryPolicy;
import org.example.core.domain.recovery.RecoveryPolicy;
import org.example.core.domain.tool.ToolRegistry;
import org.example.core.domain.tool.ToolSchema;
import org.example.core.domain.window.SystemPrompt;

/**
 * Команда {@code core}: {@code run}, {@code resume}, {@code answer}. Собирает адаптеры по env (раздел 10 design) и
 * отдаёт код выхода (раздел 5). Ошибка — {@code <код>: <сообщение>} в stderr.
 */
public final class Main {

    private static final String USAGE = """
            core run --task-id <id> "<текст>"
            core resume
            core answer <id> sent|retry|skip""";

    private static final int INTERNAL_ERROR = 1;
    private static final int START_ERROR = 6;
    private static final Duration MCP_START_TIMEOUT = Duration.ofSeconds(60);

    private final Map<String, String> env;
    private final InputStream in;
    private final PrintStream out;
    private final PrintStream err;
    private final Clock clock = Clock.systemUTC();

    private Main(Map<String, String> env, InputStream in, PrintStream out, PrintStream err) {
        this.env = env;
        this.in = in;
        this.out = out;
        this.err = err;
    }

    public static void main(String[] args) {
        PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
        PrintStream err = new PrintStream(System.err, true, StandardCharsets.UTF_8);
        System.exit(new Main(System.getenv(), System.in, out, err).execute(List.of(args)));
    }

    private int execute(List<String> args) {
        try {
            if (args.size() == 4 && args.getFirst().equals("run") && args.get(1).equals("--task-id")) {
                return start(useCase -> useCase.run(args.get(2), args.get(3)));
            }
            if (args.equals(List.of("resume"))) {
                return start(StartUseCase::resume);
            }
            if (args.size() == 3 && args.getFirst().equals("answer")) {
                return answer(args.get(1), args.get(2));
            }
            err.println(USAGE);
            return START_ERROR;
        } catch (CoreException e) {
            err.println(e.code() + ": " + e.getMessage());
            return exitCode(e.code());
        } catch (RuntimeException e) {
            e.printStackTrace(err);
            return INTERNAL_ERROR;
        }
    }

    /** Раздел 14 design: {@code CLI}, {@code CFG}, {@code REG}, {@code MCP-001} — ошибка запуска. */
    private static int exitCode(String code) {
        return code.startsWith("CORE-CLI-") || code.startsWith("CORE-CFG-") || code.startsWith("CORE-REG-")
                || code.equals("CORE-MCP-001") ? START_ERROR : INTERNAL_ERROR;
    }

    private int answer(String taskId, String answer) {
        Path path = CoreConfig.journal(env);
        try (JournalLock lock = JournalLock.acquire(path); SqliteJournal journal = SqliteJournal.open(path)) {
            new AnswerUseCase(journal, clock).answer(taskId, answer);
        }
        out.println("Ответ записан, задачу продолжит core resume");
        return 0;
    }

    private int start(Function<StartUseCase, StartUseCase.Result> command) {
        CoreConfig config = CoreConfig.from(env);
        ModelPort model = switch (config.model()) {
            case CoreConfig.Model.Scripted scripted -> ScriptedModelAdapter.load(scripted.script());
            case CoreConfig.Model.OpenRouter openRouter -> new OpenAiModelAdapter(OpenAiModelAdapter.OPENROUTER,
                    openRouter.apiKey(), openRouter.name());
        };
        RegistryLoader loader = new RegistryLoader();
        ToolRegistry registry = config.registryFile().map(loader::load)
                .orElseGet(() -> loader.loadResource(RegistryLoader.DEFAULT));
        try (JournalLock lock = JournalLock.acquire(config.journal());
                SqliteJournal journal = SqliteJournal.open(config.journal());
                McpToolAdapter tools = McpToolAdapter.start(config.mcpCommand(), Map.of("API_URL", config.apiUrl()),
                        MCP_START_TIMEOUT);
                HttpMemoryAdapter memory = new HttpMemoryAdapter(config.memoryUrl(), config.userId(),
                        config.recallTimeout())) {
            List<ToolSchema> listed = tools.listTools();
            registry.requireListed(listed);
            JournalPort journalPort = config.kill().<JournalPort>map(kill -> new KillingJournal(journal, kill))
                    .orElse(journal);
            ToolPort toolPort = config.kill().<ToolPort>map(kill -> new KillingToolPort(tools, kill)).orElse(tools);
            return command.apply(assemble(config, model, registry, listed, journalPort, toolPort, memory)).exitCode();
        }
    }

    private StartUseCase assemble(CoreConfig config, ModelPort model, ToolRegistry registry, List<ToolSchema> listed,
            JournalPort journal, ToolPort tools, MemoryPort memory) {
        UserPort user = new TerminalUserAdapter(in, out, TerminalUserAdapter.stdinIsTerminal());
        BeforeCallHook hook = config.autoConfirm() ? new AutoConfirmHook() : new UserConfirmHook(user);
        CoreObserver observer = config.eventsLog().<CoreObserver>map(file -> new EventLogObserver(file, clock))
                .orElse(event -> {
                });
        RecoveryPolicy recovery = recovery(config, journal);
        ExitPolicy policy = new ExitPolicy(config.limits());
        TurnOps turnOps = new TurnOps(journal, memory, observer, clock);
        FinishTask finishTask = new FinishTask(journal, user, turnOps, observer, clock);
        RecoverCall recoverCall = new RecoverCall(journal, tools, registry, recovery, observer, config.toolTimeout(),
                clock);
        ExecuteCall executeCall = new ExecuteCall(journal, tools, hook, recoverCall, observer, config.toolTimeout(),
                clock);
        StepLoop loop = new StepLoop(journal, model, memory, user, registry, listed, policy, config.budget(),
                finishTask, executeCall, recoverCall, turnOps, observer, SystemPrompt.load(), clock);
        return new StartUseCase(journal, loop, finishTask, turnOps, policy, user, config.userId(), clock);
    }

    private static RecoveryPolicy recovery(CoreConfig config, JournalPort journal) {
        RecoveryPolicy byClass = new ClassRecoveryPolicy();
        return config.mutation().map(mutation -> switch (mutation) {
            case NEW_KEY_ON_RETRY -> new NewKeyRecoveryPolicy(byClass, journal);
            case BLIND_RETRY_IRREVERSIBLE -> new BlindRetryRecoveryPolicy(byClass);
        }).orElse(byClass);
    }
}
