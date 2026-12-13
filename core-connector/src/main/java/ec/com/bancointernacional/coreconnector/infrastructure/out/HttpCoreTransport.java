package ec.com.bancointernacional.coreconnector.infrastructure.out;

import ec.com.bancointernacional.coreconnector.application.CoreRequest;
import ec.com.bancointernacional.coreconnector.application.CoreResponse;
import ec.com.bancointernacional.coreconnector.application.CoreTransport;
import ec.com.bancointernacional.coreconnector.domain.CoreOperation;
import org.apache.hc.client5.http.ConnectTimeoutException;
import org.apache.hc.client5.http.classic.methods.HttpPost;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.core5.http.ClassicHttpResponse;
import org.apache.hc.core5.http.Header;
import org.apache.hc.core5.http.HttpEntity;
import org.apache.hc.core5.http.HttpHeaders;
import org.apache.hc.core5.http.io.entity.ByteArrayEntity;
import org.apache.hc.core5.http.io.entity.EntityUtils;
import org.apache.hc.core5.pool.PoolConcurrencyPolicy;
import org.apache.hc.core5.util.Timeout;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.time.Duration;

import static ec.com.bancointernacional.coreconnector.infrastructure.soap.SoapContract.CORRELATION_ID;
import static ec.com.bancointernacional.coreconnector.infrastructure.soap.SoapContract.SOAP_ACTION;

public final class HttpCoreTransport implements CoreTransport {

    private final URI baseUrl;
    private final CloseableHttpClient transferClient;
    private final CloseableHttpClient queryClient;

    public HttpCoreTransport(URI baseUrl, CloseableHttpClient transferClient, CloseableHttpClient queryClient) {
        this.baseUrl = baseUrl;
        this.transferClient = transferClient;
        this.queryClient = queryClient;
    }

    @Override
    public CoreResponse send(CoreRequest request) throws IOException {
        HttpPost post = new HttpPost(baseUrl.resolve(request.destinationPath()));
        post.setHeader(HttpHeaders.CONTENT_TYPE, request.contentType());
        post.setHeader(SOAP_ACTION, request.soapAction());
        post.setHeader(CORRELATION_ID, request.correlationId());
        post.setHeader(HttpHeaders.ACCEPT_ENCODING, "identity");
        post.setEntity(new ByteArrayEntity(request.body(), null));

        CloseableHttpClient client = request.operation() == CoreOperation.TRANSFER ? transferClient : queryClient;
        try {
            return client.execute(post, HttpCoreTransport::readResponse);
        } catch (ConnectTimeoutException connectTimeout) {
            throw connectTimeout;
        } catch (SocketTimeoutException responseTimeout) {
            throw new ResponseTimeout(responseTimeout);
        }
    }

    private static CoreResponse readResponse(ClassicHttpResponse response) throws IOException {
        HttpEntity entity = response.getEntity();
        byte[] body = entity == null ? new byte[0] : EntityUtils.toByteArray(entity);
        Header contentType = response.getFirstHeader(HttpHeaders.CONTENT_TYPE);
        return new CoreResponse(response.getCode(), body, contentType == null ? null : contentType.getValue());
    }

    public static CloseableHttpClient createClient(int maxConnections, Duration connectTimeout,
                                                    Duration poolAcquireTimeout, Duration responseTimeout) {
        ConnectionConfig connection = ConnectionConfig.custom()
                .setConnectTimeout(toTimeout(connectTimeout))
                .build();
        RequestConfig request = RequestConfig.custom()
                .setConnectionRequestTimeout(toTimeout(poolAcquireTimeout))
                .setResponseTimeout(toTimeout(responseTimeout))
                .setAuthenticationEnabled(false)
                .build();

        var pool = PoolingHttpClientConnectionManagerBuilder.create()
                .setPoolConcurrencyPolicy(PoolConcurrencyPolicy.STRICT)
                .setMaxConnTotal(maxConnections)
                .setMaxConnPerRoute(maxConnections)
                .setDefaultConnectionConfig(connection)
                .build();

        return HttpClients.custom()
                .setConnectionManager(pool)
                .setDefaultRequestConfig(request)
                .disableAutomaticRetries()
                .disableRedirectHandling()
                .disableContentCompression()
                .disableCookieManagement()
                .build();
    }

    private static Timeout toTimeout(Duration duration) {
        return duration.compareTo(Duration.ofMillis(1)) < 0 ? Timeout.ONE_MILLISECOND : Timeout.of(duration);
    }
}
