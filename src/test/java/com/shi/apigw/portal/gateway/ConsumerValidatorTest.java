package com.shi.apigw.portal.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ConsumerValidatorTest {

    final ObjectMapper mapper = new ObjectMapper();

    JsonNode json(String s) throws Exception {
        return mapper.readTree(s.replace('\'', '"'));
    }

    static final String VALID = "{'id':'a_b','username':'a_b','desc':'','plugins':{'jwt-auth':{'key':'k','secret':'s','exp':86400}},"
            + "'labels':{'name1':'홍길동','dept1':'개발팀'}}";

    @Test
    @DisplayName("필수 키가 모두 있으면 통과 (desc 는 빈 문자열 허용)")
    void valid() throws Exception {
        assertThat(ConsumerValidator.validate(json(VALID))).isEmpty();
    }

    @Test
    @DisplayName("필수 키 누락을 모두 알려 준다: desc, id, username, plugins.jwt-auth")
    void missingTopLevel() throws Exception {
        assertThat(ConsumerValidator.validate(json("{'plugins':{}}")))
                .containsExactly("필수 키 누락: desc", "필수 키 누락: id", "필수 키 누락: username",
                        "필수 키 누락: plugins.jwt-auth");
        assertThat(ConsumerValidator.validate(json("{'desc':'d','id':'x','username':'x'}")))
                .containsExactly("필수 키 누락: plugins.jwt-auth");
    }

    @Test
    @DisplayName("jwt-auth 안의 exp, key, secret 누락·형식 오류")
    void jwtAuthKeys() throws Exception {
        assertThat(ConsumerValidator.validate(json("{'desc':'','id':'x','username':'x','plugins':{'jwt-auth':{}}}")))
                .containsExactly("필수 키 누락: plugins.jwt-auth.exp", "필수 키 누락: plugins.jwt-auth.key",
                        "필수 키 누락: plugins.jwt-auth.secret");
        assertThat(ConsumerValidator.validate(json(
                "{'desc':'','id':'x','username':'x','plugins':{'jwt-auth':{'exp':'86400','key':' ','secret':1}}}")))
                .containsExactly("plugins.jwt-auth.exp 는 1 이상의 정수(초)여야 합니다.",
                        "plugins.jwt-auth.key 는 비어 있을 수 없습니다.", "plugins.jwt-auth.secret 는 문자열이어야 합니다.");
    }

    @Test
    @DisplayName("JSON 객체가 아니면 거부, username 문자 제한, labels 공백 금지")
    void otherRules() throws Exception {
        assertThat(ConsumerValidator.validate(json("[1,2]"))).containsExactly("JSON 객체({ ... })가 아닙니다.");
        assertThat(ConsumerValidator.validate(json(VALID.replace("'username':'a_b'", "'username':'a b'"))))
                .containsExactly("username 은 영문·숫자·_·- 만 쓸 수 있습니다.");
        assertThat(ConsumerValidator.validate(json(VALID.replace("'개발팀'", "'개발 팀'"))))
                .containsExactly("labels.dept1 에는 공백을 넣을 수 없고 빈 값일 수 없습니다.");
    }

    @Test
    @DisplayName("JWT: 매니저와 같은 고정 nbf·exp 로 HS256 서명, secret 은 hex 32자")
    void jwt() throws Exception {
        JwtTokens.Token t = JwtTokens.sign(" erp-order ", "secret-1");
        String[] parts = t.token().split("\\.");
        assertThat(parts).hasSize(3);
        JsonNode payload = mapper.readTree(java.util.Base64.getUrlDecoder().decode(parts[1]));
        assertThat(payload.get("key").asText()).isEqualTo("erp-order");
        // 2025-08-01 00:00 KST, 3000-12-31 17:59 KST
        assertThat(payload.get("nbf").asLong()).isEqualTo(1753974000L);
        assertThat(payload.get("exp").asLong()).isEqualTo(32535161940L);

        javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
        mac.init(new javax.crypto.spec.SecretKeySpec("secret-1".getBytes(), "HmacSHA256"));
        String expectedSig = java.util.Base64.getUrlEncoder().withoutPadding()
                .encodeToString(mac.doFinal((parts[0] + "." + parts[1]).getBytes()));
        assertThat(parts[2]).isEqualTo(expectedSig);
        // 같은 key·secret 이면 같은 토큰, secret 이 바뀌면 다른 토큰
        assertThat(JwtTokens.sign("erp-order", "secret-1").token()).isEqualTo(t.token());
        assertThat(JwtTokens.sign("erp-order", "secret-2").token()).isNotEqualTo(t.token());

        assertThat(JwtTokens.newSecret()).matches("[0-9a-f]{32}").isNotEqualTo(JwtTokens.newSecret());
    }
}
