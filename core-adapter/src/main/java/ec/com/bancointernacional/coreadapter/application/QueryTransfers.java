package ec.com.bancointernacional.coreadapter.application;

import ec.com.bancointernacional.coreadapter.domain.RecordedTransfer;
import ec.com.bancointernacional.coreadapter.domain.TransferQuery;

import java.util.List;

import static ec.com.bancointernacional.coreadapter.application.CoreFailure.Reason.CORE_GENERAL_ERROR;
import static ec.com.bancointernacional.coreadapter.application.CoreFailure.Reason.CORE_NIGHT_WINDOW;
import static ec.com.bancointernacional.coreadapter.application.CoreFailure.Reason.INVALID_SOAP_RESPONSE;

public final class QueryTransfers {
    private final CoreConnector connector;

    public QueryTransfers(CoreConnector connector) {
        this.connector = connector;
    }

    public List<RecordedTransfer> execute(TransferQuery query, String correlationId) {
        try {
            return connector.query(query, correlationId);
        } catch (CoreFailure failure) {
            if (failure.reason() == CORE_NIGHT_WINDOW || failure.reason() == CORE_GENERAL_ERROR) {
                throw new CoreFailure(INVALID_SOAP_RESPONSE);
            }
            throw failure;
        }
    }
}
