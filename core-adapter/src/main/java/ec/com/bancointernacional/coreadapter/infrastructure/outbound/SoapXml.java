package ec.com.bancointernacional.coreadapter.infrastructure.outbound;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.SAXParseException;
import org.xml.sax.helpers.DefaultHandler;

import javax.xml.XMLConstants;
import javax.xml.namespace.QName;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public final class SoapXml {
    static final String ENVELOPE_NAMESPACE = "http://schemas.xmlsoap.org/soap/envelope/";
    private static final QName ENVELOPE = new QName(ENVELOPE_NAMESPACE, "Envelope");
    private static final QName HEADER = new QName(ENVELOPE_NAMESPACE, "Header");
    private static final QName BODY = new QName(ENVELOPE_NAMESPACE, "Body");
    static final QName FAULT = new QName(ENVELOPE_NAMESPACE, "Fault");

    private SoapXml() {
    }

    static Document parse(InputStream xml, Charset charset) throws IOException, SAXException {
        var factory = DocumentBuilderFactory.newDefaultNSInstance();
        try {
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);
            var builder = factory.newDocumentBuilder();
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
            var source = new InputSource(xml);
            if (charset != null) {
                source.setEncoding(charset.name());
            }
            return builder.parse(source);
        } catch (ParserConfigurationException failure) {
            throw new IllegalStateException("No se pudo inicializar el lector XML", failure);
        }
    }

    public static Element bodyElement(InputStream xml, Charset charset) throws IOException, SAXException {
        Element envelope = parse(xml, charset).getDocumentElement();
        require(nameOf(envelope).equals(ENVELOPE));
        List<Element> parts = children(envelope);
        require(!parts.isEmpty() && parts.size() <= 2 && nameOf(parts.getLast()).equals(BODY));
        require(parts.size() == 1 || nameOf(parts.getFirst()).equals(HEADER));
        List<Element> body = children(parts.getLast());
        require(body.size() == 1);
        return body.getFirst();
    }

    public static QName nameOf(Element element) {
        return new QName(element.getNamespaceURI(), element.getLocalName());
    }

    public static List<Element> children(Element parent) {
        List<Element> elements = new ArrayList<>();
        for (Node node = parent.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (node instanceof Element element) {
                elements.add(element);
            } else if (node.getNodeType() == Node.TEXT_NODE || node.getNodeType() == Node.CDATA_SECTION_NODE) {
                require(isXmlWhitespace(node.getNodeValue()));
            }
        }
        return elements;
    }

    static Optional<String> optionalText(Element parent, String name) {
        var childName = new QName(parent.getNamespaceURI(), name);
        return children(parent).stream().filter(child -> nameOf(child).equals(childName))
                .findFirst().map(SoapXml::text);
    }

    static String field(Element parent, String name) {
        return optionalText(parent, name).orElseThrow(() -> new IllegalArgumentException("Falta un campo SOAP"));
    }

    static String text(Element field) {
        for (Node node = field.getFirstChild(); node != null; node = node.getNextSibling()) {
            require(!(node instanceof Element));
        }
        return field.getTextContent();
    }

    static boolean isXmlWhitespace(String text) {
        return text.chars().allMatch(c -> c == ' ' || c == '\t' || c == '\r' || c == '\n');
    }

    static void require(boolean valid) {
        if (!valid) {
            throw new IllegalArgumentException("Estructura SOAP inválida");
        }
    }
}
