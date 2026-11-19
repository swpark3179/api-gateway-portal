package com.shi.apigw.portal.ai;

/** AI 호출 실패. 메시지는 사용자에게 보여 줄 문장이다 (키·응답 원문은 넣지 않는다). */
public class AiException extends RuntimeException {

    /** AUTH(키 만료 등) · FILTER(콘텐츠 필터) · TIMEOUT · UNREACHABLE · ERROR */
    private final String code;

    public AiException(String code, String message) {
        super(message);
        this.code = code;
    }

    public String code() {
        return code;
    }
}
