package ec.com.bancointernacional.transferexecutor.adapters.out.http;

import com.fasterxml.jackson.annotation.JsonInclude;
import ec.com.bancointernacional.transferexecutor.domain.ExecutionResult;
import ec.com.bancointernacional.transferexecutor.domain.ExecutionResult.Kind;
import ec.com.bancointernacional.transferexecutor.domain.RetryAt;
import tools.jackson.databind.JsonNode;

import java.util.Objects;

import static ec.com.bancointernacional.transferexecutor.adapters.out.http.ContractJson.*;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record ResultJson(String outcome, String reasonCode, String coreCode, String coreReference, String retryAt) {
    public static ResultJson from(ExecutionResult result) {
        var kind = result.kind();
        return new ResultJson(kind.outcome().name(), kind.reasonCode(), kind.coreCode(), result.coreReference(),
                result.retryAt() == null ? null : result.retryAt().value());
    }

    public static ExecutionResult read(JsonNode body) {
        String reason = optionalText(body, "reasonCode");
        Kind kind = reason == null ? Kind.CONFIRMED : Kind.valueOf(reason);
        require(Objects.equals(kind.reasonCode(), reason) && kind.outcome().name().equals(text(body, "outcome"))
                && Objects.equals(kind.coreCode(), optionalText(body, "coreCode")));
        String retryAt = optionalText(body, "retryAt");
        return new ExecutionResult(kind, optionalText(body, "coreReference"), retryAt == null ? null : new RetryAt(retryAt));
    }
}
