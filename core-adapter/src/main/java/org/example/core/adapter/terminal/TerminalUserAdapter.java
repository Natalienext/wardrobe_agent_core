package org.example.core.adapter.terminal;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;

import org.example.core.boundary.port.UserPort;
import org.example.core.domain.CoreException;

/** Разговор в терминале: вопросы и сообщения — в stdout, ответы — строками из stdin, UTF-8. */
public final class TerminalUserAdapter implements UserPort {

    private final BufferedReader in;
    private final PrintStream out;
    private final boolean interactive;

    public TerminalUserAdapter(InputStream in, PrintStream out, boolean interactive) {
        this.in = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        this.out = out;
        this.interactive = interactive;
    }

    /**
     * stdin процесса — терминал. {@code System.console()} не подходит: он требует ещё и stdout-терминал, а в JDK 22–24
     * не пуст и без терминала. Нет утилиты {@code test} (Windows) — по {@code System.console()}.
     */
    public static boolean stdinIsTerminal() {
        try {
            return new ProcessBuilder("test", "-t", "0").redirectInput(ProcessBuilder.Redirect.INHERIT).start()
                    .waitFor() == 0;
        } catch (IOException e) {
            return System.console() != null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    @Override
    public boolean interactive() {
        return interactive;
    }

    @Override
    public void show(String text) {
        out.println(text);
    }

    /** Ввод закончился — не Enter: вопрос повторялся бы без конца, поэтому {@code CORE-CLI-008}. */
    @Override
    public String ask(String prompt) {
        out.println(prompt);
        out.print("> ");
        out.flush();
        try {
            String line = in.readLine();
            if (line == null) {
                out.println();
                throw new CoreException("CORE-CLI-008", "input closed, question is not answered");
            }
            return line;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
