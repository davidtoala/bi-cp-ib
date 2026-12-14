package ec.com.bancointernacional.transferexecutor.domain;

import java.util.Objects;

import static ec.com.bancointernacional.transferexecutor.domain.ExecutionResult.Outcome.*;
import static ec.com.bancointernacional.transferexecutor.domain.ExecutionResult.PaymentStatus.*;

public record ExecutionResult(Kind kind, String coreReference, RetryAt retryAt) {
    public ExecutionResult {
        Objects.requireNonNull(kind);
        if ((kind.paymentStatus() == DEFERRED) != (retryAt != null)
                || coreReference != null && (kind != Kind.CONFIRMED || coreReference.isEmpty())) {
            throw new IllegalArgumentException("Evidencia incompatible con el resultado");
        }
    }

    public boolean equivalentTo(ExecutionResult other) {
        return kind == other.kind && Objects.equals(coreReference, other.coreReference)
                && (retryAt == null || retryAt.instant().equals(other.retryAt.instant()));
    }

    public enum PaymentStatus { EXECUTED, DEFERRED, FAILED, PENDING_RECONCILIATION }

    public enum Outcome { EXECUTION_CONFIRMED, NOT_SENT, UNKNOWN }

    public enum Kind {
        CONFIRMED(EXECUTION_CONFIRMED, EXECUTED, "00"),
        CORE_NIGHT_WINDOW(NOT_SENT, DEFERRED, null),
        CORE_TPS_QUOTA_EXCEEDED(NOT_SENT, DEFERRED, null),
        INVALID_SOAP_OPERATION(NOT_SENT, FAILED, null),
        CORE_GENERAL_ERROR(UNKNOWN, PENDING_RECONCILIATION, "99"),
        CORE_SOAP_FAULT(UNKNOWN, PENDING_RECONCILIATION, null),
        CORE_TRANSPORT_ERROR(UNKNOWN, PENDING_RECONCILIATION, null),
        INVALID_SOAP_RESPONSE(UNKNOWN, PENDING_RECONCILIATION, null),
        CORE_RESPONSE_TIMEOUT(UNKNOWN, PENDING_RECONCILIATION, null),
        CONNECTOR_RESPONSE_TIMEOUT(UNKNOWN, PENDING_RECONCILIATION, null),
        CORE_ADAPTER_RESPONSE_TIMEOUT(UNKNOWN, PENDING_RECONCILIATION, null),
        CORE_ADAPTER_TRANSPORT_ERROR(UNKNOWN, PENDING_RECONCILIATION, null),
        CORE_ADAPTER_INVALID_RESPONSE(UNKNOWN, PENDING_RECONCILIATION, null);

        private final Outcome outcome;
        private final PaymentStatus paymentStatus;
        private final String coreCode;

        Kind(Outcome outcome, PaymentStatus paymentStatus, String coreCode) {
            this.outcome = outcome;
            this.paymentStatus = paymentStatus;
            this.coreCode = coreCode;
        }

        public Outcome outcome() {
            return outcome;
        }

        public PaymentStatus paymentStatus() {
            return paymentStatus;
        }

        public String coreCode() {
            return coreCode;
        }

        public String reasonCode() {
            return this == CONFIRMED ? null : name();
        }
    }
}
