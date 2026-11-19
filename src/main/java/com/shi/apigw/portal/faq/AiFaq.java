package com.shi.apigw.portal.faq;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;
import java.time.Instant;

/** AI FAQ 한 건. 작성자는 두지 않는다 (질문자 정보를 가린다). */
@Entity
@Table(name = "ai_faq")
public class AiFaq {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 200)
    private String title;

    @Column(nullable = false, length = 50)
    private String category;

    /** JSON [{"role","content"}] — 가린 뒤의 대화 */
    @Lob
    @Column(nullable = false)
    private String conversation;

    @Column(length = 100)
    private String model;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected AiFaq() {
    }

    public AiFaq(String title, String category, String conversation, String model, Instant at) {
        this.title = title;
        this.category = category;
        this.conversation = conversation;
        this.model = model;
        this.createdAt = at;
        this.updatedAt = at;
    }

    public void edit(String title, String category, Instant at) {
        this.title = title;
        this.category = category;
        this.updatedAt = at;
    }

    public Long getId() {
        return id;
    }

    public String getTitle() {
        return title;
    }

    public String getCategory() {
        return category;
    }

    public String getConversation() {
        return conversation;
    }

    public String getModel() {
        return model;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
