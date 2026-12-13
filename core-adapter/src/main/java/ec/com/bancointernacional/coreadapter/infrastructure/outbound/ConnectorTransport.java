package ec.com.bancointernacional.coreadapter.infrastructure.outbound;

import java.io.IOException;

@FunctionalInterface
public interface ConnectorTransport {
    Response send(Request request) throws IOException;

    record Request(String path, String soapAction, String contentType, String correlationId, byte[] body) {
    }

    record Response(int status, String contentType, byte[] body) {
    }

    final class ResponseTimeout extends IOException {
        public ResponseTimeout(IOException cause) {
            super(cause);
        }
    }
}
