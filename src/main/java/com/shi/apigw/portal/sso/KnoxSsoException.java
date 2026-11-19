package com.shi.apigw.portal.sso;

/**
 * Knox SSO 처리 중 발생한 오류.
 *
 * <p>{@link Reason}으로 원인을 구분한다. 클라이언트 응답에는 원인을 그대로 노출하지 말고
 * 서버 로그에만 남기는 것을 권장한다.
 */
public class KnoxSsoException extends RuntimeException {

    public enum Reason {
        /** 서버 개인키 설정 누락/형식 오류 (운영 설정 문제) */
        INVALID_PRIVATE_KEY,
        /** 요청 파라미터 누락 또는 Base64 형식 오류 */
        INVALID_INPUT,
        /** RSA 로 AES 키 복호화 실패 (다른 시스템 ID 의 공개키로 암호화되었거나 키 불일치) */
        KEY_DECRYPTION_FAILED,
        /** AES 로 사용자 정보 복호화 실패 (데이터 변조/손상) */
        USERINFO_DECRYPTION_FAILED,
        /** 복호화 결과가 기대한 형식(JSON 등)이 아님 */
        INVALID_USERINFO,
        /** 사용자 정보의 EP_LOGINIP 와 요청 IP 불일치 (암호문 중계/재전송 의심) */
        CLIENT_IP_MISMATCH
    }

    private final Reason reason;

    public KnoxSsoException(Reason reason, String message) {
        super(message);
        this.reason = reason;
    }

    public KnoxSsoException(Reason reason, String message, Throwable cause) {
        super(message, cause);
        this.reason = reason;
    }

    public Reason getReason() {
        return reason;
    }

    @Override
    public String toString() {
        return "KnoxSsoException[" + reason + "]: " + getMessage();
    }
}
