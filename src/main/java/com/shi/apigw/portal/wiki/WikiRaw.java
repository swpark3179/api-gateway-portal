package com.shi.apigw.portal.wiki;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;
import java.time.Instant;

/** llm-wiki 원문. 한 번 저장하면 고치지 않는다 (같은 내용은 sha256 으로 막는다). */
@Entity
@Table(name = "wiki_raw")
public class WikiRaw {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 200)
    private String title;

    @Column(name = "file_name", length = 200)
    private String fileName;

    @Column(name = "source_type", nullable = false, length = 30)
    private String sourceType;

    @Column(name = "source_date", length = 10)
    private String sourceDate;

    @Lob
    @Column(nullable = false)
    private String content;

    @Column(nullable = false, length = 64)
    private String sha256;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "created_by", nullable = false, length = 100)
    private String createdBy;

    protected WikiRaw() {
    }

    public WikiRaw(String title, String fileName, String sourceType, String sourceDate, String content, String sha256,
                   Instant at, String by) {
        this.title = title;
        this.fileName = fileName;
        this.sourceType = sourceType;
        this.sourceDate = sourceDate;
        this.content = content;
        this.sha256 = sha256;
        this.createdAt = at;
        this.createdBy = by;
    }

    public Long getId() {
        return id;
    }

    public String getTitle() {
        return title;
    }

    public String getFileName() {
        return fileName;
    }

    public String getSourceType() {
        return sourceType;
    }

    public String getSourceDate() {
        return sourceDate;
    }

    public String getContent() {
        return content;
    }

    public String getSha256() {
        return sha256;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public String getCreatedBy() {
        return createdBy;
    }
}
