package ec.com.bancointernacional.coreconnector.infrastructure.soap;

import ec.com.bancointernacional.coreconnector.domain.ConnectorFault;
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
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static ec.com.bancointernacional.coreconnector.domain.ConnectorFault.Code.INVALID_SOAP_OPERATION;
import static ec.com.bancointernacional.coreconnector.infrastructure.soap.SoapContract.SOAP_NAMESPACE;

public final class SoapXml {

    private static final QName ENVELOPE = new QName(SOAP_NAMESPACE, "Envelope");
    private static final QName HEADER = new QName(SOAP_NAMESPACE, "Header");
    private static final QName BODY = new QName(SOAP_NAMESPACE, "Body");
    private static final DocumentBuilderFactory FACTORY = createFactory();

    private SoapXml() {
    }

    public static Optional<ConnectorFault> validate(SoapContract contract, String action, byte[] bytes)
            throws SAXException, IOException {
        Document document = parse(bytes);
        if (contract.matchesAction(action)
                && bodyElement(document).map(SoapXml::nameOf).filter(contract.requestElement()::equals).isPresent()) {
            return Optional.empty();
        }
        return Optional.of(ConnectorFault.withoutRetryAt(INVALID_SOAP_OPERATION));
    }

    public static Document parse(byte[] bytes) throws SAXException, IOException {
        DocumentBuilder builder = newBuilder();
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

        InputSource xml = new InputSource(new ByteArrayInputStream(bytes));
        xml.setEncoding(StandardCharsets.UTF_8.name());
        return builder.parse(xml);
    }

    public static Optional<Element> bodyElement(Document document) {
        Element root = document.getDocumentElement();
        if (!ENVELOPE.equals(nameOf(root))) {
            return Optional.empty();
        }

        List<Element> children = elementChildren(root);
        int bodyIndex = !children.isEmpty() && HEADER.equals(nameOf(children.getFirst())) ? 1 : 0;
        if (children.size() <= bodyIndex || !BODY.equals(nameOf(children.get(bodyIndex)))) {
            return Optional.empty();
        }
        for (Element extension : children.subList(bodyIndex + 1, children.size())) {
            QName name = nameOf(extension);
            if (name.getNamespaceURI().isEmpty() || HEADER.equals(name) || BODY.equals(name)) {
                return Optional.empty();
            }
        }

        List<Element> entries = elementChildren(children.get(bodyIndex));
        return entries.size() == 1 ? Optional.of(entries.getFirst()) : Optional.empty();
    }

    public static QName nameOf(Element element) {
        return new QName(element.getNamespaceURI(), element.getLocalName());
    }

    private static List<Element> elementChildren(Element parent) {
        List<Element> children = new ArrayList<>();
        for (Node child = parent.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (child instanceof Element element) {
                children.add(element);
            } else if ((child.getNodeType() == Node.TEXT_NODE || child.getNodeType() == Node.CDATA_SECTION_NODE)
                    && !child.getNodeValue().trim().isEmpty()) {
                return List.of();
            }
        }
        return children;
    }

    private static DocumentBuilderFactory createFactory() {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newDefaultInstance();
            factory.setNamespaceAware(true);
            factory.setXIncludeAware(false);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            return factory;
        } catch (ParserConfigurationException error) {
            throw new IllegalStateException("No se pudo configurar el lector SOAP", error);
        }
    }

    private static synchronized DocumentBuilder newBuilder() {
        try {
            return FACTORY.newDocumentBuilder();
        } catch (ParserConfigurationException error) {
            throw new IllegalStateException("No se pudo crear el lector SOAP", error);
        }
    }
}
