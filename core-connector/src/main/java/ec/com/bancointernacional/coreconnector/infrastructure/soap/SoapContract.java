package ec.com.bancointernacional.coreconnector.infrastructure.soap;

import ec.com.bancointernacional.coreconnector.domain.CoreOperation;

import javax.xml.namespace.QName;
import java.util.Map;

public record SoapContract(CoreOperation operation, QName requestElement) {

    public static final String SOAP_NAMESPACE = "http://schemas.xmlsoap.org/soap/envelope/";
    public static final String FAULT_NAMESPACE = "urn:bancointernacional:arquetipo:core-connector:fault:v1";
    public static final String SOAP_CONTENT_TYPE = "text/xml; charset=UTF-8";
    public static final String SOAP_ACTION = "SOAPAction";
    public static final String CORRELATION_ID = "X-Correlation-Id";

    private static final Map<CoreOperation, SoapContract> OPERATIONS = Map.of(
            CoreOperation.TRANSFER, new SoapContract(CoreOperation.TRANSFER,
                    new QName("urn:bancointernacional:arquetipo:core:transferencia:v1", "WS_Transferencia")),
            CoreOperation.QUERY, new SoapContract(CoreOperation.QUERY,
                    new QName("urn:bancointernacional:arquetipo:core:consulta-transferencia:v1", "WS_ConsultaTransferencia"))
    );

    public static SoapContract forPath(String path) {
        return OPERATIONS.values().stream()
                .filter(contract -> contract.path().equals(path))
                .findFirst()
                .orElse(null);
    }

    public static SoapContract forOperation(CoreOperation operation) {
        return OPERATIONS.get(operation);
    }

    public String path() {
        return "/soap/" + requestElement.getLocalPart();
    }

    public String action() {
        return requestElement.getNamespaceURI() + ":" + requestElement.getLocalPart();
    }

    public boolean matchesAction(String header) {
        if (header == null) {
            return false;
        }

        String action = header.trim();
        if (action.length() >= 2 && action.startsWith("\"") && action.endsWith("\"")) {
            action = action.substring(1, action.length() - 1);
        }
        return action().equals(action);
    }
}
