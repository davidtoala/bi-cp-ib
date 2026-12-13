package ec.com.bancointernacional.paymentstore.application;

import ec.com.bancointernacional.paymentstore.domain.PaymentAttempt;
import ec.com.bancointernacional.paymentstore.domain.PaymentOrder;
import ec.com.bancointernacional.paymentstore.domain.PaymentStatus;
import ec.com.bancointernacional.paymentstore.domain.PaymentStatusChanged;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

public interface PaymentStore {
    Optional<PaymentDetails> find(UUID paymentId);

    <T> T write(Function<Write, T> operation);

    interface Write {
        boolean insert(PaymentOrder order);

        Optional<PaymentDetails> find(UUID paymentId);

        Optional<ClaimedOrder> claim(UUID paymentId, OffsetDateTime now);

        Optional<ReservationState> reservationState(UUID paymentId);

        void insertAttempt(UUID paymentId, PaymentAttempt attempt);

        Optional<LockedOrder> lockOrder(UUID paymentId);

        Optional<TargetAttempt> findAttempt(UUID paymentId, UUID attemptId);

        void saveMarker(UUID paymentId, PaymentAttempt attempt);

        void saveClosure(PaymentAttempt attempt, PaymentStatusChanged event);
    }

    record ClaimedOrder(PaymentOrder order, int lastAttemptNumber) {
    }

    record ReservationState(PaymentStatus status, OffsetDateTime retryAt) {
    }

    record LockedOrder(PaymentStatus status, long version) {
    }

    record TargetAttempt(PaymentAttempt attempt, boolean latest) {
    }
}
