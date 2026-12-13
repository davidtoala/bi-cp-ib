package ec.com.bancointernacional.coreadapter.infrastructure.outbound;

import javax.xml.namespace.QName;

public enum SoapOperation {
    TRANSFER("WS_Transferencia", "urn:bancointernacional:arquetipo:core:transferencia:v1"),
    QUERY("WS_ConsultaTransferencia", "urn:bancointernacional:arquetipo:core:consulta-transferencia:v1");

    private final String name;
    private final String namespace;

    SoapOperation(String name, String namespace) {
        this.name = name;
        this.namespace = namespace;
    }

    public QName requestName() {
        return new QName(namespace, name);
    }

    public QName responseName() {
        return new QName(namespace, name + "Response");
    }

    public String wsdlFile() {
        return name + ".wsdl";
    }

    public String path() {
        return "/soap/" + name;
    }

    public String action() {
        return namespace + ":" + name;
    }
}
