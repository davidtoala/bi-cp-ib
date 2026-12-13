package ec.com.bancointernacional.coreadapter.infrastructure.inbound;

import com.fasterxml.jackson.annotation.JsonInclude;
import ec.com.bancointernacional.coreadapter.application.ExecuteTransfer;
import ec.com.bancointernacional.coreadapter.application.ExecutionResult;
import ec.com.bancointernacional.coreadapter.application.QueryTransfers;
import ec.com.bancointernacional.coreadapter.domain.BankCode;
import ec.com.bancointernacional.coreadapter.domain.ExecutionEvidence;
import ec.com.bancointernacional.coreadapter.domain.RecordedTransfer;
import ec.com.bancointernacional.coreadapter.domain.UsdAmount;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

import java.util.List;

@RestController
@RequestMapping("/internal/v1/transfers")
public final class TransfersController {
    private final ExecuteTransfer executeTransfer;
    private final QueryTransfers queryTransfers;

    public TransfersController(ExecuteTransfer executeTransfer, QueryTransfers queryTransfers) {
        this.executeTransfer = executeTransfer;
        this.queryTransfers = queryTransfers;
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<?> execute(@RequestBody JsonNode body, HttpServletRequest request) {
        String correlationId = CorrelationFilter.correlation(request).validatedId();
        var instruction = TransferInput.instruction(body);
        return switch (executeTransfer.execute(instruction, correlationId)) {
            case ExecutionResult.Confirmed confirmed -> {
                var result = new ConfirmedResponse("EXECUTION_CONFIRMED", ExecutionEvidence.Code.CONFIRMED.value(),
                        confirmed.coreReference().orElse(null));
                CorrelationFilter.result(request, result.outcome());
                yield ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(result);
            }
            case ExecutionResult.NotSent rejection -> RestProblem.execution(rejection, correlationId).toResponse(request);
            case ExecutionResult.Unknown uncertainty -> RestProblem.execution(uncertainty, correlationId).toResponse(request);
        };
    }

    @GetMapping
    public ResponseEntity<QueryResponse> query(@RequestParam MultiValueMap<String, String> parameters,
                                               HttpServletRequest request) {
        String correlationId = CorrelationFilter.correlation(request).validatedId();
        var query = TransferInput.query(parameters);
        var transfers = queryTransfers.execute(query, correlationId).stream().map(TransferResponse::from).toList();
        CorrelationFilter.result(request, "SUCCESS");
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).cacheControl(CacheControl.noStore())
                .body(new QueryResponse(transfers));
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record ConfirmedResponse(String outcome, String coreCode, String coreReference) {
    }

    record QueryResponse(List<TransferResponse> transfers) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record TransferResponse(String coreReference, String sourceAccount, String destinationAccount,
                            String destinationBankCode, String amount, String currency, String executedAt) {
        static TransferResponse from(RecordedTransfer transfer) {
            return new TransferResponse(transfer.coreReference(), transfer.sourceAccount().value(),
                    transfer.destinationAccount().value(), transfer.destinationBankCode().map(BankCode::value).orElse(null),
                    transfer.amount().toPlainString(), UsdAmount.CURRENCY, transfer.executedAt().text());
        }
    }
}
