package org.example.core.domain;

import java.util.regex.Pattern;

/** Идентификатор задачи: {@code ^[A-Za-z0-9._-]{1,64}$}, иначе {@code CORE-CLI-005}. */
public record TaskId(String value) {

    private static final Pattern FORMAT = Pattern.compile("^[A-Za-z0-9._-]{1,64}$");

    public TaskId {
        if (value == null || !FORMAT.matcher(value).matches()) {
            throw new CoreException("CORE-CLI-005", "task id must match [A-Za-z0-9._-]{1,64}");
        }
    }

    @Override
    public String toString() {
        return value;
    }
}
