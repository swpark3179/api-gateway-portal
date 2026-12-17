import type { ReactNode } from "react";
import { NavLink, Outlet } from "react-router";
import { useAuth, useMe } from "../auth/AuthContext";
import AiAssistant from "./AiAssistant";
import { IconBook, IconConsumer, IconDatabase, IconGroup, IconHistory, IconLayers, IconLogout, IconRoute, IconServer, IconShield, IconSparkle, IconUsers } from "./Icons";

function Item({ to, icon, label }: { to: string; icon: ReactNode; label: string }) {
  return (
    <NavLink to={to} className={({ isActive }) => "lnb-item" + (isActive ? " on" : "")}>
      <span className="ic">{icon}</span>
      {label}
    </NavLink>
  );
}

export default function Layout() {
  const me = useMe();
  const { logout } = useAuth();
  const initial = (me.name || me.loginId || "?").slice(0, 1).toUpperCase();

  // 로그아웃하면 RequireAuth 가 /login?loggedOut=1 로 보낸다 (자동 재로그인 안 함)
  const onLogout = () => void logout();

  return (
    <div className="shell">
      <header className="gnb">
        <span className="brand">
          API Gateway<span className="dot">·</span>
          <span className="x">Portal</span>
          <span className="pill" />
        </span>
        <span className="brand-sub">IT파트 3세대 API</span>
        <div style={{ flex: 1 }} />
        <div className="gnb-user">
          <div className="who">
            <b>
              {me.name || me.loginId}
              {me.admin && (
                <span className="badge primary" style={{ marginLeft: 6 }}>
                  관리자
                </span>
              )}
            </b>
            <span>
              {me.deptName ? `${me.deptName} · ` : ""}
              {me.loginId}
            </span>
          </div>
          <span className="avatar md">{initial}</span>
          <button className="icon-btn" title="로그아웃" onClick={onLogout}>
            <IconLogout />
          </button>
        </div>
      </header>

      <nav className="lnb">
        <div className="lnb-section">게이트웨이</div>
        <Item to="/consumers" icon={<IconConsumer />} label="Consumer 목록" />
        <Item to="/routes" icon={<IconRoute />} label="Route 목록" />
        <Item to="/services" icon={<IconLayers />} label="Service 목록" />
        <Item to="/upstreams" icon={<IconServer />} label="Upstream 목록" />
        <div className="lnb-section">AI</div>
        <Item to="/faq" icon={<IconSparkle />} label="AI FAQ" />
        <div className="lnb-section">내 정보</div>
        <Item to="/me" icon={<IconShield />} label="내 권한" />
        {me.admin && (
          <>
            <div className="lnb-section">관리</div>
            <Item to="/admin/users" icon={<IconUsers />} label="사용자" />
            <Item to="/admin/groups" icon={<IconGroup />} label="역할그룹" />
            <Item to="/admin/audit" icon={<IconHistory />} label="변경 이력" />
            <Item to="/admin/backups" icon={<IconDatabase />} label="DB 백업" />
            <Item to="/admin/wiki" icon={<IconBook />} label="llm-wiki" />
          </>
        )}
      </nav>

      <main className="main">
        <Outlet />
      </main>
      <AiAssistant />
    </div>
  );
}
