package com.shi.apigw.portal.access;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.time.Instant;
import java.util.Objects;

/** 역할그룹에 부여한 권한 (기능 코드 × 환경). */
@Entity
@Table(name = "group_permission")
@IdClass(GroupPermission.Key.class)
public class GroupPermission {

    @Id
    @Column(name = "group_id")
    private Long groupId;

    @Id
    @Column(name = "permission_code", length = 64)
    private String permissionCode;

    /** dev / prod */
    @Id
    @Column(name = "env", length = 10)
    private String env;

    @Column(name = "granted_at", nullable = false)
    private Instant grantedAt;

    @Column(name = "granted_by", nullable = false, length = 100)
    private String grantedBy;

    protected GroupPermission() {
    }

    public GroupPermission(Long groupId, Grant grant, Instant grantedAt, String grantedBy) {
        this.groupId = groupId;
        this.permissionCode = grant.code().name();
        this.env = grant.env().key();
        this.grantedAt = grantedAt;
        this.grantedBy = grantedBy;
    }

    public Long getGroupId() {
        return groupId;
    }

    public String getPermissionCode() {
        return permissionCode;
    }

    public String getEnv() {
        return env;
    }

    public Instant getGrantedAt() {
        return grantedAt;
    }

    public String getGrantedBy() {
        return grantedBy;
    }

    /** JPA {@code @IdClass} */
    public static class Key implements Serializable {
        private Long groupId;
        private String permissionCode;
        private String env;

        public Key() {
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Key k && Objects.equals(groupId, k.groupId)
                    && Objects.equals(permissionCode, k.permissionCode) && Objects.equals(env, k.env);
        }

        @Override
        public int hashCode() {
            return Objects.hash(groupId, permissionCode, env);
        }
    }
}
