package org.example.core.domain.window;

/** Оценка токенов без токенизатора модели: {@code ceil(chars / 3)} (решение 15). */
public final class TokenEstimate {

    private TokenEstimate() {
    }

    public static int of(String text) {
        return text == null ? 0 : (text.length() + 2) / 3;
    }
}
