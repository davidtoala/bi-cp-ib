package ec.com.bancointernacional.paymentstore.domain;

import java.time.OffsetDateTime;
import java.util.UUID;

public record PaymentStatusChanged(
        UUID eventId, UUID paymentId, long paymentVersion, PaymentStatus status,
        String reasonCode, OffsetDateTime retryAt, String correlationId, OffsetDateTime occurredAt
) {
}
