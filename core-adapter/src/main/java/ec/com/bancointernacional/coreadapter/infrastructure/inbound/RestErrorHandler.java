package ec.com.bancointernacional.coreadapter.infrastructure.inbound;

import ec.com.bancointernacional.coreadapter.application.CoreFailure;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public final class RestErrorHandler {
    @ExceptionHandler({TransferInput.InvalidRequest.class, HttpMessageNotReadableException.class,
            HttpMediaTypeNotSupportedException.class, ServletRequestBindingException.class})
    ResponseEntity<RestProblem> invalidRequest(HttpServletRequest request) {
        return RestProblem.invalidRequest(CorrelationFilter.correlation(request).id()).toResponse(request);
    }

    @ExceptionHandler(CoreFailure.class)
    ResponseEntity<RestProblem> queryFailure(CoreFailure failure, HttpServletRequest request) {
        return RestProblem.query(failure, CorrelationFilter.correlation(request).id()).toResponse(request);
    }
}
