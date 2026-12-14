package ec.com.bancointernacional.transferexecutor.adapters.in.web;

import ec.com.bancointernacional.transferexecutor.application.ExecutionFailure;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(assignableTypes = ExecutionController.class)
final class ExecutionErrors {
    @ExceptionHandler(ExecutionController.InvalidRequest.class)
    ResponseEntity<ExecutionProblem> invalidRequest(HttpServletRequest request) {
        return ExecutionProblem.invalidRequest(request);
    }

    @ExceptionHandler(ExecutionFailure.class)
    ResponseEntity<ExecutionProblem> rejected(ExecutionFailure failure, HttpServletRequest request) {
        return ExecutionProblem.rejected(failure, request);
    }

    @ExceptionHandler(RuntimeException.class)
    ResponseEntity<ExecutionProblem> internalError(HttpServletRequest request) {
        return ExecutionProblem.internalError(request);
    }
}
