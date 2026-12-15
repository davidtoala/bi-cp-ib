package ec.com.bancointernacional.coreconnector.infrastructure.soap;

import ec.com.bancointernacional.coreconnector.domain.CoreOperation;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

import javax.xml.XMLConstants;
import javax.xml.transform.dom.DOMSource;
import javax.xml.validation.Schema;
import javax.xml.validation.SchemaFactory;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static ec.com.bancointernacional.coreconnector.TestFixtures.example;
import static ec.com.bancointernacional.coreconnector.TestFixtures.wsdl;
import static org.assertj.core.api.Assertions.assertThat;

class CoreContractTest {

    private static final String WSDL_SOAP = "http://schemas.xmlsoap.org/wsdl/soap/";

    @ParameterizedTest(name = "{1}")
    @MethodSource("contractsAndExamples")
    void validaEjemplosContraElWsdl(CoreOperation operation, String wsdlName, List<String> examples) throws Exception {
        // Arrange
        Document contractDocument = SoapXml.parse(wsdl(wsdlName));
        Element schemaElement = firstElement(contractDocument, XMLConstants.W3C_XML_SCHEMA_NS_URI, "schema");
        SchemaFactory factory = SchemaFactory.newInstance(XMLConstants.W3C_XML_SCHEMA_NS_URI);
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        factory.setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        Schema schema = factory.newSchema(new DOMSource(schemaElement));
        List<Element> payloads = new ArrayList<>();
        for (String filename : examples) {
            payloads.add(SoapXml.bodyElement(SoapXml.parse(example(filename))).orElseThrow());
        }

        // Act
        for (Element payload : payloads) {
            schema.newValidator().validate(new DOMSource(payload));
        }
        SoapContract binding = SoapContract.forOperation(operation);

        // Assert
        assertThat(binding.requestElement()).isEqualTo(SoapXml.nameOf(payloads.getFirst()));
        assertThat(binding.action()).isEqualTo(firstElement(contractDocument, WSDL_SOAP, "operation")
                .getAttribute("soapAction"));
        assertThat(binding.path()).isEqualTo(URI.create(firstElement(contractDocument, WSDL_SOAP, "address")
                .getAttribute("location")).getRawPath());
    }

    private static Element firstElement(Document document, String namespace, String localName) {
        return (Element) document.getElementsByTagNameNS(namespace, localName).item(0);
    }

    static Stream<Arguments> contractsAndExamples() {
        return Stream.of(
                Arguments.of(CoreOperation.TRANSFER, "WS_Transferencia.wsdl", List.of(
                        "WS_Transferencia/transferencia_req.xml",
                        "WS_Transferencia/transferencia_00_res.xml",
                        "WS_Transferencia/transferencia_99_res.xml")),
                Arguments.of(CoreOperation.QUERY, "WS_ConsultaTransferencia.wsdl", List.of(
                        "WS_ConsultaTransferencia/consulta_req.xml",
                        "WS_ConsultaTransferencia/consulta_con_registro_res.xml",
                        "WS_ConsultaTransferencia/consulta_vacia_res.xml"))
        );
    }
}
