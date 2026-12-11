# Research: ядро агента-стилиста, которое переживает kill -9

- **Дата:** 2026-12-10
- **Вход:** `docs/core/grill.md` (вопросы Q-1…Q-9), постановка `mcp_hermes/клод_агенты/ДЗ Л13.docx` (раздел «2. Research»).
- **Код Л6 и Л8:** репозиторий `mcp_hermes`, коммит `e4d64f7`; пути — с префиксом `mcp_hermes/`.
- **Прогоны:** собранные jar сервисов (`target/`, собраны 2026-10-17 17:59, после последнего коммита в `src/main` 17:48) запущены локально. Логи и скрипты — в `docs/core/research-runs/`; ссылки `…/research-runs/*.log:N` указывают на строку лога.
- **Внешние источники:** официальная документация и исходники указанной версии; страницы прочитаны 2026-12-10.

## Утверждения

### Q-1. Ошибки MCP-сервера Л6

R-1 (Q-1): MCP-сервер `wardrobe` синхронный, транспорт stdio, без веб-сервера; адрес API берётся из env `API_URL` — mcp_hermes/wardrobe-mcp/src/main/resources/application.yml:2-12,20-21
R-2 (Q-1): у сервера один инструмент `wardrobe_search` с аннотациями `readOnlyHint=true`, `idempotentHint=true`, `destructiveHint=false` — mcp_hermes/wardrobe-mcp/src/main/java/org/example/wardrobe/mcp/tool/WardrobeSearchTool.java:21-37
R-3 (Q-1): ошибку `WardrobeApiException` инструмент сам превращает в `CallToolResult` с `isError=true` и текстом исключения — mcp_hermes/wardrobe-mcp/src/main/java/org/example/wardrobe/mcp/tool/WardrobeSearchTool.java:51-53
R-4 (Q-1): на 4xx от API (`HttpClientErrorException`) клиент кладёт в исключение тело ответа API как есть — mcp_hermes/wardrobe-mcp/src/main/java/org/example/wardrobe/mcp/client/WardrobeApiClient.java:41-44
R-5 (Q-1): на сетевую ошибку (`ResourceAccessException`) клиент кладёт в исключение фиксированный текст «Сервис гардероба недоступен, попробуй позже» — mcp_hermes/wardrobe-mcp/src/main/java/org/example/wardrobe/mcp/client/WardrobeApiClient.java:45-47
R-6 (Q-1): 5xx от API (`HttpServerErrorException`) клиент не перехватывает: перехвачены только `HttpClientErrorException` и `ResourceAccessException` — mcp_hermes/wardrobe-mcp/src/main/java/org/example/wardrobe/mcp/client/WardrobeApiClient.java:41,45
R-7 (Q-1): `RestClient` строится только с `baseUrl`, таймауты в коде не заданы — mcp_hermes/wardrobe-mcp/src/main/java/org/example/wardrobe/mcp/client/WardrobeApiClient.java:21-23
R-8 (Q-1): прогон: API ответил 400 — клиент получил `result` с `isError: true` и телом ответа API в `content[0].text` — docs/core/research-runs/mcp-errors.log:10
R-9 (Q-1): прогон: API ответил 500 — клиент получил `result` с `isError: true` и текстом `500 Internal Server Error: "<тело>"` (сообщение повторено дважды через перевод строки) — docs/core/research-runs/mcp-errors.log:15
R-10 (Q-1): прогон: порт API не слушается — клиент получил `isError: true` и текст «Сервис гардероба недоступен, попробуй позже» за 0,0 с — docs/core/research-runs/mcp-errors.log:20
R-11 (Q-1): прогон: API отвечает через 90 с — ответ `tools/call` пришёл через 90,1 с с `isError: false`; за 90 с сервер сам вызов не прервал — docs/core/research-runs/mcp-errors.log:25
R-12 (Q-1): прогон: значение вне enum (`excludeType: ["FOO"]`) отклоняет сам MCP-сервер по JSON-схеме до вызова API: `isError: true`, текст `Tool (wardrobe_search) input validation failed: …` — docs/core/research-runs/mcp-errors.log:6
R-13 (Q-1): прогон: вызов несуществующего инструмента возвращает не `result`, а JSON-RPC `error` с кодом `-32602` и `data: "Tool not found: no_such_tool"` — docs/core/research-runs/mcp-errors.log:7
R-14 (Q-1): wardrobe-api на неизвестное значение фильтра отвечает 400 `{"error": "Invalid parameter '…': Unknown value '…'. Allowed values: …"}` — docs/core/research-runs/mcp-errors.log:29
R-15 (Q-1): текст 400 со списком допустимых значений формирует конвертер enum в wardrobe-api — mcp_hermes/wardrobe-api/src/main/java/org/example/wardrobe/web/EnumParamConverterFactory.java:26-30
R-16 (Q-1): обработчик ошибок wardrobe-api ловит только `MethodArgumentTypeMismatchException` и отвечает 400 `{"error": …}` — mcp_hermes/wardrobe-api/src/main/java/org/example/wardrobe/web/ApiExceptionHandler.java:14-18

### Q-2. Ход в сервисе памяти Л8, recall

R-17 (Q-2): открытие хода — `POST /turns`, ответ 201 `{turn_id, status, abandoned}` — mcp_hermes/wardrobe-memory/src/main/java/org/example/wardrobe/memory/web/MemoryController.java:47-53
R-18 (Q-2): закрытие хода — `POST /turns/close {user_id, external_id, assistant_text}`, ответ 202 `{turn_id, status}`; экстракция ставится в очередь — mcp_hermes/wardrobe-memory/src/main/java/org/example/wardrobe/memory/web/MemoryController.java:55-61
R-19 (Q-2): recall — `POST /recall {user_id, q, limit}` (не `GET`), ответ `{context, ids}` — mcp_hermes/wardrobe-memory/src/main/java/org/example/wardrobe/memory/web/MemoryController.java:40-45
R-20 (Q-2): тело запросов и ответов — в `snake_case` — mcp_hermes/wardrobe-memory/src/main/resources/application.yml:14-15
R-21 (Q-2): повтор открытия с тем же `external_id` бросает `MEM-STATE-008` до поиска открытого хода, то есть ничего не помечает `abandoned` — mcp_hermes/wardrobe-memory/src/main/java/org/example/wardrobe/memory/application/OpenTurnUseCase.java:37-45
R-22 (Q-2): открытие нового хода в той же транзакции переводит прежний открытый ход пользователя в `abandoned` и возвращает его id в `abandoned` — mcp_hermes/wardrobe-memory/src/main/java/org/example/wardrobe/memory/application/OpenTurnUseCase.java:40-48
R-23 (Q-2): в базе не больше одного открытого хода на пользователя (уникальный частичный индекс) — mcp_hermes/wardrobe-memory/src/main/resources/schema.sql:24
R-24 (Q-2): `external_id` в таблице `turn` уникален и обязателен — mcp_hermes/wardrobe-memory/src/main/resources/schema.sql:10
R-25 (Q-2): закрыть можно только ход в статусе `open`; любой другой статус даёт `MEM-STATE-007` с текстом «turn <id> is <status>» — mcp_hermes/wardrobe-memory/src/main/java/org/example/wardrobe/memory/domain/Turn.java:54-57,104-107
R-26 (Q-2): закрытие неизвестного `external_id` даёт `MEM-NF-002`, чужого хода — `MEM-STATE-002` — mcp_hermes/wardrobe-memory/src/main/java/org/example/wardrobe/memory/application/CloseTurnUseCase.java:34-38
R-27 (Q-2): категории кодов отображаются в HTTP: VALIDATION → 400, NOT_FOUND → 404, CONFLICT → 409, прочее → 500 `MEM-INT-001`; тело `{code, error}` — mcp_hermes/wardrobe-memory/src/main/java/org/example/wardrobe/memory/web/ApiExceptionHandler.java:24-33
R-28 (Q-2): прогон: повтор открытия — 409 `MEM-STATE-008`, `abandoned` в ответе нет — docs/core/research-runs/memory-turns.log:3
R-29 (Q-2): прогон: открытие второй задачи при открытой первой — 201 и `"abandoned":["t-001"]` — docs/core/research-runs/memory-turns.log:4
R-30 (Q-2): прогон: закрытие брошенного хода — 409 `MEM-STATE-007` «turn t-001 is abandoned» — docs/core/research-runs/memory-turns.log:5
R-31 (Q-2): прогон: повторное закрытие — 409 `MEM-STATE-007` «turn t-002 is pending»; код совпадает с закрытием брошенного хода, различается только текст — docs/core/research-runs/memory-turns.log:7
R-32 (Q-2): прогон: закрытие неизвестного хода — 404 `MEM-NF-002` — docs/core/research-runs/memory-turns.log:8
R-33 (Q-2): прогон: `POST /facts` с цитатой из открытого хода — 201; второй факт с тем же `scope` — 409 `MEM-STATE-004` — docs/core/research-runs/memory-turns.log:10-11
R-34 (Q-2): прогон: recall по 1 факту, 50 запросов на localhost — min 0,8 мс, медиана 0,9 мс, p95 1,1 мс, max 1,4 мс — docs/core/research-runs/memory-turns.log:13
R-35 (Q-2): число фактов в recall — `min(limit, memory.recall-limit)`, по умолчанию 5 — mcp_hermes/wardrobe-memory/src/main/java/org/example/wardrobe/memory/application/RecallUseCase.java:27,39
R-36 (Q-2): в сервисе нет серверного таймаута на recall; таймаут задаёт клиент — в хуке Л8 он 1000 мс по умолчанию, env `MEMORY_HOOK_TIMEOUT_MS` — mcp_hermes/wardrobe-memory-hook/src/main/java/org/example/wardrobe/memory/hook/Hook.java:23,79-81
R-37 (Q-2): хук на таймаут или не-2xx recall пишет ошибку в stderr и продолжает: открывает ход и не печатает контекст — mcp_hermes/wardrobe-memory-hook/src/main/java/org/example/wardrobe/memory/hook/Hook.java:48-63
R-38 (Q-2): клиент хука: JDK `HttpClient`, таймаут на соединение и на весь запрос, не-2xx — исключение с HTTP-кодом и полем `code` — mcp_hermes/wardrobe-memory-hook/src/main/java/org/example/wardrobe/memory/hook/MemoryClient.java:23-49
R-39 (Q-2): база памяти — SQLite по пути из `MEMORY_DB_PATH`, пул из одного соединения — mcp_hermes/wardrobe-memory/src/main/resources/application.yml:5-8

### Q-3. Пары «вызов — результат», usage, кэш (OpenRouter)

R-40 (Q-3): в Chat Completions ответ с вызовами — сообщение ассистента с `tool_calls`; результат возвращается сообщением `role: "tool"` с `tool_call_id`, равным `id` вызова — https://openrouter.ai/docs/features/tool-calling
R-41 (Q-3): параметр `tools` должен передаваться в каждом запросе, в том числе в запросе с результатами — https://openrouter.ai/docs/features/tool-calling
R-42 (Q-3): в схеме `ChatToolMessage` обязательны `role`, `content`, `tool_call_id` («ID of the assistant message tool call this message responds to») — https://openrouter.ai/docs/api/api-reference/chat/create-a-chat-completion
R-43 (Q-3): `ChatToolCall`: обязательны `id`, `type` (`function`), `function.name`, `function.arguments`; `arguments` — строка с JSON — https://openrouter.ai/docs/api/api-reference/chat/create-a-chat-completion
R-44 (Q-3): `finish_reason` принимает значения `tool_calls`, `stop`, `length`, `content_filter`, `error`, `null` — https://openrouter.ai/docs/api/api-reference/chat/create-a-chat-completion
R-45 (Q-3): `ChatUsage`: обязательны `prompt_tokens`, `completion_tokens`, `total_tokens`; также `prompt_tokens_details`, `completion_tokens_details`, `cost`, `cost_details`, `is_byok` и др. — https://openrouter.ai/docs/api/api-reference/chat/create-a-chat-completion
R-46 (Q-3): `prompt_tokens_details.cached_tokens` — токены, прочитанные из кэша; `cache_write_tokens` — только у моделей с явным кэшированием — https://openrouter.ai/docs/use-cases/usage-accounting
R-47 (Q-3): usage в Chat Completions возвращается всегда; `usage: {include: true}` устарел и ни на что не влияет — https://openrouter.ai/docs/use-cases/usage-accounting
R-48 (Q-3): кэш промпта у DeepSeek автоматический, без настройки; чтение из кэша — 0,1× цены входа, запись — по цене входа — https://openrouter.ai/docs/features/prompt-caching
R-49 (Q-3): sticky routing работает с неявным кэшем (OpenAI, DeepSeek, Gemini 2.5), закрепление истекает после 60 минут бездействия — https://openrouter.ai/docs/features/prompt-caching

### Q-4. Запись на диск: Java и SQLite

R-50 (Q-4): `OutputStream.flush` для файла гарантирует только передачу байтов ОС, а не запись на физическое устройство — https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/io/OutputStream.html#flush()
R-51 (Q-4): `FileChannel.force(boolean)`: для файла на локальном устройстве после возврата все изменения записаны на устройство; для нелокального файла гарантии нет — https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/nio/channels/FileChannel.html#force(boolean)
R-52 (Q-4): `force(true)` пишет и содержимое, и метаданные; `force(false)` — только содержимое; эффект параметра зависит от ОС — https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/nio/channels/FileChannel.html#force(boolean)
R-53 (Q-4): `FileDescriptor.sync()` синхронизирует системные буферы с устройством; буферы приложения (например `BufferedOutputStream`) нужно сбросить до вызова — https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/io/FileDescriptor.html#sync()
R-54 (Q-4): `StandardOpenOption.DSYNC` — каждое изменение содержимого пишется на устройство синхронно; `SYNC` — содержимого и метаданных — https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/nio/file/StandardOpenOption.html
R-55 (Q-4): SQLite: «Transactions are durable across application crashes regardless of the synchronous setting or journal mode» — https://www.sqlite.org/pragma.html#pragma_synchronous
R-56 (Q-4): SQLite: в WAL с `synchronous=NORMAL` закоммиченная транзакция может откатиться после потери питания или краха ОС; FULL — режим по умолчанию для rollback journal — https://www.sqlite.org/pragma.html#pragma_synchronous
R-57 (Q-4): SQLite: режим журнала по умолчанию — DELETE; WAL сохраняется в файле базы и действует после переоткрытия — https://www.sqlite.org/wal.html
R-58 (Q-4): SQLite в WAL синхронизирует WAL на каждом коммите при FULL и пропускает эту синхронизацию при NORMAL; автоматический checkpoint — при 1000 страницах WAL — https://www.sqlite.org/wal.html
R-59 (Q-4): недописанная транзакция откатывается автоматически при следующем открытии базы — https://www.sqlite.org/howtocorrupt.html
R-60 (Q-4): `RAISE(ABORT, …)` в триггере прерывает текущий запрос и возвращает приложению `SQLITE_CONSTRAINT` с сообщением — https://www.sqlite.org/lang_createtrigger.html
R-61 (Q-4): sqlite-jdbc: последняя версия 3.55.0.0 (SQLite 3.55.0); версия драйвера следует версии встроенной SQLite — https://github.com/xerial/sqlite-jdbc/releases/tag/3.55.0.0
R-62 (Q-4): sqlite-jdbc принимает прагмы в URL (`jdbc:sqlite:sample.db?journal_mode=WAL&busy_timeout=5000`) или через `SQLiteConfig.setPragma` — https://github.com/xerial/sqlite-jdbc/blob/master/USAGE.md
R-63 (Q-4): в SQLite 3.7.0–3.51.2 была ошибка сброса WAL при двух и более соединениях, одновременно пишущих или делающих checkpoint; исправлена в 3.51.3 — https://www.sqlite.org/wal.html

### Q-5. LangChain4j `ChatModel` (версия 1.25.0)

R-64 (Q-5): последняя версия LangChain4j — 1.25.0 (релиз 10 декабря 2026) — https://github.com/langchain4j/langchain4j/releases
R-65 (Q-5): `ChatModel.chat(ChatRequest)` возвращает `ChatResponse`; провайдер реализует `doChat` — https://github.com/langchain4j/langchain4j/blob/1.25.0/langchain4j-core/src/main/java/dev/langchain4j/model/chat/ChatModel.java
R-66 (Q-5): инструменты передаются в `ChatRequest` как `List<ToolSpecification>` (`toolSpecifications(...)`), есть `toolChoice` — https://github.com/langchain4j/langchain4j/blob/1.25.0/langchain4j-core/src/main/java/dev/langchain4j/model/chat/request/ChatRequest.java
R-67 (Q-5): `ToolSpecification` — `name`, `description`, `parameters` (`JsonObjectSchema`), `metadata`, `strict`; есть `toJson()`/`fromJson()` — https://github.com/langchain4j/langchain4j/blob/1.25.0/langchain4j-core/src/main/java/dev/langchain4j/agent/tool/ToolSpecification.java
R-68 (Q-5): `AiMessage` содержит `text`, `thinking`, `toolExecutionRequests`, `attributes`; есть `hasToolExecutionRequests()` — https://github.com/langchain4j/langchain4j/blob/1.25.0/langchain4j-core/src/main/java/dev/langchain4j/data/message/AiMessage.java
R-69 (Q-5): `ToolExecutionRequest` — три строки: `id`, `name`, `arguments` — https://github.com/langchain4j/langchain4j/blob/1.25.0/langchain4j-core/src/main/java/dev/langchain4j/agent/tool/ToolExecutionRequest.java
R-70 (Q-5): `ChatResponseMetadata` содержит только `id`, `modelName`, `tokenUsage`, `finishReason` — https://github.com/langchain4j/langchain4j/blob/1.25.0/langchain4j-core/src/main/java/dev/langchain4j/model/chat/response/ChatResponseMetadata.java
R-71 (Q-5): `TokenUsage` — `inputTokenCount`, `outputTokenCount`, `totalTokenCount` (Integer, `null` если неизвестно) — https://github.com/langchain4j/langchain4j/blob/1.25.0/langchain4j-core/src/main/java/dev/langchain4j/model/output/TokenUsage.java
R-72 (Q-5): `OpenAiTokenUsage` добавляет `inputTokensDetails.cachedTokens`/`cacheWriteTokens` и `outputTokensDetails.reasoningTokens` — https://github.com/langchain4j/langchain4j/blob/1.25.0/langchain4j-open-ai/src/main/java/dev/langchain4j/model/openai/OpenAiTokenUsage.java
R-73 (Q-5): `OpenAiChatResponseMetadata` добавляет `created`, `serviceTier`, `systemFingerprint` и сырой HTTP-ответ `rawHttpResponse` — https://github.com/langchain4j/langchain4j/blob/1.25.0/langchain4j-open-ai/src/main/java/dev/langchain4j/model/openai/OpenAiChatResponseMetadata.java
R-74 (Q-5): документация: LLM не вызывает инструменты сама; при низкоуровневом `ChatModel` инструмент исполняет код пользователя и отправляет `ToolExecutionResultMessage`; автоисполнение — в AI Services — https://docs.langchain4j.dev/tutorials/tools
R-75 (Q-5): `ChatMessageSerializer.messagesToJson` / `ChatMessageDeserializer.messagesFromJson` сериализуют только `ChatMessage` — https://github.com/langchain4j/langchain4j/blob/1.25.0/langchain4j-core/src/main/java/dev/langchain4j/data/message/ChatMessageSerializer.java
R-76 (Q-5): кодек сообщений — Jackson с видимостью всех полей (`FIELD, ANY`), `AiMessage` и `ToolExecutionRequest` десериализуются через их builder, `null`-поля пропускаются; отдельного сериализатора для `ChatResponse`/`ChatResponseMetadata`/`TokenUsage` нет — https://github.com/langchain4j/langchain4j/blob/1.25.0/langchain4j-core/src/main/java/dev/langchain4j/data/message/JacksonChatMessageJsonCodec.java
R-77 (Q-5): `ToolExecutionResultMessage` — `id`, `toolName`, `contents`, `isError`, `attributes`; фабрика `from(ToolExecutionRequest, String)` — https://github.com/langchain4j/langchain4j/blob/1.25.0/langchain4j-core/src/main/java/dev/langchain4j/data/message/ToolExecutionResultMessage.java
R-78 (Q-5): модуль OpenAI превращает `ToolExecutionResultMessage` с `id` в `ToolMessage(tool_call_id, text)`; нетекстовое содержимое — `UnsupportedFeatureException` — https://github.com/langchain4j/langchain4j/blob/1.25.0/langchain4j-open-ai/src/main/java/dev/langchain4j/model/openai/internal/OpenAiUtils.java
R-79 (Q-5): `OpenAiChatModel.builder()` принимает `baseUrl`, `apiKey`, `modelName`, `timeout`, `maxRetries`, `customHeaders`, `customParameters`, `logRequests`/`logResponses`, `returnThinking` (для DeepSeek `reasoning_content`, по умолчанию выключен) — https://github.com/langchain4j/langchain4j/blob/1.25.0/langchain4j-open-ai/src/main/java/dev/langchain4j/model/openai/OpenAiChatModel.java
R-80 (Q-5): LangChain4j 1.25.0 собирается под Java 17 (`java.version` 17, `maven.compiler.release`) — https://github.com/langchain4j/langchain4j/blob/1.25.0/langchain4j-parent/pom.xml

### Q-6. MCP Java SDK как клиент (версия 2.0.0)

R-81 (Q-6): wardrobe-mcp собран с MCP Java SDK 2.0.0 (`mcp`, `mcp-core`, `mcp-json-jackson3`) — docs/core/research-runs/mcp-sdk.log:7-9
R-82 (Q-6): классы `mcp-core` 2.0.0 скомпилированы под Java 17 (major version 61); сервер запускался на JDK 26.0.1 — docs/core/research-runs/mcp-sdk.log:3,5
R-83 (Q-6): синхронный клиент создаётся `McpClient.sync(transport)` — https://repo1.maven.org/maven2/io/modelcontextprotocol/sdk/mcp-core/2.0.0/mcp-core-2.0.0-sources.jar!/io/modelcontextprotocol/client/McpClient.java:126-128
R-84 (Q-6): таймаут запроса и инициализации клиента по умолчанию — 20 с, меняются `requestTimeout`/`initializationTimeout` — https://repo1.maven.org/maven2/io/modelcontextprotocol/sdk/mcp-core/2.0.0/mcp-core-2.0.0-sources.jar!/io/modelcontextprotocol/client/McpClient.java:167-169,219-233
R-85 (Q-6): `StdioClientTransport(ServerParameters, McpJsonMapper)`; `ServerParameters.builder(command).args(...).env(...)` — https://repo1.maven.org/maven2/io/modelcontextprotocol/sdk/mcp-core/2.0.0/mcp-core-2.0.0-sources.jar!/io/modelcontextprotocol/client/transport/StdioClientTransport.java:89
R-86 (Q-6): транспорт запускает сервер через `ProcessBuilder` командой и аргументами, добавляя env из параметров к окружению — https://repo1.maven.org/maven2/io/modelcontextprotocol/sdk/mcp-core/2.0.0/mcp-core-2.0.0-sources.jar!/io/modelcontextprotocol/client/transport/StdioClientTransport.java:123-133
R-87 (Q-6): stderr процесса сервера транспорт читает построчно в отдельный sink — https://repo1.maven.org/maven2/io/modelcontextprotocol/sdk/mcp-core/2.0.0/mcp-core-2.0.0-sources.jar!/io/modelcontextprotocol/client/transport/StdioClientTransport.java:190-199
R-88 (Q-6): `McpSyncClient` — `initialize()`, `listTools()`, `callTool(CallToolRequest)`; синхронные методы блокируют асинхронный клиент — https://repo1.maven.org/maven2/io/modelcontextprotocol/sdk/mcp-core/2.0.0/mcp-core-2.0.0-sources.jar!/io/modelcontextprotocol/client/McpSyncClient.java:190,236-248
R-89 (Q-6): `CallToolResult` — запись `content`, `isError` (Boolean), `structuredContent`, `_meta` — https://repo1.maven.org/maven2/io/modelcontextprotocol/sdk/mcp-core/2.0.0/mcp-core-2.0.0-sources.jar!/io/modelcontextprotocol/spec/McpSchema.java:3204-3208
R-90 (Q-6): запрос клиента ограничен `requestTimeout`; ответ с JSON-RPC `error` превращается в исключение `McpError` — https://repo1.maven.org/maven2/io/modelcontextprotocol/sdk/mcp-core/2.0.0/mcp-core-2.0.0-sources.jar!/io/modelcontextprotocol/spec/McpClientSession.java:267-271
R-91 (Q-6): транспорт поддерживает протоколы 2024-11-05, 2025-03-26, 2025-06-18, 2025-11-25 — https://repo1.maven.org/maven2/io/modelcontextprotocol/sdk/mcp-core/2.0.0/mcp-core-2.0.0-sources.jar!/io/modelcontextprotocol/spec/McpTransport.java:104-105
R-92 (Q-6): прогон: на `initialize` с версией 2025-06-18 wardrobe-mcp ответил той же версией; `tools/list` вернул `wardrobe_search` с JSON-схемой enum и аннотациями — docs/core/research-runs/mcp-errors.log:31-32

### Q-7. Путь запроса в Л6 до базы

R-93 (Q-7): MCP-инструмент вызывает `GET /api/items` с параметрами `excludeType/excludeColor/excludeSeason` через запятую и возвращает JSON API как есть — mcp_hermes/wardrobe-mcp/src/main/java/org/example/wardrobe/mcp/client/WardrobeApiClient.java:28-40
R-94 (Q-7): в wardrobe-api один контроллер `/api/items` с единственным методом `GET` — mcp_hermes/wardrobe-api/src/main/java/org/example/wardrobe/web/ItemController.java:18-39
R-95 (Q-7): ответ — `{items: [{id, description}]}` — mcp_hermes/wardrobe-api/src/main/java/org/example/wardrobe/web/ItemSearchResponse.java:10-19
R-96 (Q-7): use case делегирует в порт `ItemRepository`, у которого один метод `findAll(filter)` — mcp_hermes/wardrobe-api/src/main/java/org/example/wardrobe/domain/ItemRepository.java:5-8
R-97 (Q-7): реализация порта — Spring Data JPA, транзакция `readOnly`, спецификация по фильтру, сортировка по `id` — mcp_hermes/wardrobe-api/src/main/java/org/example/wardrobe/infrastructure/persistence/JpaItemRepository.java:22-29
R-98 (Q-7): `ItemEntity.id` помечен `@Id` без `@GeneratedValue` — mcp_hermes/wardrobe-api/src/main/java/org/example/wardrobe/infrastructure/persistence/ItemEntity.java:22-23
R-99 (Q-7): схема: `item(id BIGINT PRIMARY KEY, description, type, season)` и `item_color(item_id, color)`; `CREATE TABLE` без `IF NOT EXISTS` — mcp_hermes/wardrobe-api/src/main/resources/schema.sql:1-12
R-100 (Q-7): `data.sql` вставляет вещи с явными `id` — mcp_hermes/wardrobe-api/src/main/resources/data.sql:6
R-101 (Q-7): база — `jdbc:h2:mem:wardrobe`, `ddl-auto: none`, `spring.sql.init.mode: always` — mcp_hermes/wardrobe-api/src/main/resources/application.yml:5-13
R-102 (Q-7): H2 подключён зависимостью `com.h2database:h2` со scope `runtime` — mcp_hermes/wardrobe-api/pom.xml:25-27
R-103 (Q-7): в домене нет методов записи, отправки, проверки и статистики: порт содержит только `findAll` — mcp_hermes/wardrobe-api/src/main/java/org/example/wardrobe/domain/ItemRepository.java:7

### Q-8. Telegram `sendMessage`

R-104 (Q-8): параметры `sendMessage`: business_connection_id, chat_id, message_thread_id, direct_messages_topic_id, ephemeral_message_parameters, text, parse_mode, entities, link_preview_options, disable_notification, protect_content, allow_paid_broadcast, message_effect_id, suggested_post_parameters, reply_parameters, reply_markup; ключа идемпотентности среди них нет — https://core.telegram.org/bots/api#sendmessage
R-105 (Q-8): при успехе `sendMessage` возвращает отправленный `Message` (с `message_id`) — https://core.telegram.org/bots/api#sendmessage
R-106 (Q-8): `getUpdates` получает входящие обновления long polling; обновления хранятся не дольше 24 часов — https://core.telegram.org/bots/api#getting-updates
R-107 (Q-8): в прочитанной части списка методов нет метода, возвращающего сообщение по id или список отправленных ботом сообщений (просмотрены getMe … getMyDescription) — https://core.telegram.org/bots/api#available-methods
R-108 (Q-8): лимит: в одном чате — не больше одного сообщения в секунду — https://core.telegram.org/bots/faq

### Q-9. Цены на OpenRouter (на 2026-12-10)

R-109 (Q-9): `deepseek/deepseek-v4.1-flash` существует, принимает `tools`; минимальная цена у провайдеров — $0.0498/M входа, $0.1992/M выхода (Baidu Qianfan) — https://openrouter.ai/deepseek/deepseek-v4.1-flash
R-110 (Q-9): каталог с фильтром `tools`: `deepseek/deepseek-v4.1-flash` — $0.0498/M вход, $0.1992/M выход, контекст 1M — https://openrouter.ai/models?supported_parameters=tools
R-111 (Q-9): там же `deepseek/deepseek-v4-flash` — $0.06986/M вход, $0.1397/M выход, контекст 1M — https://openrouter.ai/models?supported_parameters=tools
R-112 (Q-9): там же `z-ai/glm-5.3-flash` — $0.0356/M вход, $0.0784/M выход, контекст 1M — https://openrouter.ai/models?supported_parameters=tools
R-113 (Q-9): там же `minimax/minimax-m3.1-flash` — $0.075/M вход, $0.30/M выход, контекст 1M — https://openrouter.ai/models?supported_parameters=tools
R-114 (Q-9): там же `anthropic/claude-haiku-5.5` и `openai/gpt-6-luna` — $0.10/M вход, $0.50/M выход — https://openrouter.ai/models?supported_parameters=tools
R-115 (Q-9): для DeepSeek чтение из кэша стоит 0,1× цены входа (≈ $0.005/M для v4.1-flash по цене R-110) — https://openrouter.ai/docs/features/prompt-caching

## Открытые вопросы

1. **Повтор закрытия хода неотличим по коду от закрытия брошенного.** Постановка Л13 говорит «повтор закрытия — 409, считайте успехом», но и повтор, и закрытие `abandoned`-хода дают один код `MEM-STATE-007` (R-25, R-30, R-31); различается только текст статуса в `error`. Как ядро должно их различать — решение design.
2. **Повтор открытия не делает ход брошенным** (R-21, R-28), в отличие от таблицы в постановке («409 и брошенный ход»). Факт противоречит тексту задания, не решениям гриля.
3. **Таймаут вызова инструмента.** wardrobe-mcp не задаёт таймаут HTTP к API (R-7) и ждал 90 с (R-11); на клиенте SDK таймаут по умолчанию 20 с (R-84). Что видит клиент SDK и в каком состоянии остаётся сервер после `McpError` по таймауту — не прогонялось.
4. **Ответ 5xx** приходит с текстом, сформированным фреймворком (R-9), а не кодом сервиса; где именно Spring AI 2.0.1 превращает исключение в `isError` — в исходниках Spring AI не прослежено.
5. **Время recall** измерено на 1 факте и localhost (R-34); на большой базе и с FTS-поиском по многим фактам не мерилось.
6. **LangChain4j: сохранение без потерь (Д3).** По коду кодек сериализует все поля `AiMessage` (R-76), но круговой тест «JSON → AiMessage → JSON» не запускался; `ChatResponseMetadata`/`TokenUsage` сериализатора не имеют (R-76) — их сохранение нужно делать отдельно. Ссылки на исходники LangChain4j даны без номеров строк (читались через веб без нумерации).
7. **LangChain4j + OpenRouter:** нужны ли OpenRouter дополнительные заголовки и проходят ли его поля `usage.cost`, `cached_tokens` в `OpenAiTokenUsage` — не проверено.
8. **H2 в файле (решение 18):** `schema.sql` создаёт таблицы без `IF NOT EXISTS`, а `sql.init.mode: always` (R-99, R-101). Поведение Spring Boot при повторном запуске на непустой файловой базе (ошибка или продолжение) по документации Spring Boot не проверялось.
9. **Telegram:** около 130 тыс. символов списка методов не прочитаны (R-107); отсутствие метода «сообщение по id» подтверждено только для прочитанной части.
10. **Q-9:** JSON `https://openrouter.ai/api/v1/models` 2026-12-10 вернул 10 моделей без цен и без DeepSeek — не совпадает с каталогом; цены взяты из HTML-каталога и страницы модели. Цену `input_cache_read` для каждой модели получить не удалось; Qwen/Mistral в первых 30 моделях каталога не попались.
11. **Q-3:** явного требования «каждому `tool_call` — свой `tool`-ответ» в документации OpenRouter не найдено: есть только пример и обязательность `tool_call_id` (R-40, R-42). Что вернёт API при неполной паре — не проверялось.

## Затраты фазы

- Минуты: ~13 по записи сессии (2026-12-10 23:53 — 2026-12-11 00:06), включая прогоны сервисов и ожидание зависшего API.
- Токены (по записи сессии): основная сессия — ответы модели ~40 тыс., новый контекст ~150 тыс., чтение из кэша ~4,8 млн; 4 субагента чтения документации — ответы ~58 тыс., новый контекст ~670 тыс., чтение из кэша ~1,3 млн.
