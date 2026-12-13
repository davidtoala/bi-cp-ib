package ec.com.bancointernacional.coreadapter.infrastructure.outbound;

import ec.com.bancointernacional.coreadapter.application.CoreFailure;
import ec.com.bancointernacional.coreadapter.domain.AccountNumber;
import ec.com.bancointernacional.coreadapter.domain.BankCode;
import ec.com.bancointernacional.coreadapter.domain.ExecutionEvidence;
import ec.com.bancointernacional.coreadapter.domain.OffsetTimestamp;
import ec.com.bancointernacional.coreadapter.domain.RecordedTransfer;
import ec.com.bancointernacional.coreadapter.domain.UsdAmount;
import org.springframework.http.MediaType;
import org.w3c.dom.DOMException;
import org.w3c.dom.Element;
import org.xml.sax.SAXException;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.DateTimeException;
import java.util.List;
import java.util.function.Function;

import static ec.com.bancointernacional.coreadapter.application.CoreFailure.Reason.INVALID_SOAP_RESPONSE;
import static ec.com.bancointernacional.coreadapter.infrastructure.outbound.SoapXml.field;
import static ec.com.bancointernacional.coreadapter.infrastructure.outbound.SoapXml.optionalText;
import static ec.com.bancointernacional.coreadapter.infrastructure.outbound.SoapXml.require;

public final class SoapResponseMapper {
    private final SoapSchemas schemas;

    public SoapResponseMapper(SoapSchemas schemas) {
        this.schemas = schemas;
    }

    public ExecutionEvidence transfer(ConnectorTransport.Response response) {
        return read(response, SoapOperation.TRANSFER, payload -> new ExecutionEvidence(
                ExecutionEvidence.Code.fromValue(field(payload, "codigoRespuesta")),
                optionalText(payload, "referenciaCore")));
    }

    public List<RecordedTransfer> query(ConnectorTransport.Response response) {
        return read(response, SoapOperation.QUERY, payload -> {
            Element transfers = SoapXml.children(payload).getFirst();
            return SoapXml.children(transfers).stream().map(SoapResponseMapper::recordedTransfer).toList();
        });
    }

    private <T> T read(ConnectorTransport.Response response, SoapOperation operation, Function<Element, T> map) {
        try {
            require(response.contentType() != null);
            MediaType contentType = MediaType.parseMediaType(response.contentType());
            require(contentType.getType().equalsIgnoreCase("text") && contentType.getSubtype().equalsIgnoreCase("xml"));
            Element payload = SoapXml.bodyElement(new ByteArrayInputStream(response.body()), contentType.getCharset());
            var name = SoapXml.nameOf(payload);
            if (name.equals(SoapXml.FAULT)) {
                require(response.status() == 500);
                throw SoapFaultReader.read(payload);
            }
            require(response.status() == 200 && name.equals(operation.responseName()));
            schemas.validate(operation, payload);
            return map.apply(payload);
        } catch (IOException | SAXException | IllegalArgumentException | DateTimeException | DOMException invalid) {
            throw new CoreFailure(INVALID_SOAP_RESPONSE);
        }
    }

    private static RecordedTransfer recordedTransfer(Element record) {
        return new RecordedTransfer(field(record, "referenciaCore"),
                new AccountNumber(field(record, "cuentaOrigen")), new AccountNumber(field(record, "cuentaDestino")),
                optionalText(record, "codigoBancoDestino").map(BankCode::new),
                new UsdAmount(new BigDecimal(field(record, "importe").trim())),
                new OffsetTimestamp(field(record, "fechaHoraEjecucion").trim()));
    }
}
