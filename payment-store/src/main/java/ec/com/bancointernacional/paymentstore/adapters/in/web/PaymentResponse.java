package ec.com.bancointernacional.paymentstore.adapters.in.web;

import com.fasterxml.jackson.annotation.JsonInclude;
import ec.com.bancointernacional.paymentstore.application.PaymentDetails;
import ec.com.bancointernacional.paymentstore.domain.AttemptResult;
import ec.com.bancointernacional.paymentstore.domain.PaymentAttempt;
import ec.com.bancointernacional.paymentstore.domain.PaymentStatus;
import ec.com.bancointernacional.paymentstore.domain.TransferData;

import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.UUID;

import static com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL;

@JsonInclude(NON_NULL)
record PaymentResponse(
        UUID paymentId, PaymentStatus status, long version, String createdAt, String updatedAt, String retryAt,
        Transfer transfer, Attempt lastAttempt
) {
    static PaymentResponse from(PaymentDetails details) {
        var order = details.order();
        return new PaymentResponse(order.paymentId(), order.status(), order.version(),
                dateTime(order.createdAt()), dateTime(order.updatedAt()), dateTime(order.retryAt()),
                Transfer.from(order.transfer()), details.lastAttempt() == null ? null : Attempt.from(details.lastAttempt()));
    }

    static String dateTime(OffsetDateTime date) {
        return date == null ? null : DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(date);
    }

    @JsonInclude(NON_NULL)
    record Transfer(String sourceAccount, String destinationAccount, String destinationBankCode, String amount, String currency) {
        static Transfer from(TransferData transfer) {
            return new Transfer(transfer.sourceAccount(), transfer.destinationAccount(), transfer.destinationBankCode(),
                    transfer.amount().toPlainString(), transfer.currency());
        }
    }

    @JsonInclude(NON_NULL)
    record Attempt(
            UUID attemptId, int attemptNumber, String correlationId, String reservedAt, String possibleSendAt,
            String completedAt, PaymentStatus resultingStatus, Result result
    ) {
        static Attempt from(PaymentAttempt attempt) {
            var result = attempt.result();
            return new Attempt(attempt.attemptId(), attempt.attemptNumber(), attempt.correlationId(),
                    dateTime(attempt.reservedAt()), dateTime(attempt.possibleSendAt()), dateTime(attempt.completedAt()),
                    result == null ? null : result.resultingStatus(), result == null ? null : Result.from(result));
        }
    }

    @JsonInclude(NON_NULL)
    record Result(AttemptResult.Outcome outcome, String reasonCode, String coreCode, String coreReference, String retryAt) {
        static Result from(AttemptResult result) {
            return new Result(result.outcome(), result.reasonCode(), result.coreCode(),
                    result.coreReference(), dateTime(result.retryAt()));
        }
    }
}
