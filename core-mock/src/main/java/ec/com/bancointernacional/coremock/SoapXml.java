package ec.com.bancointernacional.coremock;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.SAXParseException;
import org.xml.sax.helpers.DefaultHandler;

import javax.xml.XMLConstants;
import javax.xml.namespace.QName;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.transform.TransformerException;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

final class SoapXml {
    private static final String SOAP = "http://schemas.xmlsoap.org/soap/envelope/";
    private static final QName ENVELOPE = new QName(SOAP, "Envelope");
    private static final QName HEADER = new QName(SOAP, "Header");
    private static final QName BODY = new QName(SOAP, "Body");
    private static final DocumentBuilderFactory DOCUMENTS = documentFactory();

    private SoapXml() {
    }

    static Document parse(InputStream xml, String encoding) throws SAXException, IOException {
        var builder = newBuilder();
        builder.setErrorHandler(new DefaultHandler() {
            @Override
            public void error(SAXParseException error) throws SAXException {
                throw error;
            }

            @Override
            public void fatalError(SAXParseException error) throws SAXException {
                throw error;
            }
        });
        var input = new InputSource(xml);
        input.setEncoding(encoding);
        return builder.parse(input);
    }

    static Element payload(byte[] xml) throws SAXException, IOException {
        Element envelope = parse(new ByteArrayInputStream(xml), StandardCharsets.UTF_8.name()).getDocumentElement();
        if (!ENVELOPE.equals(nameOf(envelope))) {
            throw new SAXException("Se esperaba un Envelope SOAP 1.1");
        }
        List<Element> parts = children(envelope);
        int bodyIndex = !parts.isEmpty() && HEADER.equals(nameOf(parts.getFirst())) ? 1 : 0;
        if (parts.size() <= bodyIndex || !BODY.equals(nameOf(parts.get(bodyIndex)))) {
            throw new SAXException("Se esperaba un Body SOAP 1.1");
        }
        for (Element extension : parts.subList(bodyIndex + 1, parts.size())) {
            QName name = nameOf(extension);
            if (name.getNamespaceURI().isEmpty() || SOAP.equals(name.getNamespaceURI())) {
                throw new SAXException("Extensión de Envelope inválida");
            }
        }
        List<Element> entries = children(parts.get(bodyIndex));
        if (entries.size() != 1) {
            throw new SAXException("El Body debe contener una operación");
        }
        return entries.getFirst();
    }

    static QName nameOf(Element element) {
        return new QName(element.getNamespaceURI(), element.getLocalName());
    }

    static String text(Element parent, String name) {
        return parent.getElementsByTagNameNS(parent.getNamespaceURI(), name).item(0).getTextContent();
    }

    static Optional<String> optionalText(Element parent, String name) {
        return Optional.ofNullable(parent.getElementsByTagNameNS(parent.getNamespaceURI(), name).item(0))
                .map(Node::getTextContent);
    }

    static String response(SoapContract contract, Consumer<Element> writeBusinessFields) {
        Element body = newBody();
        QName operation = contract.operation();
        Element payload = append(body, operation.getNamespaceURI(), "m:" + operation.getLocalPart() + "Response");
        writeBusinessFields.accept(payload);
        return serialize(body.getOwnerDocument());
    }

    static String fault(String code, String message) {
        Element body = newBody();
        Element fault = append(body, SOAP, "s:Fault");
        append(fault, null, "faultcode").setTextContent("s:" + code);
        append(fault, null, "faultstring").setTextContent(message);
        return serialize(body.getOwnerDocument());
    }

    static Element businessChild(Element parent, String name) {
        return append(parent, parent.getNamespaceURI(), "m:" + name);
    }

    static void field(Element parent, String name, String value) {
        businessChild(parent, name).setTextContent(value);
    }

    private static List<Element> children(Element parent) throws SAXException {
        List<Element> elements = new ArrayList<>();
        for (Node child = parent.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (child instanceof Element element) {
                elements.add(element);
            } else if ((child.getNodeType() == Node.TEXT_NODE || child.getNodeType() == Node.CDATA_SECTION_NODE)
                    && !child.getNodeValue().trim().isEmpty()) {
                throw new SAXException("Texto fuera de un elemento SOAP");
            }
        }
        return elements;
    }

    private static Element newBody() {
        Document document = newBuilder().newDocument();
        Element envelope = document.createElementNS(SOAP, "s:Envelope");
        document.appendChild(envelope);
        return append(envelope, SOAP, "s:Body");
    }

    private static Element append(Element parent, String namespace, String name) {
        Element element = parent.getOwnerDocument().createElementNS(namespace, name);
        parent.appendChild(element);
        return element;
    }

    private static String serialize(Document document) {
        try {
            var factory = TransformerFactory.newDefaultInstance();
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_STYLESHEET, "");
            var output = new StringWriter();
            factory.newTransformer().transform(new DOMSource(document), new StreamResult(output));
            return output.toString();
        } catch (TransformerException error) {
            throw new IllegalStateException("No se pudo construir la respuesta SOAP", error);
        }
    }

    private static DocumentBuilderFactory documentFactory() {
        try {
            var factory = DocumentBuilderFactory.newDefaultInstance();
            factory.setNamespaceAware(true);
            factory.setXIncludeAware(false);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            return factory;
        } catch (ParserConfigurationException error) {
            throw new IllegalStateException("No se pudo configurar el lector SOAP", error);
        }
    }

    private static synchronized DocumentBuilder newBuilder() {
        try {
            return DOCUMENTS.newDocumentBuilder();
        } catch (ParserConfigurationException error) {
            throw new IllegalStateException("No se pudo crear el lector SOAP", error);
        }
    }
}
