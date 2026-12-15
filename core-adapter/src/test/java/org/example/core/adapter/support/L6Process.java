package org.example.core.adapter.support;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import tools.jackson.databind.json.JsonMapper;

/**
 * Настоящий Л6 в тестах (раздел 12 design): собранные jar из {@code ${L6_HOME:-../mcp_hermes}} (путь — от корня
 * ядра), {@code wardrobe-api} на свободном порту с временной базой и заглушкой отправки. Нет jar — тест падает.
 */
public final class L6Process implements AutoCloseable {

    private static final Duration START = Duration.ofSeconds(90);

    private final Process api;
    private final int port;

    private L6Process(Process api, int port) {
        this.api = api;
        this.port = port;
    }

    /** {@code dir} — пустая папка теста для базы и лога; {@code env} — настройки API сверх обязательных. */
    public static L6Process startApi(Path dir, Map<String, String> env) throws Exception {
        Path jar = jar(home(), "wardrobe-api", "wardrobe-api-*.jar");
        int port = freePort();
        Path log = dir.resolve("wardrobe-api.log");
        ProcessBuilder builder = new ProcessBuilder(java(), "-jar", jar.toString(), "--server.port=" + port,
                "--wardrobe.sender=stub").directory(dir.toFile()).redirectErrorStream(true)
                .redirectOutput(log.toFile());
        builder.environment().put("WARDROBE_DB_PATH", dir.resolve("wardrobe").toString());
        builder.environment().putAll(env);
        L6Process l6 = new L6Process(builder.start(), port);
        try {
            l6.awaitReady(log);
        } catch (Exception | Error e) {
            l6.close();
            throw e;
        }
        return l6;
    }

    public static List<String> mcpCommand() {
        return List.of(java(), "-jar", jar(home(), "wardrobe-mcp", "wardrobe-mcp.jar").toString());
    }

    public Map<String, String> mcpEnv() {
        return new HashMap<>(Map.of("API_URL", url()));
    }

    public String url() {
        return "http://localhost:" + port;
    }

    /** Тело {@code GET /api/stats}. */
    public String stats() throws IOException, InterruptedException {
        return get("/api/stats").body();
    }

    /** Один счётчик {@code /api/stats}. */
    public long stat(String name) throws IOException, InterruptedException {
        return JsonMapper.builder().build().readTree(stats()).required(name).longValue();
    }

    @Override
    public void close() {
        api.destroyForcibly();
        try {
            api.waitFor(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    public static String java() {
        return Path.of(System.getProperty("java.home"), "bin", "java").toString();
    }

    static Path jar(Path home, String module, String glob) {
        List<Path> found = new ArrayList<>();
        Path target = home.resolve(module).resolve("target");
        if (Files.isDirectory(target)) {
            try (DirectoryStream<Path> jars = Files.newDirectoryStream(target, glob)) {
                jars.forEach(found::add);
            } catch (IOException e) {
                throw new AssertionError("cannot read " + target, e);
            }
        }
        if (found.size() != 1) {
            throw new AssertionError("нужен один " + target + "/" + glob + ", найдено " + found
                    + ": соберите Л6: `mvn package` в mcp_hermes (папка — L6_HOME)");
        }
        return found.getFirst();
    }

    /** Тесты идут из папки модуля (Maven) или из корня (IDE): корень ядра — папка, где лежит {@code core-adapter}. */
    static Path root() {
        Path root = Path.of("").toAbsolutePath();
        while (root != null && !Files.isDirectory(root.resolve("core-adapter"))) {
            root = root.getParent();
        }
        if (root == null) {
            throw new AssertionError("корень ядра не найден от " + Path.of("").toAbsolutePath());
        }
        return root;
    }

    private static Path home() {
        String home = System.getenv("L6_HOME");
        return root().resolve(home == null || home.isBlank() ? "../mcp_hermes" : home).normalize();
    }

    private static int freePort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            return socket.getLocalPort();
        }
    }

    private HttpResponse<String> get(String path) throws IOException, InterruptedException {
        try (HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build()) {
            return http.send(HttpRequest.newBuilder(URI.create(url() + path)).timeout(Duration.ofSeconds(5)).build(),
                    HttpResponse.BodyHandlers.ofString());
        }
    }

    private void awaitReady(Path log) throws Exception {
        long deadline = System.nanoTime() + START.toNanos();
        while (System.nanoTime() < deadline && api.isAlive()) {
            try {
                if (get("/api/stats").statusCode() == 200) {
                    return;
                }
            } catch (IOException notYet) {
                // порт ещё не слушается
            }
            Thread.sleep(200);
        }
        throw new AssertionError("wardrobe-api не поднялся, лог:\n" + Files.readString(log));
    }
}
