package ec.com.bancointernacional.paymentstore.application;

import ec.com.bancointernacional.paymentstore.domain.AttemptResult;
import ec.com.bancointernacional.paymentstore.domain.PaymentAttempt;
import ec.com.bancointernacional.paymentstore.domain.PaymentOrder;
import ec.com.bancointernacional.paymentstore.domain.PaymentStatus;
import ec.com.bancointernacional.paymentstore.domain.PaymentStatusChanged;
import ec.com.bancointernacional.paymentstore.domain.TransferData;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.UUID;

import static ec.com.bancointernacional.paymentstore.application.PaymentRejected.Reason.*;

public final class PaymentService {
    private final PaymentStore store;
    private final Clock clock;

    public PaymentService(PaymentStore store, Clock clock) {
        this.store = store;
        this.clock = clock;
    }

    public WriteResult<PaymentDetails> register(UUID paymentId, TransferData transfer) {
        return store.write(write -> {
            var order = PaymentOrder.approve(paymentId, transfer, OffsetDateTime.now(clock));
            if (write.insert(order)) {
                return WriteResult.created(new PaymentDetails(order, null));
            }
            var existing = write.find(paymentId).orElseThrow(() -> new PaymentRejected(PAYMENT_NOT_FOUND));
            if (!existing.order().transfer().equivalentTo(transfer)) {
                throw new PaymentRejected(PAYMENT_DATA_CONFLICT);
            }
            return WriteResult.existing(existing);
        });
    }

    public PaymentDetails get(UUID paymentId) {
        return store.find(paymentId).orElseThrow(() -> new PaymentRejected(PAYMENT_NOT_FOUND));
    }

    public PaymentDetails reserve(UUID paymentId, String correlationId) {
        return store.write(write -> {
            var now = OffsetDateTime.now(clock);
            var claim = write.claim(paymentId, now)
                    .orElseThrow(() -> rejectedReservation(write, paymentId, now));

            var attempt = PaymentAttempt.reserve(UUID.randomUUID(), Math.incrementExact(claim.lastAttemptNumber()),
                    correlationId, claim.order().updatedAt());
            write.insertAttempt(paymentId, attempt);
            return new PaymentDetails(claim.order(), attempt);
        });
    }

    public WriteResult<PaymentAttempt> mark(UUID paymentId, UUID attemptId) {
        return store.write(write -> {
            var locked = lockAttempt(write, paymentId, attemptId);
            var attempt = locked.target().attempt();
            if (attempt.possibleSendAt() != null) {
                return WriteResult.existing(attempt);
            }
            locked.requireActive();
            var marked = attempt.mark(OffsetDateTime.now(clock));
            write.saveMarker(paymentId, marked);
            return WriteResult.created(marked);
        });
    }

    public WriteResult<PaymentAttempt> recordResult(UUID paymentId, UUID attemptId, AttemptResult result) {
        return store.write(write -> {
            var locked = lockAttempt(write, paymentId, attemptId);
            var attempt = locked.target().attempt();
            if (attempt.result() != null) {
                if (!attempt.result().equivalentTo(result)) {
                    throw new PaymentRejected(PAYMENT_ATTEMPT_RESULT_CONFLICT);
                }
                return WriteResult.existing(attempt);
            }
            locked.requireActive();
            if (attempt.possibleSendAt() == null) {
                throw new PaymentRejected(PAYMENT_DISPATCH_MARK_REQUIRED);
            }

            var completed = attempt.complete(result, OffsetDateTime.now(clock));
            var event = new PaymentStatusChanged(UUID.randomUUID(), paymentId,
                    Math.incrementExact(locked.order().version()), result.resultingStatus(), result.reasonCode(),
                    result.retryAt(), attempt.correlationId(), completed.completedAt());
            write.saveClosure(completed, event);
            return WriteResult.created(completed);
        });
    }

    private static PaymentRejected rejectedReservation(PaymentStore.Write write, UUID paymentId, OffsetDateTime now) {
        var state = write.reservationState(paymentId).orElseThrow(() -> new PaymentRejected(PAYMENT_NOT_FOUND));
        if (state.status() == PaymentStatus.DEFERRED && !state.status().reservableAt(state.retryAt(), now)) {
            return new PaymentRejected(PAYMENT_RETRY_NOT_DUE, state.retryAt());
        }
        return new PaymentRejected(PAYMENT_NOT_RESERVABLE);
    }

    private static LockedAttempt lockAttempt(PaymentStore.Write write, UUID paymentId, UUID attemptId) {
        var order = write.lockOrder(paymentId).orElseThrow(() -> new PaymentRejected(PAYMENT_NOT_FOUND));
        var target = write.findAttempt(paymentId, attemptId)
                .orElseThrow(() -> new PaymentRejected(PAYMENT_ATTEMPT_NOT_FOUND));
        return new LockedAttempt(order, target);
    }

    private record LockedAttempt(PaymentStore.LockedOrder order, PaymentStore.TargetAttempt target) {
        void requireActive() {
            if (order.status() != PaymentStatus.PROCESSING || !target.latest() || !target.attempt().isOpen()) {
                throw new PaymentRejected(PAYMENT_ATTEMPT_NOT_ACTIVE);
            }
        }
    }

    public record WriteResult<T>(boolean created, T value) {
        static <T> WriteResult<T> created(T value) {
            return new WriteResult<>(true, value);
        }

        static <T> WriteResult<T> existing(T value) {
            return new WriteResult<>(false, value);
        }
    }
}
