package ec.com.bancointernacional.coreconnector.application;

import ec.com.bancointernacional.coreconnector.domain.ConnectorFault;

public sealed interface ForwardingResult permits CoreResponse, ForwardingResult.Fault {

    record Fault(ConnectorFault value) implements ForwardingResult {
    }
}
