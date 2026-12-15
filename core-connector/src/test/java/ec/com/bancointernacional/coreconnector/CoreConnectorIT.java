package ec.com.bancointernacional.coreconnector;

import ec.com.bancointernacional.coreconnector.application.CoreRequest;
import ec.com.bancointernacional.coreconnector.application.CoreResponse;
import ec.com.bancointernacional.coreconnector.application.CoreTransport;
import ec.com.bancointernacional.coreconnector.application.ForwardSoapRequest;
import ec.com.bancointernacional.coreconnector.domain.B2bQuota;
import ec.com.bancointernacional.coreconnector.domain.NightWindow;
import ec.com.bancointernacional.coreconnector.infrastructure.in.SoapController;
import ec.com.bancointernacional.coreconnector.infrastructure.in.SoapIngressFilter;
import ec.com.bancointernacional.coreconnector.infrastructure.soap.SoapXml;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import javax.xml.namespace.QName;
import java.io.IOException;
import java.net.SocketTimeoutException;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static ec.com.bancointernacional.coreconnector.TestFixtures.clockAt;
import static ec.com.bancointernacional.coreconnector.TestFixtures.connectorFault;
import static ec.com.bancointernacional.coreconnector.TestFixtures.example;
import static ec.com.bancointernacional.coreconnector.domain.CoreOperation.QUERY;
import static ec.com.bancointernacional.coreconnector.domain.CoreOperation.TRANSFER;
import static ec.com.bancointernacional.coreconnector.infrastructure.soap.SoapContract.CORRELATION_ID;
import static ec.com.bancointernacional.coreconnector.infrastructure.soap.SoapContract.SOAP_ACTION;
import static ec.com.bancointernacional.coreconnector.infrastructure.soap.SoapContract.SOAP_NAMESPACE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

class CoreConnectorIT {

    private static final String TRANSFER_PATH = "/soap/WS_Transferencia";
    private static final String QUERY_PATH = "/soap/WS_ConsultaTransferencia";
    private static final String TRANSFER_ACTION = "urn:bancointernacional:arquetipo:core:transferencia:v1:WS_Transferencia";
    private static final String QUERY_ACTION =
            "urn:bancointernacional:arquetipo:core:consulta-transferencia:v1:WS_ConsultaTransferencia";
    private static final String CONTENT_TYPE = "text/xml; charset=UTF-8";
    private static final String DAYTIME = "2026-12-13T10:15:00-05:00";
    private static final String NIGHTTIME = "2026-12-12T23:30:00-05:00";

    @Test
    void reenviaTransferenciaYConservaBytesYCorrelacionIT() throws Exception {
        // Arrange
        String correlationId = "demo-transferencia-001";
        String quotedAction = "\"" + TRANSFER_ACTION + "\"";
        byte[] request = example("WS_Transferencia/transferencia_req.xml");
        byte[] expectedResponse = example("WS_Transferencia/transferencia_00_res.xml");
        RecordingCore core = new RecordingCore(call -> new CoreResponse(200, expectedResponse, CONTENT_TYPE));
        MockMvc mvc = mvcAt(DAYTIME, 1, core);

        // Act
        MockHttpServletResponse result = send(mvc, TRANSFER_PATH, quotedAction, CONTENT_TYPE, request, correlationId);

        // Assert
        assertThat(result.getStatus()).isEqualTo(200);
        assertThat(result.getHeader(CORRELATION_ID)).isEqualTo(correlationId);
        assertThat(result.getContentAsByteArray()).isEqualTo(expectedResponse);
        assertSoapContentType(result);

        assertThat(core.calls).hasSize(1);
        Call call = core.calls.getFirst();
        CoreRequest sent = call.request();
        assertThat(sent.operation()).isEqualTo(TRANSFER);
        assertThat(sent.destinationPath()).isEqualTo(TRANSFER_PATH);
        assertThat(sent.body()).isEqualTo(request);
        assertThat(sent.contentType()).isEqualTo(CONTENT_TYPE);
        assertThat(sent.soapAction()).isEqualTo(quotedAction);
        assertThat(sent.correlationId()).isEqualTo(correlationId);
        assertThat(call.loggingCorrelationId()).isEqualTo(correlationId);
        assertThat(MDC.get("correlationId")).isNull();
    }

    @Test
    void bloqueaPorVentanaSinEnviarAlCoreIT() throws Exception {
        // Arrange
        byte[] request = example("WS_Transferencia/transferencia_req.xml");
        byte[] expectedFault = connectorFault("CORE_NIGHT_WINDOW.soap.xml");
        RecordingCore core = new RecordingCore(call -> new CoreResponse(200, new byte[0], CONTENT_TYPE));
        Clock clock = clockAt(NIGHTTIME);
        B2bQuota quota = new B2bQuota(1, clock);
        MockMvc mvc = mvcWithPolicies(clock, quota, core);

        // Act
        MockHttpServletResponse result = send(mvc, TRANSFER_PATH, TRANSFER_ACTION, CONTENT_TYPE, request, "demo-t03");
        var nextAdmission = quota.tryAcquire();

        // Assert
        assertFault(result, "demo-t03", expectedFault);
        assertThat(core.calls).isEmpty();
        assertThat(nextAdmission).isEmpty();
    }

    @Test
    void comparteElCupoYRechazaSinUnSegundoEnvioIT() throws Exception {
        // Arrange
        byte[] query = example("WS_ConsultaTransferencia/consulta_req.xml");
        byte[] transfer = example("WS_Transferencia/transferencia_req.xml");
        byte[] emptyResponse = example("WS_ConsultaTransferencia/consulta_vacia_res.xml");
        byte[] expectedFault = connectorFault("CORE_TPS_QUOTA_EXCEEDED.soap.xml");
        RecordingCore core = new RecordingCore(call -> new CoreResponse(200, emptyResponse, CONTENT_TYPE));
        MockMvc mvc = mvcAt(DAYTIME, 1, core);

        // Act
        MockHttpServletResponse admitted = send(mvc, QUERY_PATH, QUERY_ACTION, CONTENT_TYPE, query, "demo-consulta");
        MockHttpServletResponse rejected = send(mvc, TRANSFER_PATH, TRANSFER_ACTION, CONTENT_TYPE, transfer, "demo-t04");

        // Assert
        assertThat(admitted.getStatus()).isEqualTo(200);
        assertThat(admitted.getHeader(CORRELATION_ID)).isEqualTo("demo-consulta");
        assertThat(admitted.getContentAsByteArray()).isEqualTo(emptyResponse);
        assertFault(rejected, "demo-t04", expectedFault);
        assertThat(core.calls).extracting(call -> call.request().operation()).containsExactly(QUERY);
    }

    @Test
    void devuelveUnknownTrasTimeoutSinReenvioIT() throws Exception {
        // Arrange
        byte[] transfer = example("WS_Transferencia/transferencia_req.xml");
        byte[] query = example("WS_ConsultaTransferencia/consulta_req.xml");
        byte[] expectedFault = example("WS_Transferencia/timeout_del_core_res.xml");
        byte[] recordedTransfer = example("WS_ConsultaTransferencia/consulta_con_registro_res.xml");
        byte[] emptyQuery = example("WS_ConsultaTransferencia/consulta_vacia_res.xml");
        AtomicBoolean debitRecorded = new AtomicBoolean();
        RecordingCore core = new RecordingCore(request -> {
            if (request.operation() == TRANSFER) {
                debitRecorded.set(true);
                throw new CoreTransport.ResponseTimeout(new SocketTimeoutException("Espera de respuesta simulada"));
            }
            return new CoreResponse(200, debitRecorded.get() ? recordedTransfer : emptyQuery, CONTENT_TYPE);
        });
        MockMvc mvc = mvcAt(DAYTIME, 2, core);

        // Act
        MockHttpServletResponse uncertain = send(mvc, TRANSFER_PATH, TRANSFER_ACTION, CONTENT_TYPE, transfer, "demo-t05");
        MockHttpServletResponse evidence = send(mvc, QUERY_PATH, QUERY_ACTION, CONTENT_TYPE, query, "demo-t05-consulta");

        // Assert
        assertFault(uncertain, "demo-t05", expectedFault);
        assertThat(evidence.getStatus()).isEqualTo(200);
        assertThat(evidence.getHeader(CORRELATION_ID)).isEqualTo("demo-t05-consulta");
        assertThat(evidence.getContentAsByteArray()).isEqualTo(recordedTransfer);
        assertThat(core.calls).extracting(call -> call.request().operation()).containsExactly(TRANSFER, QUERY);
    }

    @Test
    void permiteConsultaNocturnaYConservaFaultDelCoreIT() throws Exception {
        // Arrange
        byte[] request = example("WS_ConsultaTransferencia/consulta_req.xml");
        byte[] originalFault = example("WS_ConsultaTransferencia/fault_del_core_res.xml");
        String coreContentType = "text/xml";
        RecordingCore core = new RecordingCore(call -> new CoreResponse(500, originalFault, coreContentType));
        MockMvc mvc = mvcAt(NIGHTTIME, 1, core);

        // Act
        MockHttpServletResponse result = send(mvc, QUERY_PATH, QUERY_ACTION, "text/xml", request, null);

        // Assert
        assertThat(result.getStatus()).isEqualTo(500);
        assertThat(result.getContentType()).isEqualTo(coreContentType);
        assertThat(result.getContentAsByteArray()).isEqualTo(originalFault);
        String correlationId = result.getHeader(CORRELATION_ID);
        assertThat(UUID.fromString(correlationId).toString()).isEqualTo(correlationId);

        assertThat(core.calls).hasSize(1);
        CoreRequest sent = core.calls.getFirst().request();
        assertThat(sent.operation()).isEqualTo(QUERY);
        assertThat(sent.destinationPath()).isEqualTo(QUERY_PATH);
        assertThat(sent.correlationId()).isEqualTo(correlationId);
        assertThat(sent.contentType()).isEqualTo("text/xml");
    }

    private static MockMvc mvcAt(String time, int limit, CoreTransport transport) {
        Clock clock = clockAt(time);
        return mvcWithPolicies(clock, new B2bQuota(limit, clock), transport);
    }

    private static MockMvc mvcWithPolicies(Clock clock, B2bQuota quota, CoreTransport transport) {
        ForwardSoapRequest forward = new ForwardSoapRequest(new NightWindow(clock), quota, transport);
        return MockMvcBuilders.standaloneSetup(new SoapController(forward))
                .addFilters(new SoapIngressFilter())
                .build();
    }

    private static MockHttpServletResponse send(MockMvc mvc, String path, String action, String contentType,
                                                 byte[] body, String correlationId) throws Exception {
        MockHttpServletRequestBuilder request = post(path).contentType(contentType).header(SOAP_ACTION, action)
                .content(body);
        if (correlationId != null) {
            request.header(CORRELATION_ID, correlationId);
        }
        return mvc.perform(request).andReturn().getResponse();
    }

    private static void assertSoapContentType(MockHttpServletResponse response) {
        assertThat(MediaType.parseMediaType(response.getContentType())).isEqualTo(MediaType.parseMediaType(CONTENT_TYPE));
    }

    private static void assertFault(MockHttpServletResponse response, String correlationId, byte[] expected)
            throws Exception {
        assertThat(response.getStatus()).isEqualTo(500);
        assertThat(response.getHeader(CORRELATION_ID)).isEqualTo(correlationId);
        assertSoapContentType(response);
        assertThat(readFault(response.getContentAsByteArray())).isEqualTo(readFault(expected));
    }

    private static FaultView readFault(byte[] bytes) throws Exception {
        Element fault = SoapXml.bodyElement(SoapXml.parse(bytes)).orElseThrow();
        List<Element> fields = children(fault);
        Element code = fields.getFirst();
        String[] codeName = code.getTextContent().trim().split(":", 2);
        List<Element> detail = children(fields.get(2));
        assertThat(SoapXml.nameOf(fault)).isEqualTo(new QName(SOAP_NAMESPACE, "Fault"));

        return new FaultView(fields.stream().map(SoapXml::nameOf).toList(),
                new QName(code.lookupNamespaceURI(codeName[0]), codeName[1]),
                fields.get(1).getTextContent(),
                detail.stream().map(SoapXml::nameOf).toList(),
                children(detail.getFirst()).stream().map(field -> new FaultField(
                        SoapXml.nameOf(field), field.getTextContent())).toList());
    }

    private static List<Element> children(Element parent) {
        List<Element> elements = new ArrayList<>();
        for (Node node = parent.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (node instanceof Element element) {
                elements.add(element);
            }
        }
        return elements;
    }

    private record FaultView(List<QName> fields, QName faultCode, String faultString,
                             List<QName> detail, List<FaultField> connectorFields) {
    }

    private record FaultField(QName name, String value) {
    }

    private record Call(CoreRequest request, String loggingCorrelationId) {
    }

    private static final class RecordingCore implements CoreTransport {

        private final List<Call> calls = new ArrayList<>();
        private final CoreTransport behavior;

        private RecordingCore(CoreTransport behavior) {
            this.behavior = behavior;
        }

        @Override
        public CoreResponse send(CoreRequest request) throws IOException {
            calls.add(new Call(request, MDC.get("correlationId")));
            return behavior.send(request);
        }
    }
}
