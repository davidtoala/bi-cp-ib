package ec.com.bancointernacional.transferexecutor.adapters.in.web;

import com.fasterxml.jackson.annotation.JsonInclude;
import ec.com.bancointernacional.transferexecutor.application.ExecutePayment;
import ec.com.bancointernacional.transferexecutor.application.ExecutionFailure;
import ec.com.bancointernacional.transferexecutor.domain.ExecutionResult.Kind;
import ec.com.bancointernacional.transferexecutor.domain.RetryAt;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import java.util.Locale;
import java.util.UUID;

@JsonInclude(JsonInclude.Include.NON_NULL)
record ExecutionProblem(String type, String title, int status, String detail, String instance, String reasonCode,
                        String correlationId, UUID paymentId, UUID attemptId, String paymentStatus, String outcome,
                        String coreCode, String retryAt) {
    private static final String TYPE_PREFIX = "urn:bancointernacional:arquetipo:transfer-executor:problem:";
    private static final String DEFERRED = "La orden quedó diferida antes del envío y puede reservarse a partir de retryAt.";
    private static final String UNCERTAIN = "El débito sigue incierto y la orden quedó registrada en PENDING_RECONCILIATION.";

    static ResponseEntity<ExecutionProblem> invalidRequest(HttpServletRequest request) {
        return operation(request, "INVALID_REQUEST", new Description(400, "Solicitud inválida",
                "Usa un paymentId con formato UUID, una correlación válida y envía la solicitud sin cuerpo."),
                null, null, null);
    }

    static ResponseEntity<ExecutionProblem> internalError(HttpServletRequest request) {
        return operation(request, "TRANSFER_EXECUTOR_ERROR", new Description(500, "Error del ejecutor",
                "Ocurrió un error al procesar la ejecución. Consulte la orden en payment-store."),
                (UUID) request.getAttribute(ExecutionController.PAYMENT_ID), null, null);
    }

    static ResponseEntity<ExecutionProblem> rejected(ExecutionFailure failure, HttpServletRequest request) {
        var description = switch (failure.reason()) {
            case PAYMENT_NOT_FOUND -> new Description(404, "Orden de pago inexistente",
                    "No se encontró la orden indicada en payment-store.");
            case PAYMENT_NOT_RESERVABLE -> new Description(409, "Orden no reservable",
                    "El estado actual de la orden impide iniciar otro intento.");
            case PAYMENT_RETRY_NOT_DUE -> new Description(409, "Orden diferida aún no elegible",
                    "La orden puede volver a reservarse a partir de retryAt.");
            case PAYMENT_ATTEMPT_NOT_ACTIVE -> new Description(409, "Intento inactivo",
                    "El intento dejó de admitir la marca de posible envío.");
            case PAYMENT_DISPATCH_ALREADY_MARKED -> new Description(409, "El intento ya tiene marca de envío",
                    "La marca existente impide iniciar otro envío para este intento.");
            case PAYMENT_STORE_INVALID_RESPONSE -> new Description(502, "Respuesta de payment-store incompatible",
                    "No se confirmó la reserva o la marca de posible envío. Consulte la orden en payment-store.");
            case PAYMENT_STORE_UNAVAILABLE -> new Description(503, "Persistencia de pagos no disponible",
                    "No se confirmó la reserva o la marca. La ejecución terminó antes de invocar al adaptador.");
            case CORE_ADAPTER_REQUEST_REJECTED -> new Description(502, "Solicitud de ejecución rechazada por el adaptador",
                    "El adaptador rechazó la solicitud antes de invocar al core. Consulte la orden por paymentId.");
            case PAYMENT_RESULT_NOT_CONFIRMED -> new Description(503, "Registro del resultado no confirmado",
                    "No se pudo confirmar el cierre del intento. Consulte el estado de la orden en payment-store.");
        };
        return operation(request, failure.reason().name(), description, failure.paymentId(), failure.attemptId(),
                failure.retryAt());
    }

    static ResponseEntity<ExecutionProblem> recorded(ExecutePayment.Recorded recorded, HttpServletRequest request) {
        var result = recorded.result();
        var kind = result.kind();
        return respond(request, kind.reasonCode(), describe(kind), recorded.attempt().paymentId(),
                recorded.attempt().attemptId(), recorded.paymentStatus().name(), kind.outcome().name(), kind.coreCode(),
                result.retryAt());
    }

    private static Description describe(Kind kind) {
        return switch (kind) {
            case CORE_TPS_QUOTA_EXCEEDED -> new Description(429, "Cupo B2B agotado", DEFERRED);
            case CORE_NIGHT_WINDOW -> new Description(503, "Ventana nocturna del core", DEFERRED);
            case INVALID_SOAP_OPERATION -> new Description(500, "Operación SOAP incompatible",
                    "El conector rechazó la operación antes de enviarla al core y el fallo quedó registrado.");
            case CORE_GENERAL_ERROR -> new Description(500, "Resultado incierto del core",
                    "El código 99 del core dejó el débito incierto y ese resultado quedó registrado.");
            case CORE_SOAP_FAULT -> new Description(500, "Fallo SOAP del core", UNCERTAIN);
            case CORE_TRANSPORT_ERROR -> new Description(502, "Fallo de transporte hacia el core", UNCERTAIN);
            case INVALID_SOAP_RESPONSE -> new Description(502, "Respuesta del core inválida",
                    "La respuesta del core dejó incierto el débito y ese resultado quedó registrado.");
            case CORE_ADAPTER_INVALID_RESPONSE -> new Description(502, "Respuesta del adaptador incompatible", UNCERTAIN);
            case CORE_ADAPTER_TRANSPORT_ERROR -> new Description(502, "Fallo de transporte hacia el adaptador", UNCERTAIN);
            case CORE_RESPONSE_TIMEOUT -> new Description(504, "Tiempo de respuesta del core agotado", UNCERTAIN);
            case CONNECTOR_RESPONSE_TIMEOUT -> new Description(504, "Tiempo de respuesta del conector agotado", UNCERTAIN);
            case CORE_ADAPTER_RESPONSE_TIMEOUT -> new Description(504, "Tiempo de respuesta del adaptador agotado", UNCERTAIN);
            case CONFIRMED -> throw new IllegalArgumentException("La ejecución confirmada es una respuesta de éxito");
        };
    }

    private static ResponseEntity<ExecutionProblem> operation(HttpServletRequest request, String reason,
            Description description, UUID paymentId, UUID attemptId, RetryAt retryAt) {
        return respond(request, reason, description, paymentId, attemptId, null, null, null, retryAt);
    }

    private static ResponseEntity<ExecutionProblem> respond(HttpServletRequest request, String reason,
            Description description, UUID paymentId, UUID attemptId, String paymentStatus, String outcome,
            String coreCode, RetryAt retryAt) {
        String type = TYPE_PREFIX + reason.toLowerCase(Locale.ROOT).replace('_', '-');
        String instance = paymentId == null ? null
                : request.getContextPath() + ExecutionController.PAYMENTS + paymentId + "/executions";
        var body = new ExecutionProblem(type, description.title(), description.status(), description.detail(), instance,
                reason, CorrelationFilter.context(request).id(), paymentId, attemptId, paymentStatus, outcome, coreCode,
                retryAt == null ? null : retryAt.value());
        CorrelationFilter.record(request, reason, paymentStatus);
        return ResponseEntity.status(description.status()).contentType(MediaType.APPLICATION_PROBLEM_JSON).body(body);
    }

    private record Description(int status, String title, String detail) {
    }
}
