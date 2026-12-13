package ec.com.bancointernacional.paymentstore.adapters.in.web;

import com.fasterxml.jackson.annotation.JsonInclude;
import ec.com.bancointernacional.paymentstore.application.PaymentRejected;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.Locale;

@RestControllerAdvice
final class PaymentErrorHandler {
    private static final Logger LOG = LoggerFactory.getLogger(PaymentErrorHandler.class);
    private static final String TYPE = "urn:bancointernacional:arquetipo:payment-store:problem:";

    @ExceptionHandler({PaymentInput.InvalidRequest.class, HttpMessageNotReadableException.class,
            HttpMediaTypeNotSupportedException.class, ServletRequestBindingException.class})
    ResponseEntity<Problem> invalidRequest(HttpServletRequest request) {
        return response(request, "INVALID_REQUEST",
                new Description(400, "Solicitud inválida", "Verifica los identificadores, las cabeceras y los campos de la solicitud."),
                null, null);
    }

    @ExceptionHandler(PaymentRejected.class)
    ResponseEntity<Problem> rejected(PaymentRejected rejection, HttpServletRequest request) {
        var description = switch (rejection.reason()) {
            case PAYMENT_NOT_FOUND -> new Description(404, "Orden inexistente", "No se encontró la orden solicitada.");
            case PAYMENT_ATTEMPT_NOT_FOUND -> new Description(404, "Intento inexistente", "No se encontró el intento para esa orden.");
            case PAYMENT_DATA_CONFLICT -> new Description(409, "Datos de la orden en conflicto", "La orden ya tiene otros datos de transferencia.");
            case PAYMENT_NOT_RESERVABLE -> new Description(409, "Orden no reservable", "El estado actual de la orden impide iniciar otro intento.");
            case PAYMENT_RETRY_NOT_DUE -> new Description(409, "Reserva prematura", "La fecha mínima para iniciar otro intento sigue vigente.");
            case PAYMENT_ATTEMPT_NOT_ACTIVE -> new Description(409, "Intento inactivo", "El estado del intento impide una escritura nueva.");
            case PAYMENT_DISPATCH_MARK_REQUIRED -> new Description(409, "Marca de posible envío requerida", "Registra la marca antes de cerrar el intento.");
            case PAYMENT_ATTEMPT_RESULT_CONFLICT -> new Description(409, "Resultado en conflicto", "El intento ya tiene un resultado diferente.");
        };
        return response(request, rejection.reason().name(), description, request.getRequestURI(),
                PaymentResponse.dateTime(rejection.retryAt()));
    }

    @ExceptionHandler(RuntimeException.class)
    ResponseEntity<Problem> internalError(RuntimeException error, HttpServletRequest request) {
        LOG.error("payment_store_failure class={}", error.getClass().getSimpleName());
        return response(request, "PAYMENT_STORE_ERROR",
                new Description(500, "Error de payment-store", "No se pudo completar la operación de persistencia."), null, null);
    }

    private static ResponseEntity<Problem> response(HttpServletRequest request, String reason, Description description,
                                                   String instance, String retryAt) {
        CorrelationFilter.recordProblem(request, reason);
        var type = TYPE + reason.toLowerCase(Locale.ROOT).replace('_', '-');
        var problem = new Problem(type, description.title(), description.status(), description.detail(),
                reason, CorrelationFilter.context(request).id(), instance, retryAt);
        return ResponseEntity.status(description.status()).contentType(MediaType.APPLICATION_PROBLEM_JSON).body(problem);
    }

    private record Description(int status, String title, String detail) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Problem(String type, String title, int status, String detail, String reasonCode, String correlationId,
                   String instance, String retryAt) {
    }
}
