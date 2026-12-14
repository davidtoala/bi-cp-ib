package ec.com.bancointernacional.transferexecutor.adapters.out.coreadapter;

import com.fasterxml.jackson.annotation.JsonInclude;
import ec.com.bancointernacional.transferexecutor.adapters.out.http.RestExchange;
import ec.com.bancointernacional.transferexecutor.adapters.out.http.ResultJson;
import ec.com.bancointernacional.transferexecutor.application.CoreAdapter;
import ec.com.bancointernacional.transferexecutor.domain.ExecutionResult;
import ec.com.bancointernacional.transferexecutor.domain.ExecutionResult.Kind;
import ec.com.bancointernacional.transferexecutor.domain.TransferInstruction;
import org.springframework.http.MediaType;

import java.io.IOException;
import java.time.DateTimeException;

import static ec.com.bancointernacional.transferexecutor.adapters.out.http.ContractJson.*;
import static ec.com.bancointernacional.transferexecutor.adapters.out.http.RestExchange.Method.POST;
import static ec.com.bancointernacional.transferexecutor.domain.ExecutionResult.Kind.*;

public final class CoreAdapterHttp implements CoreAdapter {
    private final RestExchange rest;

    public CoreAdapterHttp(RestExchange rest) {
        this.rest = rest;
    }

    @Override
    public ExecutionResult execute(TransferInstruction transfer, String correlationId) {
        var request = new TransferRequest(transfer.sourceAccount(), transfer.destinationAccount(),
                transfer.destinationBankCode(), transfer.amount(), transfer.currency());
        try {
            var response = rest.send(POST, "/internal/v1/transfers", correlationId, request);
            if (response.status() == 200) {
                var result = ResultJson.read(payload(response, MediaType.APPLICATION_JSON, correlationId));
                require(result.kind() == CONFIRMED);
                return result;
            }
            var problem = problem(response, correlationId);
            if (response.status() == 400) {
                require("INVALID_REQUEST".equals(text(problem, "reasonCode")) && !problem.has("outcome")
                        && !problem.has("coreCode") && !problem.has("retryAt") && !problem.has("coreReference"));
                throw new RequestRejected();
            }

            var result = ResultJson.read(problem);
            require(postStatusMatches(response.status(), result.kind()));
            return result;
        } catch (RestExchange.ResponseTimeout timeout) {
            return new ExecutionResult(CORE_ADAPTER_RESPONSE_TIMEOUT, null, null);
        } catch (IOException transportError) {
            return new ExecutionResult(CORE_ADAPTER_TRANSPORT_ERROR, null, null);
        } catch (IllegalArgumentException | DateTimeException incompatible) {
            return new ExecutionResult(CORE_ADAPTER_INVALID_RESPONSE, null, null);
        }
    }

    private static boolean postStatusMatches(int status, Kind kind) {
        return switch (kind) {
            case CORE_TPS_QUOTA_EXCEEDED -> status == 429;
            case INVALID_SOAP_OPERATION, CORE_GENERAL_ERROR, CORE_SOAP_FAULT -> status == 500;
            case CORE_TRANSPORT_ERROR, INVALID_SOAP_RESPONSE -> status == 502;
            case CORE_NIGHT_WINDOW -> status == 503;
            case CORE_RESPONSE_TIMEOUT, CONNECTOR_RESPONSE_TIMEOUT -> status == 504;
            default -> false;
        };
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    private record TransferRequest(String sourceAccount, String destinationAccount, String destinationBankCode,
                                   String amount, String currency) {
    }
}
