package com.shi.apigw.portal.sso.mock;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.security.PublicKey;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

/**
 * Knox SSO Agent(EpSSOAgent, wss://localhost:29283) 흉내 WebSocket 핸들러.
 *
 * <p>실제 Agent 에서 관찰한 응답 형식을 그대로 재현한다. (docs/protocol.md 참고)
 * <pre>
 *  성공          {"data":"{\"result\":\"success\",\"userInfo\":\"..\",\"key\":\"..\"}","rpcode":"RETURN_SUCCESS"}
 *  미등록 시스템  {"data":"{\"result\":\"fail\",\"errorCode\":\"KT007\",\"errorMsg\":\"The system does not exist.\"}","rpcode":"RETURN_SUCCESS"}
 *  data 누락     {"detail":"HAVE_NO_DATA","rpcode":"ERROR"}
 *  rqtype 오류   {"detail":"NONE_ERROR","rpcode":"ERROR"}
 *  JSON 아님     {"detail":"ERR_JSON_PARSING","rpcode":"ERROR"}
 * </pre>
 * 실제 Agent 처럼 바깥 JSON 의 '/' 는 '\/' 로 이스케이프한다.
 */
public class MockKnoxAgentHandler extends TextWebSocketHandler {

    static final String RQTYPE_GET_KNOX_SSO = "getknoxsso";

    private final ObjectMapper objectMapper;
    private final PublicKey publicKey;
    private final String systemId;
    private final Map<String, String> userInfo;
    private final String knoxLoginTime;

    public MockKnoxAgentHandler(ObjectMapper objectMapper, PublicKey publicKey, String systemId,
                                Map<String, String> userInfo) {
        this.objectMapper = objectMapper;
        this.publicKey = publicKey;
        this.systemId = systemId;
        this.userInfo = new LinkedHashMap<>(userInfo);
        this.knoxLoginTime = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss"));
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) throws IOException {
        InetSocketAddress remote = session.getRemoteAddress();
        String clientIp = remote == null || remote.getAddress() == null
                ? "127.0.0.1" : remote.getAddress().getHostAddress();
        session.sendMessage(new TextMessage(respond(message.getPayload(), clientIp)));
    }

    /**
     * 요청 문자열에 대한 Agent 응답 문자열을 만든다.
     *
     * @param clientIp 실제 Agent 가 EP_LOGINIP 에 사용자 PC IP 를 넣는 것처럼, 접속한 클라이언트 IP 를 넣는다
     */
    String respond(String request, String clientIp) throws JsonProcessingException {
        JsonNode req;
        try {
            req = objectMapper.readTree(request);
        } catch (JsonProcessingException e) {
            return error("ERR_JSON_PARSING");
        }
        if (req == null || !req.isObject()) {
            return error("ERR_JSON_PARSING");
        }
        if (!RQTYPE_GET_KNOX_SSO.equals(req.path("rqtype").asText(""))) {
            return error("NONE_ERROR");
        }
        String requestedSystemId = req.path("data").asText("");
        if (requestedSystemId.isEmpty()) {
            return error("HAVE_NO_DATA");
        }

        Map<String, Object> data = new LinkedHashMap<>();
        if (!requestedSystemId.equals(systemId)) {
            data.put("result", "fail");
            data.put("errorCode", "KT007");
            data.put("errorMsg", "The system does not exist.");
        } else {
            Map<String, String> user = new LinkedHashMap<>(userInfo);
            user.putIfAbsent("EP_LOGINTIMEFORMIS", knoxLoginTime); // 실제: Knox Portal 로그인 시각 (요청마다 같음)
            user.put("EP_LOGINIP", clientIp);                       // 실제: 사용자 PC IP
            MockKnoxCrypto.EncryptedPayload payload =
                    MockKnoxCrypto.encrypt(publicKey, objectMapper.writeValueAsString(user), 32); // 실측: AES-256
            data.put("result", "success");
            data.put("userInfo", payload.userInfo());
            data.put("key", payload.key());
        }
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("data", objectMapper.writeValueAsString(data)); // data 는 "문자열로 된 JSON"
        envelope.put("rpcode", "RETURN_SUCCESS");
        return escapeSlashes(objectMapper.writeValueAsString(envelope));
    }

    private String error(String detail) throws JsonProcessingException {
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("detail", detail);
        envelope.put("rpcode", "ERROR");
        return escapeSlashes(objectMapper.writeValueAsString(envelope));
    }

    /** JSON 에서 '/' 는 문자열 안에만 나올 수 있으므로 전체 치환해도 유효한 JSON 이다. */
    private static String escapeSlashes(String json) {
        return json.replace("/", "\\/");
    }
}
