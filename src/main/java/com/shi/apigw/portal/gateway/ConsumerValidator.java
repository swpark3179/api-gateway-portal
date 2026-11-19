package com.shi.apigw.portal.gateway;

import com.fasterxml.jackson.databind.JsonNode;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Consumer 저장 전 검증. 화면(JSON 탭·폼)도 같은 규칙으로 먼저 검사하지만, 서버가 최종 판단한다.
 *
 * <p>필수 키: {@code desc}, {@code id}, {@code username}, {@code plugins.jwt-auth} 와
 * 그 안의 {@code exp}, {@code key}, {@code secret}.
 * 그 밖에 게이트웨이가 400 으로만 알려 주는 제약(username 문자, labels 값)을 미리 알려 준다.
 */
public final class ConsumerValidator {

    /** APISIX consumer username 스키마 */
    static final Pattern USERNAME = Pattern.compile("^[a-zA-Z0-9_\\-]+$");
    /** APISIX labels 값 스키마 (^\S+$, 1~256 바이트) */
    static final Pattern LABEL_VALUE = Pattern.compile("^\\S+$");
    static final int LABEL_MAX_BYTES = 256;

    private ConsumerValidator() {
    }

    /** @return 문제 목록 (비어 있으면 통과) */
    public static List<String> validate(JsonNode c) {
        List<String> errors = new ArrayList<>();
        if (c == null || !c.isObject()) {
            errors.add("JSON 객체({ ... })가 아닙니다.");
            return errors;
        }

        requireText(c, "desc", "desc", false, errors);
        requireText(c, "id", "id", true, errors);
        if (requireText(c, "username", "username", true, errors)
                && !USERNAME.matcher(c.get("username").asText()).matches()) {
            errors.add("username 은 영문·숫자·_·- 만 쓸 수 있습니다.");
        }

        JsonNode plugins = c.get("plugins");
        JsonNode jwt = plugins == null ? null : plugins.get("jwt-auth");
        if (plugins == null) {
            errors.add("필수 키 누락: plugins.jwt-auth");
        } else if (!plugins.isObject()) {
            errors.add("plugins 는 객체여야 합니다.");
        } else if (jwt == null) {
            errors.add("필수 키 누락: plugins.jwt-auth");
        } else if (!jwt.isObject()) {
            errors.add("plugins.jwt-auth 는 객체여야 합니다.");
        } else {
            JsonNode exp = jwt.get("exp");
            if (exp == null) {
                errors.add("필수 키 누락: plugins.jwt-auth.exp");
            } else if (!exp.isIntegralNumber() || exp.asLong() <= 0) {
                errors.add("plugins.jwt-auth.exp 는 1 이상의 정수(초)여야 합니다.");
            }
            requireText(jwt, "key", "plugins.jwt-auth.key", true, errors);
            requireText(jwt, "secret", "plugins.jwt-auth.secret", true, errors);
        }

        JsonNode labels = c.get("labels");
        if (labels != null && !labels.isNull()) {
            if (!labels.isObject()) {
                errors.add("labels 는 객체여야 합니다.");
            } else {
                for (Map.Entry<String, JsonNode> e : labels.properties()) {
                    JsonNode v = e.getValue();
                    if (!v.isTextual()) {
                        errors.add("labels." + e.getKey() + " 는 문자열이어야 합니다.");
                    } else if (!LABEL_VALUE.matcher(v.asText()).matches()) {
                        errors.add("labels." + e.getKey() + " 에는 공백을 넣을 수 없고 빈 값일 수 없습니다.");
                    } else if (v.asText().getBytes(StandardCharsets.UTF_8).length > LABEL_MAX_BYTES) {
                        errors.add("labels." + e.getKey() + " 는 " + LABEL_MAX_BYTES + "바이트를 넘을 수 없습니다.");
                    }
                }
            }
        }
        return errors;
    }

    /** 문자열 키 검사. 통과하면 true. */
    private static boolean requireText(JsonNode node, String key, String path, boolean nonEmpty, List<String> errors) {
        JsonNode v = node.get(key);
        if (v == null) {
            errors.add("필수 키 누락: " + path);
            return false;
        }
        if (!v.isTextual()) {
            errors.add(path + " 는 문자열이어야 합니다.");
            return false;
        }
        if (nonEmpty && v.asText().isBlank()) {
            errors.add(path + " 는 비어 있을 수 없습니다.");
            return false;
        }
        return true;
    }
}
