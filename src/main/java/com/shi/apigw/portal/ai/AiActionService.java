package com.shi.apigw.portal.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.shi.apigw.portal.access.AccessService;
import com.shi.apigw.portal.access.AuditService;
import com.shi.apigw.portal.access.PermissionCode;
import com.shi.apigw.portal.auth.PortalPrincipal;
import com.shi.apigw.portal.gateway.ConsumerAdminService;
import com.shi.apigw.portal.gateway.ConsumerValidator;
import com.shi.apigw.portal.gateway.GatewayEnv;
import com.shi.apigw.portal.gateway.GatewayProperties;
import com.shi.apigw.portal.gateway.JwtTokens;
import com.shi.apigw.portal.gateway.ResourceAdminService;
import com.shi.apigw.portal.gateway.ResourceValidator;
import com.shi.apigw.portal.web.ApiException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * AI 가 제안한 수정 · 등록의 미리보기와 저장. 삭제는 없다.
 *
 * <ul>
 *   <li>권한을 미리보기 때 한 번, 저장 직전에 한 번 더 확인한다 (그 사이 권한이 회수됐으면 저장하지 않는다)</li>
 *   <li>수정은 저장할 때 게이트웨이 원본을 다시 읽어 patch 를 적용한다 — 화면이 보낸 결과물을 믿지 않는다.
 *       미리보기 뒤 누가 바꿨으면 409 (기존 동시 수정 검사)</li>
 *   <li>비밀값(*** 또는 secret · key · token 처럼 생긴 키)은 바꾸지 못한다. Consumer 등록의 secret 은 서버가 만든다.</li>
 *   <li>저장은 기존 서비스(ResourceAdminService · ConsumerAdminService)를 그대로 써서 같은 검증 · 변경 이력을 남기고,
 *       'AI_ACTION' 이력을 하나 더 남긴다.</li>
 * </ul>
 */
@Service
public class AiActionService {

    static final long DEFAULT_CONSUMER_EXP = 86400;

    private final AccessService access;
    private final ResourceAdminService resources;
    private final ConsumerAdminService consumers;
    private final AuditService audit;
    private final GatewayProperties gatewayProperties;

    public AiActionService(AccessService access, ResourceAdminService resources, ConsumerAdminService consumers,
                           AuditService audit, GatewayProperties gatewayProperties) {
        this.access = access;
        this.resources = resources;
        this.consumers = consumers;
        this.audit = audit;
        this.gatewayProperties = gatewayProperties;
    }

    /** 제안 카드가 보내는 값 (모델이 쓴 portal-action 블록 그대로 + 저장할 때 baseUpdateTime) */
    public record ActionRequest(String action, String kind, String env, String id, JsonNode patch, JsonNode resource,
                                String summary, Long baseUpdateTime) {
    }

    public record Missing(String code, String label) {
    }

    /**
     * @param allowed  권한이 있는가 (false 면 message 에 필요한 권한 안내, 나머지는 비어 있다)
     * @param before   현재 값 (가림, 등록이면 null)
     * @param after    저장될 값 (가림)
     * @param changes  바뀌는 키 경로
     * @param errors   저장 전 검증 오류 (있으면 저장 버튼을 막는다)
     */
    public record Preview(boolean allowed, String message, List<Missing> missing, String action, String kind, String env,
                          String id, String label, boolean prod, JsonNode before, JsonNode after, List<String> changes,
                          Long baseUpdateTime, List<String> errors, String link) {
    }

    public record Applied(String id, String label, String link, String message) {
    }

    private record Parsed(String action, AiTarget target, GatewayEnv env, String id, String label) {
    }

    public Preview preview(PortalPrincipal me, ActionRequest r) {
        Parsed p = parse(r);
        List<Missing> missing = missing(me, p);
        if (!missing.isEmpty()) {
            return new Preview(false, deniedMessage(missing, p), missing, p.action, p.target.key(), p.env.key(), p.id,
                    p.label, p.env == GatewayEnv.PROD, null, null, List.of(), null, List.of(), null);
        }
        if (p.action.equals("update")) {
            JsonNode current = fetch(p);
            JsonNode merged = merged(p, current, r.patch());
            List<String> errors = new ArrayList<>(validate(p.target, merged));
            String changed = ConsumerAdminService.changedPaths(current, merged);
            List<String> changes = changed == null ? List.of() : Arrays.asList(changed.split(", "));
            if (changes.isEmpty()) {
                errors.add("바뀌는 내용이 없습니다. (이미 제안과 같은 값입니다)");
            }
            Long base = current.hasNonNull("update_time") && current.get("update_time").canConvertToLong()
                    ? current.get("update_time").asLong() : null;
            return new Preview(true, null, List.of(), p.action, p.target.key(), p.env.key(), p.id, p.label,
                    p.env == GatewayEnv.PROD, AiService.mask(clean(current)), AiService.mask(clean(merged)), changes, base,
                    List.copyOf(errors), p.target.link(p.env, p.id));
        }
        JsonNode resource = createBody(p, r.resource(), false);
        List<String> errors = new ArrayList<>(validate(p.target, resource));
        String id = idOf(p.target, resource);
        if (!id.isEmpty() && exists(p.target, p.env, id)) {
            errors.add(p.target.label() + " '" + id + "' 은(는) 이미 있습니다. 바꾸려면 수정 제안을 쓰세요.");
        }
        return new Preview(true, null, List.of(), p.action, p.target.key(), p.env.key(), id, p.label, p.env == GatewayEnv.PROD,
                null, AiService.mask(clean(resource)), List.of("(신규)"), null, List.copyOf(errors), null);
    }

    public Applied apply(PortalPrincipal me, ActionRequest r) {
        Parsed p = parse(r);
        // 저장 직전에 권한을 한 번 더 확인한다
        List<Missing> missing = missing(me, p);
        if (!missing.isEmpty()) {
            throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN", deniedMessage(missing, p));
        }
        String actor = me.loginId();
        String summary = r.summary() == null ? "" : r.summary().trim();
        if (summary.length() > 200) {
            summary = summary.substring(0, 200);
        }
        if (p.action.equals("update")) {
            JsonNode merged = merged(p, fetch(p), r.patch()); // 최신 원본에 다시 적용
            if (p.target.resourceKind() == null) {
                consumers.update(p.env, p.id, merged, r.baseUpdateTime(), actor);
            } else {
                resources.update(p.target.resourceKind(), p.env, p.id, merged, r.baseUpdateTime(), actor);
            }
            audit.record(actor, "AI_ACTION", target(p, p.id), "AI 제안으로 수정" + (summary.isEmpty() ? "" : ": " + summary));
            return new Applied(p.id, p.label, p.target.link(p.env, p.id), p.label + " 을(를) 저장했습니다.");
        }
        JsonNode resource = createBody(p, r.resource(), true);
        String id;
        if (p.target.resourceKind() == null) {
            id = consumers.create(p.env, resource, actor).username();
        } else {
            id = resources.create(p.target.resourceKind(), p.env, resource, actor).id();
        }
        String label = gatewayProperties.label(p.env) + " " + p.target.label() + " '" + id + "'";
        audit.record(actor, "AI_ACTION", target(p, id), "AI 제안으로 등록" + (summary.isEmpty() ? "" : ": " + summary));
        return new Applied(id, label, p.target.link(p.env, id), label + " 을(를) 등록했습니다.");
    }

    // ------------------------------------------------------------------------------------------

    private Parsed parse(ActionRequest r) {
        if (r == null) {
            throw ApiException.badRequest("요청 본문이 없습니다.");
        }
        String action = r.action() == null ? "" : r.action().trim().toLowerCase();
        if (action.matches("delete|remove|destroy|drop")) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "AI_DELETE_BLOCKED", AiDeleteGuard.MESSAGE);
        }
        if (!action.equals("update") && !action.equals("create")) {
            throw ApiException.badRequest("AI 제안으로 할 수 있는 일은 수정(update)과 등록(create)뿐입니다: " + r.action());
        }
        AiTarget target = AiTarget.parse(r.kind());
        GatewayEnv env = GatewayEnv.parse(r.env() == null ? "dev" : r.env());
        String id = r.id() == null ? "" : r.id().trim();
        if (action.equals("update") && id.isEmpty()) {
            throw ApiException.badRequest("수정할 " + target.label() + " 의 id 가 없습니다.");
        }
        String label = gatewayProperties.label(env) + " " + target.label() + (id.isEmpty() ? " (신규)" : " '" + id + "'");
        return new Parsed(action, target, env, id, label);
    }

    /** 수정 = 상세조회 + 수정 (기존 화면과 같은 규칙), 등록 = 등록 (Route 는 'Route 등록', 그 밖은 등록·수정) */
    private List<Missing> missing(PortalPrincipal me, Parsed p) {
        List<PermissionCode> need = p.action.equals("update") ? List.of(p.target.view(), p.target.write()) : List.of(p.target.create());
        List<Missing> out = new ArrayList<>();
        for (PermissionCode c : need) {
            if (!access.hasPermission(me, c, p.env)) {
                out.add(new Missing(c.name(), gatewayProperties.label(p.env) + " " + c.label()));
            }
        }
        return out;
    }

    private static String deniedMessage(List<Missing> missing, Parsed p) {
        String names = String.join("', '", missing.stream().map(Missing::label).toList());
        return "'" + names + "' 권한이 없어 이 제안(" + p.label + " " + (p.action.equals("update") ? "수정" : "등록")
                + ")을 저장할 수 없습니다. 필요하면 포털 관리자에게 권한을 요청하세요.";
    }

    private JsonNode fetch(Parsed p) {
        return p.target.resourceKind() == null ? consumers.detail(p.env, p.id).raw()
                : resources.detail(p.target.resourceKind(), p.env, p.id).raw();
    }

    private static JsonNode merged(Parsed p, JsonNode current, JsonNode patch) {
        if (patch == null || !patch.isObject() || patch.isEmpty()) {
            throw ApiException.badRequest("수정 내용(patch)이 비어 있습니다.");
        }
        guardSecrets(patch, true);
        JsonNode merged = JsonMergePatch.apply(current, patch);
        if (!String.valueOf(current.get("id")).equals(String.valueOf(merged.get("id")))) {
            throw ApiException.badRequest("id 는 바꿀 수 없습니다.");
        }
        if (p.target == AiTarget.CONSUMER && !current.path("username").equals(merged.path("username"))) {
            throw ApiException.badRequest("username 은 바꿀 수 없습니다.");
        }
        return merged;
    }

    /**
     * 비밀값 보호. 가린 값(***)을 그대로 저장하면 진짜 secret 이 *** 로 바뀐다.
     *
     * @param keys true 면 secret · key · token 처럼 생긴 키 자체를 건드리는 것도 막는다 (수정)
     */
    static void guardSecrets(JsonNode body, boolean keys) {
        JsonMergePatch.walk(body, (path, v) -> {
            if (v != null && v.isTextual() && v.asText().contains(AiService.MASK)) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "AI_SECRET",
                        "가려진 비밀값(***)은 저장할 수 없습니다 (" + path + "). 비밀값은 상세 화면에서 직접 다루세요.");
            }
            if (keys) {
                for (String part : path.split("\\.")) {
                    if (AiService.secretKey(part)) {
                        throw new ApiException(HttpStatus.BAD_REQUEST, "AI_SECRET",
                                "비밀값(" + path + ")은 AI 로 바꾸지 않습니다. Consumer 토큰은 상세 화면의 '토큰 재발급' 을 쓰세요.");
                    }
                }
            }
        });
    }

    /** 등록 본문. Consumer 는 jwt-auth key · exp 기본값을 채우고 secret 을 서버가 만든다 (미리보기는 가짜 값) */
    private static JsonNode createBody(Parsed p, JsonNode resource, boolean forSave) {
        if (resource == null || !resource.isObject() || resource.isEmpty()) {
            throw ApiException.badRequest("등록할 내용(resource)이 비어 있습니다.");
        }
        ObjectNode body = ((ObjectNode) resource).deepCopy();
        body.remove("create_time");
        body.remove("update_time");
        if (p.target == AiTarget.CONSUMER) {
            ObjectNode plugins = body.has("plugins") && body.get("plugins").isObject() ? (ObjectNode) body.get("plugins") : body.putObject("plugins");
            ObjectNode jwt = plugins.has("jwt-auth") && plugins.get("jwt-auth").isObject() ? (ObjectNode) plugins.get("jwt-auth") : plugins.putObject("jwt-auth");
            jwt.remove("secret"); // 모델이 쓴 secret 은 버린다
            guardSecrets(body, false);
            String username = body.path("username").asText("");
            if (!body.hasNonNull("id")) {
                body.put("id", username);
            }
            if (!jwt.hasNonNull("key") || jwt.path("key").asText().isBlank()) {
                jwt.put("key", username);
            }
            if (!jwt.hasNonNull("exp")) {
                jwt.put("exp", DEFAULT_CONSUMER_EXP);
            }
            jwt.put("secret", forSave ? JwtTokens.newSecret() : "0123456789abcdef0123456789abcdef");
            if (!body.hasNonNull("desc")) {
                body.put("desc", "");
            }
        } else {
            guardSecrets(body, false);
        }
        return body;
    }

    private static List<String> validate(AiTarget target, JsonNode body) {
        return target.resourceKind() == null ? ConsumerValidator.validate(body) : ResourceValidator.validate(target.resourceKind(), body);
    }

    private boolean exists(AiTarget target, GatewayEnv env, String id) {
        try {
            if (target.resourceKind() == null) {
                consumers.detail(env, id);
            } else {
                resources.detail(target.resourceKind(), env, id);
            }
            return true;
        } catch (ApiException e) {
            if (e.status() == HttpStatus.NOT_FOUND) {
                return false;
            }
            throw e;
        }
    }

    private static String idOf(AiTarget target, JsonNode body) {
        JsonNode v = target == AiTarget.CONSUMER ? body.get("username") : body.get("id");
        return v == null || v.isNull() ? "" : v.asText().trim();
    }

    /** 화면에 보일 값: 게이트웨이가 관리하는 시각 필드는 뺀다 */
    private static JsonNode clean(JsonNode v) {
        ObjectNode o = v.deepCopy();
        o.remove("create_time");
        o.remove("update_time");
        return o;
    }

    private static String target(Parsed p, String id) {
        return p.target.key() + ":" + p.env.key() + "/" + id;
    }
}
