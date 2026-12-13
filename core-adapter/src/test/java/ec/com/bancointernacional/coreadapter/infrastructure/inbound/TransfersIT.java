package ec.com.bancointernacional.coreadapter.infrastructure.inbound;

import ec.com.bancointernacional.coreadapter.application.ExecuteTransfer;
import ec.com.bancointernacional.coreadapter.application.QueryTransfers;
import ec.com.bancointernacional.coreadapter.infrastructure.inbound.AdapterFixtures.RecordingTransport;
import ec.com.bancointernacional.coreadapter.infrastructure.outbound.SoapSchemas;
import ec.com.bancointernacional.coreadapter.infrastructure.outbound.SoapXml;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.w3c.dom.Element;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static ec.com.bancointernacional.coreadapter.infrastructure.inbound.AdapterFixtures.SOAP_CONTENT_TYPE;
import static ec.com.bancointernacional.coreadapter.infrastructure.inbound.AdapterFixtures.connector;
import static ec.com.bancointernacional.coreadapter.infrastructure.inbound.AdapterFixtures.connectorFault;
import static ec.com.bancointernacional.coreadapter.infrastructure.inbound.AdapterFixtures.resource;
import static ec.com.bancointernacional.coreadapter.infrastructure.inbound.AdapterFixtures.schemas;
import static ec.com.bancointernacional.coreadapter.infrastructure.inbound.AdapterFixtures.soapResponse;
import static ec.com.bancointernacional.coreadapter.infrastructure.inbound.AdapterFixtures.validatePayload;
import static ec.com.bancointernacional.coreadapter.infrastructure.outbound.SoapOperation.QUERY;
import static ec.com.bancointernacional.coreadapter.infrastructure.outbound.SoapOperation.TRANSFER;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

class TransfersIT {
    private static final String PATH = "/internal/v1/transfers";
    private static final String CORRELATION_ID = "X-Correlation-Id";
    private static final String TRANSFER_ID = "demo-transferencia-001";
    private static final String INTERBANK_JSON = "examples/json/transferencia-interbancaria.json";

    @Test
    void ejecutaTransferenciaInterbancariaYPropagaCorrelacionIT() throws Exception {
        // Arrange
        var schemas = schemas();
        var response = soapResponse(200, resource("soap/transferencia-00.xml"));
        var transport = new RecordingTransport(request -> response);
        var mvc = mvc(transport, schemas);
        var request = transfer(resource(INTERBANK_JSON), TRANSFER_ID);

        // Act
        var result = mvc.perform(request).andReturn().getResponse();

        // Assert
        assertResponse(result, 200, MediaType.APPLICATION_JSON, TRANSFER_ID, """
                {"outcome":"EXECUTION_CONFIRMED","coreCode":"00","coreReference":"CORE-000001"}
                """);
        assertThat(transport.calls).hasSize(1);
        var call = transport.calls.getFirst();
        var sent = call.request();
        assertThat(sent.path()).isEqualTo("/soap/WS_Transferencia");
        assertThat(sent.soapAction()).isEqualTo("urn:bancointernacional:arquetipo:core:transferencia:v1:WS_Transferencia");
        assertThat(sent.contentType()).isEqualTo(SOAP_CONTENT_TYPE);
        assertThat(sent.correlationId()).isEqualTo(TRANSFER_ID);
        assertThat(call.loggingCorrelationId()).isEqualTo(TRANSFER_ID);
        assertThat(MDC.get("correlationId")).isNull();
        Element payload = validatePayload(sent, TRANSFER, schemas);
        assertThat(SoapXml.nameOf(payload)).isEqualTo(TRANSFER.requestName());
        assertThat(SoapXml.children(payload)).extracting(Element::getTextContent)
                .containsExactly("00001234", "00102030", "002", "125.50", "USD");
    }

    @Test
    void devuelveNotSentPorVentanaConRetryAtOriginalIT() throws Exception {
        // Arrange
        var response = soapResponse(500, connectorFault("CORE_NIGHT_WINDOW"));
        var transport = new RecordingTransport(request -> response);
        var mvc = mvc(transport, schemas());
        var request = transfer(resource(INTERBANK_JSON), TRANSFER_ID);

        // Act
        var result = mvc.perform(request).andReturn().getResponse();

        // Assert
        assertResponse(result, 503, MediaType.APPLICATION_PROBLEM_JSON, TRANSFER_ID, """
                {
                  "type":"urn:bancointernacional:arquetipo:core-adapter:problem:core-night-window",
                  "title":"Ventana nocturna del core",
                  "status":503,
                  "detail":"El conector informó la próxima apertura para operaciones monetarias.",
                  "reasonCode":"CORE_NIGHT_WINDOW",
                  "correlationId":"demo-transferencia-001",
                  "outcome":"NOT_SENT",
                  "retryAt":"2026-12-13T01:30:00-05:00"
                }
                """);
        assertThat(transport.calls).hasSize(1);
        assertThat(transport.calls.getFirst().request().correlationId()).isEqualTo(TRANSFER_ID);
    }

    @Test
    void devuelveUnknownPorTimeoutDelCoreSinReenvioIT() throws Exception {
        // Arrange
        var response = soapResponse(500, resource("soap/timeout-core.xml"));
        var transport = new RecordingTransport(request -> response);
        var mvc = mvc(transport, schemas());
        var request = transfer(resource(INTERBANK_JSON), TRANSFER_ID);

        // Act
        var result = mvc.perform(request).andReturn().getResponse();

        // Assert
        assertResponse(result, 504, MediaType.APPLICATION_PROBLEM_JSON, TRANSFER_ID, """
                {
                  "type":"urn:bancointernacional:arquetipo:core-adapter:problem:core-response-timeout",
                  "title":"Tiempo de respuesta del core agotado",
                  "status":504,
                  "detail":"El conector agotó su espera y el resultado del débito sigue incierto.",
                  "reasonCode":"CORE_RESPONSE_TIMEOUT",
                  "correlationId":"demo-transferencia-001",
                  "outcome":"UNKNOWN"
                }
                """);
        assertThat(transport.calls).hasSize(1);
        assertThat(transport.calls.getFirst().request().path()).isEqualTo("/soap/WS_Transferencia");
    }

    @Test
    void consultaPorCuentaYFechaYConservaRegistrosIT() throws Exception {
        // Arrange
        var schemas = schemas();
        var response = soapResponse(200, resource("soap/consulta-con-registros.xml"));
        var transport = new RecordingTransport(request -> response);
        var mvc = mvc(transport, schemas);
        var request = get(PATH + "?sourceAccount=00001234&date=2026-12-13");

        // Act
        var result = mvc.perform(request).andReturn().getResponse();

        // Assert
        String correlationId = result.getHeader(CORRELATION_ID);
        assertThat(correlationId).isNotBlank();
        assertThat(UUID.fromString(correlationId).toString()).isEqualTo(correlationId);
        assertResponse(result, 200, MediaType.APPLICATION_JSON, correlationId, """
                {"transfers":[
                  {"coreReference":"CORE-000001","sourceAccount":"00001234","destinationAccount":"00102030",
                   "destinationBankCode":"002","amount":"125.50","currency":"USD",
                   "executedAt":"2026-12-13T10:15:00-05:00"},
                  {"coreReference":"CORE-000002","sourceAccount":"00001234","destinationAccount":"00000100",
                   "amount":"10.00","currency":"USD","executedAt":"2026-12-13T15:16:02.123+00:00"}
                ]}
                """);
        assertThat(result.getHeader("Cache-Control")).isEqualTo("no-store");
        assertThat(transport.calls).hasSize(1);
        var call = transport.calls.getFirst();
        var sent = call.request();
        assertThat(sent.path()).isEqualTo("/soap/WS_ConsultaTransferencia");
        assertThat(sent.soapAction()).isEqualTo(
                "urn:bancointernacional:arquetipo:core:consulta-transferencia:v1:WS_ConsultaTransferencia");
        assertThat(sent.contentType()).isEqualTo(SOAP_CONTENT_TYPE);
        assertThat(sent.correlationId()).isEqualTo(correlationId);
        assertThat(call.loggingCorrelationId()).isEqualTo(correlationId);
        Element payload = validatePayload(sent, QUERY, schemas);
        assertThat(SoapXml.nameOf(payload)).isEqualTo(QUERY.requestName());
        assertThat(SoapXml.children(payload)).extracting(Element::getTextContent)
                .containsExactly("00001234", "2026-12-13");
    }

    @Test
    void rechazaEntradaRestInvalidaSinInvocarAlConectorIT() throws Exception {
        // Arrange
        var transport = new RecordingTransport(request -> {
            throw new AssertionError("La validación debe preceder a la invocación SOAP");
        });
        var mvc = mvc(transport, schemas());
        String valid = new String(resource(INTERBANK_JSON), UTF_8);
        String id = "demo-peticion-001";
        List<MockHttpServletRequestBuilder> invalidRequests = List.of(
                transfer(resource("examples/json/transferencia-invalida.json"), id),
                transfer(valid.replace("\"00001234\"", "1234").getBytes(UTF_8), id),
                transfer(valid.replace("\"125.50\"", "125.50").getBytes(UTF_8), id),
                transfer("{".getBytes(UTF_8), id),
                post(PATH).contentType(MediaType.TEXT_PLAIN).content(valid).header(CORRELATION_ID, id),
                get(PATH + "?sourceAccount=00001234").header(CORRELATION_ID, id),
                get(PATH).param("sourceAccount[]", "00001234").param("date", "2026-12-13").header(CORRELATION_ID, id),
                get(PATH).param("sourceAccount", "00001234", "00001234").param("date", "2026-12-13")
                        .header(CORRELATION_ID, id),
                get(PATH + "?sourceAccount=00001234&date=2026-02-30").header(CORRELATION_ID, id));

        // Act
        List<MockHttpServletResponse> results = new ArrayList<>();
        for (var invalid : invalidRequests) {
            results.add(mvc.perform(invalid).andReturn().getResponse());
        }

        // Assert
        for (var result : results) {
            assertResponse(result, 400, MediaType.APPLICATION_PROBLEM_JSON, id, """
                    {
                      "type":"urn:bancointernacional:arquetipo:core-adapter:problem:invalid-request",
                      "title":"Solicitud inválida",
                      "status":400,
                      "detail":"Completa los campos obligatorios y verifica su formato.",
                      "reasonCode":"INVALID_REQUEST",
                      "correlationId":"demo-peticion-001"
                    }
                    """);
        }
        assertThat(transport.calls).isEmpty();
        assertThat(MDC.get("correlationId")).isNull();
    }

    private static MockMvc mvc(RecordingTransport transport, SoapSchemas schemas) {
        var connector = connector(transport, schemas);
        return MockMvcBuilders.standaloneSetup(new TransfersController(new ExecuteTransfer(connector), new QueryTransfers(connector)))
                .setControllerAdvice(new RestErrorHandler()).addFilters(new CorrelationFilter()).build();
    }

    private static MockHttpServletRequestBuilder transfer(byte[] body, String correlationId) {
        return post(PATH).contentType(MediaType.APPLICATION_JSON).header(CORRELATION_ID, correlationId).content(body);
    }

    private static void assertResponse(MockHttpServletResponse result, int status, MediaType contentType,
                                       String correlationId, String expectedJson) {
        var json = new JsonMapper();
        assertThat(result.getStatus()).isEqualTo(status);
        assertThat(result.getHeader(CORRELATION_ID)).isEqualTo(correlationId);
        assertThat(MediaType.parseMediaType(result.getContentType())).isEqualTo(contentType);
        assertThat(json.readTree(result.getContentAsByteArray())).isEqualTo(json.readTree(expectedJson));
    }
}
