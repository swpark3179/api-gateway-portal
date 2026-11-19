package com.shi.apigw.portal.sso.mock;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Knox SSO Agent 의 암호화 동작을 흉내 낸다. (mock agent / 테스트 전용 — 실제 서비스 코드에서는 필요 없음)
 *
 * <pre>
 *   key      = Base64( RSA/ECB/PKCS1Padding( 공개키, 랜덤 AES 키 ) )
 *   userInfo = Base64( AES/CBC/PKCS5Padding( AES 키, IV = 0x00 * 16, UTF-8 JSON ) )
 * </pre>
 */
public final class MockKnoxCrypto {

    private static final SecureRandom RANDOM = new SecureRandom();

    private MockKnoxCrypto() {
    }

    public record EncryptedPayload(String key, String userInfo) {
    }

    public static EncryptedPayload encrypt(PublicKey publicKey, String userInfoJson) {
        return encrypt(publicKey, userInfoJson, 16);
    }

    /** @param aesKeyBytes AES 키 길이 (16, 24, 32) */
    public static EncryptedPayload encrypt(PublicKey publicKey, String userInfoJson, int aesKeyBytes) {
        try {
            byte[] aesKey = new byte[aesKeyBytes];
            RANDOM.nextBytes(aesKey);

            Cipher rsa = Cipher.getInstance("RSA/ECB/PKCS1Padding");
            rsa.init(Cipher.ENCRYPT_MODE, publicKey);
            byte[] encKey = rsa.doFinal(aesKey);

            Cipher aes = Cipher.getInstance("AES/CBC/PKCS5Padding");
            aes.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(aesKey, "AES"), new IvParameterSpec(new byte[16]));
            byte[] encUserInfo = aes.doFinal(userInfoJson.getBytes(StandardCharsets.UTF_8));

            Base64.Encoder b64 = Base64.getEncoder();
            return new EncryptedPayload(b64.encodeToString(encKey), b64.encodeToString(encUserInfo));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("mock encryption failed", e);
        }
    }
}
