package ec.com.bancointernacional.paymentstore.adapters.out.persistence;

import ec.com.bancointernacional.paymentstore.application.PaymentDetails;
import ec.com.bancointernacional.paymentstore.application.PaymentStore;
import ec.com.bancointernacional.paymentstore.domain.PaymentAttempt;
import ec.com.bancointernacional.paymentstore.domain.PaymentOrder;
import ec.com.bancointernacional.paymentstore.domain.PaymentStatusChanged;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.JdbcUpdateAffectedIncorrectNumberOfRowsException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Types;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

public final class JdbcPaymentStore implements PaymentStore, PaymentStore.Write {
    private static final String LAST_ATTEMPT_NUMBER = """
            (SELECT MAX(history.attempt_number) FROM payment_attempt history WHERE history.payment_id = :paymentId)
            """.strip();

    private static final String FIND_PAYMENT = """
            SELECT %s, %s
            FROM payment_order p
            LEFT JOIN payment_attempt a
                ON a.payment_id = p.payment_id AND a.attempt_number = %s
            WHERE p.payment_id = :paymentId
            """.formatted(PaymentRows.ORDER_COLUMNS.strip(), PaymentRows.ATTEMPT_COLUMNS.strip(), LAST_ATTEMPT_NUMBER);

    private static final String LOAD_CLAIMED_ORDER = """
            SELECT %s, %s AS last_attempt_number
            FROM payment_order p
            WHERE p.payment_id = :paymentId
            """.formatted(PaymentRows.ORDER_COLUMNS.strip(), LAST_ATTEMPT_NUMBER);

    private static final String FIND_TARGET_ATTEMPT = """
            SELECT %s, a.attempt_number = %s AS latest
            FROM payment_attempt a
            WHERE a.payment_id = :paymentId AND a.attempt_id = :attemptId
            """.formatted(PaymentRows.ATTEMPT_COLUMNS.strip(), LAST_ATTEMPT_NUMBER);

    private final JdbcClient jdbc;
    private final TransactionTemplate transactions;

    public JdbcPaymentStore(JdbcClient jdbc, PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.transactions = new TransactionTemplate(transactionManager);
        this.transactions.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    @Override
    public Optional<PaymentDetails> find(UUID paymentId) {
        return jdbc.sql(FIND_PAYMENT)
                .param("paymentId", paymentId)
                .query((row, number) -> new PaymentDetails(PaymentRows.order(row), PaymentRows.attempt(row)))
                .optional();
    }

    @Override
    public <T> T write(Function<Write, T> operation) {
        return transactions.execute(status -> operation.apply(this));
    }

    @Override
    public boolean insert(PaymentOrder order) {
        var transfer = order.transfer();
        try {
            jdbc.sql("""
                    INSERT INTO payment_order (
                        payment_id, source_account, destination_account, destination_bank_code, amount, currency,
                        payment_status, state_version, created_at, updated_at
                    ) VALUES (
                        :paymentId, :source, :destination, :bankCode, :amount, :currency,
                        :status, :version, :createdAt, :updatedAt
                    )
                    """)
                    .param("paymentId", order.paymentId()).param("source", transfer.sourceAccount())
                    .param("destination", transfer.destinationAccount())
                    .param("bankCode", transfer.destinationBankCode(), Types.VARCHAR)
                    .param("amount", transfer.amount()).param("currency", transfer.currency())
                    .param("status", order.status().name()).param("version", order.version())
                    .param("createdAt", order.createdAt()).param("updatedAt", order.updatedAt())
                    .update();
            return true;
        } catch (DuplicateKeyException existingPayment) {
            return false;
        }
    }

    @Override
    public Optional<ClaimedOrder> claim(UUID paymentId, OffsetDateTime now) {
        int count = jdbc.sql("""
                UPDATE payment_order
                SET payment_status = 'PROCESSING', retry_at = NULL, state_version = state_version + 1,
                    updated_at = GREATEST(updated_at, :now)
                WHERE payment_id = :paymentId
                  AND (payment_status = 'APPROVED' OR (payment_status = 'DEFERRED' AND retry_at <= :now))
                """)
                .param("paymentId", paymentId).param("now", now).update();
        if (count == 0) {
            return Optional.empty();
        }
        var order = jdbc.sql(LOAD_CLAIMED_ORDER)
                .param("paymentId", paymentId)
                .query((row, number) -> new ClaimedOrder(PaymentRows.order(row), row.getInt("last_attempt_number")))
                .single();
        return Optional.of(order);
    }

    @Override
    public Optional<ReservationState> reservationState(UUID paymentId) {
        return jdbc.sql("SELECT payment_status, retry_at FROM payment_order WHERE payment_id = :paymentId")
                .param("paymentId", paymentId)
                .query((row, number) -> new ReservationState(PaymentRows.status(row),
                        row.getObject("retry_at", OffsetDateTime.class)))
                .optional();
    }

    @Override
    public void insertAttempt(UUID paymentId, PaymentAttempt attempt) {
        requireOne(jdbc.sql("""
                INSERT INTO payment_attempt (attempt_id, payment_id, attempt_number, correlation_id, reserved_at)
                VALUES (:attemptId, :paymentId, :attemptNumber, :correlationId, :reservedAt)
                """)
                .param("attemptId", attempt.attemptId()).param("paymentId", paymentId)
                .param("attemptNumber", attempt.attemptNumber()).param("correlationId", attempt.correlationId())
                .param("reservedAt", attempt.reservedAt()).update(), "insert payment_attempt");
    }

    @Override
    public Optional<LockedOrder> lockOrder(UUID paymentId) {
        return jdbc.sql("SELECT payment_status, state_version FROM payment_order WHERE payment_id = :paymentId FOR UPDATE")
                .param("paymentId", paymentId)
                .query((row, number) -> new LockedOrder(PaymentRows.status(row), row.getLong("state_version")))
                .optional();
    }

    @Override
    public Optional<TargetAttempt> findAttempt(UUID paymentId, UUID attemptId) {
        return jdbc.sql(FIND_TARGET_ATTEMPT)
                .param("paymentId", paymentId).param("attemptId", attemptId)
                .query((row, number) -> new TargetAttempt(PaymentRows.attempt(row), row.getBoolean("latest")))
                .optional();
    }

    @Override
    public void saveMarker(UUID paymentId, PaymentAttempt attempt) {
        requireOne(jdbc.sql("""
                UPDATE payment_attempt SET possible_send_at = :possibleSendAt
                WHERE payment_id = :paymentId AND attempt_id = :attemptId
                  AND completed_at IS NULL AND possible_send_at IS NULL
                """)
                .param("paymentId", paymentId).param("attemptId", attempt.attemptId())
                .param("possibleSendAt", attempt.possibleSendAt()).update(), "mark payment_attempt");
    }

    @Override
    public void saveClosure(PaymentAttempt attempt, PaymentStatusChanged event) {
        var result = attempt.result();
        requireOne(jdbc.sql("""
                UPDATE payment_attempt
                SET completed_at = :completedAt, resulting_status = :status, outcome = :outcome,
                    reason_code = :reason, core_code = :coreCode, core_reference = :coreReference, retry_at = :retryAt
                WHERE payment_id = :paymentId AND attempt_id = :attemptId
                  AND completed_at IS NULL AND possible_send_at IS NOT NULL
                """)
                .param("paymentId", event.paymentId()).param("attemptId", attempt.attemptId())
                .param("completedAt", attempt.completedAt()).param("status", event.status().name())
                .param("outcome", result.outcome().name()).param("reason", result.reasonCode(), Types.VARCHAR)
                .param("coreCode", result.coreCode(), Types.CHAR).param("coreReference", result.coreReference(), Types.VARCHAR)
                .param("retryAt", event.retryAt(), Types.TIMESTAMP_WITH_TIMEZONE)
                .update(), "complete payment_attempt");

        requireOne(jdbc.sql("""
                UPDATE payment_order
                SET payment_status = :status, state_version = :version, retry_at = :retryAt, updated_at = :updatedAt
                WHERE payment_id = :paymentId
                """)
                .param("paymentId", event.paymentId()).param("status", event.status().name())
                .param("version", event.paymentVersion()).param("retryAt", event.retryAt(), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("updatedAt", event.occurredAt()).update(), "close payment_order");

        requireOne(jdbc.sql("""
                INSERT INTO outbox_event (
                    event_id, payment_id, payment_version, event_type, payment_status,
                    reason_code, retry_at, correlation_id, occurred_at
                ) VALUES (
                    :eventId, :paymentId, :version, 'PAYMENT_STATUS_CHANGED', :status,
                    :reason, :retryAt, :correlationId, :occurredAt
                )
                """)
                .param("eventId", event.eventId()).param("paymentId", event.paymentId())
                .param("version", event.paymentVersion()).param("status", event.status().name())
                .param("reason", event.reasonCode(), Types.VARCHAR).param("retryAt", event.retryAt(), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("correlationId", event.correlationId()).param("occurredAt", event.occurredAt())
                .update(), "insert outbox_event");
    }

    private static void requireOne(int count, String operation) {
        if (count != 1) {
            throw new JdbcUpdateAffectedIncorrectNumberOfRowsException(operation, 1, count);
        }
    }
}
