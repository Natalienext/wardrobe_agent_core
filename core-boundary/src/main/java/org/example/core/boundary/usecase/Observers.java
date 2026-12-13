package org.example.core.boundary.usecase;

import org.example.core.boundary.ext.CoreEvent;
import org.example.core.boundary.ext.CoreObserver;

/** Вызов observer без риска для цикла: исключение наблюдателя глотается. */
final class Observers {

    private Observers() {
    }

    static void notify(CoreObserver observer, CoreEvent event) {
        try {
            observer.on(event);
        } catch (RuntimeException ignored) {
            // observer не управляет задачей: его отказ не меняет ход цикла
        }
    }
}
