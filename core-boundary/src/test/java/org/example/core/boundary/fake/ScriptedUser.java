package org.example.core.boundary.fake;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;

import org.example.core.boundary.port.UserPort;

/** Пользователь по сценарию: отвечает строками по очереди, запоминает вопросы и показанное. */
public class ScriptedUser implements UserPort {

    public final List<String> asked = new ArrayList<>();
    public final List<String> shown = new ArrayList<>();
    private final Deque<String> answers = new ArrayDeque<>();
    private final boolean interactive;

    public ScriptedUser(boolean interactive, String... answers) {
        this.interactive = interactive;
        this.answers.addAll(Arrays.asList(answers));
    }

    public ScriptedUser(String... answers) {
        this(true, answers);
    }

    @Override
    public boolean interactive() {
        return interactive;
    }

    @Override
    public void show(String text) {
        shown.add(text);
    }

    @Override
    public String ask(String prompt) {
        asked.add(prompt);
        if (answers.isEmpty()) {
            throw new AssertionError("ScriptedUser: no answer for \"" + prompt + "\"");
        }
        return answers.poll();
    }
}
