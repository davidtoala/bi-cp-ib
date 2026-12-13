package ec.com.bancointernacional.paymentstore.adapters.in.web;

import ec.com.bancointernacional.paymentstore.application.PaymentDetails;
import ec.com.bancointernacional.paymentstore.application.PaymentStore;
import ec.com.bancointernacional.paymentstore.domain.PaymentAttempt;
import ec.com.bancointernacional.paymentstore.domain.PaymentOrder;
import ec.com.bancointernacional.paymentstore.domain.PaymentStatus;
import ec.com.bancointernacional.paymentstore.domain.PaymentStatusChanged;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

final class MemoryPaymentStore implements PaymentStore, PaymentStore.Write {
    private final Map<UUID, StoredPayment> payments = new HashMap<>();
    private final List<PaymentStatusChanged> outbox = new ArrayList<>();

    void seed(PaymentOrder order, PaymentAttempt... attempts) {
        insert(order);
        for (var attempt : attempts) {
            insertAttempt(order.paymentId(), attempt);
        }
    }

    List<PaymentAttempt> attempts(UUID paymentId) {
        return List.copyOf(payments.get(paymentId).attempts.values());
    }

    List<PaymentStatusChanged> events() {
        return List.copyOf(outbox);
    }

    void seedEvent(PaymentStatusChanged event) {
        outbox.add(event);
    }

    @Override
    public <T> T write(Function<Write, T> operation) {
        return operation.apply(this);
    }

    @Override
    public boolean insert(PaymentOrder order) {
        return payments.putIfAbsent(order.paymentId(), new StoredPayment(order)) == null;
    }

    @Override
    public Optional<PaymentDetails> find(UUID paymentId) {
        return Optional.ofNullable(payments.get(paymentId))
                .map(stored -> new PaymentDetails(stored.order, stored.latest()));
    }

    @Override
    public Optional<ClaimedOrder> claim(UUID paymentId, OffsetDateTime now) {
        var stored = payments.get(paymentId);
        if (stored == null || !stored.order.status().reservableAt(stored.order.retryAt(), now)) {
            return Optional.empty();
        }
        var previous = stored.order;
        stored.order = new PaymentOrder(paymentId, PaymentStatus.PROCESSING, previous.version() + 1,
                previous.createdAt(), now, null, previous.transfer());
        var latest = stored.latest();
        return Optional.of(new ClaimedOrder(stored.order, latest == null ? 0 : latest.attemptNumber()));
    }

    @Override
    public Optional<ReservationState> reservationState(UUID paymentId) {
        return Optional.ofNullable(payments.get(paymentId))
                .map(stored -> new ReservationState(stored.order.status(), stored.order.retryAt()));
    }

    @Override
    public void insertAttempt(UUID paymentId, PaymentAttempt attempt) {
        payments.get(paymentId).attempts.put(attempt.attemptId(), attempt);
    }

    @Override
    public Optional<LockedOrder> lockOrder(UUID paymentId) {
        return Optional.ofNullable(payments.get(paymentId))
                .map(stored -> new LockedOrder(stored.order.status(), stored.order.version()));
    }

    @Override
    public Optional<TargetAttempt> findAttempt(UUID paymentId, UUID attemptId) {
        var stored = payments.get(paymentId);
        return Optional.ofNullable(stored.attempts.get(attemptId))
                .map(attempt -> new TargetAttempt(attempt, attempt.equals(stored.latest())));
    }

    @Override
    public void saveMarker(UUID paymentId, PaymentAttempt attempt) {
        payments.get(paymentId).attempts.replace(attempt.attemptId(), attempt);
    }

    @Override
    public void saveClosure(PaymentAttempt attempt, PaymentStatusChanged event) {
        var stored = payments.get(event.paymentId());
        var previous = stored.order;
        stored.attempts.replace(attempt.attemptId(), attempt);
        stored.order = new PaymentOrder(previous.paymentId(), event.status(), event.paymentVersion(), previous.createdAt(),
                event.occurredAt(), event.retryAt(), previous.transfer());
        outbox.add(event);
    }

    private static final class StoredPayment {
        final LinkedHashMap<UUID, PaymentAttempt> attempts = new LinkedHashMap<>();
        PaymentOrder order;

        StoredPayment(PaymentOrder order) {
            this.order = order;
        }

        PaymentAttempt latest() {
            var last = attempts.lastEntry();
            return last == null ? null : last.getValue();
        }
    }
}
