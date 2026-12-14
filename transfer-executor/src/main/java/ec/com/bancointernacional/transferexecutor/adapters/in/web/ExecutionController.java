package ec.com.bancointernacional.transferexecutor.adapters.in.web;

import com.fasterxml.jackson.annotation.JsonInclude;
import ec.com.bancointernacional.transferexecutor.application.ExecutePayment;
import ec.com.bancointernacional.transferexecutor.domain.ExecutionResult.Kind;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.UUID;

import static ec.com.bancointernacional.transferexecutor.adapters.ContractValues.uuid;

@RestController
final class ExecutionController {
    static final String PAYMENTS = "/internal/v1/payments/";
    static final String PAYMENT_ID = ExecutionController.class.getName() + ".paymentId";

    private final ExecutePayment useCase;

    ExecutionController(ExecutePayment useCase) {
        this.useCase = useCase;
    }

    @PostMapping(PAYMENTS + "{paymentId}/executions")
    ResponseEntity<?> execute(@PathVariable String paymentId, HttpServletRequest request) {
        var id = validate(paymentId, request);
        request.setAttribute(PAYMENT_ID, id);
        var recorded = useCase.execute(id, CorrelationFilter.context(request).id());
        var kind = recorded.result().kind();
        if (kind != Kind.CONFIRMED) {
            return ExecutionProblem.recorded(recorded, request);
        }
        CorrelationFilter.record(request, kind.outcome().name(), recorded.paymentStatus().name());
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(new Confirmation(
                id, recorded.attempt().attemptId(), recorded.paymentStatus().name(), kind.outcome().name(),
                kind.coreCode(), recorded.result().coreReference()));
    }

    private static UUID validate(String paymentId, HttpServletRequest request) {
        if (!CorrelationFilter.context(request).valid()) {
            throw new InvalidRequest();
        }
        try {
            var id = uuid(paymentId);
            if (request.getContentLengthLong() > 0 || request.getInputStream().read() != -1) {
                throw new InvalidRequest();
            }
            return id;
        } catch (IllegalArgumentException | IOException invalid) {
            throw new InvalidRequest();
        }
    }

    static final class InvalidRequest extends RuntimeException {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    private record Confirmation(UUID paymentId, UUID attemptId, String paymentStatus, String outcome, String coreCode,
                                String coreReference) {
    }
}
