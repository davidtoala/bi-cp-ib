package ec.com.bancointernacional.paymentstore.adapters.out.persistence;

import ec.com.bancointernacional.paymentstore.domain.AttemptResult;
import ec.com.bancointernacional.paymentstore.domain.PaymentAttempt;
import ec.com.bancointernacional.paymentstore.domain.PaymentOrder;
import ec.com.bancointernacional.paymentstore.domain.PaymentStatus;
import ec.com.bancointernacional.paymentstore.domain.TransferData;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.UUID;

final class PaymentRows {
    static final String ORDER_COLUMNS = """
            p.payment_id, p.payment_status, p.state_version, p.created_at, p.updated_at, p.retry_at AS order_retry_at,
            p.source_account, p.destination_account, p.destination_bank_code, p.amount, p.currency
            """;

    static final String ATTEMPT_COLUMNS = """
            a.attempt_id, a.attempt_number, a.correlation_id, a.reserved_at, a.possible_send_at, a.completed_at,
            a.outcome, a.reason_code, a.core_code, a.core_reference, a.retry_at AS attempt_retry_at
            """;

    private PaymentRows() {
    }

    static PaymentOrder order(ResultSet row) throws SQLException {
        var transfer = new TransferData(row.getString("source_account"), row.getString("destination_account"),
                row.getString("destination_bank_code"), row.getBigDecimal("amount"), row.getString("currency"));
        return new PaymentOrder(row.getObject("payment_id", UUID.class), status(row), row.getLong("state_version"),
                row.getObject("created_at", OffsetDateTime.class), row.getObject("updated_at", OffsetDateTime.class),
                row.getObject("order_retry_at", OffsetDateTime.class), transfer);
    }

    static PaymentStatus status(ResultSet row) throws SQLException {
        return PaymentStatus.valueOf(row.getString("payment_status"));
    }

    static PaymentAttempt attempt(ResultSet row) throws SQLException {
        var attemptId = row.getObject("attempt_id", UUID.class);
        if (attemptId == null) {
            return null;
        }
        var outcome = row.getString("outcome");
        var result = outcome == null ? null : new AttemptResult(AttemptResult.Outcome.valueOf(outcome),
                row.getString("reason_code"), row.getString("core_code"), row.getString("core_reference"),
                row.getObject("attempt_retry_at", OffsetDateTime.class));
        return new PaymentAttempt(attemptId, row.getInt("attempt_number"), row.getString("correlation_id"),
                row.getObject("reserved_at", OffsetDateTime.class), row.getObject("possible_send_at", OffsetDateTime.class),
                row.getObject("completed_at", OffsetDateTime.class), result);
    }
}
