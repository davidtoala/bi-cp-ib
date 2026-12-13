package ec.com.bancointernacional.paymentstore.adapters.in.web;

import ec.com.bancointernacional.paymentstore.application.PaymentService;
import ec.com.bancointernacional.paymentstore.domain.PaymentAttempt;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

import java.net.URI;

@RestController
@RequestMapping(path = PaymentController.BASE, produces = MediaType.APPLICATION_JSON_VALUE)
final class PaymentController {
    static final String BASE = "/internal/v1/payments";

    private final PaymentService payments;

    PaymentController(PaymentService payments) {
        this.payments = payments;
    }

    @ModelAttribute
    void validateCorrelation(HttpServletRequest request) {
        CorrelationFilter.context(request).validate();
    }

    @PutMapping(path = "/{paymentId}", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<PaymentResponse> register(@PathVariable String paymentId, @RequestBody JsonNode body,
                                             HttpServletRequest request) {
        var id = PaymentInput.identifier(paymentId);
        var registration = payments.register(id, PaymentInput.transfer(body));
        var response = PaymentResponse.from(registration.value());
        if (registration.created()) {
            return ResponseEntity.created(location(request, "/" + id)).body(response);
        }
        return ResponseEntity.ok(response);
    }

    @GetMapping("/{paymentId}")
    PaymentResponse get(@PathVariable String paymentId) {
        return PaymentResponse.from(payments.get(PaymentInput.identifier(paymentId)));
    }

    @PostMapping("/{paymentId}/attempts")
    ResponseEntity<PaymentResponse> reserve(@PathVariable String paymentId, HttpServletRequest request) {
        var id = PaymentInput.identifier(paymentId);
        var reservation = payments.reserve(id, CorrelationFilter.context(request).id());
        var location = location(request, "/" + id + "/attempts/" + reservation.lastAttempt().attemptId());
        return ResponseEntity.created(location).body(PaymentResponse.from(reservation));
    }

    @PutMapping("/{paymentId}/attempts/{attemptId}/dispatch-marker")
    ResponseEntity<PaymentResponse.Attempt> mark(@PathVariable String paymentId, @PathVariable String attemptId) {
        return attemptResponse(payments.mark(PaymentInput.identifier(paymentId), PaymentInput.identifier(attemptId)));
    }

    @PutMapping(path = "/{paymentId}/attempts/{attemptId}/result", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<PaymentResponse.Attempt> result(@PathVariable String paymentId, @PathVariable String attemptId,
                                                  @RequestBody JsonNode body) {
        return attemptResponse(payments.recordResult(PaymentInput.identifier(paymentId),
                PaymentInput.identifier(attemptId), PaymentInput.result(body)));
    }

    private static URI location(HttpServletRequest request, String suffix) {
        return URI.create(request.getContextPath() + BASE + suffix);
    }

    private static ResponseEntity<PaymentResponse.Attempt> attemptResponse(
            PaymentService.WriteResult<PaymentAttempt> response) {
        return ResponseEntity.status(response.created() ? HttpStatus.CREATED : HttpStatus.OK)
                .body(PaymentResponse.Attempt.from(response.value()));
    }
}
