package com.shi.apigw.portal.access;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.time.Instant;
import java.util.Objects;

/** 사용자 개인에게 직접 부여한 권한 (기능 코드 × 환경). */
@Entity
@Table(name = "user_permission")
@IdClass(UserPermission.Key.class)
public class UserPermission {

    @Id
    @Column(name = "user_id")
    private Long userId;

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

    protected UserPermission() {
    }

    public UserPermission(Long userId, Grant grant, Instant grantedAt, String grantedBy) {
        this.userId = userId;
        this.permissionCode = grant.code().name();
        this.env = grant.env().key();
        this.grantedAt = grantedAt;
        this.grantedBy = grantedBy;
    }

    public Long getUserId() {
        return userId;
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
        private Long userId;
        private String permissionCode;
        private String env;

        public Key() {
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Key k && Objects.equals(userId, k.userId)
                    && Objects.equals(permissionCode, k.permissionCode) && Objects.equals(env, k.env);
        }

        @Override
        public int hashCode() {
            return Objects.hash(userId, permissionCode, env);
        }
    }
}
