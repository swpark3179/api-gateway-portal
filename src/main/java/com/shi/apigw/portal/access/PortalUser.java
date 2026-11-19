package com.shi.apigw.portal.access;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/**
 * 포털 사용자. 관리자가 EPID(Knox 사용자 고유 ID, EP_USERID)로 미리 등록하고, 첫 SSO 로그인 때 Knox ID·이름·부서가 채워진다.
 * 이름·부서 등은 로그인할 때마다 Knox 정보로 갱신한다.
 *
 * <p>사람을 가리키는 키는 EPID 다. Knox ID 는 메일 주소의 @ 앞부분이라 도메인이 다른 사람끼리 겹칠 수 있고,
 * 예전(EPID 도입 전)에 Knox ID 로 등록된 행은 다음 로그인 때 EPID 가 채워진다.
 */
@Entity
@Table(name = "portal_user")
public class PortalUser {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** EPID (EP_USERID), 대문자. 예전에 Knox ID 로 등록하고 아직 로그인하지 않은 행은 null */
    @Column(length = 64, unique = true)
    private String epid;

    /** Knox ID (EP_LOGINID), 소문자. EPID 로 등록하고 아직 로그인하지 않았으면 null */
    @Column(name = "login_id", unique = true, length = 100)
    private String loginId;

    @Column(length = 20)
    private String sabun;

    @Column(length = 100)
    private String name;

    @Column(name = "name_en", length = 100)
    private String nameEn;

    @Column(name = "dept_name", length = 200)
    private String deptName;

    @Column(name = "comp_name", length = 200)
    private String compName;

    @Column(length = 200)
    private String email;

    /** 사전 등록 후 아직 로그인하지 않았으면 null */
    @Column(name = "first_login_at")
    private Instant firstLoginAt;

    @Column(name = "last_login_at")
    private Instant lastLoginAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    /** "sso" 또는 등록한 관리자 Knox ID */
    @Column(name = "created_by", nullable = false, length = 100)
    private String createdBy;

    protected PortalUser() {
    }

    public PortalUser(String epid, String loginId, Instant createdAt, String createdBy) {
        this.epid = epid;
        this.loginId = loginId;
        this.createdAt = createdAt;
        this.createdBy = createdBy;
    }

    /** 로그인한 Knox 계정으로 식별자를 채운다 — EPID 는 비어 있을 때만, Knox ID 는 바뀌었으면 갱신 */
    public void linkIdentity(String epid, String loginId) {
        if (this.epid == null && epid != null) {
            this.epid = epid;
        }
        if (loginId != null) {
            this.loginId = loginId;
        }
    }

    /** 이 Knox ID 가 다른 사람에게 넘어갔을 때 (Knox ID 재사용) 예전 행에서 뗀다 */
    public void clearLoginId() {
        this.loginId = null;
    }

    /** 이력·화면 표시용 식별자: Knox ID, 아직 모르면 EPID */
    public String displayId() {
        return loginId != null ? loginId : epid;
    }

    /** 로그인 시 Knox 정보로 프로필을 갱신한다. 빈 값은 기존 값을 지우지 않는다. */
    public void updateProfile(String sabun, String name, String nameEn, String deptName, String compName, String email) {
        this.sabun = keep(this.sabun, sabun, 20);
        this.name = keep(this.name, name, 100);
        this.nameEn = keep(this.nameEn, nameEn, 100);
        this.deptName = keep(this.deptName, deptName, 200);
        this.compName = keep(this.compName, compName, 200);
        this.email = keep(this.email, email, 200);
    }

    public void markLogin(Instant at) {
        if (firstLoginAt == null) {
            firstLoginAt = at;
        }
        lastLoginAt = at;
    }

    private static String keep(String current, String incoming, int max) {
        if (incoming == null || incoming.isBlank()) {
            return current;
        }
        String v = incoming.trim();
        return v.length() > max ? v.substring(0, max) : v;
    }

    public Long getId() {
        return id;
    }

    public String getEpid() {
        return epid;
    }

    public String getLoginId() {
        return loginId;
    }

    public String getSabun() {
        return sabun;
    }

    public String getName() {
        return name;
    }

    public String getNameEn() {
        return nameEn;
    }

    public String getDeptName() {
        return deptName;
    }

    public String getCompName() {
        return compName;
    }

    public String getEmail() {
        return email;
    }

    public Instant getFirstLoginAt() {
        return firstLoginAt;
    }

    public Instant getLastLoginAt() {
        return lastLoginAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public String getCreatedBy() {
        return createdBy;
    }
}
