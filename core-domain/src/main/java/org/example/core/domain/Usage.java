package org.example.core.domain;

/** Токены одного ответа модели; все значения ≥ 0. */
public record Usage(int input, int output, int total) {

    public Usage {
        if (input < 0 || output < 0 || total < 0) {
            throw new IllegalArgumentException("usage must be >= 0: " + input + "/" + output + "/" + total);
        }
    }
}
