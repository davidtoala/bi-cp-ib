package ec.com.bancointernacional.coremock;

import org.w3c.dom.Element;
import org.xml.sax.SAXException;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.regex.Pattern;

import static ec.com.bancointernacional.coremock.SoapHandler.soapResponse;
import static ec.com.bancointernacional.coremock.SoapXml.businessChild;
import static ec.com.bancointernacional.coremock.SoapXml.field;
import static ec.com.bancointernacional.coremock.SoapXml.text;

record QueryHandler(SoapContract contract, CoreLedger ledger, boolean queryError) implements SoapHandler.Operation {
    private static final Pattern CALENDAR_DAY = Pattern.compile("[0-9]{4}-[0-9]{2}-[0-9]{2}");

    @Override
    public SoapHandler.Result respond(Element payload) throws SAXException {
        var day = calendarDay(text(payload, "fecha").trim());
        if (queryError) {
            return new SoapHandler.Result(
                    soapResponse(500, SoapXml.fault("Server", "Error técnico al consultar transferencias.")),
                    "SOAP_FAULT_SERVER");
        }

        var debits = ledger.find(text(payload, "cuentaOrigen"), day);
        String xml = SoapXml.response(contract, response -> {
            Element transfers = businessChild(response, "transferencias");
            for (CoreLedger.Debit debit : debits) {
                writeDebit(businessChild(transfers, "transferencia"), debit);
            }
        });
        return new SoapHandler.Result(soapResponse(200, xml), debits.isEmpty() ? "SIN_REGISTROS" : "CON_REGISTROS");
    }

    private static void writeDebit(Element record, CoreLedger.Debit debit) {
        var transfer = debit.transfer();
        field(record, "referenciaCore", debit.reference());
        field(record, "cuentaOrigen", transfer.sourceAccount());
        field(record, "cuentaDestino", transfer.destinationAccount());
        transfer.bankCode().ifPresent(code -> field(record, "codigoBancoDestino", code));
        field(record, "importe", transfer.amount().toPlainString());
        field(record, "moneda", CoreLedger.CURRENCY);
        field(record, "fechaHoraEjecucion", timestamp(debit.executionTime()));
    }

    private static LocalDate calendarDay(String value) throws SAXException {
        if (!CALENDAR_DAY.matcher(value).matches()) {
            throw new SAXException("La fecha debe usar AAAA-MM-DD");
        }
        try {
            return LocalDate.parse(value);
        } catch (DateTimeParseException invalid) {
            throw new SAXException("Fecha de consulta inválida", invalid);
        }
    }

    private static String timestamp(OffsetDateTime time) {
        // xs:dateTime representa desplazamientos con precisión de minutos.
        if (time.getOffset().getTotalSeconds() % 60 != 0) {
            time = time.withOffsetSameInstant(ZoneOffset.UTC);
        }
        return time.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
    }
}
