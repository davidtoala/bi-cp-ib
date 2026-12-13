package ec.com.bancointernacional.paymentstore.domain;

import java.time.OffsetDateTime;
import java.util.UUID;

public record PaymentOrder(
        UUID paymentId, PaymentStatus status, long version,
        OffsetDateTime createdAt, OffsetDateTime updatedAt, OffsetDateTime retryAt,
        TransferData transfer
) {
    public static PaymentOrder approve(UUID paymentId, TransferData transfer, OffsetDateTime now) {
        return new PaymentOrder(paymentId, PaymentStatus.APPROVED, 1, now, now, null, transfer);
    }
}
