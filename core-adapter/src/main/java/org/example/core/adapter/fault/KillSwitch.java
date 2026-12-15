package org.example.core.adapter.fault;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Одно падение процесса в заданной точке для заданного инструмента (раздел 8 design): маркера нет — создать и
 * {@code halt(137)}, как {@code kill -9}; после рестарта маркер есть, и падения нет.
 */
public record KillSwitch(Point point, String tool, Path marker) {

    /** {@code AFTER_BEGIN}, {@code AFTER_END} — после коммита записи; {@code AFTER_EFFECT} — до {@code call_end}. */
    public enum Point { AFTER_BEGIN, AFTER_EFFECT, AFTER_END }

    void reached(Point current, String currentTool) {
        if (current != point || !tool.equals(currentTool)) {
            return;
        }
        try {
            Files.createFile(marker);
        } catch (FileAlreadyExistsException e) {
            return;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        Runtime.getRuntime().halt(137);
    }
}
