package ec.com.bancointernacional.transferexecutor.adapters.out.http;

import java.io.IOException;

public interface RestExchange {
    Response send(Method method, String path, String correlationId, Object body) throws IOException;

    enum Method { POST, PUT }

    record Response(int status, String contentType, String correlationId, String location, byte[] body) {
    }

    final class ResponseTimeout extends IOException {
        public ResponseTimeout(IOException cause) {
            super(cause);
        }
    }
}
