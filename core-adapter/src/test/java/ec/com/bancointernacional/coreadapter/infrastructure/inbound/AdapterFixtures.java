package ec.com.bancointernacional.coreadapter.infrastructure.inbound;

import ec.com.bancointernacional.coreadapter.infrastructure.outbound.ConnectorTransport;
import ec.com.bancointernacional.coreadapter.infrastructure.outbound.SoapCoreConnector;
import ec.com.bancointernacional.coreadapter.infrastructure.outbound.SoapOperation;
import ec.com.bancointernacional.coreadapter.infrastructure.outbound.SoapRequestMapper;
import ec.com.bancointernacional.coreadapter.infrastructure.outbound.SoapResponseMapper;
import ec.com.bancointernacional.coreadapter.infrastructure.outbound.SoapSchemas;
import ec.com.bancointernacional.coreadapter.infrastructure.outbound.SoapXml;
import org.slf4j.MDC;
import org.w3c.dom.Element;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static java.nio.charset.StandardCharsets.UTF_8;

final class AdapterFixtures {
    static final String SOAP_CONTENT_TYPE = "text/xml; charset=UTF-8";
    private static final Path CONTRACTS = Path.of(System.getProperty("connector.contracts.dir",
            "../core-connector/contracts"));

    private AdapterFixtures() {
    }

    static byte[] resource(String path) throws IOException {
        try (var file = AdapterFixtures.class.getResourceAsStream("/" + path)) {
            if (file == null) {
                throw new IOException("No se encontró el recurso de prueba " + path);
            }
            return file.readAllBytes();
        }
    }

    static byte[] connectorFault(String name) throws IOException {
        return Files.readAllBytes(CONTRACTS.resolve("connector").resolve(name + ".soap.xml"));
    }

    static SoapSchemas schemas() throws Exception {
        Path core = CONTRACTS.resolve("core");
        try (var transfer = Files.newInputStream(core.resolve("WS_Transferencia.wsdl"));
             var query = Files.newInputStream(core.resolve("WS_ConsultaTransferencia.wsdl"))) {
            return new SoapSchemas(transfer, query);
        }
    }

    static ConnectorTransport.Response soapResponse(int status, byte[] bytes) {
        return new ConnectorTransport.Response(status, SOAP_CONTENT_TYPE, bytes);
    }

    static SoapCoreConnector connector(ConnectorTransport transport, SoapSchemas schemas) {
        return new SoapCoreConnector(transport, new SoapRequestMapper(), new SoapResponseMapper(schemas));
    }

    static Element validatePayload(ConnectorTransport.Request request, SoapOperation operation, SoapSchemas schemas)
            throws Exception {
        Element payload = SoapXml.bodyElement(new ByteArrayInputStream(request.body()), UTF_8);
        schemas.validate(operation, payload);
        return payload;
    }

    record Call(ConnectorTransport.Request request, String loggingCorrelationId) {
    }

    static final class RecordingTransport implements ConnectorTransport {
        private final ConnectorTransport behavior;
        final List<Call> calls = new ArrayList<>();

        RecordingTransport(ConnectorTransport behavior) {
            this.behavior = behavior;
        }

        @Override
        public Response send(Request request) throws IOException {
            calls.add(new Call(request, MDC.get("correlationId")));
            return behavior.send(request);
        }
    }
}
