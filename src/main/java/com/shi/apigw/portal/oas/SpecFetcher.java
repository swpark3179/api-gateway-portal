package com.shi.apigw.portal.oas;

import com.shi.apigw.portal.web.ApiException;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * Service 의 {@code labels.spec_url} 에서 스펙 문서를 받아 온다 (기존 매니저 fetch_text 와 같은 규칙).
 *
 * <ul>
 *   <li>http / https 만, 프록시를 거치지 않는다 (사내 문서 서버는 직접 닿는다)</li>
 *   <li>Admin 키 같은 인증 정보는 보내지 않는다</li>
 *   <li>최대 8 MiB, UTF-8 만</li>
 * </ul>
 */
@Component
public class SpecFetcher {

    private static final int MAX_BYTES = OasParser.MAX_CHARS;

    private final HttpClient http = HttpClient.newBuilder()
            .proxy(HttpClient.Builder.NO_PROXY)
            .connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    public String fetch(String url) {
        URI uri;
        try {
            uri = URI.create(url == null ? "" : url.trim());
        } catch (IllegalArgumentException e) {
            throw ApiException.badRequest("spec_url 형식이 올바르지 않습니다: " + url);
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("http") && !scheme.equals("https") || uri.getHost() == null) {
            throw ApiException.badRequest("spec_url 은 http:// 또는 https:// 주소여야 합니다: " + url);
        }
        HttpRequest req = HttpRequest.newBuilder(uri)
                .timeout(Duration.ofSeconds(20))
                .header("Accept", "application/yaml, application/x-yaml, application/json, text/yaml, text/plain, */*")
                .GET()
                .build();
        HttpResponse<InputStream> res;
        try {
            res = http.send(req, HttpResponse.BodyHandlers.ofInputStream());
        } catch (HttpTimeoutException e) {
            throw failed("spec_url 응답이 없습니다 (시간 초과): " + url);
        } catch (IOException e) {
            throw failed("spec_url 에 연결하지 못했습니다: " + url);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw failed("spec_url 요청이 중단되었습니다.");
        }
        try (InputStream in = res.body()) {
            if (res.statusCode() != 200) {
                throw failed("spec_url 에서 문서를 받지 못했습니다 (HTTP " + res.statusCode() + "): " + url);
            }
            long declared = res.headers().firstValueAsLong("content-length").orElse(-1);
            if (declared > MAX_BYTES) {
                throw ApiException.badRequest("스펙 문서가 너무 큽니다. (최대 8 MiB)");
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[16 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                if (out.size() > MAX_BYTES) {
                    throw ApiException.badRequest("스펙 문서가 너무 큽니다. (최대 8 MiB)");
                }
            }
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(out.toByteArray()))
                    .toString();
        } catch (CharacterCodingException e) {
            throw ApiException.badRequest("스펙 문서가 UTF-8 이 아닙니다: " + url);
        } catch (IOException e) {
            throw failed("spec_url 응답을 읽다가 끊겼습니다: " + url);
        }
    }

    private static ApiException failed(String message) {
        return new ApiException(HttpStatus.BAD_GATEWAY, "SPEC_FETCH_FAILED", message);
    }
}
