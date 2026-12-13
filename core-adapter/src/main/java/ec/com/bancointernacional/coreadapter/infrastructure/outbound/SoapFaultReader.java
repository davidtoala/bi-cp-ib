package ec.com.bancointernacional.coreadapter.infrastructure.outbound;

import ec.com.bancointernacional.coreadapter.application.CoreFailure;
import ec.com.bancointernacional.coreadapter.domain.OffsetTimestamp;
import org.w3c.dom.Element;

import javax.xml.namespace.QName;
import java.net.URI;
import java.util.List;
import java.util.Optional;

import static ec.com.bancointernacional.coreadapter.application.CoreFailure.Reason.CORE_SOAP_FAULT;
import static ec.com.bancointernacional.coreadapter.infrastructure.outbound.SoapXml.nameOf;
import static ec.com.bancointernacional.coreadapter.infrastructure.outbound.SoapXml.require;

final class SoapFaultReader {
    private static final QName FAULT_CODE = new QName("faultcode");
    private static final QName FAULT_STRING = new QName("faultstring");
    private static final QName FAULT_ACTOR = new QName("faultactor");
    private static final QName DETAIL = new QName("detail");
    private static final String CONNECTOR_NAMESPACE = "urn:bancointernacional:arquetipo:core-connector:fault:v1";
    private static final QName CONNECTOR_FAULT = new QName(CONNECTOR_NAMESPACE, "connectorFault");
    private static final QName CODE = new QName(CONNECTOR_NAMESPACE, "code");
    private static final QName DISPATCH_STATUS = new QName(CONNECTOR_NAMESPACE, "dispatchStatus");
    private static final QName RETRY_AT = new QName(CONNECTOR_NAMESPACE, "retryAt");

    private SoapFaultReader() {
    }

    static CoreFailure read(Element fault) {
        List<Element> fields = SoapXml.children(fault);
        require(fields.size() >= 2 && nameOf(fields.get(0)).equals(FAULT_CODE)
                && nameOf(fields.get(1)).equals(FAULT_STRING));
        validateFaultCode(fields.getFirst());
        SoapXml.text(fields.get(1));

        int next = 2;
        if (fields.size() > next && nameOf(fields.get(next)).equals(FAULT_ACTOR)) {
            URI.create(SoapXml.text(fields.get(next)).trim());
            next++;
        }
        if (fields.size() == next) {
            return new CoreFailure(CORE_SOAP_FAULT);
        }
        require(fields.size() == next + 1 && nameOf(fields.get(next)).equals(DETAIL));
        List<Element> details = SoapXml.children(fields.get(next));
        boolean ownFault = details.stream().anyMatch(element -> CONNECTOR_NAMESPACE.equals(element.getNamespaceURI()));
        if (!ownFault) {
            return new CoreFailure(CORE_SOAP_FAULT);
        }
        require(details.size() == 1 && nameOf(details.getFirst()).equals(CONNECTOR_FAULT));
        return readConnectorFault(details.getFirst());
    }

    private static void validateFaultCode(Element field) {
        String value = SoapXml.text(field).trim();
        int separator = value.indexOf(':');
        String prefix = separator < 0 ? null : value.substring(0, separator);
        String namespace = field.lookupNamespaceURI(prefix);
        require(separator < 0 || namespace != null);
        field.getOwnerDocument().createElementNS(namespace, value);
    }

    private static CoreFailure readConnectorFault(Element detail) {
        List<Element> fields = SoapXml.children(detail);
        require(fields.size() >= 2 && nameOf(fields.get(0)).equals(CODE)
                && nameOf(fields.get(1)).equals(DISPATCH_STATUS));
        var reason = CoreFailure.Reason.valueOf(SoapXml.text(fields.get(0)));
        String dispatch = SoapXml.text(fields.get(1));
        return switch (reason) {
            case CORE_NIGHT_WINDOW, CORE_TPS_QUOTA_EXCEEDED -> {
                require(dispatch.equals("NOT_SENT") && fields.size() == 3 && nameOf(fields.get(2)).equals(RETRY_AT));
                var retryAt = new OffsetTimestamp(SoapXml.text(fields.get(2)));
                yield new CoreFailure(reason, Optional.of(retryAt));
            }
            case INVALID_SOAP_OPERATION -> {
                require(dispatch.equals("NOT_SENT") && fields.size() == 2);
                yield new CoreFailure(reason);
            }
            case CORE_RESPONSE_TIMEOUT, CORE_TRANSPORT_ERROR -> {
                require(dispatch.equals("UNKNOWN") && fields.size() == 2);
                yield new CoreFailure(reason);
            }
            case CORE_GENERAL_ERROR, CORE_SOAP_FAULT, INVALID_SOAP_RESPONSE, CONNECTOR_RESPONSE_TIMEOUT ->
                    throw new IllegalArgumentException("El motivo no pertenece al contrato del conector");
        };
    }
}
