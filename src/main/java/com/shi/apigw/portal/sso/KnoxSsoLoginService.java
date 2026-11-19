package com.shi.apigw.portal.sso;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * Agent 가 준 암호문을 복호화해 {@link SsoUser} 로 변환한다.
 */
@Service
public class KnoxSsoLoginService {

    private static final TypeReference<LinkedHashMap<String, Object>> MAP_TYPE = new TypeReference<>() { };

    private final KnoxSsoDecryptor decryptor;
    private final ObjectMapper objectMapper;
    private final boolean verifyClientIp;
    private final Clock clock;

    @Autowired
    public KnoxSsoLoginService(KnoxSsoDecryptor decryptor, ObjectMapper objectMapper, KnoxSsoProperties properties) {
        this(decryptor, objectMapper, properties.verifyClientIp(), Clock.systemUTC());
    }

    KnoxSsoLoginService(KnoxSsoDecryptor decryptor, ObjectMapper objectMapper, boolean verifyClientIp, Clock clock) {
        this.decryptor = decryptor;
        this.objectMapper = objectMapper;
        this.verifyClientIp = verifyClientIp;
        this.clock = clock;
    }

    /**
     * @param clientIp 요청 IP ({@code HttpServletRequest.getRemoteAddr()}). {@code verify-client-ip} 사용 시 비교 대상
     * @throws KnoxSsoException 복호화 실패, 필수 값(EP_SABUN/EP_USERID) 누락, 클라이언트 IP 불일치
     */
    public SsoUser authenticate(String encryptedKey, String encryptedUserInfo, String clientIp) {
        String json = decryptor.decrypt(encryptedKey, encryptedUserInfo);

        Map<String, Object> raw;
        try {
            raw = objectMapper.readValue(json, MAP_TYPE);
        } catch (JsonProcessingException e) {
            throw new KnoxSsoException(KnoxSsoException.Reason.INVALID_USERINFO, "userInfo is not valid JSON", e);
        }

        Map<String, String> attributes = new LinkedHashMap<>();
        raw.forEach((k, v) -> attributes.put(k, v == null ? null : String.valueOf(v)));

        if (isBlank(attributes.get(SsoUser.EP_SABUN)) && isBlank(attributes.get(SsoUser.EP_USERID))) {
            throw new KnoxSsoException(KnoxSsoException.Reason.INVALID_USERINFO,
                    "userInfo has neither EP_SABUN nor EP_USERID");
        }

        if (verifyClientIp) {
            String loginIp = attributes.get(SsoUser.EP_LOGINIP);
            if (isBlank(loginIp) || clientIp == null || !loginIp.trim().equals(clientIp.trim())) {
                throw new KnoxSsoException(KnoxSsoException.Reason.CLIENT_IP_MISMATCH,
                        "EP_LOGINIP does not match client IP (" + clientIp + ")");
            }
        }
        return new SsoUser(attributes, clock.instant());
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
