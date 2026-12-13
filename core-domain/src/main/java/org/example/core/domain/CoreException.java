package org.example.core.domain;

/** Ошибка ядра с кодом из раздела 14 design: {@code CORE-CLI-005}. Печатается как {@code <код>: <сообщение>}. */
public class CoreException extends RuntimeException {

    private final String code;

    public CoreException(String code, String message) {
        super(message);
        this.code = code;
    }

    public String code() {
        return code;
    }
}
