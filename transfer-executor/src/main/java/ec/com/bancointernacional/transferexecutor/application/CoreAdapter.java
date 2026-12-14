package ec.com.bancointernacional.transferexecutor.application;

import ec.com.bancointernacional.transferexecutor.domain.ExecutionResult;
import ec.com.bancointernacional.transferexecutor.domain.TransferInstruction;

public interface CoreAdapter {
    ExecutionResult execute(TransferInstruction transfer, String correlationId);

    final class RequestRejected extends RuntimeException {
    }
}
