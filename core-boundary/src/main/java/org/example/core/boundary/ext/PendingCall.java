package org.example.core.boundary.ext;

import org.example.core.domain.TaskId;

/** Вызов, ждущий подтверждения: {@code shown} — точные данные вызова, как их видит пользователь. */
public record PendingCall(TaskId taskId, String toolCallId, String tool, String shown) {
}
