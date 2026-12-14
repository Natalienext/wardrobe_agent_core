package org.example.core.domain.memory;

/** Ответ памяти на recall: готовый текст фактов или отказ; без памяти задача продолжается (AC-13). */
public sealed interface Recall {

    record Ok(String text, int count) implements Recall {
    }

    record Failed(String code, String reason) implements Recall {
    }
}
