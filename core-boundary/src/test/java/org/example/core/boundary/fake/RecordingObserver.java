package org.example.core.boundary.fake;

import java.util.ArrayList;
import java.util.List;

import org.example.core.boundary.ext.CoreEvent;
import org.example.core.boundary.ext.CoreObserver;

/** Observer, который запоминает события; {@code failing} — бросает на каждом событии. */
public class RecordingObserver implements CoreObserver {

    public final List<CoreEvent> events = new ArrayList<>();
    private final boolean failing;

    public RecordingObserver(boolean failing) {
        this.failing = failing;
    }

    public RecordingObserver() {
        this(false);
    }

    @Override
    public void on(CoreEvent event) {
        events.add(event);
        if (failing) {
            throw new IllegalStateException("observer failed");
        }
    }
}
