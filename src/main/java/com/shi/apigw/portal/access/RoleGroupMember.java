package com.shi.apigw.portal.access;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.time.Instant;
import java.util.Objects;

/** 역할그룹 소속 (그룹 ↔ 사용자). */
@Entity
@Table(name = "role_group_member")
@IdClass(RoleGroupMember.Key.class)
public class RoleGroupMember {

    @Id
    @Column(name = "group_id")
    private Long groupId;

    @Id
    @Column(name = "user_id")
    private Long userId;

    @Column(name = "added_at", nullable = false)
    private Instant addedAt;

    @Column(name = "added_by", nullable = false, length = 100)
    private String addedBy;

    protected RoleGroupMember() {
    }

    public RoleGroupMember(Long groupId, Long userId, Instant addedAt, String addedBy) {
        this.groupId = groupId;
        this.userId = userId;
        this.addedAt = addedAt;
        this.addedBy = addedBy;
    }

    public Long getGroupId() {
        return groupId;
    }

    public Long getUserId() {
        return userId;
    }

    public Instant getAddedAt() {
        return addedAt;
    }

    public String getAddedBy() {
        return addedBy;
    }

    /** JPA {@code @IdClass} — 필드 이름이 엔티티의 {@code @Id} 필드와 같아야 한다. */
    public static class Key implements Serializable {
        private Long groupId;
        private Long userId;

        public Key() {
        }

        public Key(Long groupId, Long userId) {
            this.groupId = groupId;
            this.userId = userId;
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Key k && Objects.equals(groupId, k.groupId) && Objects.equals(userId, k.userId);
        }

        @Override
        public int hashCode() {
            return Objects.hash(groupId, userId);
        }
    }
}
