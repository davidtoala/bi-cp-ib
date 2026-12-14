package ec.com.bancointernacional.transferexecutor.domain;

import java.util.Objects;
import java.util.UUID;

public record Attempt(UUID paymentId, UUID attemptId) {
    public Attempt {
        Objects.requireNonNull(paymentId);
        Objects.requireNonNull(attemptId);
    }
}
