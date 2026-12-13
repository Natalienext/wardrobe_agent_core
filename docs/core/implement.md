# Implement: ядро агента-стилиста, которое переживает kill -9

- **Вход:** `docs/core/plan.md`, `docs/core/design.md`, `docs/core/grill.md`.
- **Партии:** 1 из 6 — вехи М1–М4 (2026-12-13). Остальные вехи допишут следующие партии.
- **Окружение:** Maven 3.9.11 из IntelliJ IDEA (`"/Applications/IntelliJ IDEA.app/Contents/plugins/maven/lib/maven3/bin/mvn"` вместо `mvn`), JDK 26.0.1, сборка с `maven.compiler.release=21`.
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

## Сборка и тесты

`mvn verify` из корня (2026-12-13 17:52, JDK 26.0.1, `release 21`): `BUILD SUCCESS`, все 4 модуля реактора `SUCCESS`. Тесты: `core-domain` — 61 из 61, `core-boundary` — 26 из 26, `core-adapter` — тестов пока нет (адаптеры с М6). Всего 87, падений и пропусков 0. Failsafe подключён, интеграционных тестов пока нет.

## Факт против прогноза

| Веха | Минуты (прогноз / факт) | Токены (прогноз / факт) | Переделки (прогноз / факт) |
|------|-------------------------|-------------------------|----------------------------|
| М1 | 15 / 4 | 20 тыс. отв., 30 тыс. конт., 0,6 млн кэш / по записи сессии | 1 / 0 |
| М2 | 20 / 2 | 25 тыс. отв., 25 тыс. конт., 1,0 млн кэш / по записи сессии | 1 / 1 |
| М3 | 30 / 3 | 35 тыс. отв., 35 тыс. конт., 2,0 млн кэш / по записи сессии | 2 / 0 |
| М4 | 25 / 2 | 30 тыс. отв., 25 тыс. конт., 1,8 млн кэш / по записи сессии | 1 / 0 |
| М5 | 25 / | 25 тыс. отв., 20 тыс. конт., 1,5 млн кэш / | 1 / |
| М6 | 25 / | 25 тыс. отв., 30 тыс. конт., 1,5 млн кэш / | 2 / |
| М7 | 25 / | 30 тыс. отв., 25 тыс. конт., 2,0 млн кэш / | 1 / |
| М8 | 20 / | 15 тыс. отв., 30 тыс. конт., 1,0 млн кэш / | 2 / |
| М9 | 25 / | 25 тыс. отв., 25 тыс. конт., 1,5 млн кэш / | 1 / |
| М10 | 25 / | 25 тыс. отв., 20 тыс. конт., 1,5 млн кэш / | 1 / |
| М11 | 25 / | 20 тыс. отв., 30 тыс. конт., 1,5 млн кэш / | 2 / |
| М12 | 25 / | 30 тыс. отв., 20 тыс. конт., 2,0 млн кэш / | 1 / |
| М13 | 30 / | 35 тыс. отв., 25 тыс. конт., 2,5 млн кэш / | 2 / |
| М14 | 35 / | 30 тыс. отв., 45 тыс. конт., 2,5 млн кэш / | 3 / |
| М15 | 35 / | 40 тыс. отв., 25 тыс. конт., 3,0 млн кэш / | 2 / |
| М16 | 15 / | 15 тыс. отв., 15 тыс. конт., 1,0 млн кэш / | 1 / |
| М17 | 35 / | 35 тыс. отв., 30 тыс. конт., 3,0 млн кэш / | 2 / |
| М18 | 30 (+ время автора) / | 20 тыс. отв., 30 тыс. конт., 2,0 млн кэш / | 2 / |
| М19 | 40 / | 35 тыс. отв., 30 тыс. конт., 3,5 млн кэш / | 3 / |
| Итого | 505 / | 515 тыс. отв., 515 тыс. конт., ~35 млн кэш / | 31 / |

Токены партии 1 по записи сессии (17:38–17:53): ответы модели ~105 тыс. (прогноз М1–М4 — 110 тыс.), новый контекст ~194 тыс. (прогноз 115 тыс.), чтение из кэша ~6,5 млн (прогноз 5,4 млн).

Партия 1 (М1–М4): минуты 90 / 11 (17:38–17:52 по часам, включая чтение входа и полную сборку), переделки 5 / 1; строка «Итого» заполняется после последней партии. Сильнее всего расходятся минуты — факт примерно в 8 раз меньше прогноза: domain и boundary на фейках — чистый Java без внешних зависимостей, design задаёт поля и правила каждого типа почти дословно, и все тесты М3–М4 прошли с первого запуска. Риски прогноза (процессы, MCP, SQLite) приходятся на М6, М14, М19 — следующие партии.
