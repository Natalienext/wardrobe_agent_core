# Plan: ядро агента-стилиста, которое переживает kill -9

- **Дата:** 2026-12-13. **Вход:** `docs/core/design.md`, `docs/core/REVIEW-design.md`, `docs/core/grill.md`, постановка `mcp_hermes/клод_агенты/ДЗ Л13.docx` (задания 4–7).
- **Порядок** (постановка): цикл и политика на фейке модели → окно → журнал и подъём → MCP-клиент и классы → память; внутри — domain → boundary → adapter → точка входа. Доработка Л6 (М8–М11) стоит до MCP-клиента (М14).
- **Сокращения путей.** Ядро (этот репозиторий): `D` = `core-domain/src/main/java/org/example/core/domain`, `B` = `core-boundary/src/main/java/org/example/core/boundary`, `A` = `core-adapter/src/main/java/org/example/core/adapter`; тесты — то же под `src/test/java`, обозначены `Dt`, `Bt`, `At`. Л6: `W` = `wardrobe-api/src/main/java/org/example/wardrobe`, `Wt` — его тесты, `M` = `wardrobe-mcp/src/main/java/org/example/wardrobe/mcp`, `Mt` — тесты.
- **Проверка** ядра выполняется из корня `wardrobe-agent-core`, Л6 — из корня `mcp_hermes`.

## Вехи

**М1: Каркас сборки и доменные значения**
- Файлы: `pom.xml` — родитель, Java 21, модули, версии (LangChain4j 1.25.0, mcp-core 2.0.0, sqlite-jdbc 3.55.0.0, Jackson), JUnit 5, surefire + failsafe; `core-domain/pom.xml`, `core-boundary/pom.xml` (→ domain), `core-adapter/pom.xml` (→ boundary); `D/TaskId.java` (шаблон, `CORE-CLI-005`); `D/CoreException.java` (код + сообщение); `D/journal/JournalEntry.java` — sealed, 18 record раздела 3 (`TaskReceived` 1..20 000, `CORE-CLI-006`); `D/{ToolCall,ModelReply,Usage,CallKeys}.java`; `D/answer/{ConfirmationAnswer,HumanAnswer,DialogAnswer}.java`.
- Тесты: `Dt/TaskIdTest`; `Dt/journal/JournalEntryTest` — `emptyTaskTextIsRejected`, текст > 20 000 отклонён; `Dt/ModelReplyTest` — нет usage → `CORE-MDL-002`, `id` вызова не пуст; `Dt/CallKeysTest` — `"<task>:<no>"`; `Dt/answer/*Test` — `optionDigitIsReplacedWithOptionText`, `parseCli`/`parseChat` (`CORE-CLI-004`, `""` → Later), «1/2/иное» подтверждения.
- Приёмка: основа AC-6, AC-16.
- Проверка: `mvn -q verify`
- Зависит от: нет

**М2: TaskState, ExitPolicy.onStep, реестр**
- Файлы: `D/TaskState.java` — `from` (`CORE-JRN-003`), `nextAction` строки 1, 7, 8, 9, `counters()`; `D/NextAction.java` (sealed); `D/exit/{ExitReason,Limits,ExitPolicy,ExitActions}.java` — `onStep`, `Limits` (`CORE-CFG-002`), `switch` без `default`; `D/tool/{ToolClass,ToolSpec,ToolRegistry,ToolSchema}.java` — правила `CORE-REG-001`, `ask_user` в коде, `lookupForModel`.
- Тесты: `Dt/TaskStateTest` — `journaledModelReplyIsNotRequestedAgain`, `userReplyResetsModelCallCount`, порядок нарушен → `CORE-JRN-003`; `Dt/exit/ExitPolicyTest` — `textWithoutCallsFinishesWithDone`, `modelCallLimitStopsWithMaxTurns`, `tokenLimitStopsWithBudget`, `differentErrorsInRowStop`, `successResetsErrors`, `refusalIsNotError`, `emptyReplyCountsAsError`, обрезанный ответ — не `DONE`; `Dt/exit/ExitActionsTest` — `everyReasonHasAction`; `Dt/tool/ToolRegistryTest` — `irreversibleWithoutCheckFieldIsRejected`, `missingClassIsRejected`, `checkOnReadIsRejected`, `hiddenCheckToolIsNotCallableByModel`.
- Приёмка: AC-8, AC-10, AC-17, AC-18 (domain), AC-2 (domain), I-12 частично, I-14.
- Проверка: `mvn -q verify -pl core-domain`
- Зависит от: М1

**М3: Цикл на фейке модели**
- Файлы: `B/port/{ModelPort,ModelRequest,ModelUnavailableException,JournalPort,UserPort}.java`; `B/ext/{CoreObserver,CoreEvent}.java`; `B/usecase/{StepLoop,FinishTask}.java` — `CallModel`, `ask_user` → `question_asked`/`user_reply`, `unknown_tool`, `invalid_args`, `truncated`, `run_stopped`, `Finish` → `run_done`; `D/TaskState.java` — строка 5; `D/window/{Window,SystemPrompt}.java` — пока system + задача + история, без бюджета и памяти; `core-domain/src/main/resources/prompts/system.md`.
- Тесты: `Bt/fake/{FakeModel,InMemoryJournal,ScriptedUser,RecordingObserver}.java`; `Bt/usecase/StepLoopTest` — `textWithoutCallsFinishesWithDone`, `modelCallLimitStopsWithMaxTurns`, `unknownToolIsNotRunAndModelGetsError`, `nonJsonArgumentsAreSkippedAsInvalid`, `askUserOffSchemaIsSkippedAsInvalid`, `truncatedReplyIsNotExecuted`, `emptyReplyCountsAsError`, `userReplyResetsErrors`, `emptyAnswerIsAskedAgain`, `unansweredQuestionIsAskedAgain`, `replyWithoutUsageStopsWithMdl002`, `journaledModelReplyIsNotRequestedAgain` (счётчик фейка = 0), исключение observer не роняет цикл.
- Приёмка: AC-2, AC-8, AC-10, AC-14 (вопрос), AC-17, AC-18.
- Проверка: `mvn -q verify -pl core-boundary -am`
- Зависит от: М2

**М4: Исполнение вызова и подтверждение (hook)**
- Файлы: `B/port/{ToolPort,ToolOutcome}.java`; `B/ext/{BeforeCallHook,PendingCall,HookDecision,UserConfirmHook,AutoConfirmHook}.java`; `B/usecase/ExecuteCall.java` — `confirm_asked` → hook → `confirm_answered` → `call_begin` (ключ `CallKeys`) → `ToolPort.call` → `call_end`; refused/edited → `call_skipped`; `Unknown` пока → `call_end{unknown}`; `D/TaskState.java` — строка 4, `confirmed` в строке 7 (решение 29).
- Тесты: `Bt/fake/FakeToolPort.java` (счётчик эффектов, дедуп по ключу, `Unknown`); `Bt/usecase/ExecuteCallTest` — `callBeginIsJournaledBeforeToolRuns`, `callEndIsJournaledAfterResult`, `refusalDoesNotCallTool`, `editDoesNotCallToolAndReachesModel`, `emptyConfirmationIsAskedAgain`, `recordedYesIsReusedAfterCrash`, `autoConfirmDoesNotResetModelCalls`, `unansweredConfirmationIsAskedAgain`.
- Приёмка: AC-6, AC-14 (подтверждение), I-1, I-11.
- Проверка: `mvn -q verify -pl core-boundary -am`
- Зависит от: М3

**М5: Сборщик окна по контракту**
- Файлы: `D/window/Window.java` — все части раздела 4, резка старших пар целиком кроме пар с текстом пользователя, память — последним сообщением, `CORE-WIN-001`; `D/window/{WindowBudget,TokenEstimate,MemoryText,ToolResultText,HistoryItem}.java`; `D/tool/ToolRegistry.java` — схемы без `visible=false` и без `keyParam`; `B/usecase/StepLoop.java` — передаёт бюджеты.
- Тесты: `Dt/window/WindowTest` — `memoryIsLastMessage`, `memoryNeverSplitsCallAndResult`, `injectedToolTextStaysInToolMessage`, старшая пара уходит целиком, пара `ask_user` не режется, лишние строки памяти — с конца, у каждого `tool_call` есть `tool`; `Dt/window/TokenEstimateTest` — `ceil(chars/3)`; `Dt/tool/ToolRegistryTest` — `keyParam` вырезан из схемы.
- Приёмка: AC-12, I-8, I-9.
- Проверка: `mvn -q verify -pl core-boundary -am`
- Зависит от: М3

**М6: Журнал SQLite**
- Файлы: `core-adapter/pom.xml` — sqlite-jdbc, Jackson; `core-adapter/src/main/resources/journal-schema.sql`; `A/journal/{SqliteJournal,JournalCodec,JournalLock}.java` — URL с `WAL`/`synchronous=FULL`, триггер → `CORE-JRN-001`, `journal_id`, `CORE-CLI-007`.
- Тесты: `At/journal/SqliteJournalTest` — переоткрытие, `updateIsRejected`, `deleteIsRejected`, `secondTaskReceivedIsRejected`, `ux_begin`/`ux_end`, `journal_id` стабилен; `At/journal/JournalCodecTest` — круг всех 18 типов, `argumentsRaw` дословно, `CORE-JRN-002`; `At/journal/JournalLockTest` — `secondCoreInstanceIsRejected`; `At/journal/JournalDurabilityIT` — `entrySurvivesHalt` (дочерний JVM + `halt`).
- Приёмка: I-10, I-13 (второй рубеж), I-17.
- Проверка: `mvn -q verify -pl core-adapter -am`
- Зависит от: М1

**М7: Старт и подъём**
- Файлы: `D/TaskState.java` — `isLift`, `resumeCount`; `D/exit/ExitPolicy.java` — `onStart`: `Skip`, `Finish(PARKED)`, `Resume`; `B/usecase/StartUseCase.java` — `run`/`resume`, шаги 2, 4, 5 раздела 6, `run_resumed`, несколько задач в порядке `task_received`, код последней.
- Тесты: `Dt/TaskStateTest` — `restartOnUnansweredQuestionIsNotLift`, `modelUnavailableDoesNotCountLift`; `Dt/exit/ExitPolicyTest` — `sixthLiftParksTask`; `Bt/usecase/StartUseCaseTest` — `duplicateTaskIdIsRejected`, `parkedTaskIsNotResumed`, `journaledModelReplyIsNotRequestedAgain` через `resume`, вопрос задаётся снова после рестарта, код выхода — по последней задаче.
- Приёмка: AC-2, AC-9, AC-14, AC-16, I-6 частично, I-13.
- Проверка: `mvn -q verify -pl core-boundary -am`
- Зависит от: М4

**М8 (репозиторий mcp_hermes): H2 в файле, повторный старт**
- Файлы: `wardrobe-api/pom.xml` — `spring-boot-starter-test`; `wardrobe-api/src/main/resources/application.yml` — `jdbc:h2:file:${WARDROBE_DB_PATH:./data/wardrobe}`; `…/resources/schema.sql` — `IF NOT EXISTS`, `item_seq`, таблицы `item_idempotency`, `send_attempt` (+ индекс), `counter`; `…/resources/data.sql` → `seed.sql`; `W/infrastructure/persistence/SeedRunner.java`; `W/infrastructure/persistence/ItemEntity.java` — `@SequenceGenerator`, `allocationSize = 1`.
- Тесты: `Wt/infrastructure/persistence/RestartTest` — `seedLoadsOnlyIntoEmptyDatabase` (два старта на одном файле), `newItemIdsAreUniqueAcrossRestarts`.
- Приёмка: решение 18, К-4.
- Проверка: `mvn -q -pl wardrobe-api test`
- Зависит от: нет

**М9 (репозиторий mcp_hermes): запись с ключом и коды ошибок**
- Файлы: `W/domain/{ErrorCode,WardrobeException,IdempotentRecord,NewItem,ItemIdempotencyRepository,CounterRepository}.java`; `W/application/{AddItemUseCase,GetItemUseCase}.java` — `GetItemUseCase`: +1 к `reads`, нет вещи → `WRD-NF-001`; `W/application/SearchItemsUseCase.java` — +1 к `reads`; `W/infrastructure/persistence/{ItemIdempotencyEntity,ItemIdempotencyJpaRepository,JpaItemIdempotencyRepository,JdbcCounterRepository}.java`; `W/web/{ItemController,AddItemRequest,AddItemResponse,ApiExceptionHandler}.java` — `POST /api/items`, `GET /api/items/{id}`, тело `{code, error}`.
- Тесты: `Wt/fake/{FakeItemRepository,FakeIdempotencyRepository,FakeCounters}.java`; `Wt/application/AddItemUseCaseTest` — `sameKeyReturnsPreviousItemWithoutSecondInsert`, `sameKeyDifferentPayloadIsState001`, `WRD-VAL-001…005`; `Wt/application/GetItemUseCaseTest` — `getItemReturnsItemAndCountsRead`, `unknownItemIdIsNf001`; `Wt/web/ItemControllerTest` (MockMvc) — 201, 200 `replayed:true`, 400 со списком значений, 409, `GET` по id 200 / 404.
- Приёмка: AC-3, I-3 (API).
- Проверка: `mvn -q -pl wardrobe-api test`
- Зависит от: М8

**М10 (репозиторий mcp_hermes): отправка, проверка, счётчики**
- Файлы: `W/domain/{SendAttempt,SendStatus,MessageSender,SendAttemptRepository}.java`; `W/application/{SendMessageUseCase,MessageStatusUseCase,StatsUseCase}.java`; `W/infrastructure/sender/{TelegramMessageSender,StubMessageSender}.java`; `W/infrastructure/persistence/{SendAttemptEntity,SendAttemptJpaRepository,JpaSendAttemptRepository}.java`; `W/web/{MessageController,StatsController}.java`; `application.yml` — `wardrobe.sender`, `WARDROBE_STUB_DELAY_MS`.
- Тесты: `Wt/fake/{FakeMessageSender,FakeSendAttemptRepository}.java`; `Wt/application/SendMessageUseCaseTest` — `secondSendCreatesSecondEffect`, `statusIsSentAfterSend`, `statusIsNotSentForUnknownId`, `statusIsUnknownWhileAttemptStarted`, 4xx → `WRD-SEND-002`, сеть → `WRD-SEND-001`; `Wt/web/MessageControllerTest`, `Wt/web/StatsControllerTest`.
- Приёмка: AC-1, AC-4 (сторона API).
- Проверка: `mvn -q -pl wardrobe-api test`
- Зависит от: М9

**М11 (репозиторий mcp_hermes): MCP-tools записи, отправки, проверки**
- Файлы: `wardrobe-mcp/pom.xml` — test-зависимость; `M/client/WardrobeApiClient.java` — таймауты 2 с / 15 с, `addItem`, `getItem`, `sendMessage`, `messageStatus`, 4xx → тело, 5xx → `WRD-NET-002`, сеть → `WRD-NET-001`; `M/tool/{WardrobeAddItemTool,WardrobeGetItemTool,OutfitSendTool,OutfitSendCheckTool}.java` — аннотации раздела 9; `wardrobe-mcp/src/main/resources/application.yml` — `wardrobe.api-read-timeout`.
- Тесты: `Mt/ToolsListTest` — `newToolsAreListed`; `Mt/client/WardrobeApiClientTest` (локальный `HttpServer`) — 4xx, 5xx, таймаут.
- Приёмка: задание 5 «готово» — новые tools в `tools/list`.
- Проверка: `mvn -q -pl wardrobe-api,wardrobe-mcp verify`
- Зависит от: М10

**М12: Классы инструментов и восстановление**
- Файлы: `D/recovery/{RecoveryPolicy,RecoveryDecision,ClassRecoveryPolicy}.java` — `decide`, `onLiveUnknown`; `B/usecase/RecoverCall.java` — повтор тем же `call_end`, проверка, `waiting_human`; `B/usecase/ExecuteCall.java` — `Unknown` → `onLiveUnknown`; `D/TaskState.java` — строки 3, 6.
- Тесты: `Dt/recovery/ClassRecoveryPolicyTest` — решения по каждому классу; `Bt/usecase/RecoverCallTest` — `readIsRetriedAfterCrashWithoutCallEnd`, `writeKeyedIsRetriedWithKeyFromCallBegin`, `toolTimeoutIsRetriedWithSameCallNoAndKey`, `irreversibleIsCheckedBeforeRetry`, `irreversibleWithoutCheckWaitsForHuman`, `checkUnknownWaitsForHuman`, `checkNotSentRetriesWithSameMessageId`, check `sent` → `call_end ok`, `CORE-MCP-002` → ошибка подряд.
- Приёмка: AC-1, AC-3, AC-4, AC-5 (без ответа человека), I-3, I-4.
- Проверка: `mvn -q verify -pl core-boundary -am`
- Зависит от: М7

**М13: Человек: вопрос, `core answer`, напоминания, автозакрытие**
- Файлы: `B/usecase/StepLoop.java` — `WaitHuman` (`parseChat`); `D/exit/ExitPolicy.java` — `onHumanDeferred`, ветка `AUTO_CLOSED` в `onStart`; `B/usecase/RecoverCall.java` — `ApplyHuman`; `B/usecase/AnswerUseCase.java` — `CORE-CLI-002/003`; `B/usecase/StartUseCase.java` — шаг 6, `Finish(AUTO_CLOSED)`.
- Тесты: `Bt/usecase/HumanAnswerFlowTest` — `sendQuestionIsAskedInTerminal`, `invalidChatAnswerIsAskedAgain`, `enterOnSendQuestionExitsWithNeedsHuman`, `humanSentLeadsToRunDone`, `humanRetrySendsWithSameMessageId`, `humanSkipDoesNotSend`, `resumeAfterHumanAnswerIsCounted`, `chatAnswerIsNotLift`; `Bt/usecase/ReminderTest` — `remindedTaskIsAutoClosedOnNextTask`, `resumeDoesNotAutoClose`, `autoCloseDoesNotResend`, `taskWaitingFromThisRunIsReminded`; `Bt/usecase/AnswerUseCaseTest`; `Dt/exit/ExitActionsTest` — `exitPolicyProducesEveryReason`.
- Приёмка: AC-5, AC-7, AC-15, I-6, I-12, I-18.
- Проверка: `mvn -q verify -pl core-boundary -am`
- Зависит от: М12

**М14: MCP-клиент**
- Файлы: `core-adapter/pom.xml` — mcp-core; `A/tool/McpToolAdapter.java` — stdio, `listTools`, `call` с таймаутом, классификация `Ok/Failed/Unknown`, `-32602` → `CORE-TOOL-001`, `CORE-MCP-001/002`; `A/tool/RegistryLoader.java` — `registry.json` → `ToolRegistry`; `D/tool/ToolRegistry.java` — сверка с `tools/list` (`CORE-REG-002`); `core-adapter/src/main/resources/{registry.json,registry-nocheck.json}`.
- Тесты: `At/tool/RegistryLoaderTest` — оба файла читаются, нарушение → `CORE-REG-001`; `Dt/tool/ToolRegistryTest` — нет в `tools/list` → `CORE-REG-002`; `At/support/L6Process.java` — поиск jar по `L6_HOME`, запуск API на свободном порту с временной базой, понятная ошибка без jar; `At/tool/McpToolAdapterIT` — настоящий `wardrobe-mcp` + API на временной H2: `Ok`, `Failed` (`WRD-VAL-`), `Unknown` (API остановлен), `-32602`, смерть процесса.
- Добавлено после плана (решение 34): `D/tool/ArgumentsCheck.java` — проверка аргументов по `inputSchema` (обязательные поля, типы) до `call_begin`, тест `missingOrMistypedArgumentIsSkippedAsInvalid`.
- Приёмка: AC-10, I-5.
- Проверка: `mvn -q verify -pl core-adapter -am` (jar Л6 собраны М11)
- Зависит от: М11, М4

**М15: Память в цикле**
- Файлы: `B/port/MemoryPort.java` + `D/memory/{TurnOpen,TurnClose,Recall,TurnOp}.java`; `D/TaskState.java` — строка 2, `repliesText`, `turnOps`; `B/usecase/{TurnOps,TurnGuard}.java`; `B/usecase/StepLoop.java` — `OpenTurn`, recall → `MemoryText`; `B/usecase/FinishTask.java` → `TurnOps`; `B/usecase/StartUseCase.java` — шаг 3; `CoreEvent.MemoryFailed`.
- Тесты: `Bt/fake/FakeMemory.java`; общая фикстура тестов М3–М13 получает `FakeMemory`; `Dt/TaskStateTest` — `repliesTurnHoldsOnlyFreeText`, `onlyDigitsGiveNoRepliesTurn`; `Bt/usecase/MemoryFlowTest` — `failedRecallDoesNotStopTask`, `failedRecallIsReportedToObserver`, `failedOpenTurnDoesNotBlockLoop`, `emptyRecallAddsNoMemoryMessage`, `everyReasonClosesTurn`, `crashAfterRunDoneStillSendsReplies`, `failedRepliesOpenIsRetriedOnNextStart`, `lateOpenTurnAtFinishWhenNeverOpened`, `waitingTaskTurnIsClosedBeforeAnyOpen`, `liftedTaskDoesNotAbandonWaitingTurn`.
- Приёмка: AC-11, AC-12 (с памятью), AC-13, I-7, I-15, I-16.
- Проверка: `mvn -q verify -pl core-boundary -am`
- Зависит от: М5, М13

**М16: Адаптер памяти Л8**
- Файлы: `A/memory/HttpMemoryAdapter.java` — `/turns/open`, `/turns/close`, `POST /recall`, таймаут `CORE_RECALL_TIMEOUT_MS`, коды раздела 5.
- Тесты: `At/memory/HttpMemoryAdapterTest` (локальный `HttpServer`) — таймаут, 409 `007/008/002`, 404, `{context, ids}` → `Recall.Ok`.
- Приёмка: AC-13, I-7.
- Проверка: `mvn -q verify -pl core-adapter -am`
- Зависит от: М15

**М17: Точка входа и подключение адаптеров**
- Файлы: `A/cli/{Main,CoreConfig}.java` — `run`/`resume`/`answer`, env раздела 10 (`CORE-CFG-001/002`), коды выхода, `<код>: <сообщение>` в stderr; `A/model/ScriptedModelAdapter.java` (`CORE_MODEL_SCRIPT`); `A/terminal/TerminalUserAdapter.java`; `A/observer/EventLogObserver.java`; сборка: `SqliteJournal`, `JournalLock`, `McpToolAdapter`, `HttpMemoryAdapter`, `AutoConfirmHook`/`UserConfirmHook`; `core-adapter/pom.xml` — исполняемый jar.
- Тесты: `At/cli/CoreConfigTest` — нет лимита → `CORE-CFG-001`, `0` → `CORE-CFG-002`; `At/model/ScriptedModelAdapterTest`; `At/observer/EventLogObserverTest`; `At/cli/MainIT` — `scripted` + настоящий Л6 (заглушка) + фейковая Л8 на `HttpServer`: задача с тремя классами доходит до `run_done`, код 0.
- Приёмка: сквозная проверка AC-6, AC-11, AC-17 на процессе.
- Проверка: `mvn -q verify`
- Зависит от: М6, М14, М16

**М18: Настоящая модель и живая задача**
- Файлы: `A/model/OpenAiModelAdapter.java` — `OpenAiChatModel`, `baseUrl` OpenRouter, `ChatResponse` → `ModelReply`; `core-adapter/src/test/resources/openrouter-reply.json` (записанный ответ).
- Тесты: `At/model/OpenAiModelAdapterTest` — вызовы, `arguments` дословно, usage, `finish_reason`, нет usage → `CORE-MDL-002`.
- Шаг автора (не решение плана): модель (Д1), лимиты (Д2), `CORE_MEMORY_BUDGET_TOKENS` и `CORE_HISTORY_BUDGET_TOKENS` по формуле раздела 4 — автор задаёт значения после замеров первых живых задач.
- Ручной смоук: живая задача с настоящими Л6 (Telegram) и Л8 доходит до `run_done` с вызовами трёх классов. Нет usage в смоуке → свой HTTP-клиент за тем же портом (решение 16).
- Приёмка: задание 6 «готово».
- Проверка: `mvn -q verify` + смоук `java -jar core-adapter/target/core.jar run --task-id live-1 "…"`
- Зависит от: М17

**М19: Точки падения, мутации, KillMatrixIT**
- Файлы: `A/fault/{KillSwitch,KillingJournal,KillingToolPort,NewKeyRecoveryPolicy,BlindRetryRecoveryPolicy}.java` — `CORE_KILL_AT/TOOL/MARKER`, `halt(137)`, `CORE_MUTATION` 7a/7b; `A/cli/Main.java` — декораторы по env.
- Тесты: `At/fault/MutationPoliciesTest` — 7a даёт новый ключ, 7b повторяет без проверки; `At/fault/KillMatrixIT` — 8 строк раздела 8 по `/api/stats` (строка 6: `waiting_human`, код 4 → `core answer sent` → `resume` → `run_done`; 7a, 7b — два эффекта).
- Приёмка: AC-1, AC-3, AC-4, AC-5, AC-15 на процессе; задание 7.
- Проверка: `mvn verify -pl core-adapter -am -Dit.test=KillMatrixIT`
- Зависит от: М17

## Критический путь

М1 → М2 → М3 → М4 → М7 → М12 → М13 → М15 → М16 → М17 → М19 (11 вех). Ветка Л6 М8 → М11 идёт параллельно и должна закончиться до М14.

## Покрытие критериев приёмки

| AC | Вехи | AC | Вехи |
|---|---|---|---|
| AC-1 | М10, М12, М19 | AC-10 | М2, М3, М14 |
| AC-2 | М2, М3, М7 | AC-11 | М15, М17 |
| AC-3 | М9, М12, М19 | AC-12 | М5, М15 |
| AC-4 | М10, М12, М19 | AC-13 | М15, М16 |
| AC-5 | М12, М13, М19 | AC-14 | М3, М4, М7 |
| AC-6 | М4, М17 | AC-15 | М13, М19 |
| AC-7 | М13 | AC-16 | М1, М6, М7 |
| AC-8 | М2, М3 | AC-17 | М2, М3 |
| AC-9 | М7 | AC-18 | М2, М3 |

Все компоненты разделов 1–10 design приписаны вехам; непокрытых AC нет.

## Пробелы design

1. Формат `CORE_MODEL_SCRIPT` для `ScriptedModelAdapter` не описан (нужен М17, М19).
2. ~~Как интеграционные тесты ядра находят Л6~~ — закрыт решением автора: design, раздел 12 («Л6 в тестах ядра»): jar из `${L6_HOME:-../mcp_hermes}`, API на свободном порту с временной базой и заглушкой, нет jar — тест падает.
3. Реализация подтверждения в терминале названа только для автоподтверждения (`AutoConfirmHook`); имя и место `UserConfirmHook` (`boundary/ext`, через `UserPort`) — условное имя плана.
4. Где лежит `prompts/system.md` и его полный текст: в design только суть.
5. Упаковка ядра в исполняемый jar и команда `core`: в design нет.
6. Тестовый стек (JUnit 5) и родительский pom ядра в design не названы.
7. ~~Инструмент чтения записи (задание 5)~~ — закрыт решением автора: в design добавлен `wardrobe_get_item` → `GET /api/items/{id}` (М9, М11, реестр М14).

## Прогноз (написан до кода, не правится)

Токены: «ответы» — вывод модели; «контекст» — новый входной контекст; «кэш» — чтение из кэша, оценка.

| Веха | Минуты | Ответы | Контекст | Кэш (оценка) | Переделки |
|---|---|---|---|---|---|
| М1 | 15 | 20 тыс. | 30 тыс. | 0,6 млн | 1 |
| М2 | 20 | 25 тыс. | 25 тыс. | 1,0 млн | 1 |
| М3 | 30 | 35 тыс. | 35 тыс. | 2,0 млн | 2 |
| М4 | 25 | 30 тыс. | 25 тыс. | 1,8 млн | 1 |
| М5 | 25 | 25 тыс. | 20 тыс. | 1,5 млн | 1 |
| М6 | 25 | 25 тыс. | 30 тыс. | 1,5 млн | 2 |
| М7 | 25 | 30 тыс. | 25 тыс. | 2,0 млн | 1 |
| М8 | 20 | 15 тыс. | 30 тыс. | 1,0 млн | 2 |
| М9 | 25 | 25 тыс. | 25 тыс. | 1,5 млн | 1 |
| М10 | 25 | 25 тыс. | 20 тыс. | 1,5 млн | 1 |
| М11 | 25 | 20 тыс. | 30 тыс. | 1,5 млн | 2 |
| М12 | 25 | 30 тыс. | 20 тыс. | 2,0 млн | 1 |
| М13 | 30 | 35 тыс. | 25 тыс. | 2,5 млн | 2 |
| М14 | 35 | 30 тыс. | 45 тыс. | 2,5 млн | 3 |
| М15 | 35 | 40 тыс. | 25 тыс. | 3,0 млн | 2 |
| М16 | 15 | 15 тыс. | 15 тыс. | 1,0 млн | 1 |
| М17 | 35 | 35 тыс. | 30 тыс. | 3,0 млн | 2 |
| М18 | 30 (+ время автора на замеры) | 20 тыс. | 30 тыс. | 2,0 млн | 2 |
| М19 | 40 | 35 тыс. | 30 тыс. | 3,5 млн | 3 |
| **Итого** | **505 (~8,5 ч)** | **515 тыс.** | **515 тыс.** | **~35 млн** | **31** |

Самые рискованные: М14 (API mcp-core 2.0 и процесс сервера), М19 (8 процессных прогонов с рестартами), М15 (память переписывает фикстуры М3–М13).

## Затраты фазы

- Plan (по записи сессии): 2026-12-13 16:22–16:27, ~5 мин; ответы модели ~33 тыс.; новый контекст ~162 тыс.; чтение из кэша ~1,82 млн.
