package org.example.core.boundary.ext;

/** Hook до {@code call_begin} для инструментов с {@code confirm=true} (решение 4). */
public interface BeforeCallHook {

    HookDecision before(PendingCall call);
}
