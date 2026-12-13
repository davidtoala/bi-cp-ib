package ec.com.bancointernacional.coreadapter.application;

import ec.com.bancointernacional.coreadapter.domain.OffsetTimestamp;

import java.util.Optional;

public final class CoreFailure extends RuntimeException {
    public enum Reason {
        CORE_NIGHT_WINDOW, CORE_TPS_QUOTA_EXCEEDED, INVALID_SOAP_OPERATION,
        CORE_GENERAL_ERROR, CORE_SOAP_FAULT, CORE_TRANSPORT_ERROR,
        INVALID_SOAP_RESPONSE, CORE_RESPONSE_TIMEOUT, CONNECTOR_RESPONSE_TIMEOUT
    }

    private final Reason reason;
    private final Optional<OffsetTimestamp> retryAt;

    public CoreFailure(Reason reason) {
        this(reason, Optional.empty());
    }

    public CoreFailure(Reason reason, Optional<OffsetTimestamp> retryAt) {
        super(reason.name());
        this.reason = reason;
        this.retryAt = retryAt;
    }

    public Reason reason() {
        return reason;
    }

    public Optional<OffsetTimestamp> retryAt() {
        return retryAt;
    }
}
