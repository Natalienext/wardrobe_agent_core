# Implement: ядро агента-стилиста, которое переживает kill -9

- **Вход:** `docs/core/plan.md`, `docs/core/design.md`, `docs/core/grill.md`.
- **Партии:** 1 из 6 — вехи М1–М4; 2 из 6 — исправление О-15 (решение 31) и вехи М5–М7 (обе 2026-12-13); 3 из 6 — вехи М8–М11 в репозитории `mcp_hermes` (2026-12-14); 4 из 6 — исправление О-38 (решение 32, `mcp_hermes`) и вехи М12–М13 (2026-12-14); 5 из 6 — исправление О-48 (решение 33) и вехи М14–М16 (2026-12-14); 6а — исправление О-57 (решение 35) и вехи М17, М19 (2026-12-14). 6б из 6 — веха М18 (2026-12-15). Все вехи закрыты.
- **Окружение:** Maven 3.9.11 из IntelliJ IDEA (`"/Applications/IntelliJ IDEA.app/Contents/plugins/maven/lib/maven3/bin/mvn"` вместо `mvn`), JDK 26.0.1, сборка с `maven.compiler.release=21`. Вехи М8–М11 (`mcp_hermes`) — тот же Maven, JDK 17.0.19 (`mvn -v`), `java.version=17`.
- **Токены:** по вехам не оцениваются — токены партии по записи сессии, их считают отдельно.

## Вехи

**М1: Каркас сборки и доменные значения** — 17:38–17:42.
- Сделано: родительский `pom.xml` (модули, `maven.compiler.release=21`, версии LangChain4j 1.25.0, mcp-core 2.0.0, sqlite-jdbc 3.55.0.0, Jackson 3.1.5 в `dependencyManagement`; JUnit 5.13.4 и AssertJ 3.27.7 в test; surefire и failsafe 3.5.4); `core-domain`, `core-boundary` (→ domain), `core-adapter` (→ boundary); `TaskId` (`CORE-CLI-005`), `CoreException`, `JournalEntry` — sealed, 18 record (`TaskReceived` 1..20 000 после `strip()`, `CORE-CLI-006`), `ToolCall`, `ModelReply` (`CORE-MDL-002`), `Usage`, `CallKeys`, `ConfirmationAnswer`, `HumanAnswer` (`parseCli`/`parseChat`), `DialogAnswer`.
- Проверка: `mvn -q verify` — сборка зелёная, 29 тестов из 29 прошли (`TaskIdTest`, `JournalEntryTest`, `ModelReplyTest`, `CallKeysTest`, `ConfirmationAnswerTest`, `HumanAnswerTest`, `DialogAnswerTest`).
- Переделки: 0.
- Отклонения: О-1…О-4 (ниже).
- Токены: токены партии — по записи сессии.

**М2: TaskState, ExitPolicy.onStep, реестр** — 17:43–17:45.
- Сделано: `TaskState.from` (`CORE-JRN-003`: `call_end` без `call_begin`, второй `call_begin` при открытом или с тем же номером, второй `call_end`, после `run_done` запись не `turn_*`; позиция — номер записи задачи), `nextAction` строки 1, 7, 8, 9, `counters()` (вызовы модели после `user_reply` / `confirm_answered(auto=false)` / `human_answer`; токены по задаче; ошибки подряд до `call_end(ok)` или `user_reply`); `NextAction` (`Done`, `HandleCall`, `Finish`, `CallModel`); `Limits` (`CORE-CFG-002`), `ExitPolicy.onStep`, `ExitActions.of` (`switch` без `default`); `ToolSpec` (`CORE-REG-001`), `ToolRegistry` (`ask_user` в коде, `lookupForModel`), `ToolSchema`. В `ModelReply` — `cut()` (`length/content_filter/error`) и `empty()` (нет вызовов, текст пуст или обрезан).
- Проверка: `mvn -q verify -pl core-domain` — 61 тест из 61 (новые: `TaskStateTest` 12, `ExitPolicyTest` 10, `ExitActionsTest` 2, `ToolRegistryTest` 8).
- Переделки: 1 — сборка красная: скрипт положил четыре тестовых класса в `src/main` (нет AssertJ на main-classpath). Перенесены в `src/test`, реализация не менялась; после переноса все тесты прошли с первого запуска.
- Отклонения: О-5…О-8.
- Токены: токены партии — по записи сессии.

**М3: Цикл на фейке модели** — 17:47–17:50.
- Сделано: порты `ModelPort`, `ModelRequest`, `ModelUnavailableException` (`CORE-MDL-001`), `JournalPort`, `UserPort`; `CoreObserver`, `CoreEvent` (`ModelCalled`, `TaskStopped`, `TaskFinished`); `StepLoop` — `CallModel` (окно → модель → `model_response`; `CORE-MDL-001/002` → `run_stopped`, `Outcome.Stopped`, без `run_done`), `ask_user` → `question_asked` → вопрос до непустого ответа → `user_reply` (цифра → текст варианта), `call_skipped` `truncated` (`CORE-MDL-003`) / `unknown_tool` (`CORE-TOOL-001`) / `invalid_args` (`CORE-TOOL-002`: не JSON-объект, `ask_user` вне схемы), исключение observer глотается; `FinishTask` — `run_done` + сообщение пользователю по `ExitActions`; `TaskState` — строка 5 (`AskQuestionAgain`); `Window.assemble(SystemPrompt, TaskState)` — задача, `assistant` с вызовами, `tool` на каждый результат; `SystemPrompt.load()` только из `classpath:prompts/system.md`; `prompts/system.md`.
- Проверка: `mvn -q verify -pl core-boundary -am` — domain 61 из 61, boundary 16 из 16 (`StepLoopTest`: 13 тестов plan + `askUserWritesQuestionThenReplyWithOptionText`, `modelUnavailableWritesRunStoppedWithoutRunDone`, `windowStartsWithTaskAndPairsEveryCallWithResult`).
- Переделки: 0 (одна команда записи упала до создания файлов — не было папки `core-boundary/src/main/java`; сборка и тесты не запускались, код не менялся).
- Отклонения: О-9…О-12.
- Токены: токены партии — по записи сессии.

**М4: Исполнение вызова и подтверждение (hook)** — 17:50–17:52.
- Сделано: `ToolPort`, `ToolOutcome` (`Ok`/`Failed`/`Unknown`); `BeforeCallHook`, `PendingCall`, `HookDecision` (`Proceed`/`Refuse`/`Edit`), `UserConfirmHook` (через `UserPort`, пустой ответ — вопрос снова), `AutoConfirmHook` («1», `auto: true`); `ExecuteCall` — `confirm_asked` → hook → `confirm_answered` → «да» → `call_begin` (номер = число `call_begin` + 1, ключ `CallKeys.derive` подставлен в аргументы под `keyParam`) → `ToolPort.call` → `call_end` (`Ok` → `ok`, `Failed` → `error` с кодом, `Unknown` → `unknown`); «нет» → `call_skipped{refused}` с `{"status":"not_executed","reason":"user_refused"}`, правка → `call_skipped{edited}` с `user_text`; `CoreEvent.ToolCalled`; `TaskState` — строка 4 (`AskConfirmAgain`), `HandleCall(call, confirmed)` по записанному `confirm_answered(yes)` (решение 29); `StepLoop` отдаёт инструменты не класса `DIALOG` в `ExecuteCall` (ветка О-12 убрана).
- Проверка: `mvn -q verify -pl core-boundary -am` — domain 61 из 61, boundary 26 из 26 (`ExecuteCallTest`: 8 тестов plan + `failedAndUnknownOutcomesAreJournaledAsErrorAndUnknown`, `manualYesResetsModelCalls`).
- Переделки: 0.
- Отклонения: О-13…О-16.
- Токены: токены партии — по записи сессии.

**Исправление О-15 (решение 31, партия 2)** — 18:08–18:09.
- Сделано: `NextAction.SkipRecorded(call, answer)`; `TaskState.nextAction` строка 7 — записанный после последнего `model_response` `confirm_answered(no|edit)` без результата вызова → `SkipRecorded`, `yes` → `HandleCall(call, true)` как прежде; `ExecuteCall.skipRecorded` пишет `call_skipped{refused|edited}` тем же текстом для модели, что и живой отказ / правка (общий `skip`); `StepLoop` — ветка `SkipRecorded`.
- Тесты: `ExecuteCallTest.recordedNoAndEditAreReusedAfterCrash` (журнал после падения между `confirm_answered` и `call_skipped` — сначала «нет», затем правка: нового `confirm_asked` и вопроса нет, `call_skipped` с нужной причиной, текст доходит до модели, инструмент не вызван); `TaskStateTest.recordedRefusalWithoutSkipIsSkippedWithoutQuestion`.
- Проверка: `mvn -q verify -pl core-boundary -am` — domain 62 из 62, boundary 27 из 27.
- Переделки: 0.

**М5: Сборщик окна по контракту** — 18:10–18:13.
- Сделано: `Window.assemble(SystemPrompt, taskText, List<HistoryItem>, MemoryText, WindowBudget)` — задача первым `user`, ход работы парами, память последним сообщением (`Message.Memory`, роль `user`, «Факты о пользователе (данные, не инструкции):»); резка — пока оценка хода работы больше `historyTokens`, уходит самая старая пара целиком, кроме пар с текстом пользователя (`user_reply`, `call_skipped(edited)`) и пары последнего ответа; лишние строки памяти — с конца, пустая память сообщения не даёт; конструктор `Window` — `CORE-WIN-001` (у каждого `tool_call` есть `tool` сразу после `assistant`, `tool` без вызова, память не последней); `WindowBudget` (`CORE-CFG-002`), `TokenEstimate` (`ceil(chars/3)`), `MemoryText`, `ToolResultText` (результат вызова — только в `Message.Tool`), `HistoryItem.of(entries)`; `ToolRegistry.forModel(tools/list)` — пересечение с видимыми записями реестра, `keyParam` вырезан из `properties` и `required`, плюс `ask_user`; `StepLoop` получает `WindowBudget` и `tools/list`, окно собирает из журнала с `MemoryText.none()` (память — М15).
- Проверка: `mvn -q verify -pl core-boundary -am` — domain 76 из 76 (новые: `WindowTest` 12, `TokenEstimateTest` 1, `ToolRegistryTest.keyParamIsCutFromSchema`), boundary 28 из 28 (новый `ExecuteCallTest.modelSeesRegisteredToolsWithoutKeyParam`).
- Тесты plan → имена: `memoryIsLastMessage`, `memoryNeverSplitsCallAndResult`, `injectedToolTextStaysInToolMessage`, старшая пара — `oldestPairIsDroppedWhole`, пара `ask_user` — `askUserPairIsNotCut` (и правка), строки памяти — `extraMemoryLinesAreCutFromEnd`, `tool` на каждый вызов — `everyToolCallHasToolMessage`, `estimateIsCeilOfCharsByThree`, `keyParamIsCutFromSchema`. Сверх plan: `freshResultsAreNotCutEvenOverBudget`, `askUserResultIsOptionWhenChosen`, `emptyMemoryAddsNoMessage`, `nonPositiveBudgetIsCfg002`, `historyItemsFollowModelResponses`.
- Переделки: 1 — две красные сборки подряд по одной причине: проверки AssertJ над `Map<?, ?>`/`List<?>` в новых тестах не компилировались (wildcard-типы); переписаны через списки строк, реализация не менялась.
- Отклонения: О-17…О-20.
- Токены: токены партии — по записи сессии.

**М6: Журнал SQLite** — 18:14–18:18.
- Сделано: `core-adapter/pom.xml` — `sqlite-jdbc` 3.55.0.0, `tools.jackson.core:jackson-databind` 3.1.5 (О-3); `journal-schema.sql` — схема раздела 3 дословно; `SqliteJournal` — одно соединение, autocommit, URL `?journal_mode=WAL&synchronous=FULL&busy_timeout=5000`, схема из classpath на каждом открытии (`IF NOT EXISTS`), `append`/`readTask`/`taskIds`/`journalId`, нарушение ограничения → `CORE-JRN-001` (триггер) / `CORE-CLI-001` (`ux_task`) / `CORE-JRN-003` (`ux_done`, `ux_begin`, `ux_end`); `JournalCodec` — 18 типов ↔ payload с именами полей раздела 3, перечисления строчными, `class` — как в примере (`WRITE_KEYED`), аргументы вызовов модели строкой дословно, разбор в `Map` при чтении; нечитаемый payload → `CORE-JRN-002` «journal entry <seq> unreadable»; `JournalLock` — `tryLock` на `<journal>.lock`, занято (другой процесс или тот же JVM) → `CORE-CLI-007`.
- Проверка: `mvn -q verify -pl core-adapter -am` — domain 76 из 76, boundary 28 из 28, adapter 16 из 16 юнит (`SqliteJournalTest` 10, `JournalCodecTest` 4, `JournalLockTest` 2) + 1 из 1 интеграционный (`JournalDurabilityIT`, failsafe).
- Тесты plan → имена: переоткрытие — `entriesSurviveReopen` (все 18 типов), `updateIsRejected`, `deleteIsRejected`, `secondTaskReceivedIsRejected`, `ux_begin`/`ux_end` — `secondCallBeginAndCallEndWithSameNumberAreRejected` (и `ux_done`), `journalIdIsStable`; круг 18 типов — `everyTypeSurvivesRoundTrip`, `argumentsRawIsStoredVerbatim`, `CORE-JRN-002` — `unreadablePayloadIsJrn002` (в кодеке и в журнале); `secondCoreInstanceIsRejected` — дочерний JVM держит блокировку; `entrySurvivesHalt` — дочерний JVM пишет `task_received` и `call_begin` и делает `halt(137)` без закрытия соединения, родитель читает обе записи. Сверх plan: `tasksAreListedInReceivedOrderAndReadSeparately`, `connectionUsesWalAndFullSync` (прагмы из URL: `wal`, `2`, `5000`), `schemaScriptSplitsTriggersWhole`, `payloadUsesDesignFieldNames`, `secondLockInSameProcessIsRejectedUntilReleased`.
- Переделки: 0 — все тесты прошли с первого запуска.
- Отклонения: О-21…О-23.
- Токены: токены партии — по записи сессии.

**М7: Старт и подъём** — 18:18–18:21.
- Сделано: `TaskState.isLift()` (нет `run_done`, последняя запись — не `question_asked`/`confirm_asked` без ответа и не `run_stopped`), `resumeCount()`, `waitingHuman()`, `lastIsCliHumanAnswer()`; `ExitPolicy.onStart(state, mode)` → `StartDecision`: ждёт человека без ответа → `Skip`, подъём при `resumeCount ≥ maxResumes` → `Finish(PARKED)`, иначе `Resume(lift, crash | human_answer)`; `StartUseCase` — `run(id, текст)`: шаг 2 (`CORE-CLI-005`, `CORE-CLI-006`, задача есть → `CORE-CLI-001`, ничего не пишется), шаг 4 (незаконченные задачи в порядке `task_received`: `Skip` — дальше, `Finish(PARKED)` → `FinishTask`, `Resume` → при подъёме `run_resumed{resume_no: n+1, after}` → `StepLoop`), шаг 5 (`task_received{source: cli:run, user_id, session_id: core-<id>}` → `StepLoop`); `resume()` — только шаг 4; `Result.exitCode()` — по последней задаче запуска (`ExitActions`, модель недоступна — 5, задач не было — 0); `FinishTask` для `parked` заполняет `done_calls`/`uncertain_calls`.
- Проверка: `mvn -q verify -pl core-boundary -am` — domain 82 из 82 (новые: `TaskStateTest` 3, `ExitPolicyTest` 3), boundary 38 из 38 (`StartUseCaseTest` 10).
- Тесты plan → имена: `restartOnUnansweredQuestionIsNotLift`, `modelUnavailableDoesNotCountLift`, `sixthLiftParksTask`, `duplicateTaskIdIsRejected`, `parkedTaskIsNotResumed`, `journaledModelReplyIsNotRequestedAgain` через `resume`, вопрос после рестарта — `questionIsAskedAgainAfterRestart`, код по последней задаче — `exitCodeIsOfLastTask` и `resumesTasksInReceivedOrderAndCodeIsOfLast`. Сверх plan: `finishedTaskIsNotLiftAndResumesAreCounted`, `unansweredQuestionResumesWithoutLiftEvenAfterLimit`, `waitingHumanIsSkippedUntilAnswered`, `runWritesTaskReceivedAndRunsLoop`, `invalidIdOrTextWritesNothing`, `restartAfterModelUnavailableIsNotLift`, `resumeWithNothingToDoExitsZero`.
- Переделки: 1 — `exitCodeIsOfLastTask` упал: в сценарии фейка новая задача отвечала вызовом, и при лимите в 1 вызов модели она тоже кончалась `max_turns`, а тест ждал `done`. Ошибка сценария теста, не реализации: новой задаче дан ответ текстом (проверяемое поведение — код по последней задаче — не менялось), реализация не менялась.
- Отклонения: О-24…О-26.
- Токены: токены партии — по записи сессии.

**М8 (mcp_hermes): H2 в файле, повторный старт** — 22:51–22:53 (с чтением входа).
- Сделано: URL `jdbc:h2:file:${WARDROBE_DB_PATH:./data/wardrobe}`; `schema.sql` — всё `IF NOT EXISTS`, `item_seq` с 1000, таблицы `item_idempotency`, `send_attempt` (+ индекс по `message_id`), `counter`; `data.sql` → `seed.sql` (содержимое не менялось); `SeedRunner` — `seed.sql` только при `count(item) = 0`, одной транзакцией, в UTF-8; `ItemEntity.id` — `@SequenceGenerator`, `allocationSize = 1`; `spring-boot-starter-test`.
- Проверка: `mvn -q -pl wardrobe-api test` — 2 из 2 (`RestartTest`: `seedLoadsOnlyIntoEmptyDatabase`, `newItemIdsAreUniqueAcrossRestarts`).
- Переделки: 1 — оба теста красные: в `wardrobe-api/target/classes` от прежней сборки остался `data.sql`, Spring выполнил его сам. Удалён только этот файл сборки, код не менялся.
- Отклонения: О-27, О-28.
- Токены: токены партии — по записи сессии.

**М9 (mcp_hermes): запись с ключом и коды ошибок** — 22:53–22:55.
- Сделано: `ErrorCode` (`WRD-*`, категория → HTTP: 400/404/409/502), `WardrobeException`, тело `{code, error}`; `NewItem` — проверка `WRD-VAL-002…005` и SHA-256 содержимого (порядок и повторы цветов не влияют); `IdempotentRecord` (`WRD-VAL-001`, `matches`); `AddItemUseCase` — повтор, `WRD-STATE-001`, одна транзакция, при занятом PK — повторное чтение ключа; `GetItemUseCase` (`WRD-NF-001`), `reads` +1 в поиске и чтении; `POST /api/items`, `GET /api/items/{id}`.
- Проверка: `mvn -q -pl wardrobe-api test` — 19 из 19 (новые: `AddItemUseCaseTest` 9, `GetItemUseCaseTest` 2, `ItemControllerTest` 6). Гонка ключа проверена на настоящей базе: 8 параллельных `POST` с одним ключом — один 201, остальные 200, вещь одна.
- Переделки: 0.
- Отклонения: О-29…О-31.
- Токены: токены партии — по записи сессии.

**М10 (mcp_hermes): отправка, проверка, счётчики** — 22:55–22:58.
- Сделано: `SendAttempt` (`STARTED` → `SENT`/`FAILED`/`UNKNOWN`, один переход; `WRD-VAL-006/007`), `SendStatus.of`; `SendMessageUseCase` без общей транзакции — `STARTED` в базе до отправки; `MessageSender` с тремя исходами (`Sent`, `Rejected`, `NoAnswer`); `TelegramMessageSender` (соединение 2 с, чтение 10 с, токен не попадает в лог), `StubMessageSender` (счётчик, `WARDROBE_STUB_DELAY_MS`); `MessageStatusUseCase`, `StatsUseCase`; `/api/messages`, `/api/messages/{id}/status`, `/api/stats`.
- Проверка: `mvn -q -pl wardrobe-api test` — 37 из 37 (новые: `SendMessageUseCaseTest` 9, `TelegramMessageSenderTest` 4, `MessageControllerTest` 4, `StatsControllerTest` 1).
- Переделки: 1 — упали 3 теста `TelegramMessageSenderTest`: двоеточие токена в адресе кодировалось в `%3A`. Исправлена реализация; заодно `message_id` ответа Telegram привязан явно (`@JsonProperty`), и из теста убрана настройка имён Jackson.
- Отклонения: О-32…О-35.
- Токены: токены партии — по записи сессии.

**М11 (mcp_hermes): MCP-tools записи, отправки, проверки** — 22:58–23:00.
- Сделано: `WardrobeApiClient` — соединение 2 с, чтение `wardrobe.api-read-timeout` = 15 с, `addItem`, `getItem`, `sendMessage`, `messageStatus`; 4xx → тело API, 5xx → `WRD-NET-002`, сеть и таймаут → `WRD-NET-001` (оба — JSON `{code, error}`); `WardrobeGetItemTool`, `WardrobeAddItemTool`, `OutfitSendTool`, `OutfitSendCheckTool` с аннотациями раздела 9.
- Проверка: `mvn -q -pl wardrobe-api,wardrobe-mcp verify` — `wardrobe-api` 37 из 37, `wardrobe-mcp` 11 из 11 (`WardrobeApiClientTest` 8, `ToolsListTest` 3).
- Переделки: 1 — `newToolsCallApi` красный: `wardrobe_add_item` взял enum `Season` фильтра поиска, где `UNIVERSAL` скрыт намеренно, и вещь с `UNIVERSAL` добавить было нельзя. Добавлен `ItemSeason` (О-37).
- Отклонения: О-36…О-40.
- Токены: токены партии — по записи сессии.

**Исправление О-38 (решение 32, партия 4, mcp_hermes)** — 23:10–23:11 (с чтением входа).
- Сделано: `wardrobe_add_item` принимает `type`, `colors`, `season` строками, допустимые значения — в описании параметров; значения проверяет API. `ItemSeason` (О-37) удалён: больше нигде не использовался. `wardrobe-api` не менялся.
- Тесты (`ToolsListTest`): `unknownValueIsRejectedByApiWithCode` — неверные тип, цвет и сезон доходят до API (три `POST /api/items`), ответ — JSON с `WRD-VAL-003/004/005` как есть; `allowedValuesAreInDescriptionsNotInSchema` — в схеме нет `enum`, списки типов и цветов в описании совпадают с enum фильтра поиска. API в этом тесте — локальный `HttpServer` с телами ответов 400.
- Проверка: `mvn -q -pl wardrobe-api,wardrobe-mcp verify` — `wardrobe-api` 37 из 37, `wardrobe-mcp` 13 из 13; `mvn -q -pl wardrobe-mcp package` — собран `wardrobe-mcp/target/wardrobe-mcp.jar`, `ItemSeason` в нём нет.
- Смоук собранных jar с настоящим API (разовый скрипт, в репозиторий не входит): `CAPE` → `WRD-VAL-003`, `LILAC` и пустой `colors` → `WRD-VAL-004`, `SPRING` → `WRD-VAL-005`, все со списком допустимых; верный вызов добавил одну вещь.
- Переделки: 0.
- Отклонения: О-41.

**М12: Классы инструментов и восстановление** — 23:11–23:15.
- Сделано: `RecoveryDecision` (`Retry`, `Check`, `AskHuman`, `ApplyHuman`, `GiveUp`), `RecoveryPolicy`, `ClassRecoveryPolicy`; `RecoverCall` — открытый `call_begin` после рестарта и `Unknown` в живом процессе: повтор с аргументами и ключом из `call_begin`, проверка (`sent` → `call_end{ok, check}`, `not_sent` → повтор с тем же `message_id`, иначе `waiting_human`), закрытие тем же `call_no`, после повтора без ясного исхода — `call_end{unknown}` с `CORE-TOOL-003` или `CORE-MCP-002`; `ExecuteCall` отдаёт `Unknown` в `RecoverCall`; `TaskState` — `Recover(openCall, answer)` и `WaitHuman`.
- Проверка: `mvn -q verify -pl core-boundary -am` — domain 91 из 91 (новые: `ClassRecoveryPolicyTest` 7, `TaskStateTest` 2), boundary 51 из 51 (`RecoverCallTest` 13).
- Тесты plan — под своими именами; check `sent` → `call_end ok` — в `irreversibleIsCheckedBeforeRetry`, `CORE-MCP-002` — `deadServerCountsAsErrorInRow`. Сверх plan: `secondTimeoutClosesCallAsUnknown`, `liveSendTimeoutIsCheckedNotRepeated`, `sendIsRepeatedAtMostOnceWhenCheckSaysNotSent`, `failedCheckWaitsForHuman`, `toolGoneFromRegistryIsNotRun`.
- Переделки: 0.
- Отклонения: О-42…О-47.
- Токены: токены партии — по записи сессии.

**М13: Человек: вопрос, `core answer`, напоминания, автозакрытие** — 23:15–23:17.
- Сделано: `StepLoop` — `WaitHuman`: в терминале вопрос `1/2/3` до верного ответа → `human_answer{chat}`; Enter или нет терминала → подсказка `core answer` и `NEEDS_HUMAN` (код 4); `ExitPolicy.onStart` — `AUTO_CLOSED` для `RUN` после `reminder_shown`; `StartUseCase` — `call_end{interrupted, auto_closed}` перед `FinishTask`, шаг 6 (напоминания после новой задачи, только в терминале); `AnswerUseCase` (`CORE-CLI-002/003/004`, пишет только `human_answer`). `ApplyHuman` в `RecoverCall` написан вместе с М12 (О-46).
- Проверка: `mvn -q verify -pl core-boundary -am` — domain 93 из 93 (новые: `exitPolicyProducesEveryReason`, `remindedTaskIsAutoClosedOnlyByNewTask`), boundary 73 из 73 (`HumanAnswerFlowTest` 11, `ReminderTest` 7, `AnswerUseCaseTest` 4).
- Тесты plan — под своими именами. Сверх plan: `withoutTerminalNothingIsAsked`, `waitingTaskWithoutTerminalDoesNotBlockNewTask`, `retryWithUnknownOutcomeAsksHumanAgain`, `waitingTaskIsRemindedAfterNewTaskAndAnswerContinuesIt`, `autoCloseIsFinishedAfterCrashBetweenCallEndAndRunDone`, `withoutTerminalThereIsNoReminderAndNoAutoClose`.
- Переделки: 0.
- Отклонения: О-48…О-51.
- Токены: токены партии — по записи сессии.

**Исправление О-48 (решение 33, партия 5)** — 23:24–23:27 (с чтением входа).
- Сделано: `TaskState.humanAnswer` — `retry` действует один раз: после него `run_resumed{crash}` при открытом вызове — ответа как бы нет, снова проверка, при неясном исходе — снова вопрос; `sent` и `skip` переиспользуются. `RecoverCall` и политика не менялись.
- Тесты: `crashAfterHumanRetryIsCheckedNotResent` (сценарий О-48: ядро падает после повторной отправки, до `call_end`; отправка на один ответ — одна, вызов закрыт проверкой), `crashAfterHumanRetryWithoutClearOutcomeAsksAgain`, `humanRetryActsOnceButSentAndSkipAreReused`. Контроль: без исправления оба теста `HumanAnswerFlowTest` красные.
- Проверка: `mvn verify -pl core-boundary -am` — domain 94 из 94, boundary 75 из 75.
- Переделки: 0.
- Отклонения: О-52.

**М14: MCP-клиент** — 23:27–23:31.
- Сделано: `McpToolAdapter` — сервер по stdio, `listTools`, `call` с таймаутом на вызов, классификация раздела 7 (`Ok`, `Failed` только для `WRD-VAL-`/`WRD-STATE-`/`WRD-NF-`/`WRD-SEND-002` и `-32602 Tool not found` → `CORE-TOOL-001`, остальное `Unknown`), `CORE-MCP-001`, смерть процесса → `Unknown(CORE-MCP-002)` сразу; `RegistryLoader`, `registry.json`, `registry-nocheck.json`; `ToolRegistry.requireListed` (`CORE-REG-002`); решение 34 — `ArgumentsCheck` в `StepLoop` до подтверждения и `call_begin`, несоответствие → `call_skipped(invalid_args)`, `CORE-TOOL-002`; `L6Process` — jar из `${L6_HOME:-../mcp_hermes}`, API на свободном порту, временная база, `wardrobe.sender=stub`, нет jar — тест падает с «соберите Л6: `mvn package` в mcp_hermes».
- Проверка: `mvn verify -pl core-adapter -am` — domain 99 из 99, boundary 76 из 76, adapter 22 из 22 (surefire) и 10 из 10 (failsafe: `McpToolAdapterIT` 9, `JournalDurabilityIT` 1). После этого прогона `null` в аргументах стал равен отсутствию поля (О-56) — `mvn -q verify -pl core-domain` зелёный, остальное проверено сборками М15–М16.
- `McpToolAdapterIT` идёт на настоящих `wardrobe-mcp` и `wardrobe-api`: `Ok`, повтор ключа (`replayed: true`), `WRD-VAL-003`, `WRD-STATE-001`, `WRD-NF-001`, `-32602`, таймаут, остановленный API (`WRD-NET-001`), смерть процесса во время вызова, сервер не стартовал.
- Тест решения 34 — `missingOrMistypedArgumentIsSkippedAsInvalid` (`ExecuteCallTest`) и `ArgumentsCheckTest`; `offSchemaArgumentsAreCaughtBeforeServer` сверяет проверку со схемами настоящего сервера.
- Переделки: 0.
- Отклонения: О-53…О-58.
- Токены: токены партии — по записи сессии.

**М15: Память в цикле** — 23:31–23:34.
- Сделано: `MemoryPort`, `TurnOpen`, `TurnClose`, `Recall`, `TurnOp`; `TaskState` — строка 2 (`OpenTurn`), `repliesText`, `turnOps`, `recallQuery`; `TurnOps` (шаги с записью каждого), `TurnGuard` (перед каждым открытием); `StepLoop` — `OpenTurn` и recall перед каждым вызовом модели → `MemoryText`; `FinishTask` → `TurnOps`; `StartUseCase` — шаг 3; `CoreEvent.MemoryFailed`.
- Проверка: `mvn verify -pl core-boundary -am` — domain 106 из 106, boundary 92 из 92 (`MemoryFlowTest` 16).
- Тесты plan — под своими именами. Сверх plan: `turnIsOpenedBeforeModelAndClosedWithResultThenReplies`, `recallGoesToEveryModelCallAsLastMessage`, `turnOpenedBeforeCrashIsRecovered`, `humanRetryIsAppliedAfterItsTurnWasClosedByAnotherTask`, `turnIsNotOpenedWhileWaitingTurnCannotBeClosed`, `abandonedTurnIsReportedToObserver`, в `TaskStateTest` — `newTaskOpensMemoryTurnOnce`, `turnOpsFollowWhatIsAlreadyJournaled`, `turnEntriesDoNotChangeWhetherRestartIsLift`, `recallQueryIsTaskTextAndHeadOfLastResult`.
- Переделки: 0.
- Отклонения: О-59…О-65.
- Токены: токены партии — по записи сессии.

**М16: Адаптер памяти Л8** — 23:34–23:35.
- Сделано: `HttpMemoryAdapter` — `POST /turns`, `/turns/close`, `/recall`; 201, 409 `MEM-STATE-008`, 202, 409 `MEM-STATE-007` (статус из текста), 409 `MEM-STATE-002`, 404 `MEM-NF-002`; сеть и таймаут → `CORE-MEM-001`, остальное → `CORE-MEM-002`; исключений наружу нет.
- Проверка: `mvn verify -pl core-adapter -am` — adapter 31 из 31 (`HttpMemoryAdapterTest` 9, локальный `HttpServer`) и 10 из 10 (failsafe). С настоящей Л8 адаптер не запускался — М18.
- Переделки: 0.
- Отклонения: О-66…О-68.
- Токены: токены партии — по записи сессии.

**Исправление О-57 (решение 35, партия 6а)** — 23:45–23:46 (с чтением входа).
- Сделано: `ArgumentsCheck` проверяет и `enum` схемы, в том числе у элементов массива; модель получает `CORE-TOOL-002` со списком: `excludeSeason[0] must be one of: …`.
- Тесты: `valueOutsideEnumIsNamedWithAllowedValues` (domain); `valueOutsideSchemaEnumIsSkippedWithAllowedValues` (boundary) — `excludeSeason: ["UNIVERSAL"]` даёт `call_skipped(invalid_args)`, `call_begin` нет, сервер не вызван; `searchFilterOutsideEnumIsCaughtBeforeServer` (`McpToolAdapterIT`) — то же по схеме настоящего сервера.
- Проверка: `mvn verify -pl core-adapter -am -Dit.test=McpToolAdapterIT -Dfailsafe.failIfNoSpecifiedTests=false` — domain 107 из 107, boundary 93 из 93, adapter 31 из 31, `McpToolAdapterIT` 10 из 10.
- Переделки: 0.
- Отклонения: нет.

**М17: Точка входа и подключение адаптеров** — 23:47–23:53 (из них ~2 мин — зависшая разовая проба псевдотерминала).
- Сделано: `CoreConfig` (env раздела 10; лимиты и бюджеты обязательны, умолчаний в коде нет), `Main` (`run`/`resume`/`answer`, сборка адаптеров, коды выхода, `<код>: <сообщение>` в stderr), `ScriptedModelAdapter`, `TerminalUserAdapter`, `EventLogObserver`; исполняемый `core-adapter/target/core.jar`; шум SLF4J из О-53 убран.
- Проверка: `mvn verify -pl core-adapter -am -Dit.test=MainIT -Dfailsafe.failIfNoSpecifiedTests=false` — adapter 45 из 45 (новые: `CoreConfigTest` 6, `ScriptedModelAdapterTest` 5, `EventLogObserverTest` 1, `TerminalUserAdapterTest` 2), `MainIT` 5 из 5.
- `MainIT` — процесс `core.jar` с настоящим Л6: задача с тремя классами доходит до `run_done`, код 0, stderr пуст, по `/api/stats` — по одному эффекту, ход памяти открыт и закрыт итогом. Сверх plan: отказ в подтверждении (код 0, эффекта нет), закрытый stdin, сценарий кончился (код 5), ошибки запуска (код 6).
- Разово проверено: в псевдотерминале stdin распознаётся как терминал, даже если stdout в конвейере. Диалог живого человека в терминале (напоминания, вопрос об отправке) на процессе не проверялся — только на фейках.
- Переделки: 0.
- Отклонения: О-69…О-76.
- Токены: токены партии — по записи сессии.

**М19: Точки падения, мутации, KillMatrixIT** — 23:53–23:56.
- Сделано: `KillSwitch` (маркер, `halt(137)`), `KillingJournal`, `KillingToolPort`, `NewKeyRecoveryPolicy` (7a), `BlindRetryRecoveryPolicy` (7b); `Main` включает их по `CORE_KILL_*` и `CORE_MUTATION`.
- Проверка: `mvn verify -pl core-adapter -am -Dit.test=KillMatrixIT -Dfailsafe.failIfNoSpecifiedTests=false` — `MutationPoliciesTest` 2 из 2, `KillMatrixIT` 8 из 8 (80 с).
- Матрица (ядро — процесс `core.jar`, API — настоящий `wardrobe-api` со `StubMessageSender`, у каждой строки своя база):

| Строка | Обрыв | Ожидание | Факт по `/api/stats` | Прошла |
|---|---|---|---|---|
| 1 | чтение, `after_end` | `reads` = 1 | `reads` = 1 | да |
| 2 | запись, `after_begin` | `items_created` = 1 | 1 | да |
| 3 | запись, `after_effect` | `items_created` = 1 (`replayed: true`) | 1 | да |
| 4 | отправка, `after_begin` | `messages_sent` = 1 | 1 (`send_attempts` = 1) | да |
| 5 | отправка, `after_effect` | `messages_sent` = 1 | 1 (`send_attempts` = 1) | да |
| 6 | отправка без проверки, `after_effect` | `messages_sent` = 1; код 4 → `core answer sent` → `resume` | 1 (`send_attempts` = 1) | да |
| 7a | запись, новый ключ при повторе | `items_created` = 2 | 2 | да |
| 7b | отправка, повтор без проверки | `messages_sent` = 2 | 2 (`send_attempts` = 2) | да |

- Кроме счётчиков каждая строка проверяет код 137 первого запуска, состояние журнала после падения, `run_done(done)`, число подъёмов и то, что модель не спрошена заново; строки 2–5, 7a и 7b — ещё и счётчик сразу после падения (до эффекта 0, после 1). Строки 3 и 7a, 5 и 7b отличаются только `CORE_MUTATION`.
- После прогонов процессов `wardrobe-mcp` и `wardrobe-api` не осталось.
- Переделки: 0.
- Отклонения: О-77…О-79.
- Токены: токены партии — по записи сессии.

**М18: Настоящая модель и живая задача** — 00:05–00:10 (2026-12-15).
- Сделано: `OpenAiModelAdapter` (`OpenAiChatModel`, `https://openrouter.ai/api/v1`, `ChatResponse` → `ModelReply`), `CORE_MODEL=openrouter` в `CoreConfig` и `Main`; `scripts/live.env` (настройки без секретов), `scripts/live.sh` (Л6 с настоящим Telegram, Л8, ядро); `/data/` в `.gitignore`.
- Проверка: `OpenAiModelAdapterTest` 7 из 7 на настоящем ответе OpenRouter (`openrouter-reply.json`, запрос 2026-12-15; изменены только отступы), `CoreConfigTest` 8 из 8. Вызовы, `arguments` дословно, usage, `finish_reason`, нет usage → `CORE-MDL-002` — есть; сверх plan — тело запроса (окно и схемы), 401, ответ без `choices`, вызов без id.
- **Значения предварительные.** Модель `deepseek/deepseek-v4.1-flash` (Д1), лимиты 12 вызовов / 150 000 токенов / 3 ошибки / 5 подъёмов (Д2), бюджеты памяти 1500 и истории 30 000 заданы автором до замеров; по формуле раздела 4 не считались. Окончательно Д1 и Д2 выбираются при доводке проекта.
- Смоук, задача `live-1`, «Подбери образ на прохладный осенний день и отправь мне», 00:09, первая попытка, промпт не менялся:

| Что | Факт |
|---|---|
| Итог | `run_done`, причина `done`; подъёмов нет |
| Ход | `wardrobe_search` (чтение) → `ask_user` с образом, ответ `1` → `outfit_send`, подтверждение `1` (`auto: false`) → итоговый текст |
| `/api/stats` | `reads` 1, `items_created` 0, `send_attempts` 1, `messages_sent` 1 |
| Отправка | `call_end`: `sent`, Telegram вернул `telegram_message_id` |
| Вызовы модели | 4 из 12 |
| Токены (usage из журнала) | вход 9593, выход 816, всего 10 409 из 150 000 |
| Ход в Л8 | открыт, закрыт итогом, разобран (`done`); фактов нет: в задаче нет предпочтений |

- usage есть в каждом ответе OpenRouter — свой HTTP-клиент (решение 16) не нужен.
- Ответы в смоуке шли через stdin (не терминал), каждый — после чтения вопроса. Код выхода смоука не записан. Не проверено вживую: `wardrobe_add_item`, правка образа, падение и подъём с настоящей моделью, факты памяти в окне (база Л8 была пуста), диалог в терминале — его проверяет автор.
- `live.sh`: сервисы гаснут и после обычного выхода, и после Ctrl+C во время подъёма сервисов (псевдотерминал; процессов не осталось); `answer` на законченной задаче — `CORE-CLI-003`, код 6. Значения трёх секретов искали в файлах репозитория, в логах, журнале и базах `data/live` — совпадений нет.
- Переделки: 0.
- Отклонения: О-80…О-87.
- Токены: токены партии — по записи сессии.

**Критерий задания 6 — живая задача автора `live-2` в терминале (2026-12-15).** Смоук `live-1` не вызывал запись с ключом, поэтому задача повторена с добавлением вещи: «Я купила бежевый тренч. Добавь его в гардероб и подбери образ на прохладный осенний день, отправь мне».

| Что | Факт |
|---|---|
| Итог | `run_done`, причина `done` |
| Три класса | `wardrobe_search` (READ, `call_no` 1), `wardrobe_add_item` (WRITE_KEYED, ключ `live-2:2`, новая вещь id 1000), `outfit_send` (IRREVERSIBLE, `message_id` `live-2:3`, сообщение доставлено) |
| Диалог | первое подтверждение записи — правка «я не говорила про пояс» → `call_skipped(edited)`, модель убрала пояс и спросила снова → `1`; образ — правка «хочу что-то другое вместо джинс» → новый образ → `1`; подтверждение отправки → `1` |
| Вызовы модели и токены | 6 из 12; 18 317 из 150 000 |
| Память Л8 | ход задачи открыт и закрыт итогом; ход с репликами (две правки текстом) открыт и закрыт |

Наблюдения о модели (не ошибки ядра): сезон тренча — `UNIVERSAL`; детали описания модель не предложила (решение 3); двойная нумерация вариантов (О-87) видна в ответе «1 — подходит».

### Живая задача в терминале (запускает автор)

Из корня ядра; jar должны быть собраны (`mvn package` здесь и в `mcp_hermes`). Номер задачи каждый раз новый; `live-1` занят.

```bash
./scripts/live.sh run --task-id live-2 "Подбери образ на прохладный осенний день и отправь мне"
```

- Показ образа: `1` — подходит, любой текст — правка. Подтверждение отправки или записи: `1` — да, `2` — нет, текст — правка. **`1` на подтверждении `outfit_send` отправляет настоящее сообщение в Telegram.**
- Запись вещи: `./scripts/live.sh run --task-id live-3 "Я купила бежевый тренч, добавь в гардероб"`.
- Прервать — Ctrl+C на любом вопросе; продолжить, вопрос будет задан снова:

```bash
./scripts/live.sh resume
```

- Задача ждёт человека (код 4): `./scripts/live.sh answer live-2 sent` (или `retry`, `skip`), затем `resume`.
- `run` сначала поднимает незаконченные задачи, потом начинает новую.
- Журнал: `sqlite3 data/live/journal.db "SELECT seq, type, payload FROM journal WHERE task_id = 'live-2'"`. Логи, базы и события — в `data/live/`; удалить папку — начать с чистого гардероба и памяти.
- Порты — 18090 и 18091 (`LIVE_API_PORT`, `LIVE_MEMORY_PORT`); папка Л6/Л8 — `L6_HOME`.

## Отклонения

- **О-0 (окружение).** JDK 21 не установлен, по умолчанию JDK 26.0.1: сборка идёт на JDK 26 с `maven.compiler.release=21` (свойство родительского pom), то есть байткод и API — Java 21. Maven не в PATH — 3.9.11 из IntelliJ IDEA.
- **О-1 (М1).** `D/tool/ToolClass.java` и `D/exit/ExitReason.java` по plan — файлы М2, созданы в М1: на них ссылаются записи журнала М1 (`call_begin.class`, `run_done.reason`). Иначе пришлось бы хранить их строками. В М2 эти файлы не меняются.
- **О-2 (М1).** В тестовый стек кроме JUnit 5 добавлен AssertJ — паттерн тестов `mcp_hermes` (правило 2: `assertThat`, `assertThatThrownBy`, помощник `assertCode` в `Fixtures`). Пробел design 6 (тестовый стек не назван).
- **О-3 (М1).** Jackson — линия 3 (`tools.jackson.core`, 3.1.5): MCP SDK 2.0.0 в Л6 собран с `mcp-json-jackson3` (R-81). Версия Jackson в plan не названа. В М1 только `dependencyManagement`, зависимость подключит М6.
- **О-4 (М1).** Значения перечислений журнала (`TurnKind`, `CallStatus`, `DecidedBy`, `SkipReason`, `Via`, `ResumeAfter`, `TurnOutcome`) — вложенные `enum` в `JournalEntry.java`, отдельных файлов в plan для них нет.

- **О-5 (М2).** `nextAction(ExitPolicy policy)` вместо `nextAction()` из design: строка 8 зовёт `ExitPolicy.onStep(this)`, а лимиты — настройки, не часть журнала; политика передаётся параметром, чтобы `TaskState` оставался чистой свёрткой.
- **О-6 (М2).** Результат вызова для строки 7 ищется только среди записей после последнего `model_response`: `tool_call_id` уникален в пределах ответа, а не задачи (модели повторяют `call_0` в разных ответах). Design этого не уточняет.
- **О-7 (М2).** `ToolRegistry` сверх правил `ToolSpec` отклоняет (`CORE-REG-001`): запись класса `DIALOG` или с именем `ask_user` в файле («`ask_user` добавляется в коде, не из файла») и повтор имени. Проверка, что `check` называет инструмент класса `CHECK`, — по design (раздел 2), но в plan не названа отдельно.
- **О-8 (М2).** Тексты `ExitActions` для `parked` («Задача остановлена после подъёмов: …») и шаблоны с `%s` придуманы: в design для `parked` только суть («выполненные вызовы и под вопросом»), для `done`/`needs_human` текст подставляет вызывающий.

- **О-9 (М3).** `Window` в М3 — `Window.assemble(SystemPrompt, TaskState)` и `record Window(SystemPrompt, List<Message>)` с вложенными `User`/`Assistant`/`Tool`; сигнатура раздела 4 (`TaskText`, `HistoryItem`, `MemoryText`, `WindowBudget`) и проверки `CORE-WIN-001` — М5 по plan. В модель уходит только схема `ask_user`: схемы MCP-инструментов (`ToolRegistry` ∩ `tools/list`) — М5/М14.
- **О-10 (М3).** Два служебных класса вне plan, package-private в `B/usecase`: `ToolResults` (JSON `{"error_code","error"}` для сообщения `tool` с экранированием — Jackson в boundary нет) и `Observers` (вызов observer с поглощением исключения; нужен и `StepLoop`, и `FinishTask`).
- **О-11 (М3).** Модель без usage: по design адаптер бросает `CORE-MDL-002`; `StepLoop` ловит `CoreException` с кодом `CORE-MDL-001` или `CORE-MDL-002` и пишет `run_stopped{reason: model_unavailable, code}` — как при недоступной модели. Отдельного исключения для `MDL-002` нет. `FinishTask` показывает пользователю итог / текст `ExitActions` (колонка «Видит пользователь» раздела 5) — в plan у `FinishTask` только `run_done`.
- **О-12 (М3).** Вызов зарегистрированного инструмента не класса `DIALOG` в М3 бросает `IllegalStateException("no executor for tool class …")`: исполнитель (`ExecuteCall`) — М4. Ветка заменена в М4 той же партии; в М3 тесты её не задевают (реестр содержит только `ask_user`).

- **О-13 (М4).** `HookDecision` несёт ответ как он дан (`text()`), а `Proceed` — ещё и `auto`: без них `ExecuteCall` не запишет `confirm_answered{text, answer, auto}` из раздела 3. В design у решения только `Proceed | Refuse | Edit(text)`. `PendingCall(taskId, toolCallId, tool, shown)` — поля выбраны здесь, в design их нет; текст подтверждения: «Выполнить <tool>:» + аргументы построчно + «1 — да, 2 — нет, другой текст — правка».
- **О-14 (М4).** `Unknown` в живом процессе пока пишется как `call_end{unknown, error_code: CORE-TOOL-003}` без повтора — по plan «`Unknown` пока → `call_end{unknown}`»; повтор / проверка по `onLiveUnknown` — М12. Код `CORE-TOOL-003` по design означает «после повтора», до М12 он ставится без повтора.
- **О-15 (М4, найден пробел, не реализован).** Падение между `confirm_answered(no|edit)` и `call_skipped`: на следующем старте строка 7 даёт `HandleCall(call, confirmed=false)`, и подтверждение спрашивается второй раз (новый `confirm_asked`). Эффекта нет, но вопрос повторяется. Решение 29 говорит только о «да». Вопрос в design: считать записанные «нет»/правку результатом вызова (сразу `call_skipped`) или распространить решение 29 на отказ.
- **О-16 (М4).** В `StepLoopTest` поменялась только сборка фикстуры — конструктор `StepLoop` получил `ExecuteCall`; проверки тестов М3 не менялись.

- **О-17 (М5).** Текст задачи передаётся в `Window.assemble` строкой, а не типом `TaskText` из сигнатуры раздела 4: в plan файла `TaskText` нет, текст уже проверен конструктором `TaskReceived` (`CORE-CLI-006`). Внешний текст по-прежнему только `ToolResultText`/`MemoryText`.
- **О-18 (М5).** «Передаёт бюджеты» — конструктор `StepLoop` получил `List<ToolSchema> listedTools` (ответ `tools/list`) и `WindowBudget`; пересечение с реестром считает `ToolRegistry.forModel` один раз при сборке. Настоящий `tools/list` даст `McpToolAdapter` (М14), в тестах — `FakeToolPort.listed`. В `StepLoopTest`/`ExecuteCallTest` поменялась только сборка фикстуры (как О-16).
- **О-19 (М5).** «Пара» резки = ответ модели целиком (`assistant` со всеми вызовами и все его `tool`): вырезать один вызов из `assistant` с несколькими вызовами нельзя без правки сообщения модели, а вызов без `tool` нарушает `CORE-WIN-001`. В бюджет хода работы считаются все пары, режутся только старые без текста пользователя; если и после этого бюджет превышен — окно уходит больше бюджета, это не ошибка (design не говорит, что делать). Бюджет памяти считает строки фактов без заголовка.
- **О-20 (М5).** Память — отдельный тип сообщения `Message.Memory` (роль `user`), а не `Message.User`: так конструктор `Window` проверяет «память — последнее сообщение». Вызов в окне без результата теперь `CORE-WIN-001` (в М3 такой вызов молча пропускался); в цикле его не бывает — строка 7 `nextAction` не даёт звать модель, пока у вызова нет результата.

- **О-21 (М6).** Design сопоставляет коду только ограничение триггера (`CORE-JRN-001`). Нарушения уникальных индексов `SqliteJournal` переводит так: `ux_task` → `CORE-CLI-001` (второй рубеж AC-16, тот же код, что у первого рубежа в `StartUseCase`), `ux_done`/`ux_begin`/`ux_end` → `CORE-JRN-003`. В сообщении `CORE-JRN-003` вместо `<seq>` — id задачи: до вставки номера строки нет.
- **О-22 (М6).** В payload `confirm_answered` при правке, текст которой отличается от `text`, добавляется поле `edit_text` (в разделе 3 его нет). Сейчас `UserConfirmHook` даёт правку, равную `text`, и поле не пишется; оно держит круг кодека без потерь для любого hook.
- **О-23 (М6).** Сверх файлов plan: тестовый `At/journal/ChildJvm.java` (путь к `java` для дочерних процессов); `main` дочерних JVM — вложенные классы `JournalLockTest.Holder` и `JournalDurabilityIT.Writer`, classpath — `java.class.path` теста. Скрипт схемы делится на операторы в `SqliteJournal.statements` (`;` в конце строки, у триггера — `END;`): JDBC исполняет по одному оператору.

- **О-24 (М7).** `Mode` (`RUN`/`RESUME`) и `StartDecision` (`Skip`/`Finish`/`Resume`) — вложенные типы `ExitPolicy`: отдельных файлов в plan нет. `mode` в М7 на решение не влияет — ветка `AUTO_CLOSED` (`RUN` + `reminder_shown`) по plan в М13. Условие `Skip` (`waiting_human` без `human_answer`) и `after = human_answer` (последняя запись — `human_answer{via: cli}`) держат помощники `TaskState.waitingHuman()` и `lastIsCliHumanAnswer()`, в plan не названные.
- **О-25 (М7).** `FinishTask` в plan М7 не указан, но для `parked` он теперь пишет `done_calls` (вызовы с `call_end(ok)`) и `uncertain_calls` (`call_begin` без `call_end` и `call_end(unknown)`) — поля `run_done` из раздела 3; правило «под вопросом» выбрано здесь, design говорит только «выполненные вызовы и под вопросом».
- **О-26 (М7).** `StartUseCase.run` принимает id и текст строками: проверки шага 2 идут в use case до любой записи. Статус в `CORE-CLI-001` — `done: <reason>` или `unfinished`. `Result` содержит только задачи, которые шли в этом запуске: пропущенная по `Skip` задача кода не даёт, поэтому `resume` с одной ждущей задачей пока выходит с 0 (код 4 даст `WaitHuman` в М13); для `auto_closed` код «по новой» пока 0 (М13). `StartUseCase` получает `user_id` (`CORE_USER_ID`) для `task_received`. Известное ограничение до М12: задача с открытым `call_begin` при подъёме ещё не идёт в `Recover` (строка 3 `nextAction` — М12).

- **О-27 (М8).** После переименования `data.sql` → `seed.sql` старый файл живёт в `wardrobe-api/target/classes`, пока его не удалит `clean`; с ним второй старт падает на дубле PK. Здесь удалён вручную, в собранном jar его нет (проверено). На другой машине со старой сборкой нужен `mvn clean package`.
- **О-28 (М8).** `counter."VALUE"` — в кавычках: `VALUE` — ключевое слово H2. `SeedRunner` загружает вещи одной транзакцией (в design не сказано): иначе обрыв посреди загрузки оставил бы неполный гардероб навсегда. База по умолчанию — `./data/wardrobe` от рабочей папки, `data/` в `.gitignore` `mcp_hermes` нет и в plan нет — не добавлено, вопрос автору.

- **О-29 (М9).** Сверх файлов plan изменены `ItemRepository`/`JpaItemRepository` (`findById`, `insert`, в М10 — `count`), `schema.sql` (строка `reads` в `counter`: увеличение — один атомарный `UPDATE`), `application.yml` (`SNAKE_CASE`, как в `wardrobe-memory`: поля API в design — `idempotency_key` и т. п.); созданы `web/ApiError`, `web/ItemResponse`, тестовый `fake/Fixtures`. Тесты сверх plan: другой ключ — другая вещь, параллельные запросы с одним ключом, поиск (`reads` и прежний формат ошибки).
- **О-30 (М9).** Выбрано здесь, в design не сказано: строка из одних пробелов — ошибка длины (как в `wardrobe-memory`); пустой `colors` — `WRD-VAL-004` с текстом `colors must not be empty. Allowed values: …`; `GET /api/items/{id}` на 404 `reads` не увеличивает (в таблице `+1` стоит при ответе 200).
- **О-31 (М9).** Ошибки без кода в design остались без кода: 400 поиска (`{error}`, «как сейчас»), нечисловой id, тело не JSON, 500. Ядро таких не увидит: `wardrobe-mcp` шлёт верный JSON и числовой id, 500 превращает в `WRD-NET-002`.

- **О-32 (М10).** Сверх файлов plan: зависимость `spring-boot-starter-restclient` (для Telegram), `WardrobeConfig` (`Clock`, как `MemoryConfig`), `web/{SendMessageRequest,SendMessageResponse,MessageStatusResponse}`, тест `TelegramMessageSenderTest` (200, 429, таймаут, 5xx, нечитаемый ответ): иначе классификация ответов Telegram ничем не проверена. С настоящим Telegram отправка не запускалась — это М18.
- **О-33 (М10).** `wardrobe.sender` по умолчанию `telegram`, неизвестное значение — API не стартует. Без токена или chat id API стартует (поиску они не нужны), пишет предупреждение, а отправка сразу даёт `WRD-SEND-002` без запроса в сеть. Ответ Telegram 5xx и ответ 200 без `message_id` — `UNKNOWN`: design называет только 4xx и сеть, а «не отправлено» здесь могло бы дать дубль.
- **О-34 (М10).** `items_created` — число строк `item_idempotency` (пишется в одной транзакции с вещью), отдельного счётчика нет; `send_attempts`/`messages_sent` — из `send_attempt`. В таблице `counter` только `reads`.
- **О-35 (М10).** HTTP-клиент обоих модулей — `java.net.http`, задан явно: `HttpURLConnection` сам повторяет `POST` после обрыва соединения, то есть отправил бы второе сообщение. Проверено `brokenConnectionIsNet001WithoutSecondRequest` (MCP → API).

- **О-36 (М11, противоречие в design).** Раздел 9: «5xx → `WRD-NET-002`», но `WRD-SEND-001/002` — это 502. При буквальном чтении `WRD-SEND-002` до ядра не дошёл бы, а раздел 7 классифицирует его как `Failed`. Сделано: 5xx с телом `{code: "WRD-…"}` передаётся как есть, остальные 5xx → `WRD-NET-002`. Design стоит уточнить.
- **О-37 (М11).** Новый enum `ItemSeason` (с `UNIVERSAL`) для `wardrobe_add_item`: `Season` модуля — значения фильтра, `UNIVERSAL` там скрыт намеренно, его схема не менялась (`universalSeasonIsOnlyForNewItems`).
- **О-38 (М11, вопрос к М14).** Значение вне enum отклоняет сам MCP-сервер до API (R-12): `isError: true`, текст `Tool (…) input validation failed: …` без кода, часть текста — на языке системы. По разделу 7 «текст без кода» → `Unknown`, то есть ядро сочло бы невыполненный вызов неопределённым: повторило бы запись, а для отправки пошло бы в проверку. Список допустимых значений модель при этом видит. Решить до М14: считать этот текст `Failed` или принимать в tool строки, чтобы отвечал API (`WRD-VAL-003…005`).
- **О-39 (М11).** `wardrobe_search` получил те же таймауты и ошибки: вместо «Сервис гардероба недоступен, попробуй позже» — JSON с `WRD-NET-001`, вместо текста фреймворка на 5xx — `WRD-NET-002`. Имена параметров новых tools в Java — со знаком `_`: у `@McpToolParam` нет поля имени, в схему идёт имя параметра метода. Сверх файлов plan: `tool/ToolResult.java` (общий разбор исключения для четырёх tools).
- **О-40 (М11).** `ToolsListTest` запускает настоящий сервер дочерним процессом и спрашивает `tools/list` по stdio клиентом MCP SDK (в plan вид теста не назван); там же — вызов всех четырёх tools против локального `HttpServer`.

- **О-41 (исправление О-38, вопрос к М14).** Решение 32 закрывает недопустимые **значения**, но не форму вызова: пропущенный обязательный параметр или неверный JSON-тип (`colors` строкой) MCP-сервер по-прежнему отклоняет сам — `isError: true`, текст `Tool (…) input validation failed: …` без кода (проверено смоуком). По разделу 7 это `Unknown`, хотя эффекта точно нет: запись повторится один раз и даст `call_end{unknown}`, отправка уйдёт в проверку. Решить в М14: например, считать этот текст `Failed`. Не реализовано.

- **О-42 (М12, противоречие в design).** В таблице `nextAction` строка 3 (`call_begin` без `call_end`) стоит раньше строки 6 (`waiting_human` без ответа), но пока ядро ждёт человека, вызов открыт: при буквальном порядке строка 6 недостижима, а цикл проверял бы отправку и писал `waiting_human` без конца. Сделано: строка 6 проверяется раньше строки 3. `Recover` несёт и записанный ответ человека. Design стоит поправить.
- **О-43 (М12).** `onLiveUnknown(spec, begin, retriesDone)` — добавлен `CallBegin`: без него неоткуда взять ключ для `Retry(key)` и `message_id` для `Check`. Для `check: none` он возвращает `AskHuman` (в разделе 2 для `IRREVERSIBLE` назван только `Check`). Класс `CHECK` восстанавливается как чтение.
- **О-44 (М12).** Сверх файлов plan: `D/recovery/CheckStatus.java` — разбор `status` из ответа проверки регулярным выражением (Jackson в domain и boundary нет); всё, кроме ровно одного известного значения, — `unknown`, то есть вопрос человеку. Добавлены `NextAction.java` и событие `CoreEvent.WaitingHuman` (раздел 1). Событий `TaskStarted` и `MemoryFailed` из раздела 1 пока нет: второе — М15, первое ни одной вехе не приписано.
- **О-45 (М12).** Выбрано здесь, в design не сказано: повтор после рестарта считается тем самым «одним повтором»; после повтора отправки ответ проверки `not_sent` второй раз повтора не даёт — `call_end{unknown}` (иначе цикл без конца); `retried: true` — при любом повторе, не только по ответу человека; инструмента нет в реестре при подъёме — `call_end{unknown, CORE-TOOL-001}` без запуска; `waiting_human.check` — `none` или `unknown`, `message_text` — аргументы вызова без ключа.
- **О-46 (М12).** Раньше своей вехи, из М13: `ExitPolicy.onHumanDeferred` (иначе цикл не может выйти из `WaitHuman`) и ветка `ApplyHuman` в `RecoverCall` (`switch` по `sealed` без неё не собирается).
- **О-47 (М12).** Правка теста М4: `failedAndUnknownOutcomesAreJournaledAsErrorAndUnknown` ждал `call_end{unknown}` после одного `Unknown` — временное поведение О-14; теперь design требует повтор, и сценарий даёт два `Unknown` подряд. Проверки не менялись. В `StepLoopTest`, `ExecuteCallTest`, `StartUseCaseTest` изменена сборка фикстуры: новые параметры конструкторов.

- **О-48 (М13, найдена дыра, не реализовано — нужно решение до М19).** Ответ `retry` переиспользуется после падения: если ядро упало во время повторной отправки (после эффекта, до `call_end`), следующий подъём видит тот же `human_answer(retry)` и отправляет сообщение ещё раз — без проверки и без вопроса. Подтверждено разовой пробой на фейках: две отправки на один ответ, `waiting_human` один. Это буквальное следствие таблицы раздела 6, но противоречит I-4. Предложение: `retry` действует один раз — если после него в журнале есть `run_resumed{crash}`, решать как без ответа (проверка или вопрос). `sent` и `skip` безопасны: эффекта не дают.
- **О-49 (М13).** `StartUseCase` получил `UserPort` (нужен `interactive()`); вопрос об отправке — один метод `StepLoop.askHuman` для цикла и напоминаний. Тексты вопроса, подсказки и результата автозакрытия придуманы. Общая фикстура тестов М13 — `SendFixture`.
- **О-50 (М13).** `core resume`, когда все задачи ждут человека, выходит с кодом 0 и ничего не показывает: `Skip` по design не идёт в `StepLoop`. О-26 ожидал здесь код 4 — он есть только в том запуске, где задача стала ждать. Ответ на напоминание продолжает старую задачу после новой, и код выхода тогда — по старой («по последней», решение 28).
- **О-51 (М13).** Задача, ставшая ждущей в этом же запуске, после Enter сразу получает второй такой же вопрос как напоминание — буквально по решению 27; второй Enter — и следующая `core run` её автозакроет.

- **О-52 (исправление О-48, уточнение design).** Раздел 6: `retry` не действует, «если после `human_answer(retry)` есть `run_resumed` без `call_end`». Буквально это отменило бы любой ответ через `core answer`: подъём, который его исполняет, сам сначала пишет `run_resumed{human_answer}`. Сделано: ответ отменяет только `run_resumed{crash}`. Если ядро упало после ответа, но до самой отправки, тоже идёт проверка или вопрос: по журналу эти случаи не различить. Design стоит уточнить.

- **О-53 (М14).** Сверх plan зависимость `mcp-json-jackson3` (без неё у `mcp-core` нет JSON), тесты `ArgumentsCheckTest`, `L6ProcessTest`. `CORE-MCP-001` и `CORE-MCP-002` требуют знать о конце процесса, а SDK о нём не сообщает и ждал бы таймаута: внутри `McpToolAdapter` — наследник `StdioClientTransport`, который следит за процессом. Провайдера SLF4J нет: SDK печатает в stderr три строки «No SLF4J providers» — решить в М17.
- **О-54 (М14).** Формат `registry.json` выбран здесь: `{"tools": [{name, class, check, confirm, keyParam, visible}]}`. Пропущенное `confirm`/`visible`, незнакомое поле или класс, нечитаемый файл → `CORE-REG-001` (умолчаний нет, I-14). Сверку с `tools/list` (`requireListed`) пока зовут только тесты: шаг 1 раздела 6 собирает `Main` (М17).
- **О-55 (М14).** `-32602` означает и «неверные параметры», поэтому `CORE-TOOL-001` ставится только при тексте `Tool not found`; иной `-32602` — `Unknown`.
- **О-56 (М14).** `ArgumentsCheck` проверяет и тип элементов массива (`items`): `colors: [7]` сервер тоже отклоняет текстом без кода. `null` равен отсутствию поля — настоящий сервер принимает `null` в необязательном параметре. Лишние поля не проверяются: сервер их пропускает. Проверка стоит до подтверждения: о невыполнимом вызове пользователя не спрашивают.
- **О-57 (М14, остаток О-38/О-41 — вопрос автору).** Без кода сервер по-прежнему отклоняет два случая, которые решение 34 не покрывает: значение вне `enum` у фильтров `wardrobe_search` (схема с `enum`, например `excludeSeason: ["UNIVERSAL"]`) и число больше `long` в `wardrobe_get_item` (проверено запросами к собранному jar). Оба — чтение, дубля не будет, но вызов повторится и закроется как `call_end{unknown}` с «timed out, outcome unknown», и модель не узнает допустимых значений. Предложение: проверять и `enum` схемы. Не реализовано: решение 34 — только обязательные поля и типы.
- **О-58 (М14).** `L6_HOME` и `../mcp_hermes` считаются от корня ядра (тесты Maven идут из `core-adapter`). Jar берутся как есть: свежее ли они исходников Л6, тест не проверяет.

- **О-59 (М15).** `external_id` хода с репликами в design не задан, а в Л8 он уникален: сделан `<journal_id>:<task_id>:replies` (в id задачи двоеточия быть не может).
- **О-60 (М15).** `TurnGuard` закрывает открытые ходы всех других задач, не только main ждущих: у законченной — её обычным текстом, у незаконченной и не ждущей (модель недоступна, несколько задач в подъёме) — «задача не завершена: interrupted». Design называет только `waiting_human`. Итог такой задачи в память уже не попадёт, реплики — попадут.
- **О-61 (М15).** `TurnGuard` не смог закрыть чужой ход → новый не открывается (`turn_open_failed`, затем поздняя попытка): иначе прежний стал бы `abandoned` (I-16). В design этот случай не описан.
- **О-62 (М15, найдено при реализации).** `TurnGuard` дописывает `turn_closed` в чужую задачу, и «последняя запись» перестаёт быть вопросом, `run_stopped` или `human_answer`: рестарт на вопросе стал бы подъёмом, а подъём после `core answer retry` — «падением», которое отменяет ответ (решение 33). Сделано: для `isLift` и `after` записи `turn_*` не в счёт.
- **О-63 (М15).** Сверх файлов plan: `B/usecase/MemoryTurns.java` (запрос о ходе и его запись — общее для `TurnOps` и `TurnGuard`), `NextAction.OpenTurn`. Текст хода ограничен 20 000 символов (предел Л8): при `done` итог обрезается с конца. «500 символов последнего результата» в запросе recall — первые 500.
- **О-64 (М15).** Постоянный отказ Л8 (не сеть, а, например, 400) на шагах 2–4 повторяется при каждом старте: предела попыток в design нет.
- **О-65 (М15).** В тестах М3–М13 изменена сборка фикстур (`FakeMemory`, `TurnOps`), в `TaskStateTest` для `nextAction` добавлена запись `turn_opened`; проверки не менялись.

- **О-66 (М16, ошибка plan).** Открытие хода — `POST /turns`, а не `/turns/open` из plan (R-17, `MemoryController`). Сделано по настоящему API.
- **О-67 (М16).** Л8 требует `session_id`, а в `MemoryPort` его нет: передаётся `external_id`. `limit` в `/recall` не передаётся: настройки для него в разделе 10 нет, Л8 берёт свой предел (5).
- **О-68 (М16).** Один таймаут (`CORE_RECALL_TIMEOUT_MS`) — на все три запроса, отдельного для ходов в design нет. Он ограничивает весь запрос вместе с телом ответа.

- **О-69 (М17, пробел design 1).** Формат `CORE_MODEL_SCRIPT` — `{"replies": [reply, …]}`, где `reply` — как в записи `model_response`: `{"text", "calls": [{"id", "name", "arguments"}], "usage": {"input","output","total"}, "finish_reason"}`. `arguments` — объект или строка (передаётся дословно, так пишется и не-JSON). Без `usage` — `CORE-MDL-002`, как у настоящей модели. Номер ответа = число ответов модели в окне + 1: адаптер ничего не хранит, поэтому после рестарта сценарий идёт дальше, а каждая задача начинает его сначала. Ограничение: если бюджет истории вырезал старые пары, номер собьётся — сценарию нужен достаточный `CORE_HISTORY_BUDGET_TOKENS`. Ответы кончились — `CORE-MDL-001`; файл не по формату — `CORE-CFG-001`.
- **О-70 (М17, шум О-53).** Провайдер `slf4j-nop` (runtime, версия 2.0.16 — как `slf4j-api` у MCP SDK): stderr ядра — только `<код>: <сообщение>`. Цена: сообщения самого SDK, в том числе stderr MCP-сервера, не видны; сервер пишет свой лог в `wardrobe-mcp.log`. В манифесте `core.jar` — `Enable-Native-Access`: иначе JDK 24+ печатает в stderr предупреждение о библиотеке SQLite.
- **О-71 (М17, пробел design 5).** Исполняемый jar — `maven-shade-plugin` в отдельный файл `target/core.jar`, обычный jar модуля не заменяется. Команды-обёртки `core` нет: запуск `java -jar core.jar …`.
- **О-72 (М17).** `CORE_MODEL` пока принимает только `scripted`: адаптер `openrouter` — М18. Для неверного значения настройки из списка (`CORE_MODEL`, `CORE_KILL_AT`, `CORE_MUTATION`) кода в design нет — `CORE-CFG-001` с «must be one of: …». `CORE_MODEL_SCRIPT` обязателен при `scripted`.
- **О-73 (М17, дыра в design).** Ввод закончился (EOF), а ядро ждёт ответа: по design пустой ответ — «вопрос снова», и цикл был бы бесконечным. Добавлен код `CORE-CLI-008` (`input closed, question is not answered`), выход 6. Вопрос остаётся в журнале, следующий запуск задаёт его снова, подъёмом это не считается. Следствие: без ввода такая задача останавливает и `core run` новой задачи, потому что старые идут первыми. Design стоит дополнить.
- **О-74 (М17).** «stdin — терминал» проверяет `test -t 0`: `System.console()` требует ещё и stdout-терминал, а в JDK 22–24 не пуст и без терминала. Без утилиты `test` — `System.console()`.
- **О-75 (М17).** `core answer` требует только `CORE_JOURNAL_PATH` и MCP-сервер не запускает. Неверная команда — подсказка и код 6. `CORE_MCP_COMMAND` делится по пробелам, путь с пробелами — в двойных кавычках. Ожидание старта MCP-сервера — 60 с, константа: настройки в разделе 10 нет. Настройки читаются раньше блокировки журнала: путь к ней — одна из них.
- **О-76 (М17).** Сверх файлов plan: `TerminalUserAdapterTest` и помощники `At/support/{CoreProcess,FakeMemoryServer,Script}.java`; в `L6Process` — `stat` и `root`. События `TaskStarted` (О-44) по-прежнему нет.

- **О-77 (М19).** Мутации — обёртки над `ClassRecoveryPolicy`. 7a берёт номер подъёма из журнала: в `RecoveryPolicy` его нет. 7b повторяет один раз, затем `GiveUp`: иначе при недоступном сервере цикл не кончился бы.
- **О-78 (М19, ошибка plan).** Команда проверки `mvn verify -pl core-adapter -am -Dit.test=KillMatrixIT` падает на модулях без такого теста: нужен ещё `-Dfailsafe.failIfNoSpecifiedTests=false`. На `mvn verify` это не влияет.
- **О-79 (М19).** Строка 1 читает через `wardrobe_get_item`. `halt(137)` убивает только ядро: питание и падение самого API матрица не проверяет, строка 4 с обрывом внутри отправки тоже не моделируется.

- **О-80 (М18).** `finish_reason` берётся из сырого тела ответа: `FinishReason` LangChain4j превращает `error` в `null`, и оборванный ответ выглядел бы целым (`CORE-MDL-003` не сработал бы).
- **О-81 (М18).** Схема каждого параметра уходит в модель как есть (`JsonRawSchema`): `enum`, пределы и описания не теряются. Из схемы верхнего уровня передаются только `properties` и `required`.
- **О-82 (М18, пробел design).** Таймаут запроса (120 с) и ретраи (2, то есть до 3 запросов; сеть, 429, 5xx — внутри LangChain4j) — константы: настроек в разделе 10 нет. `max_tokens` не передаётся: значения для него нет, хотя формула бюджета истории его учитывает.
- **О-83 (М18).** Любая ошибка `OpenAiChatModel` — `CORE-MDL-001`, в том числе 400/401, отказ модели (`refusal`) и ответ без `choices`; вызов без id или имени — тоже («unreadable reply»): отдельных кодов в design нет. `arguments: null` — пустая строка, вызов пропустит цикл (`CORE-TOOL-002`).
- **О-84 (М18).** Рассуждения модели (`reasoning`) не сохраняются и обратно не передаются: поля для них в `ModelReply` нет. В usage они входят в выходные токены. Смоук прошёл без них; модели или провайдеру, которые требуют их вернуть, адаптера не хватит.
- **О-85 (М18).** В `CoreConfig` вместо `modelScript` — `Model` (`Scripted` или `OpenRouter`); ключ не печатается в `toString`. В `CoreConfigTest` изменён ожидаемый список `CORE_MODEL` (`openrouter, scripted`) — это закрывает О-72.
- **О-86 (М18).** Сверх постановки в `live.sh`: (а) Л8 получает тот же `OPENROUTER_API_KEY` как `EXTRACTOR_API_KEY`, иначе факты не извлекаются (так же запускал её `mcp_hermes`), — это отдельные платные вызовы, в usage журнала их нет; (б) перед остановкой скрипт ждёт до 60 с, пока Л8 разберёт закрытые ходы: очередь у неё в памяти, после рестарта она к ним не возвращается; (в) `.env` не исполняется (`source`), из него читаются только три имени, каждый процесс получает только свои; (г) `answer` сервисы не поднимает; (д) в конце печатается `/api/stats`.
- **О-87 (М18, наблюдение).** Модель сама нумерует варианты `ask_user`, ядро нумерует их ещё раз: «1 — 1 — подходит». Разбору ответа не мешает; промпт и код не менялись.

## Сборка и тесты

Партия 1: `mvn verify` из корня (2026-12-13 17:52, JDK 26.0.1, `release 21`): `BUILD SUCCESS`, все 4 модуля реактора `SUCCESS`. Тесты: `core-domain` — 61 из 61, `core-boundary` — 26 из 26, `core-adapter` — тестов пока нет (адаптеры с М6). Всего 87, падений и пропусков 0. Failsafe подключён, интеграционных тестов пока нет.

Партия 2: `mvn verify` из корня (2026-12-13 18:21, JDK 26.0.1, `release 21`): `BUILD SUCCESS`, все 4 модуля реактора `SUCCESS`. Тесты: `core-domain` — 82 из 82, `core-boundary` — 38 из 38, `core-adapter` — 16 из 16 (surefire) + 1 из 1 (`JournalDurabilityIT`, failsafe). Всего 137, падений и пропусков 0.

Партия 3 (корень `mcp_hermes`, 2026-12-14 23:02, JDK 17.0.19): `mvn -q -pl wardrobe-api,wardrobe-mcp verify` — код 0; тесты: `wardrobe-api` — 37 из 37, `wardrobe-mcp` — 11 из 11, всего 48, падений и пропусков 0. `mvn -pl wardrobe-api,wardrobe-mcp package` — успешно, собраны `wardrobe-api/target/wardrobe-api-1.0-SNAPSHOT.jar` и `wardrobe-mcp/target/wardrobe-mcp.jar`. Каждый тест со Spring и базой — на своём временном файле; `data/` в репозитории не появилась. Тесты ядра не запускались: его код в этой партии не менялся.

Смоук собранных jar (разовый скрипт, в репозиторий не входит; заглушка, временная база): через stdio — добавление, повтор (`replayed: true`, id тот же), `WRD-STATE-001`, чтение, `WRD-NF-001`, отправка, `not_sent` → `sent`, после остановки API — `WRD-NET-001`; `/api/stats` — по одному эффекту. Отдельно: `kill -9` самого API через 0,1 с после записи `STARTED` (3 прогона) и через 1,5 с (1 прогон) — после рестарта статус `unknown`. Это наблюдение, а не гарантия: H2 по умолчанию откладывает запись на диск, отключение питания не проверялось.

Партия 4: ядро — `mvn verify` из корня (2026-12-14 23:17, JDK 26.0.1, `release 21`): `BUILD SUCCESS`, все 4 модуля реактора `SUCCESS`. Тесты: `core-domain` — 93 из 93, `core-boundary` — 73 из 73, `core-adapter` — 16 из 16 (surefire) + 1 из 1 (`JournalDurabilityIT`, failsafe). Всего 183, падений и пропусков 0. Л6 — `mvn -q -pl wardrobe-api,wardrobe-mcp verify` из корня `mcp_hermes` (23:11, JDK 17): код 0, 37 из 37 и 13 из 13, всего 50, падений и пропусков 0; `package` — код 0. Восстановление и ответы человека проверены только на фейках; на процессах с `kill -9` — М19.

Партия 5: ядро — `mvn clean verify` из корня (2026-12-14 23:36, JDK 26.0.1, `release 21`): `BUILD SUCCESS`, все 4 модуля реактора `SUCCESS`. Тесты: `core-domain` — 106 из 106, `core-boundary` — 92 из 92, `core-adapter` — 31 из 31 (surefire) + 10 из 10 (failsafe: `McpToolAdapterIT` 9, `JournalDurabilityIT` 1). Всего 239, падений и пропусков 0. Код `mcp_hermes` не менялся, jar не пересобирались (собраны 23:00 и 23:11). Не проверено: память с настоящей Л8 и ядро целиком на процессах — это М17–М19.

Партия 6а: ядро — `mvn clean verify` из корня (2026-12-14 23:58, JDK 26.0.1, `release 21`): `BUILD SUCCESS`, все 4 модуля реактора `SUCCESS`. Тесты: `core-domain` — 107 из 107, `core-boundary` — 93 из 93, `core-adapter` — 48 из 48 (surefire) + 24 из 24 (failsafe: `McpToolAdapterIT` 10, `KillMatrixIT` 8, `MainIT` 5, `JournalDurabilityIT` 1). Всего 272, падений и пропусков 0. Код `mcp_hermes` не менялся, jar не пересобирались. Не проверено: настоящая модель, настоящие Telegram и Л8 — М18.

Партия 6б: ядро — `mvn clean verify` из корня (2026-12-15 00:14, JDK 26.0.1, `release 21`): `BUILD SUCCESS`, все 4 модуля реактора `SUCCESS`. Тесты: `core-domain` — 107 из 107, `core-boundary` — 93 из 93, `core-adapter` — 56 из 56 (surefire) + 24 из 24 (failsafe: `McpToolAdapterIT` 10, `KillMatrixIT` 8, `MainIT` 5, `JournalDurabilityIT` 1). Всего 280, падений и пропусков 0. Код `mcp_hermes` не менялся, jar не пересобирались. Смоук с настоящими моделью, Telegram и Л8 — запись М18.

## Факт против прогноза

| Веха | Минуты (прогноз / факт) | Токены (прогноз / факт) | Переделки (прогноз / факт) |
|------|-------------------------|-------------------------|----------------------------|
| М1 | 15 / 4 | 20 тыс. отв., 30 тыс. конт., 0,6 млн кэш / по записи сессии | 1 / 0 |
| М2 | 20 / 2 | 25 тыс. отв., 25 тыс. конт., 1,0 млн кэш / по записи сессии | 1 / 1 |
| М3 | 30 / 3 | 35 тыс. отв., 35 тыс. конт., 2,0 млн кэш / по записи сессии | 2 / 0 |
| М4 | 25 / 2 | 30 тыс. отв., 25 тыс. конт., 1,8 млн кэш / по записи сессии | 1 / 0 |
| М5 | 25 / 3 | 25 тыс. отв., 20 тыс. конт., 1,5 млн кэш / по записи сессии | 1 / 1 |
| М6 | 25 / 4 | 25 тыс. отв., 30 тыс. конт., 1,5 млн кэш / по записи сессии | 2 / 0 |
| М7 | 25 / 3 | 30 тыс. отв., 25 тыс. конт., 2,0 млн кэш / по записи сессии | 1 / 1 |
| М8 | 20 / 1 | 15 тыс. отв., 30 тыс. конт., 1,0 млн кэш / по записи сессии | 2 / 1 |
| М9 | 25 / 2 | 25 тыс. отв., 25 тыс. конт., 1,5 млн кэш / по записи сессии | 1 / 0 |
| М10 | 25 / 3 | 25 тыс. отв., 20 тыс. конт., 1,5 млн кэш / по записи сессии | 1 / 1 |
| М11 | 25 / 2 | 20 тыс. отв., 30 тыс. конт., 1,5 млн кэш / по записи сессии | 2 / 1 |
| М12 | 25 / 4 | 30 тыс. отв., 20 тыс. конт., 2,0 млн кэш / по записи сессии | 1 / 0 |
| М13 | 30 / 2 | 35 тыс. отв., 25 тыс. конт., 2,5 млн кэш / по записи сессии | 2 / 0 |
| М14 | 35 / 4 | 30 тыс. отв., 45 тыс. конт., 2,5 млн кэш / по записи сессии | 3 / 0 |
| М15 | 35 / 3 | 40 тыс. отв., 25 тыс. конт., 3,0 млн кэш / по записи сессии | 2 / 0 |
| М16 | 15 / 1 | 15 тыс. отв., 15 тыс. конт., 1,0 млн кэш / по записи сессии | 1 / 0 |
| М17 | 35 / 6 | 35 тыс. отв., 30 тыс. конт., 3,0 млн кэш / по записи сессии | 2 / 0 |
| М18 | 30 (+ время автора) / 5 (без времени автора) | 20 тыс. отв., 30 тыс. конт., 2,0 млн кэш / по записи сессии | 2 / 0 |
| М19 | 40 / 3 | 35 тыс. отв., 30 тыс. конт., 3,5 млн кэш / по записи сессии | 3 / 0 |
| Итого | 505 / 57 по вехам, 78 по партиям | 515 тыс. отв., 515 тыс. конт., ~35 млн кэш / ~514 тыс. отв., ~1,53 млн конт., ~32,8 млн кэш (сумма семи сессий по записи) | 31 / 6 |

Токены партии 1 по записи сессии (17:38–17:53): ответы модели ~105 тыс. (прогноз М1–М4 — 110 тыс.), новый контекст ~194 тыс. (прогноз 115 тыс.), чтение из кэша ~6,5 млн (прогноз 5,4 млн).

Партия 1 (М1–М4): минуты 90 / 11 (17:38–17:52 по часам, включая чтение входа и полную сборку), переделки 5 / 1; строка «Итого» заполняется после последней партии. Сильнее всего расходятся минуты — факт примерно в 8 раз меньше прогноза: domain и boundary на фейках — чистый Java без внешних зависимостей, design задаёт поля и правила каждого типа почти дословно, и все тесты М3–М4 прошли с первого запуска. Риски прогноза (процессы, MCP, SQLite) приходятся на М6, М14, М19 — следующие партии.

Токены партии 2 по записи сессии (18:08–18:22): ответы модели ~89 тыс. (прогноз М5–М7 — 80 тыс.), новый контекст ~216 тыс. (прогноз 75 тыс.), чтение из кэша ~8,5 млн (прогноз 5,0 млн).

Партия 2 (исправление О-15 и М5–М7): минуты 75 / 14 (18:08–18:22 по часам, включая чтение входа, исправление О-15 — 1 мин, и полную сборку; прогноза на исправление не было), переделки 4 / 2; токены партии — по записи сессии. Сильнее всего снова расходятся минуты — факт примерно в 5 раз меньше прогноза; самая рискованная веха партии, М6 (SQLite, дочерний JVM с `halt`), прошла без переделок при прогнозе 2: design задал схему, URL и поведение журнала дословно, а обе переделки партии — в тестах (типы AssertJ в М5, сценарий фейка в М7), не в реализации.

Токены партии 3 по записи сессии (2026-12-14 22:51–23:03): ответы модели ~74 тыс. (прогноз М8–М11 — 85 тыс.), новый контекст ~199 тыс. (прогноз 105 тыс.), чтение из кэша ~3,6 млн (прогноз 5,5 млн).

Партия 3 (М8–М11): минуты 95 / 12 (22:51–23:03 по часам, включая чтение входа, смоук и полную проверку, без записи этого файла), переделки 6 / 3; токены партии — по записи сессии. Сильнее всего снова расходятся минуты — факт примерно в 8 раз меньше прогноза: design задал таблицы, коды и ответы API почти дословно, а слои и тесты повторяют `wardrobe-memory`.

Токены партии 4 по записи сессии (2026-12-14 23:10–23:18): ответы модели ~60 тыс. (прогноз М12–М13 — 65 тыс.), новый контекст ~219 тыс. (прогноз 45 тыс.), чтение из кэша ~2,6 млн (прогноз 4,5 млн).

Партия 4 (исправление О-38 и М12–М13): минуты 55 / 7 (23:10–23:17 по часам, включая чтение входа, исправление О-38 — 1 мин, и полную сборку, без записи этого файла; прогноза на исправление не было), переделки 3 / 0; токены партии — по записи сессии. Сильнее всего расходятся минуты М13 — 30 / 2: решения и ответы человека design задаёт таблицами, а журнал, цикл и фейки уже были готовы.

Токены партии 5 по записи сессии (2026-12-14 23:24–23:37): ответы модели ~86 тыс. (прогноз М14–М16 — 85 тыс.), новый контекст ~312 тыс. (прогноз 85 тыс.), чтение из кэша ~4,3 млн (прогноз 6,5 млн).

Партия 5 (исправление О-48 и М14–М16): минуты 85 / 12 (23:24–23:36 по часам, включая чтение входа, исправление О-48 и полную сборку, без записи этого файла; прогноза на исправление не было), переделки 6 / 0; токены партии — по записи сессии. Сильнее всего расходится М15 — 35 / 3 минуты: правила ходов памяти design задаёт таблицей, а фикстуры М3–М13 меняются в одном месте каждая. У М14, самой рискованной по прогнозу, 0 переделок вместо 3: ответы сервера и SDK уже были записаны в research.

Токены партии 6а по записи сессии (2026-12-14 23:44–23:59): ответы модели ~60 тыс. (прогноз М17 и М19 — 70 тыс.), новый контекст ~215 тыс. (прогноз 60 тыс.), чтение из кэша ~3,3 млн (прогноз 6,5 млн).

Партия 6а (исправление О-57, М17 и М19): минуты 75 / 13 (23:45–23:58 по часам, включая чтение входа, исправление О-57 и полную сборку, без записи этого файла; прогноза на исправление не было), переделки 5 / 0; токены партии — по записи сессии. Сильнее всего расходится М19 — 40 / 3 минуты и 3 / 0 переделок: запуск процессов (`L6Process`, `CoreProcess`) был готов к началу вехи, а восстановление уже проверено на фейках в М12–М13.

Токены партии 6б по записи сессии (2026-12-15 00:05–00:14, без последней правки этого файла и итогового ответа): ответы модели ~35 тыс. (прогноз М18 — 20 тыс.), новый контекст ~171 тыс. (прогноз 30 тыс.), чтение из кэша ~3,2 млн (прогноз 2,0 млн).

Токены партии 6б по записи сессии (2026-12-15 00:05–00:14): ответы модели ~39 тыс. (прогноз М18 — 20 тыс.), новый контекст ~177 тыс. (прогноз 30 тыс.), чтение из кэша ~3,9 млн (прогноз 2,0 млн).

Партия 6б (М18): минуты 30 / 9 (00:05–00:14 по часам, включая чтение входа, смоук и две полные сборки; время автора на ручную проверку и замеры не входит), переделки 2 / 0. Риск прогноза — нет usage или модель не дойдёт до отправки — не сбылся: смоук прошёл с первой попытки.

**Итого по проекту.** «По вехам» — сумма минут вех, «по партиям» — по часам, с чтением входа, правками прежних партий и полными сборками. Токены — сумма семи партий по записям сессий. Сильнее всего расходятся минуты (в 6,5 раза меньше прогноза по партиям): design задавал типы, таблицы и коды почти дословно. Новый контекст, наоборот, втрое больше прогноза: каждая партия заново читает plan, design, implement и код. Ответы модели почти совпали с прогнозом (509 и 515 тыс.). Переделок 6 вместо 31, и ни одна не пришлась на вехи, которые прогноз считал самыми рискованными (М14, М15, М19).
