package ec.com.bancointernacional.coreadapter.application;

import ec.com.bancointernacional.coreadapter.domain.ExecutionEvidence;
import ec.com.bancointernacional.coreadapter.domain.TransferInstruction;

import static ec.com.bancointernacional.coreadapter.application.CoreFailure.Reason.CORE_GENERAL_ERROR;

public final class ExecuteTransfer {
    private final CoreConnector connector;

    public ExecuteTransfer(CoreConnector connector) {
        this.connector = connector;
    }

    public ExecutionResult execute(TransferInstruction instruction, String correlationId) {
        try {
            ExecutionEvidence evidence = connector.execute(instruction, correlationId);
            return switch (evidence.code()) {
                case CONFIRMED -> new ExecutionResult.Confirmed(evidence.coreReference());
                case GENERAL_ERROR -> new ExecutionResult.Unknown(CORE_GENERAL_ERROR);
            };
        } catch (CoreFailure failure) {
            return switch (failure.reason()) {
                case CORE_NIGHT_WINDOW, CORE_TPS_QUOTA_EXCEEDED, INVALID_SOAP_OPERATION ->
                        new ExecutionResult.NotSent(failure.reason(), failure.retryAt());
                case CORE_GENERAL_ERROR, CORE_SOAP_FAULT, CORE_TRANSPORT_ERROR,
                     INVALID_SOAP_RESPONSE, CORE_RESPONSE_TIMEOUT, CONNECTOR_RESPONSE_TIMEOUT ->
                        new ExecutionResult.Unknown(failure.reason());
            };
        }
    }
}
