package ec.com.bancointernacional.transferexecutor.application;

import ec.com.bancointernacional.transferexecutor.domain.Attempt;
import ec.com.bancointernacional.transferexecutor.domain.ExecutionResult;
import ec.com.bancointernacional.transferexecutor.domain.ExecutionResult.PaymentStatus;

import java.util.UUID;

import static ec.com.bancointernacional.transferexecutor.application.ExecutionFailure.Reason.*;

public final class ExecutePayment {
    private final PaymentStore paymentStore;
    private final CoreAdapter coreAdapter;

    public ExecutePayment(PaymentStore paymentStore, CoreAdapter coreAdapter) {
        this.paymentStore = paymentStore;
        this.coreAdapter = coreAdapter;
    }

    public Recorded execute(UUID paymentId, String correlationId) {
        var reservation = paymentStore.reserve(paymentId, correlationId);
        var attempt = reservation.attempt();
        if (!paymentId.equals(attempt.paymentId())) {
            throw new ExecutionFailure(PAYMENT_STORE_INVALID_RESPONSE, paymentId);
        }
        if (paymentStore.mark(attempt, correlationId) != PaymentStore.DispatchMarker.CREATED) {
            throw new ExecutionFailure(PAYMENT_DISPATCH_ALREADY_MARKED, attempt);
        }

        ExecutionResult result;
        try {
            result = coreAdapter.execute(reservation.transfer(), correlationId);
        } catch (CoreAdapter.RequestRejected rejected) {
            throw new ExecutionFailure(CORE_ADAPTER_REQUEST_REJECTED, attempt);
        }

        for (int write = 0; write < 2; write++) {
            var closure = paymentStore.recordResult(attempt, result, correlationId);
            if (closure instanceof PaymentStore.ClosedAttempt closed && closed.confirms(attempt, result)) {
                return new Recorded(attempt, result, closed.status());
            }
            if (closure == PaymentStore.Unconfirmed.REJECTED) {
                break;
            }
        }
        throw new ExecutionFailure(PAYMENT_RESULT_NOT_CONFIRMED, attempt);
    }

    public record Recorded(Attempt attempt, ExecutionResult result, PaymentStatus paymentStatus) {
    }
}
