package ec.com.bancointernacional.coreadapter.infrastructure.outbound;

import ec.com.bancointernacional.coreadapter.application.CoreConnector;
import ec.com.bancointernacional.coreadapter.application.CoreFailure;
import ec.com.bancointernacional.coreadapter.domain.ExecutionEvidence;
import ec.com.bancointernacional.coreadapter.domain.RecordedTransfer;
import ec.com.bancointernacional.coreadapter.domain.TransferInstruction;
import ec.com.bancointernacional.coreadapter.domain.TransferQuery;

import java.io.IOException;
import java.util.List;

import static ec.com.bancointernacional.coreadapter.application.CoreFailure.Reason.CONNECTOR_RESPONSE_TIMEOUT;
import static ec.com.bancointernacional.coreadapter.application.CoreFailure.Reason.CORE_TRANSPORT_ERROR;

public final class SoapCoreConnector implements CoreConnector {
    private final ConnectorTransport transport;
    private final SoapRequestMapper requests;
    private final SoapResponseMapper responses;

    public SoapCoreConnector(ConnectorTransport transport, SoapRequestMapper requests, SoapResponseMapper responses) {
        this.transport = transport;
        this.requests = requests;
        this.responses = responses;
    }

    @Override
    public ExecutionEvidence execute(TransferInstruction instruction, String correlationId) {
        return responses.transfer(send(requests.transfer(instruction, correlationId)));
    }

    @Override
    public List<RecordedTransfer> query(TransferQuery query, String correlationId) {
        return responses.query(send(requests.query(query, correlationId)));
    }

    private ConnectorTransport.Response send(ConnectorTransport.Request request) {
        try {
            return transport.send(request);
        } catch (ConnectorTransport.ResponseTimeout timeout) {
            throw new CoreFailure(CONNECTOR_RESPONSE_TIMEOUT);
        } catch (IOException failure) {
            throw new CoreFailure(CORE_TRANSPORT_ERROR);
        }
    }
}
