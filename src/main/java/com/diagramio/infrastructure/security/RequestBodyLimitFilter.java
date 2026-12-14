package com.diagramio.infrastructure.security;

import com.diagramio.domain.diagram.DiagramData;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import org.springframework.http.HttpMethod;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

public final class RequestBodyLimitFilter extends OncePerRequestFilter {

    public static final int MAX_BODY_BYTES = DiagramData.MAX_BYTES + 64 * 1024;

    private static final PathPatternRequestMatcher.Builder PATHS = PathPatternRequestMatcher.withDefaults();
    private static final RequestMatcher API_WRITES = new OrRequestMatcher(
            PATHS.matcher(HttpMethod.POST, "/api/v1/**"),
            PATHS.matcher(HttpMethod.PUT, "/api/v1/**"),
            PATHS.matcher(HttpMethod.PATCH, "/api/v1/**"));

    private final SecurityErrorWriter errorWriter;

    public RequestBodyLimitFilter(SecurityErrorWriter errorWriter) {
        this.errorWriter = errorWriter;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !API_WRITES.matches(request);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        long length = request.getContentLengthLong();
        if (length > MAX_BODY_BYTES) {
            reject(request, response);
        } else if (length >= 0) {
            // The servlet container already bounds the stream to the declared HTTP message length.
            chain.doFilter(request, response);
        } else {
            byte[] body = request.getInputStream().readNBytes(MAX_BODY_BYTES + 1);
            if (body.length > MAX_BODY_BYTES) {
                reject(request, response);
                return;
            }
            chain.doFilter(new BufferedRequest(request, body), response);
        }
    }

    private void reject(HttpServletRequest request, HttpServletResponse response) throws IOException {
        errorWriter.write(request, response, 413, "Request body exceeds " + MAX_BODY_BYTES + " bytes");
    }

    private static final class BufferedRequest extends HttpServletRequestWrapper {
        private final ServletInputStream input;
        private BufferedReader reader;
        private boolean streamRequested;

        BufferedRequest(HttpServletRequest request, byte[] body) {
            super(request);
            ByteArrayInputStream bytes = new ByteArrayInputStream(body);
            this.input = new ServletInputStream() {
                @Override
                public int read() {
                    return bytes.read();
                }

                @Override
                public int read(byte[] buffer, int offset, int length) {
                    return bytes.read(buffer, offset, length);
                }

                @Override
                public boolean isFinished() {
                    return bytes.available() == 0;
                }

                @Override
                public boolean isReady() {
                    return true;
                }

                @Override
                public void setReadListener(ReadListener listener) {
                    throw new IllegalStateException("Buffered request bodies use blocking reads");
                }
            };
        }

        @Override
        public ServletInputStream getInputStream() {
            if (reader != null) {
                throw new IllegalStateException("getReader() was already called");
            }
            streamRequested = true;
            return input;
        }

        @Override
        public BufferedReader getReader() throws IOException {
            if (streamRequested) {
                throw new IllegalStateException("getInputStream() was already called");
            }
            if (reader == null) {
                String encoding = getCharacterEncoding();
                reader = new BufferedReader(new InputStreamReader(input,
                        encoding == null ? StandardCharsets.ISO_8859_1.name() : encoding));
            }
            return reader;
        }
    }
}