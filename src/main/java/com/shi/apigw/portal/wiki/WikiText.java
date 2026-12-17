package com.shi.apigw.portal.wiki;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * llm-wiki 규약 (reference_llm-wiki 의 template/llm-wiki.json · wikictl.py 를 옮김).
 *
 * <ul>
 *   <li>링크: {@code [[slug]]} 또는 {@code [[slug|보이는 이름]]} — 파일 이름(slug)으로만 찾는다</li>
 *   <li>각주: {@code [^1]: [[src-2026-01-02-erp-meeting]] — "원문 그대로의 인용"}</li>
 *   <li>검색 토큰: 소문자 영숫자 낱말 + 한글 낱말 전체 + 한글 두 글자 묶음(bigram)</li>
 * </ul>
 */
public final class WikiText {

    public static final Pattern SLUG = Pattern.compile("^[a-z0-9]+(?:-[a-z0-9]+)*$");
    public static final int SLUG_MAX = 120;
    public static final int SUMMARY_MAX = 200;

    public static final List<String> TYPES = List.of("source", "entity", "concept", "synthesis");
    public static final List<String> STATUSES = List.of("draft", "stable", "contested", "superseded", "archived");
    public static final List<String> SOURCE_TYPES = List.of("doc", "meeting", "article", "paper", "book", "interview",
            "postmortem", "chat", "email", "dataset", "media", "web", "other");
    public static final List<String> ENTITY_KINDS = List.of("system", "team", "person", "org", "customer", "vendor",
            "product", "project", "event", "place", "other");

    private static final Pattern LINK = Pattern.compile("\\[\\[([^\\[\\]|#]+)(?:#[^\\[\\]|]*)?(?:\\|([^\\[\\]]*))?]]");
    private static final Pattern FOOTNOTE = Pattern.compile(
            "^\\[\\^[^\\]]+]:\\s*\\[\\[([^\\[\\]|#]+)(?:#[^\\[\\]|]*)?(?:\\|[^\\[\\]]*)?]]\\s*[—–-]+\\s*[\"“](.+?)[\"”]\\s*$",
            Pattern.MULTILINE);
    private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{N}]+");
    private static final Pattern DATE = Pattern.compile("^\\d{4}-\\d{2}-\\d{2}$");

    /** 질문에 흔한 말 — 검색 점수에 넣지 않는다 */
    private static final Set<String> STOP = Set.of("어떻", "떻게", "어떻게", "무엇", "엇인", "인가", "인지", "있나", "나요", "하나",
            "하는", "해야", "합니", "니다", "습니", "있습", "있는", "없는", "에서", "으로", "하고", "그리", "리고", "는데", "알려", "려줘",
            "주세", "세요", "해주", "the", "and", "for", "what", "how", "is", "are", "of", "to", "in");

    private WikiText() {
    }

    public static boolean validSlug(String s) {
        return s != null && s.length() <= SLUG_MAX && SLUG.matcher(s).matches();
    }

    public static boolean validDate(String s) {
        return s == null || s.isBlank() || DATE.matcher(s.trim()).matches();
    }

    /** "[[slug|x]]" · "[[slug]]" → "slug" (링크가 아니면 그대로) */
    public static String stripLink(String s) {
        if (s == null) {
            return "";
        }
        Matcher m = LINK.matcher(s.trim());
        return m.matches() ? m.group(1).trim() : s.trim();
    }

    public static String joinList(List<String> l) {
        return l == null || l.isEmpty() ? null : String.join(",", l);
    }

    public static List<String> splitList(String s) {
        return s == null || s.isBlank() ? List.of()
                : Arrays.stream(s.split(",")).map(String::trim).filter(x -> !x.isEmpty()).toList();
    }

    /** 본문의 링크 대상 slug (나온 순서, 중복 제거) */
    public static List<String> links(String body) {
        Set<String> out = new LinkedHashSet<>();
        if (body != null) {
            Matcher m = LINK.matcher(body);
            while (m.find()) {
                out.add(m.group(1).trim().toLowerCase(Locale.ROOT));
            }
        }
        return List.copyOf(out);
    }

    /** 각주 인용 — (근거 slug, 인용문) */
    public record Quote(String slug, String text) {
    }

    public static List<Quote> footnoteQuotes(String body) {
        List<Quote> out = new ArrayList<>();
        if (body != null) {
            Matcher m = FOOTNOTE.matcher(body.replace("\r\n", "\n"));
            while (m.find()) {
                out.add(new Quote(m.group(1).trim().toLowerCase(Locale.ROOT), m.group(2)));
            }
        }
        return out;
    }

    /** 인용 비교용: NFC, 공백·마크다운 기호 제거, 소문자 */
    static String normalizeForMatch(String s) {
        String n = Normalizer.normalize(s == null ? "" : s, Normalizer.Form.NFC);
        return n.replaceAll("[\\s*_`#>~|\\[\\]]", "").replace('“', '"').replace('”', '"').replace('‘', '\'')
                .replace('’', '\'').toLowerCase(Locale.ROOT);
    }

    /** 인용문이 원문에 글자 그대로 있는가. "…" · "..." 는 생략 표시로 보고 조각이 순서대로 있으면 된다. */
    public static boolean quoteInText(String quote, String text) {
        String hay = normalizeForMatch(text);
        int from = 0;
        boolean any = false;
        for (String part : quote.split("…|\\.\\.\\.")) {
            String p = normalizeForMatch(part);
            if (p.isEmpty()) {
                continue;
            }
            int at = hay.indexOf(p, from);
            if (at < 0) {
                return false;
            }
            from = at + p.length();
            any = true;
        }
        return any;
    }

    /** 검색 토큰 (중복 포함 — 빈도 계산용) */
    public static List<String> tokenize(String text) {
        List<String> out = new ArrayList<>();
        if (text == null || text.isEmpty()) {
            return out;
        }
        Matcher m = WORD.matcher(Normalizer.normalize(text, Normalizer.Form.NFC).toLowerCase(Locale.ROOT));
        while (m.find()) {
            String w = m.group();
            if (hasHangul(w)) {
                if (w.length() >= 2 && !STOP.contains(w)) {
                    out.add(w);
                }
                for (int i = 0; i + 2 <= w.length(); i++) {
                    String bi = w.substring(i, i + 2);
                    if (!STOP.contains(bi)) {
                        out.add(bi);
                    }
                }
                if (w.length() == 1) {
                    out.add(w);
                }
            } else if ((w.length() >= 2 || Character.isDigit(w.charAt(0))) && !STOP.contains(w)) {
                out.add(w);
            }
        }
        return out;
    }

    static boolean hasHangul(String s) {
        for (int i = 0; i < s.length(); i++) {
            Character.UnicodeScript sc = Character.UnicodeScript.of(s.charAt(i));
            if (sc == Character.UnicodeScript.HANGUL) {
                return true;
            }
        }
        return false;
    }

    public static String sha256(String text) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(d);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** 마크다운에서 글자 수만 셀 때 (stub 판정) */
    static int plainLength(String body) {
        if (body == null) {
            return 0;
        }
        return body.replaceAll("(?m)^\\[\\^[^\\]]+]:.*$", "").replaceAll("[#>*_`\\-|\\[\\]()]", "").replaceAll("\\s+", "")
                .length();
    }
}
