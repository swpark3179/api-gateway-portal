package com.shi.apigw.portal.wiki;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** llm-wiki 규약: 링크 · 각주 인용 · 인용 검사 · 한국어 토큰 · BM25 검색 · 점검 */
class WikiTextTest {

    static WikiPage page(String slug, String type, String title, String summary, String body, List<String> sources) {
        WikiPage p = new WikiPage(slug, Instant.parse("2026-01-01T00:00:00Z"), "t");
        p.edit(new WikiPageInput(slug, type, title, summary, "draft", "", List.of(), List.of(), sources, "", "", "", body)
                .normalized(), Instant.parse("2026-01-01T00:00:00Z"), "t");
        return p;
    }

    @Test
    @DisplayName("링크는 [[slug]] · [[slug|이름]] · [[slug#절]] 모두 slug 로, 각주 인용은 (근거 slug, 인용문)")
    void linksAndFootnotes() {
        String body = "ERP 는 [[erp-system|ERP]] 와 [[mes]] 를 쓴다[^1]. [[erp-system#history]]\n\n"
                + "[^1]: [[src-2026-01-05-meeting]] — \"토큰 만료는 24시간으로 한다\"";
        assertThat(WikiText.links(body)).containsExactly("erp-system", "mes", "src-2026-01-05-meeting");
        assertThat(WikiText.footnoteQuotes(body)).containsExactly(new WikiText.Quote("src-2026-01-05-meeting", "토큰 만료는 24시간으로 한다"));
        assertThat(WikiText.stripLink("[[src-a|원문]]")).isEqualTo("src-a");
    }

    @Test
    @DisplayName("인용 검사: 공백·마크다운 기호를 무시하고 글자 그대로 비교, … 는 조각이 순서대로 있으면 된다")
    void quoteCheck() {
        String raw = "회의 결과\n- **토큰 만료**는 24시간으로 한다.\n- 운영 반영은 2월 3일에 한다.";
        assertThat(WikiText.quoteInText("토큰 만료는 24시간으로 한다", raw)).isTrue();
        assertThat(WikiText.quoteInText("토큰 만료는 … 2월 3일에 한다", raw)).isTrue();
        assertThat(WikiText.quoteInText("토큰 만료는 12시간으로 한다", raw)).isFalse();
        assertThat(WikiText.quoteInText("2월 3일 … 토큰 만료", raw)).isFalse(); // 순서가 다르면 안 됨
    }

    @Test
    @DisplayName("한국어 토큰: 낱말 전체 + 두 글자 묶음이라 조사가 붙어도 찾는다. 흔한 질문 말은 뺀다")
    void tokenize() {
        assertThat(WikiText.tokenize("토큰재발급은")).contains("토큰재발급은", "토큰", "재발", "발급");
        assertThat(WikiText.tokenize("어떻게 하나요")).doesNotContain("어떻", "떻게", "나요");
        assertThat(WikiText.tokenize("APISIX jwt-auth 3")).contains("apisix", "jwt", "auth", "3");
    }

    @Test
    @DisplayName("BM25: 제목에 있는 말이 본문에만 있는 말보다 점수가 높고, 관계없는 페이지는 나오지 않는다")
    void search() {
        WikiSearch.Index idx = WikiSearch.build(List.of(
                page("token-reissue", "concept", "토큰 재발급", "secret 을 바꿔 새 토큰을 만든다", "기존 토큰은 무효가 된다.", List.of()),
                page("route-groups", "concept", "Route 권한그룹", "allowed_groups 규칙", "토큰과 상관없이 그룹이 겹쳐야 한다.", List.of()),
                page("upstream-health", "concept", "헬스체크", "노드 상태 확인", "active · passive 체크", List.of())));
        List<WikiSearch.Hit> hits = WikiSearch.search(idx, "토큰을 재발급하려면 어떻게 하나요?", 5);
        assertThat(hits).isNotEmpty();
        assertThat(hits.get(0).slug()).isEqualTo("token-reissue");
        assertThat(hits).extracting(WikiSearch.Hit::slug).doesNotContain("upstream-health");
        assertThat(WikiSearch.search(idx, "어떻게 하나요", 5)).isEmpty();
    }

    @Test
    @DisplayName("점검: 없는 링크 · 고아 · 짧은 본문 · 근거 없음 · superseded 대상 없음 · 제목 중복 · stable 후보")
    void lint() {
        WikiPage src1 = page("src-a", "source", "원문 A", "a", "원문 A 의 요약입니다. 회의에서 정한 토큰 정책을 정리했습니다. [[token]] 참고. 길이를 채우는 문장입니다.", List.of());
        WikiPage src2 = page("src-b", "source", "원문 B", "b", "원문 B 의 요약입니다. [[token]] 과 [[nope]] 을 링크합니다. 길이를 채우는 문장을 더 씁니다. 충분히 깁니다.", List.of());
        WikiPage token = page("token", "concept", "토큰", "t", "토큰 정책입니다. 만료는 24시간입니다. [[src-a]] [[src-b]] 를 근거로 합니다. 길이를 채우는 문장입니다.", List.of("src-a", "src-b"));
        WikiPage stub = page("stub", "concept", "토큰", "s", "짧음", List.of());
        WikiService.LintReport r = WikiService.lint(List.of(src1, src2, token, stub), Instant.parse("2026-02-01T00:00:00Z"));
        assertThat(r.issues()).anyMatch(i -> i.code().equals("broken-link") && i.slug().equals("src-b") && i.message().contains("nope"));
        assertThat(r.issues()).anyMatch(i -> i.code().equals("orphan") && i.slug().equals("stub"));
        assertThat(r.issues()).anyMatch(i -> i.code().equals("stub") && i.slug().equals("stub"));
        assertThat(r.issues()).anyMatch(i -> i.code().equals("uncited-page") && i.slug().equals("stub"));
        assertThat(r.issues()).anyMatch(i -> i.code().equals("duplicate-title"));
        assertThat(r.issues()).anyMatch(i -> i.code().equals("promotion-candidate") && i.slug().equals("token"));
        assertThat(r.issues()).noneMatch(i -> i.slug().equals("token") && i.code().equals("orphan"));
        assertThat(r.errors()).isEqualTo(1);
    }
}
