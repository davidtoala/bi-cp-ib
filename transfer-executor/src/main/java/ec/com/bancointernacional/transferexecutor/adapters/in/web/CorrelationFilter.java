package ec.com.bancointernacional.transferexecutor.adapters.in.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Collections;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import static ec.com.bancointernacional.transferexecutor.adapters.ContractValues.CORRELATION_HEADER;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
final class CorrelationFilter extends OncePerRequestFilter {
    private static final Logger LOG = LoggerFactory.getLogger(CorrelationFilter.class);
    private static final String CONTEXT = CorrelationFilter.class.getName() + ".context";
    private static final String RESULT = CorrelationFilter.class.getName() + ".result";
    private static final Pattern NON_WHITESPACE = Pattern.compile("\\S", Pattern.UNICODE_CHARACTER_CLASS);
    private static final Pattern LOG_CONTROL = Pattern.compile("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}]");

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        long started = System.nanoTime();
        var context = identify(request);
        request.setAttribute(CONTEXT, context);
        response.setHeader(CORRELATION_HEADER, context.id());
        try (var ignored = MDC.putCloseable("correlationId", LOG_CONTROL.matcher(context.id()).replaceAll("_"))) {
            try {
                chain.doFilter(request, response);
            } finally {
                if (request.getAttribute(RESULT) instanceof Result result) {
                    LOG.info("operation=executePayment durationMs={} status={} reasonCode={} paymentStatus={}",
                            TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started), response.getStatus(),
                            result.reasonCode(), result.paymentStatus());
                }
            }
        }
    }

    static Context context(HttpServletRequest request) {
        return (Context) request.getAttribute(CONTEXT);
    }

    static void record(HttpServletRequest request, String reasonCode, String paymentStatus) {
        request.setAttribute(RESULT, new Result(reasonCode, paymentStatus));
    }

    private static Context identify(HttpServletRequest request) {
        var values = Collections.list(request.getHeaders(CORRELATION_HEADER));
        if (values.size() == 1) {
            String supplied = values.getFirst();
            if (NON_WHITESPACE.matcher(supplied).find()
                    && supplied.chars().allMatch(c -> c == '\t' || c >= 0x20 && c <= 0xff && c != 0x7f)) {
                return new Context(supplied, true);
            }
        }
        return new Context(UUID.randomUUID().toString(), values.isEmpty());
    }

    record Context(String id, boolean valid) {
    }

    private record Result(String reasonCode, String paymentStatus) {
    }
}
