package ec.com.bancointernacional.transferexecutor.adapters.out.paymentstore;

import ec.com.bancointernacional.transferexecutor.adapters.out.http.RestExchange;
import ec.com.bancointernacional.transferexecutor.adapters.out.http.ResultJson;
import ec.com.bancointernacional.transferexecutor.application.ExecutionFailure;
import ec.com.bancointernacional.transferexecutor.application.PaymentStore;
import ec.com.bancointernacional.transferexecutor.domain.Attempt;
import ec.com.bancointernacional.transferexecutor.domain.ExecutionResult;
import ec.com.bancointernacional.transferexecutor.domain.ExecutionResult.PaymentStatus;
import ec.com.bancointernacional.transferexecutor.domain.RetryAt;
import ec.com.bancointernacional.transferexecutor.domain.TransferInstruction;
import org.springframework.http.MediaType;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.net.URI;
import java.time.DateTimeException;
import java.util.Set;
import java.util.UUID;

import static ec.com.bancointernacional.transferexecutor.adapters.ContractValues.uuid;
import static ec.com.bancointernacional.transferexecutor.adapters.out.http.ContractJson.*;
import static ec.com.bancointernacional.transferexecutor.adapters.out.http.RestExchange.Method.POST;
import static ec.com.bancointernacional.transferexecutor.adapters.out.http.RestExchange.Method.PUT;
import static ec.com.bancointernacional.transferexecutor.application.ExecutionFailure.Reason.*;

public final class PaymentStoreHttp implements PaymentStore {
    private static final String PAYMENTS = "/internal/v1/payments/";
    private static final Set<String> PAYMENT_FIELDS = Set.of("paymentId", "status", "version", "createdAt", "updatedAt",
            "transfer", "lastAttempt");
    private static final Set<String> TRANSFER_FIELDS = Set.of("sourceAccount", "destinationAccount", "destinationBankCode",
            "amount", "currency");
    private static final Set<String> ATTEMPT_FIELDS = Set.of("attemptId", "attemptNumber", "correlationId", "reservedAt",
            "possibleSendAt", "completedAt", "resultingStatus", "result");
    private static final Set<String> RESULT_FIELDS = Set.of("outcome", "reasonCode", "coreCode", "coreReference", "retryAt");

    private final RestExchange rest;

    public PaymentStoreHttp(RestExchange rest) {
        this.rest = rest;
    }

    @Override
    public Reservation reserve(UUID paymentId, String correlationId) {
        try {
            var response = rest.send(POST, PAYMENTS + paymentId + "/attempts", correlationId, null);
            if (unavailable(response.status())) {
                throw new ExecutionFailure(PAYMENT_STORE_UNAVAILABLE, paymentId);
            }
            if (response.status() != 201) {
                throw reservationFailure(response, paymentId, correlationId);
            }

            var body = payload(response, MediaType.APPLICATION_JSON, correlationId);
            onlyFields(body, PAYMENT_FIELDS);
            require(paymentId.equals(uuid(text(body, "paymentId"))) && "PROCESSING".equals(text(body, "status")));
            require(response.location() != null && !URI.create(response.location()).toString().isEmpty());
            var version = body.path("version");
            require(version.isIntegralNumber() && version.canConvertToLong() && version.longValue() > 0);
            RetryAt.parse(text(body, "createdAt"));
            RetryAt.parse(text(body, "updatedAt"));

            var snapshot = snapshot(body.path("lastAttempt"), correlationId);
            require(!snapshot.marked() && snapshot.completedStatus() == null);
            var transfer = body.path("transfer");
            onlyFields(transfer, TRANSFER_FIELDS);
            return new Reservation(new Attempt(paymentId, snapshot.attemptId()), new TransferInstruction(
                    text(transfer, "sourceAccount"), text(transfer, "destinationAccount"),
                    optionalText(transfer, "destinationBankCode"), text(transfer, "amount"), text(transfer, "currency")));
        } catch (IOException unavailable) {
            throw new ExecutionFailure(PAYMENT_STORE_UNAVAILABLE, paymentId);
        } catch (IllegalArgumentException | DateTimeException incompatible) {
            throw new ExecutionFailure(PAYMENT_STORE_INVALID_RESPONSE, paymentId);
        }
    }

    @Override
    public DispatchMarker mark(Attempt attempt, String correlationId) {
        try {
            var response = rest.send(PUT, attemptPath(attempt) + "/dispatch-marker", correlationId, null);
            if (unavailable(response.status())) {
                throw new ExecutionFailure(PAYMENT_STORE_UNAVAILABLE, attempt);
            }
            if (response.status() == 409) {
                var problem = problem(response, correlationId);
                require("PAYMENT_ATTEMPT_NOT_ACTIVE".equals(text(problem, "reasonCode")) && !problem.has("retryAt"));
                throw new ExecutionFailure(PAYMENT_ATTEMPT_NOT_ACTIVE, attempt);
            }

            require(response.status() == 200 || response.status() == 201);
            var snapshot = snapshot(payload(response, MediaType.APPLICATION_JSON, correlationId), correlationId);
            require(attempt.attemptId().equals(snapshot.attemptId()) && snapshot.marked());
            if (response.status() == 200) {
                return DispatchMarker.EXISTING;
            }
            require(snapshot.completedStatus() == null);
            return DispatchMarker.CREATED;
        } catch (IOException unavailable) {
            throw new ExecutionFailure(PAYMENT_STORE_UNAVAILABLE, attempt);
        } catch (IllegalArgumentException | DateTimeException incompatible) {
            throw new ExecutionFailure(PAYMENT_STORE_INVALID_RESPONSE, attempt);
        }
    }

    @Override
    public Closure recordResult(Attempt attempt, ExecutionResult result, String correlationId) {
        try {
            var response = rest.send(PUT, attemptPath(attempt) + "/result", correlationId, ResultJson.from(result));
            if (response.status() == 200 || response.status() == 201) {
                var body = payload(response, MediaType.APPLICATION_JSON, correlationId);
                var snapshot = snapshot(body, correlationId);
                require(snapshot.completedStatus() != null);
                var resultBody = body.path("result");
                onlyFields(resultBody, RESULT_FIELDS);
                var evidence = ResultJson.read(resultBody);
                return new ClosedAttempt(snapshot.attemptId(), snapshot.completedStatus(), evidence);
            }
            return definitiveRejection(response, correlationId) ? Unconfirmed.REJECTED : Unconfirmed.AMBIGUOUS;
        } catch (IOException | IllegalArgumentException | DateTimeException unconfirmed) {
            return Unconfirmed.AMBIGUOUS;
        }
    }

    private static ExecutionFailure reservationFailure(RestExchange.Response response, UUID paymentId, String correlationId) {
        var problem = problem(response, correlationId);
        String reason = text(problem, "reasonCode");
        var retryAt = optionalText(problem, "retryAt");
        if (response.status() == 404 && "PAYMENT_NOT_FOUND".equals(reason) && retryAt == null) {
            return new ExecutionFailure(PAYMENT_NOT_FOUND, paymentId);
        }
        if (response.status() == 409) {
            if ("PAYMENT_NOT_RESERVABLE".equals(reason) && retryAt == null) {
                return new ExecutionFailure(PAYMENT_NOT_RESERVABLE, paymentId);
            }
            if ("PAYMENT_RETRY_NOT_DUE".equals(reason) && retryAt != null) {
                return new ExecutionFailure(PAYMENT_RETRY_NOT_DUE, paymentId, null, new RetryAt(retryAt));
            }
        }
        return new ExecutionFailure(PAYMENT_STORE_INVALID_RESPONSE, paymentId);
    }

    private static boolean definitiveRejection(RestExchange.Response response, String correlationId) {
        return switch (response.status()) {
            case 400 -> "INVALID_REQUEST".equals(rejectionReason(response, correlationId));
            case 404 -> switch (rejectionReason(response, correlationId)) {
                case "PAYMENT_NOT_FOUND", "PAYMENT_ATTEMPT_NOT_FOUND" -> true;
                default -> false;
            };
            case 409 -> switch (rejectionReason(response, correlationId)) {
                case "PAYMENT_ATTEMPT_NOT_ACTIVE", "PAYMENT_DISPATCH_MARK_REQUIRED", "PAYMENT_ATTEMPT_RESULT_CONFLICT" -> true;
                default -> false;
            };
            default -> false;
        };
    }

    private static String rejectionReason(RestExchange.Response response, String correlationId) {
        var problem = problem(response, correlationId);
        require(!problem.has("retryAt"));
        return text(problem, "reasonCode");
    }

    private static boolean unavailable(int status) {
        return status == 500 || status == 502 || status == 503 || status == 504;
    }

    private static String attemptPath(Attempt attempt) {
        return PAYMENTS + attempt.paymentId() + "/attempts/" + attempt.attemptId();
    }

    private static AttemptSnapshot snapshot(JsonNode body, String correlationId) {
        onlyFields(body, ATTEMPT_FIELDS);
        var attemptId = uuid(text(body, "attemptId"));
        var number = body.path("attemptNumber");
        require(number.isIntegralNumber() && number.canConvertToInt() && number.intValue() > 0);
        require(correlationId.equals(text(body, "correlationId")));
        RetryAt.parse(text(body, "reservedAt"));

        boolean marked = body.has("possibleSendAt");
        if (marked) {
            RetryAt.parse(text(body, "possibleSendAt"));
        }

        if (!body.has("completedAt")) {
            require(!body.has("resultingStatus") && !body.has("result"));
            return new AttemptSnapshot(attemptId, marked, null);
        }
        require(marked && body.path("result").isObject());
        RetryAt.parse(text(body, "completedAt"));
        return new AttemptSnapshot(attemptId, marked, PaymentStatus.valueOf(text(body, "resultingStatus")));
    }

    private record AttemptSnapshot(UUID attemptId, boolean marked, PaymentStatus completedStatus) {
    }
}
