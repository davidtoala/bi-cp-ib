package ec.com.bancointernacional.paymentstore.domain;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.regex.Pattern;

public record AttemptResult(
        Outcome outcome, String reasonCode, String coreCode, String coreReference, OffsetDateTime retryAt
) {
    public enum Outcome {
        EXECUTION_CONFIRMED, NOT_SENT, UNKNOWN
    }

    private static final String INVALID_OPERATION = "INVALID_SOAP_OPERATION";
    private static final Pattern UNCERTAIN_REASON = Pattern.compile("[A-Z][A-Z0-9_]{0,63}");

    public AttemptResult {
        boolean valid = switch (outcome) {
            case EXECUTION_CONFIRMED -> "00".equals(coreCode) && reasonCode == null && retryAt == null
                    && (coreReference == null || !coreReference.isEmpty());
            case NOT_SENT -> coreCode == null && coreReference == null
                    && (temporary(reasonCode) ? retryAt != null : INVALID_OPERATION.equals(reasonCode) && retryAt == null);
            case UNKNOWN -> reasonCode != null && UNCERTAIN_REASON.matcher(reasonCode).matches()
                    && !temporary(reasonCode) && !INVALID_OPERATION.equals(reasonCode)
                    && coreReference == null && retryAt == null
                    && ("CORE_GENERAL_ERROR".equals(reasonCode) ? "99".equals(coreCode) : coreCode == null);
        };
        if (!valid) {
            throw new IllegalArgumentException("Campos de resultado incompatibles con el outcome");
        }
    }

    public PaymentStatus resultingStatus() {
        return switch (outcome) {
            case EXECUTION_CONFIRMED -> PaymentStatus.EXECUTED;
            case NOT_SENT -> retryAt == null ? PaymentStatus.FAILED : PaymentStatus.DEFERRED;
            case UNKNOWN -> PaymentStatus.PENDING_RECONCILIATION;
        };
    }

    public boolean equivalentTo(AttemptResult other) {
        return outcome == other.outcome
                && Objects.equals(reasonCode, other.reasonCode)
                && Objects.equals(coreCode, other.coreCode)
                && Objects.equals(coreReference, other.coreReference)
                && Objects.equals(retryInstant(retryAt), retryInstant(other.retryAt));
    }

    private static boolean temporary(String reason) {
        return "CORE_NIGHT_WINDOW".equals(reason) || "CORE_TPS_QUOTA_EXCEEDED".equals(reason);
    }

    private static Instant retryInstant(OffsetDateTime retryAt) {
        return retryAt == null ? null : retryAt.toInstant();
    }
}
