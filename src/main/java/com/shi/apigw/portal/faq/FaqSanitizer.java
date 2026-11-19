package com.shi.apigw.portal.faq;

import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * FAQ 로 남기기 전에 질문자 정보를 가린다.
 *
 * <ul>
 *   <li>등록자 본인의 이름 · Knox ID · EPID · 사번 · 메일(앞부분 포함) → [질문자]</li>
 *   <li>메일 주소 → [메일], 전화번호 → [전화번호], 주민번호 형식 → [개인정보]</li>
 *   <li>EPID 처럼 생긴 값(영문 대문자로 시작하는 20자 영문 대문자·숫자, 숫자 8개 이상) → [EPID]</li>
 * </ul>
 */
public final class FaqSanitizer {

    static final String ASKER = "[질문자]";

    private static final Pattern EMAIL = Pattern.compile("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}");
    private static final Pattern RRN = Pattern.compile("(?<!\\d)\\d{6}-[1-4]\\d{6}(?!\\d)");
    private static final Pattern PHONE = Pattern.compile(
            "(?<![\\d.])(?:\\+82[-\\s.]?(?:0)?1[016789]|01[016789]|0(?:2|[3-6][1-5]))[-\\s.]?\\d{3,4}[-\\s.]?\\d{4}(?![\\d.])");
    private static final Pattern EPID = Pattern.compile("(?<![A-Za-z0-9])[A-Z][A-Z0-9]{19}(?![A-Za-z0-9])");

    private FaqSanitizer() {
    }

    /** @param identities 등록자 본인을 가리키는 값 (비었거나 2자 미만은 무시) */
    public static String sanitize(String text, Collection<String> identities) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        String out = text;
        List<String> ids = identities.stream()
                .filter(s -> s != null && s.trim().length() >= 2)
                .map(String::trim)
                .distinct()
                .sorted(Comparator.comparingInt(String::length).reversed()) // 긴 값부터 (메일 → 메일 앞부분)
                .toList();
        for (String id : ids) {
            out = Pattern.compile(Pattern.quote(id), Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE)
                    .matcher(out).replaceAll(Matcher.quoteReplacement(ASKER));
        }
        out = EMAIL.matcher(out).replaceAll("[메일]");
        out = RRN.matcher(out).replaceAll("[개인정보]");
        out = PHONE.matcher(out).replaceAll("[전화번호]");
        Matcher m = EPID.matcher(out);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            long digits = m.group().chars().filter(Character::isDigit).count();
            m.appendReplacement(sb, digits >= 8 ? "[EPID]" : Matcher.quoteReplacement(m.group()));
        }
        m.appendTail(sb);
        return sb.toString();
    }
}
