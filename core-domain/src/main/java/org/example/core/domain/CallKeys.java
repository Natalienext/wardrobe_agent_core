package org.example.core.domain;

/** Единственный источник {@code idempotency_key} и {@code message_id}: {@code "<task_id>:<call_no>"}. */
public final class CallKeys {

    private CallKeys() {
    }

    public static String derive(TaskId taskId, int callNo) {
        if (callNo < 1) {
            throw new IllegalArgumentException("call_no must be >= 1: " + callNo);
        }
        return taskId.value() + ":" + callNo;
    }
}
