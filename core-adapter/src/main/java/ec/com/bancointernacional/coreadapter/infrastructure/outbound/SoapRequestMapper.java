package ec.com.bancointernacional.coreadapter.infrastructure.outbound;

import ec.com.bancointernacional.coreadapter.domain.TransferInstruction;
import ec.com.bancointernacional.coreadapter.domain.TransferQuery;
import ec.com.bancointernacional.coreadapter.domain.UsdAmount;

import javax.xml.stream.XMLOutputFactory;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamWriter;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

import static ec.com.bancointernacional.coreadapter.infrastructure.outbound.SoapXml.ENVELOPE_NAMESPACE;

public final class SoapRequestMapper {
    private static final String CONTENT_TYPE = "text/xml; charset=UTF-8";
    private static final String ENCODING = StandardCharsets.UTF_8.name();

    public ConnectorTransport.Request transfer(TransferInstruction instruction, String correlationId) {
        return render(SoapOperation.TRANSFER, correlationId, xml -> {
            field(xml, "cuentaOrigen", instruction.sourceAccount().value());
            field(xml, "cuentaDestino", instruction.destinationAccount().value());
            if (instruction.destinationBankCode().isPresent()) {
                field(xml, "codigoBancoDestino", instruction.destinationBankCode().orElseThrow().value());
            }
            field(xml, "importe", instruction.amount().toPlainString());
            field(xml, "moneda", UsdAmount.CURRENCY);
        });
    }

    public ConnectorTransport.Request query(TransferQuery query, String correlationId) {
        return render(SoapOperation.QUERY, correlationId, xml -> {
            field(xml, "cuentaOrigen", query.sourceAccount().value());
            field(xml, "fecha", query.date().toString());
        });
    }

    private static ConnectorTransport.Request render(SoapOperation operation, String correlationId, Fields fields) {
        var bytes = new ByteArrayOutputStream();
        var requestName = operation.requestName();
        try {
            var xml = XMLOutputFactory.newDefaultFactory().createXMLStreamWriter(bytes, ENCODING);
            xml.writeStartDocument(ENCODING, "1.0");
            xml.writeStartElement("s", "Envelope", ENVELOPE_NAMESPACE);
            xml.writeNamespace("s", ENVELOPE_NAMESPACE);
            xml.writeStartElement("s", "Body", ENVELOPE_NAMESPACE);
            xml.writeStartElement(requestName.getLocalPart());
            xml.writeDefaultNamespace(requestName.getNamespaceURI());
            fields.write(xml);
            xml.writeEndDocument();
            xml.close();
        } catch (XMLStreamException failure) {
            throw new IllegalStateException("No se pudo escribir la solicitud SOAP", failure);
        }
        return new ConnectorTransport.Request(operation.path(), operation.action(), CONTENT_TYPE, correlationId,
                bytes.toByteArray());
    }

    private static void field(XMLStreamWriter xml, String name, String value) throws XMLStreamException {
        xml.writeStartElement(name);
        // La referencia de carácter conserva los retornos de carro tras la normalización XML.
        int start = 0;
        for (int end = value.indexOf('\r'); end >= 0; end = value.indexOf('\r', start)) {
            xml.writeCharacters(value.substring(start, end));
            xml.writeEntityRef("#xD");
            start = end + 1;
        }
        xml.writeCharacters(value.substring(start));
        xml.writeEndElement();
    }

    @FunctionalInterface
    private interface Fields {
        void write(XMLStreamWriter xml) throws XMLStreamException;
    }
}
