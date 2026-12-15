package org.example.core.adapter.support;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import com.sun.net.httpserver.HttpServer;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Л8 в тестах процесса: принимает ходы и отдаёт один факт; ответы — как у настоящей. */
public final class FakeMemoryServer implements AutoCloseable {

    public record Received(String path, JsonNode body) {
    }

    public final List<Received> received = new CopyOnWriteArrayList<>();
    private final HttpServer server;

    public FakeMemoryServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        answer("/turns", 201, "{\"turn_id\":\"t-001\",\"status\":\"open\"}");
        answer("/turns/close", 202, "{\"turn_id\":\"t-001\",\"status\":\"closed\"}");
        answer("/recall", 200, "{\"context\":\"- любит бежевый\",\"ids\":[\"f-1\"]}");
        server.start();
    }

    private void answer(String path, int status, String body) {
        server.createContext(path, exchange -> {
            received.add(new Received(exchange.getRequestURI().getPath(),
                    JsonMapper.builder().build().readTree(exchange.getRequestBody().readAllBytes())));
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
    }

    public List<JsonNode> bodies(String path) {
        return received.stream().filter(request -> request.path().equals(path)).map(Received::body).toList();
    }

    public String url() {
        return "http://localhost:" + server.getAddress().getPort();
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
