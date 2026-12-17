package com.shi.apigw.portal.wiki;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.List;

/**
 * llm-wiki 지식 페이지 (기존 reference_llm-wiki 의 마크다운 파일 하나 = 행 하나).
 * 목록 값(aliases · tags · sources)은 콤마로 이어 저장한다.
 */
@Entity
@Table(name = "wiki_page")
public class WikiPage {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 120)
    private String slug;

    @Column(nullable = false, length = 20)
    private String type;

    @Column(nullable = false, length = 200)
    private String title;

    @Column(nullable = false, length = 300)
    private String summary;

    @Column(nullable = false, length = 20)
    private String status;

    @Column(length = 30)
    private String kind;

    @Column(length = 500)
    private String aliases;

    @Column(length = 500)
    private String tags;

    @Column(length = 1000)
    private String sources;

    @Column(name = "superseded_by", length = 120)
    private String supersededBy;

    @Column(name = "raw_id")
    private Long rawId;

    @Column(name = "source_type", length = 30)
    private String sourceType;

    @Column(name = "source_date", length = 10)
    private String sourceDate;

    @Lob
    @Column(nullable = false)
    private String body;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "updated_by", nullable = false, length = 100)
    private String updatedBy;

    protected WikiPage() {
    }

    public WikiPage(String slug, Instant at, String by) {
        this.slug = slug;
        this.createdAt = at;
        this.updatedAt = at;
        this.updatedBy = by;
    }

    /** 내용 전체를 바꾼다 (slug · 원문 연결 · 생성 시각은 그대로) */
    public void edit(WikiPageInput in, Instant at, String by) {
        this.type = in.type();
        this.title = in.title();
        this.summary = in.summary();
        this.status = in.status();
        this.kind = blankToNull(in.kind());
        this.aliases = WikiText.joinList(in.aliases());
        this.tags = WikiText.joinList(in.tags());
        this.sources = WikiText.joinList(in.sources());
        this.supersededBy = blankToNull(in.supersededBy());
        this.sourceType = blankToNull(in.sourceType());
        this.sourceDate = blankToNull(in.sourceDate());
        this.body = in.body();
        this.updatedAt = at;
        this.updatedBy = by;
    }

    public void linkRaw(Long rawId) {
        this.rawId = rawId;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    public Long getId() {
        return id;
    }

    public String getSlug() {
        return slug;
    }

    public String getType() {
        return type;
    }

    public String getTitle() {
        return title;
    }

    public String getSummary() {
        return summary;
    }

    public String getStatus() {
        return status;
    }

    public String getKind() {
        return kind;
    }

    public List<String> aliasList() {
        return WikiText.splitList(aliases);
    }

    public List<String> tagList() {
        return WikiText.splitList(tags);
    }

    public List<String> sourceList() {
        return WikiText.splitList(sources);
    }

    public String getSupersededBy() {
        return supersededBy;
    }

    public Long getRawId() {
        return rawId;
    }

    public String getSourceType() {
        return sourceType;
    }

    public String getSourceDate() {
        return sourceDate;
    }

    public String getBody() {
        return body;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public String getUpdatedBy() {
        return updatedBy;
    }
}
