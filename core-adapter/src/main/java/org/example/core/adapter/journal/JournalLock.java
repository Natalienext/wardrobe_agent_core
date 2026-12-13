package org.example.core.adapter.journal;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

import org.example.core.domain.CoreException;

/**
 * Одна копия ядра на журнал (решение 30): {@code FileChannel.tryLock()} на {@code <journal>.lock}; занято →
 * {@code CORE-CLI-007}. После {@code kill -9} блокировку снимает ОС.
 */
public final class JournalLock implements AutoCloseable {

    private final FileChannel channel;
    private final FileLock lock;

    private JournalLock(FileChannel channel, FileLock lock) {
        this.channel = channel;
        this.lock = lock;
    }

    public static JournalLock acquire(Path journal) {
        Path path = lockPath(journal);
        try {
            FileChannel channel = FileChannel.open(path, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
            FileLock lock;
            try {
                lock = channel.tryLock();
            } catch (OverlappingFileLockException e) {
                lock = null;
            }
            if (lock == null) {
                channel.close();
                throw new CoreException("CORE-CLI-007", "another core instance holds " + path);
            }
            return new JournalLock(channel, lock);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static Path lockPath(Path journal) {
        return journal.resolveSibling(journal.getFileName() + ".lock");
    }

    @Override
    public void close() {
        try {
            lock.release();
            channel.close();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
