package ec.com.bancointernacional.coreconnector.application;

import ec.com.bancointernacional.coreconnector.domain.CoreOperation;

public record CoreRequest(
        CoreOperation operation,
        String destinationPath,
        byte[] body,
        String contentType,
        String soapAction,
        String correlationId
) {
}
