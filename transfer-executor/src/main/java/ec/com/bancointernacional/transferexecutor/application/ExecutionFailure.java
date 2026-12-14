package ec.com.bancointernacional.transferexecutor.application;

import ec.com.bancointernacional.transferexecutor.domain.Attempt;
import ec.com.bancointernacional.transferexecutor.domain.RetryAt;

import java.util.UUID;

public final class ExecutionFailure extends RuntimeException {
    private final Reason reason;
    private final UUID paymentId;
    private final UUID attemptId;
    private final RetryAt retryAt;

    public ExecutionFailure(Reason reason, UUID paymentId) {
        this(reason, paymentId, null, null);
    }

    public ExecutionFailure(Reason reason, Attempt attempt) {
        this(reason, attempt.paymentId(), attempt.attemptId(), null);
    }

    public ExecutionFailure(Reason reason, UUID paymentId, UUID attemptId, RetryAt retryAt) {
        super(reason.name());
        this.reason = reason;
        this.paymentId = paymentId;
        this.attemptId = attemptId;
        this.retryAt = retryAt;
    }

    public Reason reason() {
        return reason;
    }

    public UUID paymentId() {
        return paymentId;
    }

    public UUID attemptId() {
        return attemptId;
    }

    public RetryAt retryAt() {
        return retryAt;
    }

    public enum Reason {
        PAYMENT_NOT_FOUND,
        PAYMENT_NOT_RESERVABLE,
        PAYMENT_RETRY_NOT_DUE,
        PAYMENT_ATTEMPT_NOT_ACTIVE,
        PAYMENT_DISPATCH_ALREADY_MARKED,
        PAYMENT_STORE_INVALID_RESPONSE,
        PAYMENT_STORE_UNAVAILABLE,
        CORE_ADAPTER_REQUEST_REJECTED,
        PAYMENT_RESULT_NOT_CONFIRMED
    }
}
