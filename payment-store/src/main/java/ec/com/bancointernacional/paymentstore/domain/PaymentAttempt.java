package ec.com.bancointernacional.paymentstore.domain;

import java.time.OffsetDateTime;
import java.util.UUID;

public record PaymentAttempt(
        UUID attemptId, int attemptNumber, String correlationId,
        OffsetDateTime reservedAt, OffsetDateTime possibleSendAt, OffsetDateTime completedAt,
        AttemptResult result
) {
    public static PaymentAttempt reserve(UUID attemptId, int attemptNumber, String correlationId, OffsetDateTime now) {
        return new PaymentAttempt(attemptId, attemptNumber, correlationId, now, null, null, null);
    }

    public boolean isOpen() {
        return completedAt == null;
    }

    public PaymentAttempt mark(OffsetDateTime now) {
        return new PaymentAttempt(attemptId, attemptNumber, correlationId, reservedAt,
                atLeast(now, reservedAt), null, null);
    }

    public PaymentAttempt complete(AttemptResult result, OffsetDateTime now) {
        return new PaymentAttempt(attemptId, attemptNumber, correlationId, reservedAt, possibleSendAt,
                atLeast(now, possibleSendAt), result);
    }

    private static OffsetDateTime atLeast(OffsetDateTime now, OffsetDateTime previous) {
        return now.isBefore(previous) ? previous : now;
    }
}
