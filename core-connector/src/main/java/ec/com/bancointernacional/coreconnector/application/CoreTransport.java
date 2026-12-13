package ec.com.bancointernacional.coreconnector.application;

import java.io.IOException;

@FunctionalInterface
public interface CoreTransport {

    CoreResponse send(CoreRequest request) throws IOException;

    final class ResponseTimeout extends IOException {

        public ResponseTimeout(IOException cause) {
            super(cause);
        }
    }
}
