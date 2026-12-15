package ec.com.bancointernacional.coreconnector.infrastructure.soap;

import ec.com.bancointernacional.coreconnector.domain.ConnectorFault;
import ec.com.bancointernacional.coreconnector.domain.ConnectorFault.DispatchStatus;
import org.junit.jupiter.api.Test;
import org.xml.sax.SAXException;

import java.util.Optional;

import static ec.com.bancointernacional.coreconnector.TestFixtures.example;
import static ec.com.bancointernacional.coreconnector.TestFixtures.soapFixture;
import static ec.com.bancointernacional.coreconnector.domain.ConnectorFault.Code.INVALID_SOAP_OPERATION;
import static ec.com.bancointernacional.coreconnector.domain.CoreOperation.QUERY;
import static ec.com.bancointernacional.coreconnector.domain.CoreOperation.TRANSFER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

class SoapXmlTest {

    @Test
    void rechazaOperacionEnElBodyDistintaDeLaRuta() throws Exception {
        // Arrange
        SoapContract contract = SoapContract.forPath("/soap/WS_ConsultaTransferencia");
        String action = "urn:bancointernacional:arquetipo:core:consulta-transferencia:v1:WS_ConsultaTransferencia";
        byte[] transfer = example("WS_Transferencia/transferencia_req.xml");

        // Act
        Optional<ConnectorFault> result = SoapXml.validate(contract, action, transfer);

        // Assert
        assertThat(contract.operation()).isEqualTo(QUERY);
        assertThat(result).hasValueSatisfying(fault -> {
            assertThat(fault.code()).isEqualTo(INVALID_SOAP_OPERATION);
            assertThat(fault.dispatchStatus()).isEqualTo(DispatchStatus.NOT_SENT);
            assertThat(fault.retryAt()).isEmpty();
        });
    }

    @Test
    void rechazaDtdAntesDeValidarLaIdentidadSoap() throws Exception {
        // Arrange
        SoapContract contract = SoapContract.forOperation(TRANSFER);
        byte[] withDoctype = soapFixture("con-doctype.xml");

        // Act
        Throwable failure = catchThrowable(() -> SoapXml.validate(contract, null, withDoctype));

        // Assert
        assertThat(failure).isInstanceOf(SAXException.class);
    }
}
