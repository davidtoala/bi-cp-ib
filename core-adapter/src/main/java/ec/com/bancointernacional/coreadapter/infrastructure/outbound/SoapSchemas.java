package ec.com.bancointernacional.coreadapter.infrastructure.outbound;

import org.w3c.dom.Element;
import org.xml.sax.SAXException;

import javax.xml.XMLConstants;
import javax.xml.transform.dom.DOMSource;
import javax.xml.validation.Schema;
import javax.xml.validation.SchemaFactory;
import java.io.IOException;
import java.io.InputStream;
import java.util.Map;

public final class SoapSchemas {
    private final Map<SoapOperation, Schema> schemas;

    public SoapSchemas(InputStream transferWsdl, InputStream queryWsdl) throws IOException, SAXException {
        schemas = Map.of(SoapOperation.TRANSFER, readSchema(transferWsdl), SoapOperation.QUERY, readSchema(queryWsdl));
    }

    private static Schema readSchema(InputStream wsdl) throws IOException, SAXException {
        var document = SoapXml.parse(wsdl, null);
        var nodes = document.getElementsByTagNameNS(XMLConstants.W3C_XML_SCHEMA_NS_URI, "schema");
        if (nodes.getLength() != 1) {
            throw new SAXException("El WSDL debe declarar un esquema de negocio");
        }
        var factory = SchemaFactory.newDefaultInstance();
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        factory.setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        return factory.newSchema(new DOMSource(nodes.item(0)));
    }

    public void validate(SoapOperation operation, Element payload) throws IOException, SAXException {
        var validator = schemas.get(operation).newValidator();
        validator.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        validator.setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        validator.validate(new DOMSource(payload));
    }
}
