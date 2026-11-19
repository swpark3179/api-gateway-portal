package com.shi.apigw.portal.oas;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shi.apigw.portal.web.ApiException;
import java.net.URI;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.stereotype.Component;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/**
 * OpenAPI 3.x 문서(YAML 또는 JSON)에서 API 목록(경로 × 메서드)을 뽑는다.
 *
 * <p>스키마 검증은 하지 않는다 — Route 비교에는 paths 의 경로·메서드·operationId·summary 만 쓴다.
 * 그래서 3.1 문서나 스키마가 조금 틀린 문서도 읽힌다. Swagger 2.0 은 거절한다.
 */
@Component
public class OasParser {

    /** 스펙 문서 최대 크기 (문자 수, 대략 8 MiB) */
    public static final int MAX_CHARS = 8 * 1024 * 1024;
    /** API(operation) 최대 개수 — 비교 요청·화면이 지나치게 커지지 않게 */
    public static final int MAX_OPS = 5000;

    static final List<String> METHODS = List.of("get", "put", "post", "delete", "options", "head", "patch", "trace");

    private final ObjectMapper mapper;

    public OasParser(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    /**
     * @param title        info.title
     * @param version      info.version
     * @param openapi      openapi 버전 문자열 (3.0.3 등)
     * @param serverPrefix servers[0].url 의 경로 부분 ("" = 없음 또는 {변수}가 든 주소)
     * @param warnings     건너뛴 항목 등 안내
     */
    public record OasDoc(String title, String version, String openapi, String serverPrefix, List<OasOp> ops,
                         List<String> warnings) {
    }

    /**
     * @param path    스펙의 경로 키 그대로 (/pets/{petId})
     * @param method  대문자 (GET, POST …)
     * @param summary summary, 없으면 description
     */
    public record OasOp(String path, String method, String operationId, String summary) {
    }

    public OasDoc parse(String text) {
        if (text == null || text.isBlank()) {
            throw ApiException.badRequest("스펙 파일이 비어 있습니다.");
        }
        if (text.length() > MAX_CHARS) {
            throw ApiException.badRequest("스펙 파일이 너무 큽니다. (최대 8 MiB)");
        }
        String t = text.strip();
        if (t.startsWith("﻿")) {
            t = t.substring(1);
        }
        JsonNode root = read(t);
        if (root == null || !root.isObject()) {
            throw ApiException.badRequest("OpenAPI 문서가 아닙니다. (최상위가 객체가 아님)");
        }
        if (root.has("swagger")) {
            throw ApiException.badRequest("Swagger 2.0 문서는 지원하지 않습니다. OpenAPI 3.x 로 변환해서 올려 주세요. (swagger: "
                    + root.path("swagger").asText() + ")");
        }
        String openapi = root.path("openapi").asText("");
        if (!openapi.startsWith("3.")) {
            throw ApiException.badRequest(openapi.isEmpty()
                    ? "OpenAPI 3.x 문서가 아닙니다. (openapi 버전 필드가 없음)"
                    : "OpenAPI 3.x 문서가 아닙니다. (openapi: " + openapi + ")");
        }

        List<String> warnings = new ArrayList<>();
        List<OasOp> ops = new ArrayList<>();
        JsonNode paths = root.get("paths");
        if (paths != null && paths.isObject()) {
            int refs = 0;
            for (Iterator<Map.Entry<String, JsonNode>> it = paths.fields(); it.hasNext(); ) {
                Map.Entry<String, JsonNode> e = it.next();
                JsonNode item = e.getValue();
                if (item == null || !item.isObject()) {
                    continue;
                }
                if (item.has("$ref")) {
                    refs++;
                    continue;
                }
                for (String m : METHODS) {
                    JsonNode op = item.get(m);
                    if (op == null || !op.isObject()) {
                        continue;
                    }
                    String summary = text(op, "summary");
                    if (summary.isBlank()) {
                        summary = text(op, "description");
                    }
                    ops.add(new OasOp(e.getKey(), m.toUpperCase(Locale.ROOT), text(op, "operationId"), summary.trim()));
                    if (ops.size() > MAX_OPS) {
                        throw ApiException.badRequest("API 가 너무 많습니다. (최대 " + MAX_OPS + "개)");
                    }
                }
            }
            if (refs > 0) {
                warnings.add("$ref 로 다른 파일을 가리키는 경로 " + refs + "개는 읽지 않았습니다.");
            }
        }
        if (ops.isEmpty()) {
            throw ApiException.badRequest("스펙에 API(paths 아래 get · post 등)가 하나도 없습니다.");
        }
        JsonNode info = root.path("info");
        return new OasDoc(text(info, "title"), text(info, "version"), openapi, serverPrefix(root, warnings),
                List.copyOf(ops), List.copyOf(warnings));
    }

    private JsonNode read(String t) {
        try {
            if (t.startsWith("{")) {
                return mapper.readTree(t);
            }
            LoaderOptions options = new LoaderOptions();
            options.setCodePointLimit(MAX_CHARS + 1024);
            options.setMaxAliasesForCollections(100); // 앵커 폭탄 방지
            options.setNestingDepthLimit(200);
            options.setAllowDuplicateKeys(true);
            Object data = new Yaml(new SafeConstructor(options)).load(t);
            return mapper.valueToTree(data);
        } catch (StackOverflowError e) {
            throw ApiException.badRequest("스펙 문서가 자기 자신을 참조하는 구조(YAML 앵커)라 읽을 수 없습니다.");
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw ApiException.badRequest("YAML/JSON 형식이 올바르지 않습니다: " + firstLine(e.getMessage()));
        }
    }

    /** servers[0].url 의 경로. 절대 주소면 경로만, 상대 주소면 그대로, {변수}가 있으면 "" */
    static String serverPrefix(JsonNode root, List<String> warnings) {
        JsonNode servers = root.get("servers");
        if (servers == null || !servers.isArray() || servers.isEmpty()) {
            return "";
        }
        String url = servers.get(0).path("url").asText("").trim();
        if (url.isEmpty()) {
            return "";
        }
        if (url.contains("{")) {
            warnings.add("servers[0].url 에 변수가 있어(" + url + ") 경로 접두사를 비워 두었습니다. 필요하면 직접 입력하세요.");
            return "";
        }
        String path = url;
        if (url.matches("(?i)^[a-z][a-z0-9+.-]*://.*")) {
            try {
                path = URI.create(url).getRawPath();
            } catch (IllegalArgumentException e) {
                return "";
            }
        }
        return OasRules.cleanPrefix(path == null ? "" : path);
    }

    private static String text(JsonNode node, String key) {
        JsonNode v = node == null ? null : node.get(key);
        return v == null || v.isNull() || v.isContainerNode() ? "" : v.asText("");
    }

    private static String firstLine(String message) {
        if (message == null) {
            return "알 수 없는 오류";
        }
        String line = message.lines().findFirst().orElse(message).trim();
        return line.length() > 200 ? line.substring(0, 200) + "…" : line;
    }
}
