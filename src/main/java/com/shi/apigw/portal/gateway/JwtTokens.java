package com.shi.apigw.portal.gateway;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Base64;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Consumer JWT 토큰 서명 (기존 api-gateway-manager 의 {@code jwt.rs} 와 같은 결과).
 *
 * <pre>
 *   header  {"alg":"HS256","typ":"JWT"}
 *   payload {"key":"&lt;jwt-auth.key&gt;","nbf":&lt;2025-08-01 00:00 KST&gt;,"exp":&lt;3000-12-31 17:59 KST&gt;}
 *   서명    HMAC-SHA256(jwt-auth.secret)
 * </pre>
 * nbf·exp 가 고정이라 같은 key·secret 이면 언제나 같은 토큰이 나온다.
 * 토큰을 바꾸려면 secret 을 바꿔야 한다 ({@link #newSecret()}, 토큰 재발급).
 */
public final class JwtTokens {

    static final ZoneId KST = ZoneId.of("Asia/Seoul");
    /** 2025-08-01 00:00 KST */
    public static final long NBF = LocalDateTime.of(2025, 8, 1, 0, 0).atZone(KST).toEpochSecond();
    /** 3000-12-31 17:59 KST */
    public static final long EXP = LocalDateTime.of(3000, 12, 31, 17, 59).atZone(KST).toEpochSecond();

    private static final String HEADER = "{\"alg\":\"HS256\",\"typ\":\"JWT\"}";
    private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final ObjectMapper JSON = new ObjectMapper();

    private JwtTokens() {
    }

    /**
     * @throws IllegalArgumentException key 또는 secret 이 비어 있음
     */
    public static Token sign(String key, String secret) {
        if (key == null || key.isBlank() || secret == null || secret.isBlank()) {
            throw new IllegalArgumentException("토큰을 만들려면 jwt-auth 의 key 와 secret 이 모두 필요합니다.");
        }
        String quotedKey;
        try {
            quotedKey = JSON.writeValueAsString(key.trim());
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
        String payload = "{\"key\":" + quotedKey + ",\"nbf\":" + NBF + ",\"exp\":" + EXP + "}";
        String signingInput = b64(HEADER) + "." + b64(payload);
        byte[] sig;
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.trim().getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            sig = mac.doFinal(signingInput.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC 서명 실패", e);
        }
        String pretty = "{\n  \"key\": " + quotedKey + ",\n  \"nbf\": " + NBF + ",\n  \"exp\": " + EXP + "\n}";
        return new Token(signingInput + "." + B64.encodeToString(sig), "HS256", key.trim(), NBF, EXP, pretty);
    }

    /** 새 secret — 16바이트 난수를 hex 32자로 (매니저의 gen_secret 과 같은 형식) */
    public static String newSecret() {
        byte[] buf = new byte[16];
        RANDOM.nextBytes(buf);
        return HexFormat.of().formatHex(buf);
    }

    private static String b64(String s) {
        return B64.encodeToString(s.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * @param payload 화면 표시용으로 줄바꿈한 payload JSON
     */
    public record Token(String token, String alg, String key, long nbf, long exp, String payload) {
    }
}
