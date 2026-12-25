package ru.shturmanai.security;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;
import ru.shturmanai.dto.response.ErrorResponse;
import tools.jackson.databind.json.JsonMapper;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;

/** Защита публичной демонстрации до разбора JSON. Не использует аккаунты и БД. */
public final class DemoAccessFilter extends OncePerRequestFilter {
    static final int MAX_BODY_BYTES=16*1024;
    private static final String PREFIX="/api/v1/demo";
    private final boolean enabled;
    private final DemoRateLimiter limiter;
    private final ClientIpResolver ip;
    private final JsonMapper json;

    public DemoAccessFilter(boolean enabled,DemoRateLimiter limiter,ClientIpResolver ip,JsonMapper json) {
        this.enabled=enabled;this.limiter=limiter;this.ip=ip;this.json=json;
    }

    private static String path(HttpServletRequest request) {
        return request.getRequestURI().substring(request.getContextPath().length());
    }
    public static boolean isDemoPath(HttpServletRequest request) {
        String path=path(request);
        return PREFIX.equals(path) || path.startsWith(PREFIX+"/");
    }
    @Override protected boolean shouldNotFilter(HttpServletRequest request) {return !isDemoPath(request);}

    @Override protected void doFilterInternal(HttpServletRequest request,HttpServletResponse response,FilterChain chain)
            throws ServletException,IOException {
        response.setHeader("Cache-Control","no-store");
        int retry=limiter.retryAfter(ip.resolve(request));
        if(retry>0) {
            response.setHeader("Retry-After",Integer.toString(retry));
            reject(request,response,HttpStatus.TOO_MANY_REQUESTS,"DEMO_RATE_LIMIT","Слишком много демонстрационных запросов");
            return;
        }
        // Каталог возвращает enabled=false даже при выключенной демонстрации.
        if(!enabled && !("GET".equals(request.getMethod()) && (PREFIX+"/templates").equals(path(request)))) {
            reject(request,response,HttpStatus.SERVICE_UNAVAILABLE,"DEMO_DISABLED","Демонстрация отключена");
            return;
        }
        if(!"POST".equals(request.getMethod())) {chain.doFilter(request,response);return;}
        if(request.getContentLengthLong()>MAX_BODY_BYTES) {
            reject(request,response,HttpStatus.PAYLOAD_TOO_LARGE,"DEMO_BODY_TOO_LARGE","Тело демонстрационного запроса слишком большое");
            return;
        }
        // Проверяем фактический размер и для chunked / HTTP/2 без Content-Length.
        byte[] body=request.getInputStream().readNBytes(MAX_BODY_BYTES+1);
        if(body.length>MAX_BODY_BYTES) {
            reject(request,response,HttpStatus.PAYLOAD_TOO_LARGE,"DEMO_BODY_TOO_LARGE","Тело демонстрационного запроса слишком большое");
            return;
        }
        chain.doFilter(new BufferedRequest(request,body),response);
    }

    private void reject(HttpServletRequest request,HttpServletResponse response,HttpStatus status,String code,String message) throws IOException {
        response.setStatus(status.value());
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.getWriter().write(json.writeValueAsString(new ErrorResponse(Instant.now(),status.value(),
                status.getReasonPhrase(),message,request.getRequestURI(),List.of(),code)));
    }

    /** Контроллеры демонстрации синхронные; сохраняем тело только на время конкретного запроса. */
    private static final class BufferedRequest extends HttpServletRequestWrapper {
        private final byte[] body;
        private final ServletInputStream stream;
        BufferedRequest(HttpServletRequest request,byte[] body) {
            super(request);this.body=body;
            var bytes=new ByteArrayInputStream(body);
            stream=new ServletInputStream() {
                @Override public int read() {return bytes.read();}
                @Override public int read(byte[] b,int off,int len) {return bytes.read(b,off,len);}
                @Override public boolean isFinished() {return bytes.available()==0;}
                @Override public boolean isReady() {return true;}
                @Override public void setReadListener(ReadListener listener) {
                    throw new IllegalStateException("Деморежим поддерживает только синхронные запросы");
                }
            };
        }
        @Override public ServletInputStream getInputStream() {return stream;}
        @Override public BufferedReader getReader() {return new BufferedReader(new InputStreamReader(stream,StandardCharsets.UTF_8));}
        @Override public int getContentLength() {return body.length;}
        @Override public long getContentLengthLong() {return body.length;}
    }
}
