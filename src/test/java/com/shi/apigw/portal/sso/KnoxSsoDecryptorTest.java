package com.shi.apigw.portal.sso;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.shi.apigw.portal.sso.KnoxSsoException.Reason;
import com.shi.apigw.portal.sso.mock.MockKnoxCrypto;
import com.shi.apigw.portal.sso.mock.MockKnoxCrypto.EncryptedPayload;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.Base64;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class KnoxSsoDecryptorTest {

    static final String USER_JSON = "{\"EP_SABUN\":\"00000001\",\"EP_USERID\":\"mock.user\",\"EP_COMPID\":\"C10\","
            + "\"EP_MAIL\":\"mock.user@example.com\",\"EP_USERNAME\":\"홍길동\",\"EP_DEPTNAME\":\"테스트부서/파트\"}";

    static KeyPair keyPair;
    static KeyPair otherKeyPair;
    static KnoxSsoDecryptor decryptor;

    @BeforeAll
    static void setUp() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        keyPair = generator.generateKeyPair();
        otherKeyPair = generator.generateKeyPair();
        decryptor = new KnoxSsoDecryptor(Base64.getEncoder().encodeToString(keyPair.getPrivate().getEncoded()));
    }

    @ParameterizedTest(name = "AES 키 {0}바이트")
    @ValueSource(ints = {16, 24, 32})
    @DisplayName("Agent 방식으로 암호화한 사용자 정보를 복호화한다 (AES 128/192/256)")
    void roundTrip(int aesKeyBytes) {
        EncryptedPayload payload = MockKnoxCrypto.encrypt(keyPair.getPublic(), USER_JSON, aesKeyBytes);

        assertThat(decryptor.decrypt(payload.key(), payload.userInfo())).isEqualTo(USER_JSON);
    }

    @Test
    @DisplayName("한글은 플랫폼 기본 문자셋과 무관하게 UTF-8 로 복호화된다")
    void decodesKoreanAsUtf8() {
        EncryptedPayload payload = MockKnoxCrypto.encrypt(keyPair.getPublic(), USER_JSON);

        String json = decryptor.decrypt(payload.key(), payload.userInfo());

        assertThat(json).contains("\"EP_USERNAME\":\"홍길동\"");
        assertThat(json.getBytes(StandardCharsets.UTF_8)).isEqualTo(USER_JSON.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    @DisplayName("URL 인코딩 누락으로 '+' 가 공백으로 바뀐 입력도 복호화한다 (레거시 replaceAll(\" \", \"+\") 대응)")
    void restoresPlusFromSpace() {
        EncryptedPayload payload = payloadContainingPlus();

        String key = payload.key().replace('+', ' ');
        String userInfo = payload.userInfo().replace('+', ' ');

        assertThat(decryptor.decrypt(key, userInfo)).isEqualTo(USER_JSON);
    }

    @Test
    @DisplayName("개행이 포함된 Base64(MIME 76자 줄바꿈)도 복호화한다")
    void acceptsLineWrappedBase64() {
        EncryptedPayload payload = MockKnoxCrypto.encrypt(keyPair.getPublic(), USER_JSON);
        Base64.Encoder mime = Base64.getMimeEncoder();

        String key = mime.encodeToString(Base64.getDecoder().decode(payload.key()));
        String userInfo = mime.encodeToString(Base64.getDecoder().decode(payload.userInfo()));

        assertThat(key).contains("\r\n");
        assertThat(decryptor.decrypt(key, userInfo)).isEqualTo(USER_JSON);
    }

    @Test
    @DisplayName("개인키는 한 줄 Base64 / 여러 줄 / PEM 형식 모두 허용한다")
    void acceptsPemPrivateKey() {
        String pem = "-----BEGIN PRIVATE KEY-----\n"
                + Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII))
                        .encodeToString(keyPair.getPrivate().getEncoded())
                + "\n-----END PRIVATE KEY-----\n";
        EncryptedPayload payload = MockKnoxCrypto.encrypt(keyPair.getPublic(), USER_JSON);

        assertThat(new KnoxSsoDecryptor(pem).decrypt(payload.key(), payload.userInfo())).isEqualTo(USER_JSON);
    }

    @Test
    @DisplayName("다른 키쌍(다른 시스템 ID)으로 암호화된 데이터는 KEY_DECRYPTION_FAILED")
    void failsWithOtherKeyPair() {
        EncryptedPayload payload = MockKnoxCrypto.encrypt(otherKeyPair.getPublic(), USER_JSON);

        assertThatThrownBy(() -> decryptor.decrypt(payload.key(), payload.userInfo()))
                .isInstanceOfSatisfying(KnoxSsoException.class,
                        e -> assertThat(e.getReason()).isEqualTo(Reason.KEY_DECRYPTION_FAILED));
    }

    @Test
    @DisplayName("userInfo 암호문이 잘린 경우 USERINFO_DECRYPTION_FAILED")
    void failsWithTruncatedUserInfo() {
        EncryptedPayload payload = MockKnoxCrypto.encrypt(keyPair.getPublic(), USER_JSON);
        byte[] cipher = Base64.getDecoder().decode(payload.userInfo());
        byte[] truncated = java.util.Arrays.copyOf(cipher, cipher.length - 5);

        assertThatThrownBy(() -> decryptor.decrypt(payload.key(), Base64.getEncoder().encodeToString(truncated)))
                .isInstanceOfSatisfying(KnoxSsoException.class,
                        e -> assertThat(e.getReason()).isEqualTo(Reason.USERINFO_DECRYPTION_FAILED));
    }

    @Test
    @DisplayName("userInfo 첫 블록 변조 시 예외 발생 (AES-CBC 는 MAC 이 없어 패딩 오류 또는 JSON 형식 오류로 검출)")
    void detectsTamperedUserInfo() {
        EncryptedPayload payload = MockKnoxCrypto.encrypt(keyPair.getPublic(), USER_JSON);
        byte[] cipher = Base64.getDecoder().decode(payload.userInfo());
        cipher[0] ^= 0x5A;

        assertThatThrownBy(() -> decryptor.decrypt(payload.key(), Base64.getEncoder().encodeToString(cipher)))
                .isInstanceOfSatisfying(KnoxSsoException.class,
                        e -> assertThat(e.getReason()).isIn(Reason.USERINFO_DECRYPTION_FAILED, Reason.INVALID_USERINFO));
    }

    @Test
    @DisplayName("복호화 결과가 JSON 객체가 아니면 INVALID_USERINFO")
    void failsWhenPlainTextIsNotJson() {
        EncryptedPayload payload = MockKnoxCrypto.encrypt(keyPair.getPublic(), "EP_SABUN=00000001;");

        assertThatThrownBy(() -> decryptor.decrypt(payload.key(), payload.userInfo()))
                .isInstanceOfSatisfying(KnoxSsoException.class,
                        e -> assertThat(e.getReason()).isEqualTo(Reason.INVALID_USERINFO));
    }

    @Test
    @DisplayName("입력 누락 / Base64 형식 오류는 INVALID_INPUT")
    void rejectsInvalidInput() {
        EncryptedPayload payload = MockKnoxCrypto.encrypt(keyPair.getPublic(), USER_JSON);

        assertReason(() -> decryptor.decrypt(null, payload.userInfo()), Reason.INVALID_INPUT);
        assertReason(() -> decryptor.decrypt(payload.key(), ""), Reason.INVALID_INPUT);
        assertReason(() -> decryptor.decrypt("undefined", payload.userInfo()), Reason.INVALID_INPUT);
        assertReason(() -> decryptor.decrypt("!!not-base64!!", payload.userInfo()), Reason.INVALID_INPUT);
    }

    @Test
    @DisplayName("개인키 미설정 / 형식 오류 / PKCS#1 형식은 INVALID_PRIVATE_KEY")
    void rejectsInvalidPrivateKey() {
        assertReason(() -> new KnoxSsoDecryptor((String) null), Reason.INVALID_PRIVATE_KEY);
        assertReason(() -> new KnoxSsoDecryptor("   "), Reason.INVALID_PRIVATE_KEY);
        assertReason(() -> new KnoxSsoDecryptor("bm90LWEta2V5"), Reason.INVALID_PRIVATE_KEY);
        assertThatThrownBy(() -> new KnoxSsoDecryptor("-----BEGIN RSA PRIVATE KEY-----\nAAAA\n-----END RSA PRIVATE KEY-----"))
                .isInstanceOf(KnoxSsoException.class)
                .hasMessageContaining("pkcs8");
    }

    // ------------------------------------------------------------------------------------------

    /** key, userInfo 모두 '+' 를 포함하는 암호문이 나올 때까지 생성 */
    private static EncryptedPayload payloadContainingPlus() {
        for (int i = 0; i < 200; i++) {
            EncryptedPayload p = MockKnoxCrypto.encrypt(keyPair.getPublic(), USER_JSON);
            if (p.key().contains("+") && p.userInfo().contains("+")) {
                return p;
            }
        }
        throw new IllegalStateException("could not generate payload containing '+'");
    }

    private static void assertReason(org.assertj.core.api.ThrowableAssert.ThrowingCallable call, Reason reason) {
        assertThatThrownBy(call).isInstanceOfSatisfying(KnoxSsoException.class,
                e -> assertThat(e.getReason()).isEqualTo(reason));
    }
}
