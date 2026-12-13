package org.example.core.adapter.journal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import org.example.core.domain.CoreException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class JournalLockTest {

    @TempDir
    Path dir;

    /** Дочерний JVM: берёт блокировку, пишет «locked» и ждёт, пока его не убьют. */
    public static final class Holder {
        public static void main(String[] args) throws InterruptedException {
            JournalLock.acquire(Path.of(args[0]));
            System.out.println("locked");
            System.out.flush();
            Thread.sleep(60_000);
        }
    }

    private static void assertCli007(Path journal) {
        assertThatThrownBy(() -> JournalLock.acquire(journal)).isInstanceOfSatisfying(CoreException.class, e -> {
            assertThat(e.code()).isEqualTo("CORE-CLI-007");
            assertThat(e.getMessage()).isEqualTo("another core instance holds " + journal + ".lock");
        });
    }

    @Test
    void secondCoreInstanceIsRejected() throws Exception {
        Path journal = dir.resolve("journal.db");
        Process other = new ProcessBuilder(ChildJvm.java(), "-cp", System.getProperty("java.class.path"),
                Holder.class.getName(), journal.toString()).redirectErrorStream(true).start();
        try {
            BufferedReader out = new BufferedReader(new InputStreamReader(other.getInputStream(),
                    StandardCharsets.UTF_8));
            assertThat(out.readLine()).isEqualTo("locked");

            assertCli007(journal);
        } finally {
            other.destroyForcibly().waitFor(10, TimeUnit.SECONDS);
        }

        JournalLock.acquire(journal).close();
    }

    @Test
    void secondLockInSameProcessIsRejectedUntilReleased() {
        Path journal = dir.resolve("journal.db");
        try (JournalLock lock = JournalLock.acquire(journal)) {
            assertCli007(journal);
        }

        JournalLock.acquire(journal).close();
    }
}
