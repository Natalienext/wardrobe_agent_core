package org.example.core.boundary.ext;

/** Наблюдатель за циклом; его исключение цикл глотает. */
public interface CoreObserver {

    void on(CoreEvent event);
}
