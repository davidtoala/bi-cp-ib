package ec.com.bancointernacional.paymentstore.domain;

import java.time.OffsetDateTime;

public enum PaymentStatus {
    APPROVED, PROCESSING, DEFERRED, EXECUTED, FAILED, PENDING_RECONCILIATION;

    public boolean reservableAt(OffsetDateTime retryAt, OffsetDateTime now) {
        return this == APPROVED || (this == DEFERRED && !retryAt.isAfter(now));
    }
}
