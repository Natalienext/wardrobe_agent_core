package org.example.core.boundary.port;

public interface UserPort {

    /** stdin — терминал. */
    boolean interactive();

    void show(String text);

    /** {@code ""} — Enter. */
    String ask(String prompt);
}
