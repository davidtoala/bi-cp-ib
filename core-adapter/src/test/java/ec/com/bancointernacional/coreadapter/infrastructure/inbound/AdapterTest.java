package ec.com.bancointernacional.coreadapter.infrastructure.inbound;

import ec.com.bancointernacional.coreadapter.application.CoreFailure;
import ec.com.bancointernacional.coreadapter.application.ExecuteTransfer;
import ec.com.bancointernacional.coreadapter.application.ExecutionResult;
import ec.com.bancointernacional.coreadapter.application.QueryTransfers;
import ec.com.bancointernacional.coreadapter.domain.TransferInstruction;
import ec.com.bancointernacional.coreadapter.domain.UsdAmount;
import ec.com.bancointernacional.coreadapter.infrastructure.outbound.ConnectorTransport;
import ec.com.bancointernacional.coreadapter.infrastructure.outbound.SoapRequestMapper;
import ec.com.bancointernacional.coreadapter.infrastructure.outbound.SoapXml;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Element;
import tools.jackson.databind.json.JsonMapper;

import java.net.SocketTimeoutException;

import static ec.com.bancointernacional.coreadapter.infrastructure.inbound.AdapterFixtures.connector;
import static ec.com.bancointernacional.coreadapter.infrastructure.inbound.AdapterFixtures.connectorFault;
import static ec.com.bancointernacional.coreadapter.infrastructure.inbound.AdapterFixtures.resource;
import static ec.com.bancointernacional.coreadapter.infrastructure.inbound.AdapterFixtures.schemas;
import static ec.com.bancointernacional.coreadapter.infrastructure.inbound.AdapterFixtures.soapResponse;
import static ec.com.bancointernacional.coreadapter.infrastructure.inbound.AdapterFixtures.validatePayload;
import static ec.com.bancointernacional.coreadapter.infrastructure.outbound.SoapOperation.TRANSFER;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

class AdapterTest {
    private static final String TRANSFER_ID = "demo-transferencia-001";
    private static final String QUERY_ID = "demo-consulta-001";

    @Test
    void mapeaTransferenciaInternaSinCodigoDeBanco() throws Exception {
        // Arrange
        var data = new JsonMapper().readTree("""
                {"sourceAccount":"00001234","destinationAccount":"00102030","amount":"125.50","currency":"USD"}
                """);
        var instruction = TransferInput.instruction(data);
        var mapper = new SoapRequestMapper();
        var schemas = schemas();

        // Act
        var request = mapper.transfer(instruction, TRANSFER_ID);
        var element = validatePayload(request, TRANSFER, schemas);

        // Assert
        assertThat(SoapXml.nameOf(element)).isEqualTo(TRANSFER.requestName());
        assertThat(SoapXml.children(element)).extracting(Element::getLocalName)
                .containsExactly("cuentaOrigen", "cuentaDestino", "importe", "moneda");
        assertThat(SoapXml.children(element)).extracting(Element::getTextContent)
                .containsExactly("00001234", "00102030", "125.50", "USD");
    }

    @Test
    void rechazaImporteCero() {
        // Arrange
        String importe = "0.00";

        // Act
        Throwable failure = catchThrowable(() -> UsdAmount.fromText(importe));

        // Assert
        assertThat(failure).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rechazaImporteConTresDecimales() {
        // Arrange
        String importe = "125.501";

        // Act
        Throwable failure = catchThrowable(() -> UsdAmount.fromText(importe));

        // Assert
        assertThat(failure).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void clasificaCodigo99ComoUnknown() throws Exception {
        // Arrange
        var response = soapResponse(200, resource("soap/transferencia-99.xml"));
        var useCase = new ExecuteTransfer(connector(request -> response, schemas()));
        var instruction = interbankInstruction();

        // Act
        var result = useCase.execute(instruction, TRANSFER_ID);
        var problem = RestProblem.execution((ExecutionResult.Unknown) result, TRANSFER_ID);

        // Assert
        assertThat(problem.status()).isEqualTo(500);
        assertThat(problem.outcome()).isEqualTo("UNKNOWN");
        assertThat(problem.reasonCode()).isEqualTo("CORE_GENERAL_ERROR");
        assertThat(problem.coreCode()).isEqualTo("99");
    }

    @Test
    void mapeaCuotaDeConsultaConRetryAt() throws Exception {
        // Arrange
        var response = soapResponse(500, connectorFault("CORE_TPS_QUOTA_EXCEEDED"));
        var useCase = new QueryTransfers(connector(request -> response, schemas()));
        var query = TransferInput.query("00001234", "2026-12-13");
        var json = new JsonMapper();

        // Act
        var failure = catchThrowableOfType(CoreFailure.class, () -> useCase.execute(query, QUERY_ID));
        var problem = RestProblem.query(failure, QUERY_ID);
        var body = json.valueToTree(problem);

        // Assert
        assertThat(problem.status()).isEqualTo(429);
        assertThat(problem.reasonCode()).isEqualTo("CORE_TPS_QUOTA_EXCEEDED");
        assertThat(problem.retryAt()).isEqualTo("2026-12-13T10:15:01-05:00");
        assertThat(body.has("outcome")).isFalse();
    }

    @Test
    void clasificaFaultTemporalIncompletoComoRespuestaInvalida() throws Exception {
        // Arrange
        String canonical = new String(connectorFault("CORE_NIGHT_WINDOW"), UTF_8);
        String incomplete = canonical.replaceFirst("<cc:retryAt>[^<]+</cc:retryAt>", "");
        var response = soapResponse(500, incomplete.getBytes(UTF_8));
        var useCase = new ExecuteTransfer(connector(request -> response, schemas()));
        var instruction = interbankInstruction();

        // Act
        var result = useCase.execute(instruction, TRANSFER_ID);
        var problem = RestProblem.execution((ExecutionResult.Unknown) result, TRANSFER_ID);

        // Assert
        assertThat(problem.status()).isEqualTo(502);
        assertThat(problem.outcome()).isEqualTo("UNKNOWN");
        assertThat(problem.reasonCode()).isEqualTo("INVALID_SOAP_RESPONSE");
        assertThat(problem.retryAt()).isNull();
    }

    @Test
    void mapeaOperacionSoapIncompatibleComoNotSent() throws Exception {
        // Arrange
        var response = soapResponse(500, resource("soap/operacion-incompatible.xml"));
        var useCase = new ExecuteTransfer(connector(request -> response, schemas()));
        var instruction = interbankInstruction();

        // Act
        var result = useCase.execute(instruction, TRANSFER_ID);
        var problem = RestProblem.execution((ExecutionResult.NotSent) result, TRANSFER_ID);

        // Assert
        assertThat(problem.status()).isEqualTo(500);
        assertThat(problem.outcome()).isEqualTo("NOT_SENT");
        assertThat(problem.reasonCode()).isEqualTo("INVALID_SOAP_OPERATION");
        assertThat(problem.retryAt()).isNull();
    }

    @Test
    void devuelveListaVaciaEnConsultaValida() throws Exception {
        // Arrange
        var response = soapResponse(200, resource("soap/consulta-vacia.xml"));
        var useCase = new QueryTransfers(connector(request -> response, schemas()));
        var query = TransferInput.query("00001234", "2026-12-13");

        // Act
        var transfers = useCase.execute(query, QUERY_ID);

        // Assert
        assertThat(transfers).isEmpty();
    }

    @Test
    void clasificaTimeoutLocalSinReenvio() throws Exception {
        // Arrange
        var transport = new AdapterFixtures.RecordingTransport(request -> {
            throw new ConnectorTransport.ResponseTimeout(new SocketTimeoutException("Espera simulada"));
        });
        var useCase = new ExecuteTransfer(connector(transport, schemas()));
        var instruction = interbankInstruction();

        // Act
        var result = useCase.execute(instruction, TRANSFER_ID);
        var problem = RestProblem.execution((ExecutionResult.Unknown) result, TRANSFER_ID);

        // Assert
        assertThat(problem.status()).isEqualTo(504);
        assertThat(problem.outcome()).isEqualTo("UNKNOWN");
        assertThat(problem.reasonCode()).isEqualTo("CONNECTOR_RESPONSE_TIMEOUT");
        assertThat(problem.retryAt()).isNull();
        assertThat(transport.calls).hasSize(1);
    }

    private static TransferInstruction interbankInstruction() throws Exception {
        return TransferInput.instruction(new JsonMapper().readTree(resource("examples/executeTransfer/transferencia_interbancaria_req.json")));
    }
}
