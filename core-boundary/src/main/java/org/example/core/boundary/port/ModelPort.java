package org.example.core.boundary.port;

import org.example.core.domain.ModelReply;

public interface ModelPort {

    /** {@link ModelUnavailableException} — {@code CORE-MDL-001}; ответ без usage — {@code CORE-MDL-002}. */
    ModelReply complete(ModelRequest request);
}
