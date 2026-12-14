package org.example.core.adapter.memory;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import com.sun.net.httpserver.HttpServer;
import org.example.core.domain.memory.Recall;
import org.example.core.domain.memory.TurnClose;
import org.example.core.domain.memory.TurnOpen;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Ответы — как у настоящей Л8 (docs/core/research-runs/memory-turns.log). */
class HttpMemoryAdapterTest {

    private static final String ID = "9f:t-42";

    private record Received(String path, JsonNode body) {
    }

    private final List<Received> received = Collections.synchronizedList(new ArrayList<>());
    private final CountDownLatch release = new CountDownLatch(1);
    private final ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();
    private HttpServer server;
    private HttpMemoryAdapter memory;
    private int status = 200;
    private String body = "{}";
    private boolean stallBeforeHeaders;
    private boolean stallBody;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(threads);
        server.createContext("/", exchange -> {
            received.add(new Received(exchange.getRequestMethod() + " " + exchange.getRequestURI(),
                    JsonMapper.builder().build().readTree(exchange.getRequestBody().readAllBytes())));
            if (stallBeforeHeaders) {
                await();
            }
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length);
            if (stallBody) {
                exchange.getResponseBody().write(bytes, 0, 1);
                exchange.getResponseBody().flush();
                await();
            }
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        memory = adapter(Duration.ofSeconds(5));
    }

    @AfterEach
    void stop() {
        release.countDown();
        memory.close();
        server.stop(0);
        threads.shutdownNow();
    }

    private void await() {
        try {
            release.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private HttpMemoryAdapter adapter(Duration timeout) {
        return new HttpMemoryAdapter("http://localhost:" + server.getAddress().getPort() + "/", "u1", timeout);
    }

    private void answers(int status, String body) {
        this.status = status;
        this.body = body;
    }

    @Test
    void openTurnSendsTaskAndReturnsTurnId() {
        answers(201, "{\"turn_id\":\"t-001\",\"status\":\"open\",\"abandoned\":[]}");

        assertThat(memory.openTurn(ID, "добавь «тренч»\nбежевый")).isEqualTo(new TurnOpen.Opened("t-001"));

        assertThat(received).singleElement().satisfies(request -> {
            assertThat(request.path()).isEqualTo("POST /turns");
            assertThat(request.body().path("user_id").stringValue()).isEqualTo("u1");
            assertThat(request.body().path("external_id").stringValue()).isEqualTo(ID);
            assertThat(request.body().path("session_id").stringValue()).isNotBlank();
            assertThat(request.body().path("user_text").stringValue()).isEqualTo("добавь «тренч»\nбежевый");
        });
    }

    @Test
    void repeatedOpenIsAlreadyExists() {
        answers(409, "{\"code\":\"MEM-STATE-008\",\"error\":\"turn 9f:t-42 already exists\"}");

        assertThat(memory.openTurn(ID, "текст")).isEqualTo(new TurnOpen.AlreadyExists());
    }

    @Test
    void closeTurnSendsAssistantText() {
        answers(202, "{\"turn_id\":\"t-001\",\"status\":\"pending\"}");

        assertThat(memory.closeTurn(ID, "итог")).isEqualTo(new TurnClose.Closed());

        assertThat(received).singleElement().satisfies(request -> {
            assertThat(request.path()).isEqualTo("POST /turns/close");
            assertThat(request.body().path("user_id").stringValue()).isEqualTo("u1");
            assertThat(request.body().path("external_id").stringValue()).isEqualTo(ID);
            assertThat(request.body().path("assistant_text").stringValue()).isEqualTo("итог");
        });
    }

    @Test
    void closeOfNotOpenTurnCarriesStatusFromText() {
        answers(409, "{\"code\":\"MEM-STATE-007\",\"error\":\"turn t-002 is pending\"}");
        assertThat(memory.closeTurn(ID, "итог")).isEqualTo(new TurnClose.NotOpen("pending"));

        answers(409, "{\"code\":\"MEM-STATE-007\",\"error\":\"turn t-001 is abandoned\"}");
        assertThat(memory.closeTurn(ID, "итог")).isEqualTo(new TurnClose.NotOpen("abandoned"));

        answers(409, "{\"code\":\"MEM-STATE-007\",\"error\":\"иначе\"}");
        assertThat(memory.closeTurn(ID, "итог")).isEqualTo(new TurnClose.NotOpen("unknown"));
    }

    @Test
    void closeOfForeignOrUnknownTurnIsFinal() {
        answers(409, "{\"code\":\"MEM-STATE-002\",\"error\":\"turn t-001 belongs to another user\"}");
        assertThat(memory.closeTurn(ID, "итог")).isEqualTo(new TurnClose.Foreign());

        answers(404, "{\"code\":\"MEM-NF-002\",\"error\":\"turn 9f:t-42 not found\"}");
        assertThat(memory.closeTurn(ID, "итог")).isEqualTo(new TurnClose.NotFound());
    }

    @Test
    void recallReturnsContextAndCount() {
        answers(200, "{\"context\":\"Память\\nf-001 | не носит юбки\",\"ids\":[\"f-001\"]}");
        assertThat(memory.recall("собери образ")).isEqualTo(new Recall.Ok("Память\nf-001 | не носит юбки", 1));
        assertThat(received).singleElement().satisfies(request -> {
            assertThat(request.path()).isEqualTo("POST /recall");
            assertThat(request.body().path("user_id").stringValue()).isEqualTo("u1");
            assertThat(request.body().path("q").stringValue()).isEqualTo("собери образ");
        });

        answers(200, "{\"context\":\"\",\"ids\":[]}");
        assertThat(memory.recall("собери образ")).isEqualTo(new Recall.Ok("", 0));
    }

    @Test
    void unexpectedAnswerIsMem002() {
        answers(500, "{\"code\":\"MEM-INT-001\",\"error\":\"internal error\"}");
        assertThat(memory.openTurn(ID, "текст")).isEqualTo(
                new TurnOpen.Failed("CORE-MEM-002", "memory open_turn: unexpected 500 MEM-INT-001"));
        assertThat(memory.closeTurn(ID, "итог")).isEqualTo(
                new TurnClose.Failed("CORE-MEM-002", "memory close_turn: unexpected 500 MEM-INT-001"));
        assertThat(memory.recall("q")).isEqualTo(
                new Recall.Failed("CORE-MEM-002", "memory recall: unexpected 500 MEM-INT-001"));

        answers(502, "<html>");
        assertThat(memory.recall("q")).isEqualTo(
                new Recall.Failed("CORE-MEM-002", "memory recall: unexpected 502 body is not JSON"));
    }

    @Test
    void timeoutIsMem001EvenWhenOnlyBodyStalls() {
        answers(200, "{\"context\":\"\",\"ids\":[]}");
        try (HttpMemoryAdapter impatient = adapter(Duration.ofMillis(300))) {
            stallBeforeHeaders = true;
            assertTimeout(impatient);
            stallBeforeHeaders = false;
            stallBody = true;
            assertTimeout(impatient);
        }
    }

    private static void assertTimeout(HttpMemoryAdapter memory) {
        long started = System.nanoTime();
        assertThat(memory.recall("q")).isEqualTo(new Recall.Failed("CORE-MEM-001", "memory recall failed: timeout"));
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(3));
    }

    @Test
    void stoppedMemoryIsMem001() {
        server.stop(0);

        assertThat(memory.openTurn(ID, "текст")).isInstanceOfSatisfying(TurnOpen.Failed.class, failed -> {
            assertThat(failed.code()).isEqualTo("CORE-MEM-001");
            assertThat(failed.reason()).startsWith("memory open_turn failed: ");
        });
        assertThat(memory.closeTurn(ID, "итог")).isInstanceOfSatisfying(TurnClose.Failed.class,
                failed -> assertThat(failed.code()).isEqualTo("CORE-MEM-001"));
    }
}
