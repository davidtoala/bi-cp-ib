package ec.com.bancointernacional.coremock;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.xml.sax.SAXException;

import javax.xml.XMLConstants;
import javax.xml.namespace.QName;
import javax.xml.transform.dom.DOMSource;
import javax.xml.validation.Schema;
import javax.xml.validation.SchemaFactory;
import java.io.IOException;
import java.net.URI;

record SoapContract(String path, String action, QName operation, Schema schema) {
    private static final String SOAP_BINDING = "http://schemas.xmlsoap.org/wsdl/soap/";

    static SoapContract load(String operationName) throws IOException, SAXException {
        try (var wsdl = SoapContract.class.getResourceAsStream("/soap-contracts/" + operationName + ".wsdl")) {
            if (wsdl == null) {
                throw new IOException("Falta el WSDL de " + operationName);
            }
            Document document = SoapXml.parse(wsdl, null);
            String address = element(document, SOAP_BINDING, "address").getAttribute("location");
            String action = element(document, SOAP_BINDING, "operation").getAttribute("soapAction");
            String namespace = document.getDocumentElement().getAttribute("targetNamespace");

            var factory = SchemaFactory.newDefaultInstance();
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            Schema schema = factory.newSchema(new DOMSource(element(document, XMLConstants.W3C_XML_SCHEMA_NS_URI,
                    "schema")));
            return new SoapContract(URI.create(address).getPath(), action, new QName(namespace, operationName), schema);
        }
    }

    boolean matchesAction(String header) {
        String value = header.strip();
        return action.equals(value) || ('"' + action + '"').equals(value);
    }

    void validate(Element payload) throws SAXException, IOException {
        if (!operation.equals(SoapXml.nameOf(payload))) {
            throw new SAXException("Operación SOAP incompatible");
        }
        var validator = schema.newValidator();
        validator.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        validator.setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        validator.validate(new DOMSource(payload));
    }

    private static Element element(Document document, String namespace, String name) throws SAXException {
        var matches = document.getElementsByTagNameNS(namespace, name);
        if (matches.getLength() != 1) {
            throw new SAXException("El WSDL debe declarar exactamente un elemento " + name);
        }
        return (Element) matches.item(0);
    }
}
