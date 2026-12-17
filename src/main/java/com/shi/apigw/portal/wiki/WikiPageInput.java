package com.shi.apigw.portal.wiki;

import java.util.List;

/**
 * 페이지 저장 값 (수동 편집 · 수집 제안 공통).
 *
 * @param slug         영문 소문자 kebab-case (만든 뒤에는 바꿀 수 없다)
 * @param type         source · entity · concept · synthesis
 * @param status       draft · stable · contested · superseded · archived
 * @param kind         entity 종류 (system · team …)
 * @param sources      근거 source 페이지 slug
 * @param supersededBy status 가 superseded 일 때 대체한 페이지 slug
 * @param sourceType   source 페이지의 원문 종류 (doc · meeting …)
 * @param sourceDate   source 페이지의 원문 날짜 YYYY-MM-DD
 * @param body         마크다운 본문
 */
public record WikiPageInput(String slug, String type, String title, String summary, String status, String kind,
                            List<String> aliases, List<String> tags, List<String> sources, String supersededBy,
                            String sourceType, String sourceDate, String body) {

    /** 앞뒤 공백 정리 · 빈 목록 정리 · 기본값(status=draft) */
    public WikiPageInput normalized() {
        return new WikiPageInput(trim(slug).toLowerCase(java.util.Locale.ROOT), trim(type).toLowerCase(java.util.Locale.ROOT),
                trim(title), trim(summary).replaceAll("\\s+", " "),
                trim(status).isEmpty() ? "draft" : trim(status).toLowerCase(java.util.Locale.ROOT),
                trim(kind).toLowerCase(java.util.Locale.ROOT), clean(aliases), clean(tags),
                clean(sources).stream().map(s -> WikiText.stripLink(s).toLowerCase(java.util.Locale.ROOT)).distinct().toList(),
                WikiText.stripLink(trim(supersededBy)).toLowerCase(java.util.Locale.ROOT),
                trim(sourceType).toLowerCase(java.util.Locale.ROOT), trim(sourceDate),
                body == null ? "" : body.replace("\r\n", "\n").strip());
    }

    private static String trim(String s) {
        return s == null ? "" : s.trim();
    }

    private static List<String> clean(List<String> l) {
        return l == null ? List.of()
                : l.stream().filter(java.util.Objects::nonNull).map(String::trim).map(s -> s.replace(",", " "))
                        .filter(s -> !s.isEmpty()).distinct().toList();
    }
}
