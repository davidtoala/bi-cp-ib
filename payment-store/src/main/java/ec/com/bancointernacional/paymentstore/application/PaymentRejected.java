package ec.com.bancointernacional.paymentstore.application;

import java.time.OffsetDateTime;

public final class PaymentRejected extends RuntimeException {
    public enum Reason {
        PAYMENT_NOT_FOUND,
        PAYMENT_ATTEMPT_NOT_FOUND,
        PAYMENT_DATA_CONFLICT,
        PAYMENT_NOT_RESERVABLE,
        PAYMENT_RETRY_NOT_DUE,
        PAYMENT_ATTEMPT_NOT_ACTIVE,
        PAYMENT_DISPATCH_MARK_REQUIRED,
        PAYMENT_ATTEMPT_RESULT_CONFLICT
    }

    private final Reason reason;
    private final OffsetDateTime retryAt;

    public PaymentRejected(Reason reason) {
        this(reason, null);
    }

    public PaymentRejected(Reason reason, OffsetDateTime retryAt) {
        super(reason.name());
        this.reason = reason;
        this.retryAt = retryAt;
    }

    public Reason reason() {
        return reason;
    }

    public OffsetDateTime retryAt() {
        return retryAt;
    }
}
