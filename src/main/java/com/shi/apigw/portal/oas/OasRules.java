package com.shi.apigw.portal.oas;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;

/**
 * OpenAPI 경로 → APISIX Route 값 변환 규칙 (기존 매니저 oas.rs 와 같은 규칙).
 *
 * <ul>
 *   <li>Route uri: 마지막 세그먼트의 파라미터는 {@code *}(접두 일치), 중간 파라미터는 {@code :name}</li>
 *   <li>proxy-rewrite: 파라미터가 없으면 {@code uri} = 스펙 경로(접두사 제외),
 *       있으면 {@code regex_uri} = [^접두사+경로 패턴, 접두사를 뺀 경로 + $n]</li>
 *   <li>name: Service 의 {@code labels.name_prefix}(없으면 경로 접두사를 대문자로 + "/") + 경로(끝 파라미터 제외), 100자</li>
 *   <li>비교용 정규화: 파라미터({x}, :x, 중간 *)는 모두 {} 로, 끝의 * 는 접두 일치로 본다. 대소문자는 구분한다.</li>
 * </ul>
 */
public final class OasRules {

    public static final int NAME_MAX = 100;
    public static final int DESC_MAX = 255;

    private static final Pattern NOT_NAME = Pattern.compile("[^A-Za-z0-9_]");
    private static final Pattern SPACES = Pattern.compile("\\s+");

    private OasRules() {
    }

    /** "/a//b/" → [a, b] */
    static List<String> segments(String path) {
        if (path == null) {
            return List.of();
        }
        return Arrays.stream(path.split("/")).filter(s -> !s.isEmpty()).toList();
    }

    /** 파라미터 세그먼트({x}, :x, *)면 이름 (영문·숫자·_ 만, 비면 "param"), 아니면 null */
    static String paramName(String seg) {
        String raw;
        if (seg.length() >= 2 && seg.startsWith("{") && seg.endsWith("}")) {
            raw = seg.substring(1, seg.length() - 1);
        } else if (seg.length() >= 2 && seg.startsWith(":")) {
            raw = seg.substring(1);
        } else if (seg.equals("*")) {
            raw = "";
        } else {
            return null;
        }
        String clean = NOT_NAME.matcher(raw).replaceAll("");
        return clean.isEmpty() ? "param" : clean;
    }

    static boolean isParam(String seg) {
        return paramName(seg) != null;
    }

    /** 경로 접두사 정리: 공백 제거, 앞에 "/", 끝 "/" 제거. 비었거나 "/" 면 "" */
    public static String cleanPrefix(String prefix) {
        if (prefix == null) {
            return "";
        }
        String p = prefix.trim();
        while (p.endsWith("/")) {
            p = p.substring(0, p.length() - 1);
        }
        if (p.isEmpty()) {
            return "";
        }
        return p.startsWith("/") ? p : "/" + p;
    }

    static String leadingSlash(String path) {
        if (path == null || path.isEmpty()) {
            return "/";
        }
        return path.startsWith("/") ? path : "/" + path;
    }

    /** 접두사 + 경로를 "/" 하나로 잇는다 */
    public static String joinPath(String prefix, String path) {
        return cleanPrefix(prefix) + leadingSlash(path);
    }

    /** 스펙 전체 경로 → APISIX Route uri */
    public static String toApisixUri(String fullPath) {
        List<String> segs = segments(fullPath);
        if (segs.isEmpty()) {
            return "/";
        }
        StringBuilder out = new StringBuilder();
        int last = segs.size() - 1;
        for (int i = 0; i < segs.size(); i++) {
            String seg = segs.get(i);
            out.append('/');
            String name = paramName(seg);
            if (name == null) {
                out.append(seg);
            } else if (i == last) {
                out.append('*');
            } else {
                out.append(':').append(name);
            }
        }
        return out.toString();
    }

    /**
     * 경로에 파라미터가 있으면 proxy-rewrite.regex_uri 용 [패턴, 치환], 없으면 null.
     * 예: ("/evcp", "/Vendor/GRP/{CD}") → ["^/evcp/Vendor/GRP/(.*)", "/Vendor/GRP/$1"]
     */
    public static List<String> toRewriteRegex(String prefix, String path) {
        List<String> head = segments(cleanPrefix(prefix));
        List<String> tail = segments(path);
        if (tail.stream().noneMatch(OasRules::isParam)) {
            return null;
        }
        List<String> all = new ArrayList<>(head);
        all.addAll(tail);
        int last = all.size() - 1;
        StringBuilder from = new StringBuilder("^");
        StringBuilder to = new StringBuilder();
        int capture = 0;
        for (int i = 0; i < all.size(); i++) {
            String seg = all.get(i);
            boolean param = isParam(seg);
            from.append('/');
            if (param) {
                capture++;
                from.append(i == last ? "(.*)" : "([^/]+)");
            } else {
                from.append(escapeRegex(seg));
            }
            if (i >= head.size()) {
                to.append('/');
                to.append(param ? "$" + capture : seg);
            }
        }
        return List.of(from.toString(), to.isEmpty() ? "/" : to.toString());
    }

    static String escapeRegex(String seg) {
        StringBuilder sb = new StringBuilder();
        for (char c : seg.toCharArray()) {
            if ("\\.+*?()[]{}^$|".indexOf(c) >= 0) {
                sb.append('\\');
            }
            sb.append(c);
        }
        return sb.toString();
    }

    /**
     * 비교용 정규화.
     *
     * @param norm     파라미터를 {} 로 바꾼 경로 (끝 "/" · ?query · #fragment 제거)
     * @param wildcard 끝이 * 인 Route (접두 일치)
     * @param prefix   wildcard 일 때 이 값으로 시작하는 경로가 모두 걸린다 (파라미터는 {} 로 바꾼 형태)
     */
    public record Norm(String norm, boolean wildcard, String prefix) {
        boolean matches(String other) {
            return norm.equals(other) || (wildcard && other.startsWith(prefix));
        }
    }

    public static Norm normalize(String uri) {
        String s = uri == null ? "" : uri.trim();
        int cut = indexOfAny(s, '?', '#');
        if (cut >= 0) {
            s = s.substring(0, cut);
        }
        s = leadingSlash(s);
        boolean wildcard = s.endsWith("*");
        String prefix = "";
        if (wildcard) {
            String raw = s.substring(0, s.length() - 1);
            // 마지막 조각("" 또는 /pets* 의 "pets")은 그대로, 앞의 온전한 세그먼트만 파라미터를 접는다
            String[] parts = raw.split("/", -1);
            StringBuilder p = new StringBuilder();
            for (int i = 0; i < parts.length; i++) {
                if (i > 0) {
                    p.append('/');
                }
                boolean complete = i < parts.length - 1;
                p.append(complete && isParam(parts[i]) ? "{}" : parts[i]);
            }
            prefix = p.toString();
        }
        StringBuilder out = new StringBuilder();
        for (String seg : segments(s)) {
            out.append('/').append(isParam(seg) ? "{}" : seg);
        }
        return new Norm(out.isEmpty() ? "/" : out.toString(), wildcard, prefix);
    }

    private static int indexOfAny(String s, char a, char b) {
        int i = s.indexOf(a);
        int j = s.indexOf(b);
        if (i < 0) {
            return j;
        }
        return j < 0 ? i : Math.min(i, j);
    }

    /** 경로 접두사로 만든 Route 이름 접두어: "/v1" → "V1/", 비었으면 "" */
    static String namePrefix(String pathPrefix) {
        String p = cleanPrefix(pathPrefix);
        while (p.startsWith("/")) {
            p = p.substring(1);
        }
        return p.isEmpty() ? "" : p.toUpperCase(java.util.Locale.ROOT) + "/";
    }

    /** 이름에 쓸 경로: 세그먼트가 2개 이상이고 마지막이 파라미터면 그 하나만 뺀다 */
    static String namePath(String path) {
        List<String> segs = segments(path);
        if (segs.size() >= 2 && isParam(segs.get(segs.size() - 1))) {
            segs = segs.subList(0, segs.size() - 1);
        }
        return String.join("/", segs);
    }

    /**
     * 제안 Route 이름.
     *
     * @param servicePrefix Service 의 labels.name_prefix (있으면 적힌 그대로 쓴다)
     */
    public static String suggestedName(String servicePrefix, String pathPrefix, String path) {
        String prefix = servicePrefix != null && !servicePrefix.isBlank() ? servicePrefix.trim() : namePrefix(pathPrefix);
        return truncate(prefix + namePath(path), NAME_MAX);
    }

    /** 스펙 summary → Route desc (공백 한 칸으로, 255자) */
    public static String specDesc(String summary) {
        if (summary == null) {
            return "";
        }
        return truncate(SPACES.matcher(summary.trim()).replaceAll(" "), DESC_MAX);
    }

    /** 코드포인트 기준으로 자른다 (한글·이모지가 반으로 갈리지 않게) */
    static String truncate(String s, int max) {
        if (s.codePointCount(0, s.length()) <= max) {
            return s;
        }
        return s.substring(0, s.offsetByCodePoints(0, max));
    }
}
