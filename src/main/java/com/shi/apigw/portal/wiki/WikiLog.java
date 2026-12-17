package com.shi.apigw.portal.wiki;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;
import java.time.Instant;

/** llm-wiki 작업 기록 한 줄 (덧붙이기만 한다). */
@Entity
@Table(name = "wiki_log")
public class WikiLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 20)
    private String op;

    @Column(nullable = false, length = 300)
    private String title;

    @Lob
    private String detail;

    @Column(nullable = false, length = 100)
    private String actor;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected WikiLog() {
    }

    public WikiLog(String op, String title, String detail, String actor, Instant at) {
        this.op = op;
        this.title = title.length() > 300 ? title.substring(0, 300) : title;
        this.detail = detail;
        this.actor = actor;
        this.createdAt = at;
    }

    public Long getId() {
        return id;
    }

    public String getOp() {
        return op;
    }

    public String getTitle() {
        return title;
    }

    public String getDetail() {
        return detail;
    }

    public String getActor() {
        return actor;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
