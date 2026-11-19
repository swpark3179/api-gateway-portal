package com.shi.apigw.portal.sso;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Knox SSO Agent(EpSSOAgent)가 넘겨준 암호화된 사용자 정보를 복호화한다.
 *
 * <h2>암호화 구조 (Agent → 브라우저 → 서버)</h2>
 * <pre>
 *   key      = Base64( RSA-2048/ECB/PKCS1Padding( 시스템 공개키, AES 키 ) )
 *   userInfo = Base64( AES/CBC/PKCS5Padding( AES 키, IV = 0x00 * 16, UTF-8 JSON ) )
 * </pre>
 *
 * <h2>사용법</h2>
 * <pre>{@code
 *   KnoxSsoDecryptor decryptor = new KnoxSsoDecryptor(base64Pkcs8PrivateKey); // 1회 생성 후 재사용 (thread-safe)
 *   String json = decryptor.decrypt(key, userInfo);   // {"EP_SABUN":"...","EP_USERID":"...", ...}
 * }</pre>
 *
 * <p>이 클래스는 JDK 표준 API만 사용한다 (Java 8+ 호환, 외부 라이브러리 불필요).
 * 다른 프로젝트에는 이 파일과 {@link KnoxSsoException} 두 개만 복사하면 된다.
 * JSON 파싱은 각 프로젝트에서 쓰는 라이브러리(Jackson, json-simple, Gson 등)로 처리한다.
 *
 * <p>원본 레거시 코드({@code SingleSso.getUserInfo})와의 차이:
 * <ul>
 *   <li>{@code new String(bytes)} → UTF-8 명시 (Windows 한글 OS 기본 문자셋 MS949 에서 한글 깨짐 방지)</li>
 *   <li>{@code Cipher.getInstance("RSA")} → {@code "RSA/ECB/PKCS1Padding"} 명시 (동일 동작, 의미 명확화)</li>
 *   <li>요청마다 properties 파일을 읽고 키를 파싱 → 생성 시 1회만 파싱</li>
 *   <li>jasypt Base64 → {@link java.util.Base64}</li>
 * </ul>
 */
public final class KnoxSsoDecryptor {

    static final String RSA_TRANSFORMATION = "RSA/ECB/PKCS1Padding";
    static final String AES_TRANSFORMATION = "AES/CBC/PKCS5Padding";
    /** Knox Agent 는 IV 를 별도로 전달하지 않고 0x00 * 16 을 사용한다. */
    static final byte[] ZERO_IV = new byte[16];

    private final PrivateKey privateKey;

    /**
     * @param base64Pkcs8PrivateKey Base64 로 인코딩된 PKCS#8 RSA 개인키
     *                              (레거시 설정명 {@code login.sso.rsaprivkey8}).
     *                              PEM 헤더({@code -----BEGIN PRIVATE KEY-----})와 공백/개행은 허용한다.
     */
    public KnoxSsoDecryptor(String base64Pkcs8PrivateKey) {
        this.privateKey = parsePrivateKey(base64Pkcs8PrivateKey);
    }

    public KnoxSsoDecryptor(PrivateKey privateKey) {
        if (privateKey == null) {
            throw new KnoxSsoException(KnoxSsoException.Reason.INVALID_PRIVATE_KEY, "private key is null");
        }
        this.privateKey = privateKey;
    }

    /**
     * Agent 응답의 {@code key}, {@code userInfo} 를 복호화해 사용자 정보 JSON 문자열을 반환한다.
     *
     * @param encryptedKey      Agent 응답 {@code data.key} (레거시 요청 파라미터명은 {@code privateKey})
     * @param encryptedUserInfo Agent 응답 {@code data.userInfo}
     * @return UTF-8 로 디코딩한 사용자 정보 JSON 문자열
     * @throws KnoxSsoException 입력 형식 오류, 키 불일치, 데이터 변조 시
     */
    public String decrypt(String encryptedKey, String encryptedUserInfo) {
        byte[] encKeyBytes = decodeBase64Input("key", encryptedKey);
        byte[] encUserInfoBytes = decodeBase64Input("userInfo", encryptedUserInfo);

        byte[] aesKey;
        try {
            Cipher rsa = Cipher.getInstance(RSA_TRANSFORMATION);
            rsa.init(Cipher.DECRYPT_MODE, privateKey);
            aesKey = rsa.doFinal(encKeyBytes);
        } catch (GeneralSecurityException e) {
            throw new KnoxSsoException(KnoxSsoException.Reason.KEY_DECRYPTION_FAILED,
                    "failed to decrypt AES key with RSA private key (system ID / key pair mismatch?)", e);
        }
        if (aesKey.length != 16 && aesKey.length != 24 && aesKey.length != 32) {
            throw new KnoxSsoException(KnoxSsoException.Reason.KEY_DECRYPTION_FAILED,
                    "decrypted AES key has invalid length: " + aesKey.length);
        }

        byte[] plain;
        try {
            Cipher aes = Cipher.getInstance(AES_TRANSFORMATION);
            aes.init(Cipher.DECRYPT_MODE, new SecretKeySpec(aesKey, "AES"), new IvParameterSpec(ZERO_IV));
            plain = aes.doFinal(encUserInfoBytes);
        } catch (GeneralSecurityException e) {
            throw new KnoxSsoException(KnoxSsoException.Reason.USERINFO_DECRYPTION_FAILED,
                    "failed to decrypt userInfo with AES key (data corrupted?)", e);
        }

        String json = new String(plain, StandardCharsets.UTF_8);
        String trimmed = json.trim();
        if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) {
            throw new KnoxSsoException(KnoxSsoException.Reason.INVALID_USERINFO,
                    "decrypted userInfo is not a JSON object");
        }
        return trimmed;
    }

    // ------------------------------------------------------------------------------------------

    static PrivateKey parsePrivateKey(String base64Pkcs8PrivateKey) {
        if (base64Pkcs8PrivateKey == null || base64Pkcs8PrivateKey.trim().isEmpty()) {
            throw new KnoxSsoException(KnoxSsoException.Reason.INVALID_PRIVATE_KEY,
                    "Knox SSO private key is not configured");
        }
        if (base64Pkcs8PrivateKey.contains("BEGIN RSA PRIVATE KEY")) {
            throw new KnoxSsoException(KnoxSsoException.Reason.INVALID_PRIVATE_KEY,
                    "PKCS#1 key is not supported. Convert to PKCS#8: "
                            + "openssl pkcs8 -topk8 -nocrypt -in key.pem -out key-pkcs8.pem");
        }
        String body = base64Pkcs8PrivateKey
                .replaceAll("-----(BEGIN|END) PRIVATE KEY-----", "")
                .replaceAll("\\s", "");
        try {
            byte[] der = Base64.getDecoder().decode(body);
            return KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(der));
        } catch (IllegalArgumentException | GeneralSecurityException e) {
            throw new KnoxSsoException(KnoxSsoException.Reason.INVALID_PRIVATE_KEY,
                    "invalid PKCS#8 RSA private key", e);
        }
    }

    /**
     * 요청값을 Base64 디코딩한다.
     * <p>form-urlencoded 전송 시 '+' 가 인코딩되지 않으면 서버에서 ' ' 로 바뀌므로 다시 '+' 로 복원한다
     * (레거시 코드의 {@code replaceAll(" ", "+")} 와 동일한 목적). 개행 등 나머지 공백은 제거한다.
     */
    static byte[] decodeBase64Input(String name, String value) {
        if (value == null || value.trim().isEmpty()) {
            throw new KnoxSsoException(KnoxSsoException.Reason.INVALID_INPUT, name + " is empty");
        }
        String normalized = value.trim().replace(' ', '+').replaceAll("[\\r\\n\\t]", "");
        try {
            return Base64.getDecoder().decode(normalized);
        } catch (IllegalArgumentException e) {
            throw new KnoxSsoException(KnoxSsoException.Reason.INVALID_INPUT, name + " is not valid Base64", e);
        }
    }
}
