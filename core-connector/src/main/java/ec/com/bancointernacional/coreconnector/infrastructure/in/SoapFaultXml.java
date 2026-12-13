package ec.com.bancointernacional.coreconnector.infrastructure.in;

import ec.com.bancointernacional.coreconnector.domain.ConnectorFault;
import ec.com.bancointernacional.coreconnector.domain.ConnectorFault.Code;

import java.nio.charset.StandardCharsets;
import java.time.format.DateTimeFormatter;

import static ec.com.bancointernacional.coreconnector.infrastructure.soap.SoapContract.FAULT_NAMESPACE;
import static ec.com.bancointernacional.coreconnector.infrastructure.soap.SoapContract.SOAP_NAMESPACE;

final class SoapFaultXml {

    private SoapFaultXml() {
    }

    static byte[] render(ConnectorFault fault) {
        String faultCode = fault.code() == Code.INVALID_SOAP_OPERATION ? "Client" : "Server";
        String retryAt = fault.retryAt()
                .map(DateTimeFormatter.ISO_OFFSET_DATE_TIME::format)
                .map("<cc:retryAt>%s</cc:retryAt>"::formatted)
                .orElse("");

        return """
                <?xml version="1.0" encoding="UTF-8"?>
                <s:Envelope xmlns:s="%s" xmlns:cc="%s">
                  <s:Body>
                    <s:Fault>
                      <faultcode>s:%s</faultcode>
                      <faultstring>%s</faultstring>
                      <detail>
                        <cc:connectorFault>
                          <cc:code>%s</cc:code>
                          <cc:dispatchStatus>%s</cc:dispatchStatus>
                          %s
                        </cc:connectorFault>
                      </detail>
                    </s:Fault>
                  </s:Body>
                </s:Envelope>
                """.formatted(SOAP_NAMESPACE, FAULT_NAMESPACE, faultCode, message(fault.code()),
                fault.code(), fault.dispatchStatus(), retryAt).getBytes(StandardCharsets.UTF_8);
    }

    private static String message(Code code) {
        return switch (code) {
            case CORE_NIGHT_WINDOW -> "Operación monetaria suspendida durante la ventana nocturna del core.";
            case CORE_TPS_QUOTA_EXCEEDED -> "Cupo B2B de operaciones por segundo agotado.";
            case CORE_RESPONSE_TIMEOUT -> "El core no respondió dentro del tiempo de espera.";
            case CORE_TRANSPORT_ERROR -> "El core no entregó una respuesta HTTP.";
            case INVALID_SOAP_OPERATION -> "La operación SOAP no coincide con la ruta o la acción.";
        };
    }
}
