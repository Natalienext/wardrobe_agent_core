package org.example.core.adapter.journal;

import java.nio.file.Path;

/** Путь к {@code java} текущего JVM для дочерних процессов тестов. */
final class ChildJvm {

    private ChildJvm() {
    }

    static String java() {
        return Path.of(System.getProperty("java.home"), "bin", "java").toString();
    }
}
