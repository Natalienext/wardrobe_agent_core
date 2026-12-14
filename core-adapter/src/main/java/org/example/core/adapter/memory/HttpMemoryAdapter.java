package org.example.core.adapter.memory;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.example.core.boundary.port.MemoryPort;
import org.example.core.domain.memory.Recall;
import org.example.core.domain.memory.TurnClose;
import org.example.core.domain.memory.TurnOpen;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Память Л8 по HTTP: {@code POST /turns}, {@code /turns/close}, {@code /recall}. Исключений наружу нет: сеть и таймаут
 * — {@code CORE-MEM-001}, неожиданный ответ — {@code CORE-MEM-002} (AC-13). Таймаут — на весь запрос с телом ответа.
 */
public final class HttpMemoryAdapter implements MemoryPort, AutoCloseable {

    /** Статус закрытого хода есть только в тексте: {@code turn t-001 is abandoned} (R-31). */
    private static final Pattern TURN_STATUS = Pattern.compile("^turn \\S+ is (\\w+)$");

    private record Reply(int status, JsonNode body) {

        String code() {
            return body.path("code").asString("");
        }

        boolean is(int expectedStatus, String expectedCode) {
            return status == expectedStatus && expectedCode.equals(code());
        }
    }

    /** Ответа нет или он не JSON: код и сообщение раздела 14. */
    private static final class MemoryFailure extends Exception {

        private final String code;

        MemoryFailure(String code, String message) {
            super(message);
            this.code = code;
        }
    }

    private final JsonMapper json = JsonMapper.builder().build();
    private final HttpClient http;
    private final String baseUrl;
    private final String userId;
    private final Duration timeout;

    public HttpMemoryAdapter(String baseUrl, String userId, Duration timeout) {
        this.baseUrl = baseUrl.replaceAll("/+$", "");
        this.userId = userId;
        this.timeout = timeout;
        this.http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(timeout).build();
    }

    @Override
    public TurnOpen openTurn(String externalId, String userText) {
        try {
            Reply reply = post("open_turn", "/turns", Map.of("user_id", userId, "session_id", externalId,
                    "external_id", externalId, "user_text", userText));
            if (reply.status() == 201) {
                return new TurnOpen.Opened(reply.body().path("turn_id").asString(null));
            }
            if (reply.is(409, "MEM-STATE-008")) {
                return new TurnOpen.AlreadyExists();
            }
            throw unexpected("open_turn", reply);
        } catch (MemoryFailure e) {
            return new TurnOpen.Failed(e.code, e.getMessage());
        }
    }

    @Override
    public TurnClose closeTurn(String externalId, String assistantText) {
        try {
            Reply reply = post("close_turn", "/turns/close", Map.of("user_id", userId, "external_id", externalId,
                    "assistant_text", assistantText));
            if (reply.status() == 202) {
                return new TurnClose.Closed();
            }
            if (reply.is(409, "MEM-STATE-007")) {
                Matcher status = TURN_STATUS.matcher(reply.body().path("error").asString(""));
                return new TurnClose.NotOpen(status.matches() ? status.group(1) : "unknown");
            }
            if (reply.is(409, "MEM-STATE-002")) {
                return new TurnClose.Foreign();
            }
            if (reply.is(404, "MEM-NF-002")) {
                return new TurnClose.NotFound();
            }
            throw unexpected("close_turn", reply);
        } catch (MemoryFailure e) {
            return new TurnClose.Failed(e.code, e.getMessage());
        }
    }

    @Override
    public Recall recall(String query) {
        try {
            Reply reply = post("recall", "/recall", Map.of("user_id", userId, "q", query));
            if (reply.status() != 200 || !reply.body().path("context").isString()) {
                throw unexpected("recall", reply);
            }
            return new Recall.Ok(reply.body().path("context").stringValue(), reply.body().path("ids").size());
        } catch (MemoryFailure e) {
            return new Recall.Failed(e.code, e.getMessage());
        }
    }

    @Override
    public void close() {
        http.shutdownNow();
    }

    private Reply post(String op, String path, Map<String, String> body) throws MemoryFailure {
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(body))).build();
        HttpResponse<String> response = send(op, request);
        try {
            return new Reply(response.statusCode(), json.readTree(response.body()));
        } catch (JacksonException e) {
            throw new MemoryFailure("CORE-MEM-002",
                    "memory " + op + ": unexpected " + response.statusCode() + " body is not JSON");
        }
    }

    private HttpResponse<String> send(String op, HttpRequest request) throws MemoryFailure {
        CompletableFuture<HttpResponse<String>> pending = http.sendAsync(request,
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        try {
            return pending.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            throw unavailable(op, "timeout");
        } catch (ExecutionException e) {
            throw unavailable(op, e.getCause().toString());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw unavailable(op, "interrupted");
        } finally {
            pending.cancel(true);
        }
    }

    private static MemoryFailure unavailable(String op, String reason) {
        return new MemoryFailure("CORE-MEM-001", "memory " + op + " failed: " + reason);
    }

    private static MemoryFailure unexpected(String op, Reply reply) {
        return new MemoryFailure("CORE-MEM-002",
                ("memory " + op + ": unexpected " + reply.status() + " " + reply.code()).stripTrailing());
    }
}
