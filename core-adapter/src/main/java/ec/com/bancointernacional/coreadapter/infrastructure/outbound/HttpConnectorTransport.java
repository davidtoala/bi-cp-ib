package ec.com.bancointernacional.coreadapter.infrastructure.outbound;

import org.apache.hc.client5.http.ConnectTimeoutException;
import org.apache.hc.client5.http.classic.methods.HttpPost;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.core5.http.ClassicHttpResponse;
import org.apache.hc.core5.http.HttpHeaders;
import org.apache.hc.core5.http.io.entity.ByteArrayEntity;
import org.apache.hc.core5.http.io.entity.EntityUtils;
import org.apache.hc.core5.util.Timeout;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.time.Duration;

public final class HttpConnectorTransport implements ConnectorTransport {
    private final URI baseUrl;
    private final CloseableHttpClient client;

    public HttpConnectorTransport(URI baseUrl, CloseableHttpClient client) {
        this.baseUrl = baseUrl;
        this.client = client;
    }

    @Override
    public Response send(Request request) throws IOException {
        HttpPost post = new HttpPost(baseUrl.resolve(request.path()));
        post.setHeader(HttpHeaders.CONTENT_TYPE, request.contentType());
        post.setHeader("SOAPAction", request.soapAction());
        post.setHeader("X-Correlation-Id", request.correlationId());
        post.setHeader(HttpHeaders.ACCEPT_ENCODING, "identity");
        post.setEntity(new ByteArrayEntity(request.body(), null));

        try {
            return client.execute(post, HttpConnectorTransport::readResponse);
        } catch (ConnectTimeoutException timeout) {
            throw timeout;
        } catch (SocketTimeoutException timeout) {
            throw new ResponseTimeout(timeout);
        }
    }

    private static Response readResponse(ClassicHttpResponse response) throws IOException {
        var contentTypes = response.getHeaders(HttpHeaders.CONTENT_TYPE);
        String contentType = contentTypes.length == 1 ? contentTypes[0].getValue() : null;
        var entity = response.getEntity();
        byte[] body = entity == null ? new byte[0] : EntityUtils.toByteArray(entity);
        return new Response(response.getCode(), contentType, body);
    }

    public static CloseableHttpClient createClient(Duration connectTimeout, Duration responseTimeout) {
        Timeout connect = Timeout.ofMilliseconds(Math.max(1, connectTimeout.toMillis()));
        Timeout response = Timeout.ofMilliseconds(Math.max(1, responseTimeout.toMillis()));
        var connectionConfig = ConnectionConfig.custom().setConnectTimeout(connect).build();
        var connectionManager = PoolingHttpClientConnectionManagerBuilder.create()
                .setDefaultConnectionConfig(connectionConfig)
                .build();
        var requestConfig = RequestConfig.custom()
                .setConnectionRequestTimeout(connect)
                .setResponseTimeout(response)
                .setAuthenticationEnabled(false)
                .build();

        return HttpClients.custom()
                .setConnectionManager(connectionManager)
                .setDefaultRequestConfig(requestConfig)
                .disableAutomaticRetries()
                .disableRedirectHandling()
                .disableCookieManagement()
                .disableContentCompression()
                .build();
    }
}
