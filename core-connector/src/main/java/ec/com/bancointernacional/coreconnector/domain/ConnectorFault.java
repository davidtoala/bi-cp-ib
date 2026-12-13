package ec.com.bancointernacional.coreconnector.domain;

import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.Optional;

public record ConnectorFault(Code code, Optional<OffsetDateTime> retryAt) {

    public ConnectorFault {
        Objects.requireNonNull(code);
        Objects.requireNonNull(retryAt);
        if (code.requiresRetryAt != retryAt.isPresent()) {
            throw new IllegalArgumentException("retryAt no corresponde al código " + code);
        }
    }

    public static ConnectorFault withoutRetryAt(Code code) {
        return new ConnectorFault(code, Optional.empty());
    }

    public DispatchStatus dispatchStatus() {
        return code.dispatchStatus;
    }

    public enum DispatchStatus {
        NOT_SENT,
        UNKNOWN
    }

    public enum Code {
        CORE_NIGHT_WINDOW(DispatchStatus.NOT_SENT, true),
        CORE_TPS_QUOTA_EXCEEDED(DispatchStatus.NOT_SENT, true),
        CORE_RESPONSE_TIMEOUT(DispatchStatus.UNKNOWN, false),
        CORE_TRANSPORT_ERROR(DispatchStatus.UNKNOWN, false),
        INVALID_SOAP_OPERATION(DispatchStatus.NOT_SENT, false);

        private final DispatchStatus dispatchStatus;
        private final boolean requiresRetryAt;

        Code(DispatchStatus dispatchStatus, boolean requiresRetryAt) {
            this.dispatchStatus = dispatchStatus;
            this.requiresRetryAt = requiresRetryAt;
        }
    }
}
