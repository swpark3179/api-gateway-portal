package com.shi.apigw.portal.access;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/** 역할그룹. 관리자가 사용자를 묶어 권한을 한꺼번에 부여하는 단위. */
@Entity
@Table(name = "role_group")
public class RoleGroup {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, length = 100)
    private String name;

    @Column(length = 500)
    private String description;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "created_by", nullable = false, length = 100)
    private String createdBy;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "updated_by", nullable = false, length = 100)
    private String updatedBy;

    protected RoleGroup() {
    }

    public RoleGroup(String name, String description, Instant at, String actor) {
        this.name = name;
        this.description = description;
        this.createdAt = at;
        this.createdBy = actor;
        this.updatedAt = at;
        this.updatedBy = actor;
    }

    public void update(String name, String description, Instant at, String actor) {
        this.name = name;
        this.description = description;
        touch(at, actor);
    }

    public void touch(Instant at, String actor) {
        this.updatedAt = at;
        this.updatedBy = actor;
    }

    public Long getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public String getDescription() {
        return description;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public String getCreatedBy() {
        return createdBy;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public String getUpdatedBy() {
        return updatedBy;
    }
}
