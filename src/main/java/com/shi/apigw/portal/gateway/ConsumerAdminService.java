package com.shi.apigw.portal.gateway;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.shi.apigw.portal.access.AuditService;
import com.shi.apigw.portal.gateway.GatewayException.Kind;
import com.shi.apigw.portal.web.ApiException;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * Consumer 상세조회 · 등록 · 수정 · 삭제 · 토큰. 권한 검사는 호출하는 컨트롤러가 한다.
 *
 * <p>저장 규칙 (기존 api-gateway-manager 와 같음)
 * <ul>
 *   <li>생성·수정 모두 {@code PUT /apisix/admin/consumers} (본문에 username)</li>
 *   <li>보낼 때 게이트웨이가 관리하는 {@code id}, {@code create_time}, {@code update_time} 은 뺀다</li>
 *   <li>화면은 게이트웨이 원본 전체를 편집하므로 본문이 곧 저장될 전체 객체다 — 다른 플러그인도 그대로 간다</li>
 * </ul>
 * 동시 수정 보호: 화면이 읽을 때의 {@code update_time} 을 같이 보내면, 그 사이 누가 바꿨을 때 409 로 막는다.
 */
@Service
public class ConsumerAdminService {

    public static final List<String> SERVER_FIELDS = List.of("id", "create_time", "update_time");

    private final ApisixGateway gateway;
    private final ConsumerService listService;
    private final AuditService audit;
    private final Clock clock;

    public ConsumerAdminService(ApisixGateway gateway, ConsumerService listService, AuditService audit, Clock clock) {
        this.gateway = gateway;
        this.listService = listService;
        this.audit = audit;
        this.clock = clock;
    }

    /** 게이트웨이 원본 그대로 (secret 포함) */
    public Detail detail(GatewayEnv env, String username) {
        return new Detail(env, username, fetch(env, username), clock.instant());
    }

    public Detail create(GatewayEnv env, JsonNode body, String actor) {
        validate(body);
        String username = body.get("username").asText();
        try {
            gateway.get(env, path(username));
            throw ApiException.conflict("이미 있는 username 입니다: " + username);
        } catch (GatewayException e) {
            if (e.kind() != Kind.NOT_FOUND) {
                throw e;
            }
        }
        JsonNode saved = save(env, body);
        audit.record(actor, "CONSUMER_CREATE", target(env, username), "신규 등록");
        return new Detail(env, username, saved, clock.instant());
    }

    /**
     * @param baseUpdateTime 화면이 읽어 온 원본의 update_time (null 이면 동시 수정 검사를 하지 않는다)
     */
    public Detail update(GatewayEnv env, String username, JsonNode body, Long baseUpdateTime, String actor) {
        validate(body);
        if (!username.equals(body.get("username").asText())) {
            throw ApiException.badRequest("username 은 바꿀 수 없습니다. 다른 이름이 필요하면 새로 등록하세요.");
        }
        JsonNode current = fetch(env, username);
        checkNotModified(current, baseUpdateTime);
        JsonNode saved = save(env, body);
        String changes = changedPaths(current, saved);
        audit.record(actor, "CONSUMER_UPDATE", target(env, username), changes == null ? "변경 없음" : "변경: " + changes);
        return new Detail(env, username, saved, clock.instant());
    }

    public void delete(GatewayEnv env, String username, String actor) {
        gateway.delete(env, path(username));
        listService.evict(env);
        audit.record(actor, "CONSUMER_DELETE", target(env, username), "삭제");
    }

    /** 현재 저장된 key·secret 으로 서명한 토큰 */
    public JwtTokens.Token token(GatewayEnv env, String username) {
        JsonNode jwt = fetch(env, username).path("plugins").path("jwt-auth");
        try {
            return JwtTokens.sign(jwt.path("key").asText(""), jwt.path("secret").asText(""));
        } catch (IllegalArgumentException e) {
            throw new ApiException(HttpStatus.CONFLICT, "NO_CREDENTIAL", e.getMessage());
        }
    }

    /**
     * 토큰 재발급: jwt-auth.secret 을 새로 만들어 저장하고 새 토큰을 돌려준다. 기존 토큰은 무효가 된다.
     */
    public Reissued reissue(GatewayEnv env, String username, Long baseUpdateTime, String actor) {
        JsonNode current = fetch(env, username);
        checkNotModified(current, baseUpdateTime);
        JsonNode jwt = current.path("plugins").get("jwt-auth");
        if (jwt == null || !jwt.isObject() || jwt.path("key").asText("").isBlank()) {
            throw new ApiException(HttpStatus.CONFLICT, "NO_CREDENTIAL",
                    "jwt-auth 플러그인(key)이 없는 Consumer 는 토큰을 재발급할 수 없습니다.");
        }
        ObjectNode body = current.deepCopy();
        ((ObjectNode) body.get("plugins").get("jwt-auth")).put("secret", JwtTokens.newSecret());
        JsonNode saved = save(env, body);
        audit.record(actor, "CONSUMER_TOKEN_REISSUE", target(env, username), "secret 교체 · 기존 토큰 무효");
        JsonNode savedJwt = saved.path("plugins").path("jwt-auth");
        JwtTokens.Token token = JwtTokens.sign(savedJwt.path("key").asText(), savedJwt.path("secret").asText());
        return new Reissued(token, new Detail(env, username, saved, clock.instant()));
    }

    /** 다른 서버(예: 운영)에 같은 username 의 Consumer 가 있는가 — 비밀값은 내보내지 않는다 */
    public PeerStatus peerStatus(GatewayEnv peer, String username) {
        checkUsername(username);
        try {
            JsonNode v = ConsumerMapper.extractOne(gateway.get(peer, path(username)).body());
            if (v == null) {
                return new PeerStatus(false, null);
            }
            JsonNode t = v.get("update_time");
            return new PeerStatus(true, t != null && t.canConvertToLong() ? t.asLong() : null);
        } catch (GatewayException e) {
            if (e.kind() == Kind.NOT_FOUND) {
                return new PeerStatus(false, null);
            }
            throw e;
        }
    }

    /**
     * 운영서버 토큰 생성: 개발 Consumer 를 같은 정보로 운영(to)에 만든다.
     * jwt-auth.secret 과 (있으면) shi-personal-auth.secret 만 새 난수로 바꾸고 나머지(key · exp · 그룹 · labels …)는 그대로다.
     * 운영에 이미 같은 username 이 있으면 409.
     */
    public void copyWithNewSecrets(GatewayEnv from, GatewayEnv to, String username, String actor) {
        JsonNode source = fetch(from, username);
        ObjectNode body = source.deepCopy(); // id · create_time · update_time 은 save() 가 빼고 보낸다
        JsonNode plugins = body.get("plugins");
        JsonNode jwt = plugins == null ? null : plugins.get("jwt-auth");
        if (jwt == null || !jwt.isObject() || jwt.path("key").asText("").isBlank()) {
            throw new ApiException(HttpStatus.CONFLICT, "NO_CREDENTIAL",
                    "jwt-auth 플러그인(key)이 없는 Consumer 는 운영서버 토큰을 만들 수 없습니다.");
        }
        ((ObjectNode) jwt).put("secret", JwtTokens.newSecret());
        List<String> renewed = new java.util.ArrayList<>(List.of("plugins.jwt-auth.secret"));
        JsonNode personal = plugins.get(ConsumerMapper.PERSONAL_AUTH_PLUGIN);
        if (personal != null && personal.isObject() && personal.has("secret")) {
            ((ObjectNode) personal).put("secret", JwtTokens.newSecret());
            renewed.add("plugins." + ConsumerMapper.PERSONAL_AUTH_PLUGIN + ".secret");
        }
        validate(body);
        try {
            gateway.get(to, path(username));
            throw ApiException.conflict("운영 서버에 이미 같은 Consumer 가 있습니다: " + username);
        } catch (GatewayException e) {
            if (e.kind() != Kind.NOT_FOUND) {
                throw e;
            }
        }
        save(to, body);
        audit.record(actor, "CONSUMER_PROD_CREATE", target(to, username),
                from.key() + " 에서 복사 · 새로 만든 값: " + String.join(", ", renewed));
    }

    // ------------------------------------------------------------------------------------------

    private JsonNode fetch(GatewayEnv env, String username) {
        checkUsername(username);
        try {
            JsonNode v = ConsumerMapper.extractOne(gateway.get(env, path(username)).body());
            if (v == null) {
                throw ApiException.notFound("Consumer 를 찾을 수 없습니다: " + username);
            }
            return v;
        } catch (GatewayException e) {
            if (e.kind() == Kind.NOT_FOUND) {
                throw ApiException.notFound("Consumer 를 찾을 수 없습니다: " + username + " (이미 삭제되었을 수 있습니다)");
            }
            throw e;
        }
    }

    /** 서버 필드를 빼고 PUT. 저장된 객체(게이트웨이가 채운 id·시간 포함)를 돌려준다. */
    private JsonNode save(GatewayEnv env, JsonNode body) {
        ObjectNode payload = body.deepCopy();
        SERVER_FIELDS.forEach(payload::remove);
        JsonNode resp = gateway.put(env, "consumers", payload).body();
        listService.evict(env);
        JsonNode saved = ConsumerMapper.extractOne(resp);
        // 응답 형식이 예상과 다르면 다시 읽는다
        return saved != null ? saved : fetch(env, payload.get("username").asText());
    }

    private static void validate(JsonNode body) {
        List<String> errors = ConsumerValidator.validate(body);
        if (!errors.isEmpty()) {
            throw ApiException.validation(errors);
        }
    }

    public static void checkNotModified(JsonNode current, Long baseUpdateTime) {
        if (baseUpdateTime == null) {
            return;
        }
        JsonNode t = current.get("update_time");
        if (t != null && t.canConvertToLong() && t.asLong() != baseUpdateTime) {
            throw new ApiException(HttpStatus.CONFLICT, "MODIFIED",
                    "화면을 연 뒤 다른 곳에서 이 Consumer 가 수정되었습니다. 새로고침한 뒤 다시 시도하세요.");
        }
    }

    private static void checkUsername(String username) {
        if (username == null || !ConsumerValidator.USERNAME.matcher(username).matches()) {
            throw ApiException.badRequest("username 형식이 올바르지 않습니다.");
        }
    }

    private static String path(String username) {
        return "consumers/" + username;
    }

    private static String target(GatewayEnv env, String username) {
        return "consumer:" + env.key() + "/" + username;
    }

    /** 바뀐 키 경로 목록 (값은 남기지 않는다 — secret 이 있다). 서버 필드는 제외. 없으면 null. */
    public static String changedPaths(JsonNode before, JsonNode after) {
        Set<String> paths = new LinkedHashSet<>();
        diff("", before, after, 0, paths);
        SERVER_FIELDS.forEach(paths::remove);
        return paths.isEmpty() ? null : String.join(", ", paths);
    }

    private static void diff(String prefix, JsonNode a, JsonNode b, int depth, Set<String> out) {
        if (Objects.equals(a, b)) {
            return;
        }
        boolean objects = a != null && b != null && a.isObject() && b.isObject();
        if (!objects || depth >= 3) {
            out.add(prefix.isEmpty() ? "(전체)" : prefix);
            return;
        }
        Set<String> keys = new LinkedHashSet<>();
        a.fieldNames().forEachRemaining(keys::add);
        b.fieldNames().forEachRemaining(keys::add);
        for (String k : keys) {
            diff(prefix.isEmpty() ? k : prefix + "." + k, a.get(k), b.get(k), depth + 1, out);
        }
    }

    /**
     * @param raw       게이트웨이 원본 (secret 포함 — 상세조회 권한이 있을 때만 내보낸다)
     * @param fetchedAt 읽은 시각
     */
    public record Detail(GatewayEnv env, String username, JsonNode raw, Instant fetchedAt) {
    }

    public record Reissued(JwtTokens.Token token, Detail detail) {
    }

    /** @param updateTime 다른 서버 Consumer 의 update_time (없으면 null) */
    public record PeerStatus(boolean exists, Long updateTime) {
    }
}
