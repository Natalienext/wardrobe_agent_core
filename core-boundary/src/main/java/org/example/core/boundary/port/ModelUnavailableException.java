package org.example.core.boundary.port;

import org.example.core.domain.CoreException;

/** Модель недоступна после ретраев адаптера: {@code CORE-MDL-001}. */
public class ModelUnavailableException extends CoreException {

    public ModelUnavailableException(String reason) {
        super("CORE-MDL-001", "model unavailable: " + reason);
    }
}
