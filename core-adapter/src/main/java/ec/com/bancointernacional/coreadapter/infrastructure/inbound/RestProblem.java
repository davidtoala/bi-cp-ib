package ec.com.bancointernacional.coreadapter.infrastructure.inbound;

import com.fasterxml.jackson.annotation.JsonInclude;
import ec.com.bancointernacional.coreadapter.application.CoreFailure;
import ec.com.bancointernacional.coreadapter.application.ExecutionResult;
import ec.com.bancointernacional.coreadapter.domain.ExecutionEvidence;
import ec.com.bancointernacional.coreadapter.domain.OffsetTimestamp;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import java.util.Locale;

@JsonInclude(JsonInclude.Include.NON_NULL)
record RestProblem(String type, String title, int status, String detail, String reasonCode, String correlationId,
                   String outcome, String retryAt, String coreCode) {
    private static final String TYPE_PREFIX = "urn:bancointernacional:arquetipo:core-adapter:problem:";

    static RestProblem invalidRequest(String correlationId) {
        return create("INVALID_REQUEST", new Message(400, "Solicitud inválida",
                "Completa los campos obligatorios y verifica su formato."), correlationId, null, null, null);
    }

    static RestProblem execution(ExecutionResult.NotSent rejection, String correlationId) {
        var reason = rejection.reason();
        return create(reason.name(), message(reason, true), correlationId, "NOT_SENT",
                rejection.retryAt().map(OffsetTimestamp::text).orElse(null), null);
    }

    static RestProblem execution(ExecutionResult.Unknown uncertainty, String correlationId) {
        var reason = uncertainty.reason();
        String coreCode = reason == CoreFailure.Reason.CORE_GENERAL_ERROR
                ? ExecutionEvidence.Code.GENERAL_ERROR.value() : null;
        return create(reason.name(), message(reason, true), correlationId, "UNKNOWN", null, coreCode);
    }

    static RestProblem query(CoreFailure failure, String correlationId) {
        var reason = failure.reason();
        return create(reason.name(), message(reason, false), correlationId, null,
                failure.retryAt().map(OffsetTimestamp::text).orElse(null), null);
    }

    ResponseEntity<RestProblem> toResponse(HttpServletRequest request) {
        CorrelationFilter.result(request, outcome == null ? reasonCode : outcome + "/" + reasonCode);
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_PROBLEM_JSON).body(this);
    }

    private static RestProblem create(String reason, Message message, String correlationId, String outcome,
                                      String retryAt, String coreCode) {
        return new RestProblem(TYPE_PREFIX + reason.toLowerCase(Locale.ROOT).replace('_', '-'), message.title(),
                message.status(), message.detail(), reason, correlationId, outcome, retryAt, coreCode);
    }

    private static Message message(CoreFailure.Reason reason, boolean execution) {
        return switch (reason) {
            case CORE_NIGHT_WINDOW -> new Message(503, "Ventana nocturna del core",
                    "El conector informó la próxima apertura para operaciones monetarias.");
            case CORE_TPS_QUOTA_EXCEEDED -> new Message(429, "Cupo B2B agotado", execution
                    ? "El conector rechazó el envío. La admisión se evaluará nuevamente desde la fecha indicada."
                    : "El conector rechazó la consulta antes de enviarla al core.");
            case INVALID_SOAP_OPERATION -> new Message(500, "Operación SOAP incompatible", execution
                    ? "El conector rechazó la operación SOAP antes de enviarla al core."
                    : "El conector rechazó la operación SOAP de consulta.");
            case CORE_GENERAL_ERROR -> new Message(500, "Error general del core",
                    "El core informó un error general y el resultado del débito sigue incierto.");
            case CORE_SOAP_FAULT -> new Message(execution ? 500 : 502, "Fallo SOAP del core", execution
                    ? "El Fault recibido deja incierto el resultado del débito."
                    : "El core devolvió un Fault al procesar la consulta.");
            case CORE_TRANSPORT_ERROR -> new Message(502, "Fallo de transporte hacia el core", execution
                    ? "Se perdió la respuesta después de un posible envío de la transferencia."
                    : "El transporte se interrumpió durante la consulta de transferencias.");
            case INVALID_SOAP_RESPONSE -> new Message(502, "Respuesta SOAP inválida", execution
                    ? "La respuesta recibida incumple el contrato SOAP de ejecución."
                    : "La respuesta recibida incumple el contrato SOAP de consulta.");
            case CORE_RESPONSE_TIMEOUT -> new Message(504, "Tiempo de respuesta del core agotado", execution
                    ? "El conector agotó su espera y el resultado del débito sigue incierto."
                    : "Venció la espera de respuesta durante la consulta de transferencias.");
            case CONNECTOR_RESPONSE_TIMEOUT -> new Message(504, "Tiempo de respuesta del conector agotado", execution
                    ? "El adaptador agotó su espera y el resultado del débito sigue incierto."
                    : "El adaptador agotó su espera de respuesta del conector durante la consulta.");
        };
    }

    private record Message(int status, String title, String detail) {
    }
}
