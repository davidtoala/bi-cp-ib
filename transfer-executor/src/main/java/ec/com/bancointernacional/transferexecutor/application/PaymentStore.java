package ec.com.bancointernacional.transferexecutor.application;

import ec.com.bancointernacional.transferexecutor.domain.Attempt;
import ec.com.bancointernacional.transferexecutor.domain.ExecutionResult;
import ec.com.bancointernacional.transferexecutor.domain.ExecutionResult.PaymentStatus;
import ec.com.bancointernacional.transferexecutor.domain.TransferInstruction;

import java.util.UUID;

public interface PaymentStore {
    Reservation reserve(UUID paymentId, String correlationId);

    DispatchMarker mark(Attempt attempt, String correlationId);

    Closure recordResult(Attempt attempt, ExecutionResult result, String correlationId);

    record Reservation(Attempt attempt, TransferInstruction transfer) {
    }

    enum DispatchMarker { CREATED, EXISTING }

    sealed interface Closure permits ClosedAttempt, Unconfirmed {
    }

    record ClosedAttempt(UUID attemptId, PaymentStatus status, ExecutionResult result) implements Closure {
        boolean confirms(Attempt attempt, ExecutionResult expected) {
            return attempt.attemptId().equals(attemptId) && status == expected.kind().paymentStatus()
                    && expected.equivalentTo(result);
        }
    }

    enum Unconfirmed implements Closure { AMBIGUOUS, REJECTED }
}
