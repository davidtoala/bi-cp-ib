package ec.com.bancointernacional.coreadapter.application;

import ec.com.bancointernacional.coreadapter.domain.ExecutionEvidence;
import ec.com.bancointernacional.coreadapter.domain.RecordedTransfer;
import ec.com.bancointernacional.coreadapter.domain.TransferInstruction;
import ec.com.bancointernacional.coreadapter.domain.TransferQuery;

import java.util.List;

public interface CoreConnector {
    ExecutionEvidence execute(TransferInstruction instruction, String correlationId);

    List<RecordedTransfer> query(TransferQuery query, String correlationId);
}
