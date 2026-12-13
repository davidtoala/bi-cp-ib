package ec.com.bancointernacional.coreadapter.application;

import ec.com.bancointernacional.coreadapter.domain.OffsetTimestamp;

import java.util.Optional;

public sealed interface ExecutionResult {
    record Confirmed(Optional<String> coreReference) implements ExecutionResult {
    }

    record NotSent(CoreFailure.Reason reason, Optional<OffsetTimestamp> retryAt) implements ExecutionResult {
    }

    record Unknown(CoreFailure.Reason reason) implements ExecutionResult {
    }
}
