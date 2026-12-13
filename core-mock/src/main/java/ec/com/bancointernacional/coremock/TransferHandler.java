package ec.com.bancointernacional.coremock;

import org.w3c.dom.Element;

import java.math.BigDecimal;
import java.util.concurrent.TimeUnit;

import static ec.com.bancointernacional.coremock.SoapHandler.soapResponse;
import static ec.com.bancointernacional.coremock.SoapXml.field;
import static ec.com.bancointernacional.coremock.SoapXml.optionalText;
import static ec.com.bancointernacional.coremock.SoapXml.text;

record TransferHandler(SoapContract contract, CoreLedger ledger, Scenario scenario, long delayMs)
        implements SoapHandler.Operation {

    @Override
    public SoapHandler.Result respond(Element payload) {
        if (scenario == Scenario.GENERAL_ERROR) {
            return new SoapHandler.Result(soapResponse(200, responseXml("99", null)), "99");
        }

        var transfer = new CoreLedger.Transfer(text(payload, "cuentaOrigen"), text(payload, "cuentaDestino"),
                optionalText(payload, "codigoBancoDestino"), new BigDecimal(text(payload, "importe").trim()));
        String reference = ledger.register(transfer);
        var response = soapResponse(200, responseXml("00", reference));
        if (scenario == Scenario.AMBIGUOUS_TIMEOUT) {
            return new SoapHandler.Result(response.withDelay(TimeUnit.MILLISECONDS, delayMs), "00_DEMORADO");
        }
        return new SoapHandler.Result(response, "00");
    }

    private String responseXml(String code, String reference) {
        return SoapXml.response(contract, response -> {
            field(response, "codigoRespuesta", code);
            if (reference != null) {
                field(response, "referenciaCore", reference);
            }
        });
    }

    enum Scenario {
        SUCCESS, GENERAL_ERROR, AMBIGUOUS_TIMEOUT
    }
}
