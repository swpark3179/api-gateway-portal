import type { ReactNode } from "react";
import { BrowserRouter, Navigate, Route, Routes, useLocation } from "react-router";
import { AuthProvider, useAuth } from "./auth/AuthContext";
import Layout from "./components/Layout";
import { Empty, Loading } from "./components/StateBlock";
import { ToastProvider } from "./components/Toast";
import ConsumerDetailScreen from "./screens/ConsumerDetailScreen";
import ConsumersScreen from "./screens/ConsumersScreen";
import FaqScreen from "./screens/FaqScreen";
import LoginScreen from "./screens/LoginScreen";
import MyAccessScreen from "./screens/MyAccessScreen";
import RouteDetailScreen from "./screens/RouteDetailScreen";
import RouteImportScreen from "./screens/RouteImportScreen";
import RoutesScreen from "./screens/RoutesScreen";
import ServiceDetailScreen from "./screens/ServiceDetailScreen";
import ServicesScreen from "./screens/ServicesScreen";
import UpstreamDetailScreen from "./screens/UpstreamDetailScreen";
import UpstreamsScreen from "./screens/UpstreamsScreen";
import AuditScreen from "./screens/admin/AuditScreen";
import BackupScreen from "./screens/admin/BackupScreen";
import WikiScreen from "./screens/admin/WikiScreen";
import GroupsScreen from "./screens/admin/GroupsScreen";
import UsersScreen from "./screens/admin/UsersScreen";

/** 로그인하지 않았으면 로그인 화면으로 (돌아올 경로를 next 로 넘긴다) */
function RequireAuth({ children }: { children: ReactNode }) {
  const { me, loggedOut } = useAuth();
  const location = useLocation();
  if (me === undefined) {
    return (
      <div className="login-wrap">
        <Loading message="로그인 상태 확인 중…" />
      </div>
    );
  }
  if (me === null) {
    if (loggedOut) return <Navigate to="/login?loggedOut=1" replace />;
    const next = location.pathname + location.search;
    return <Navigate to={`/login?next=${encodeURIComponent(next)}`} replace />;
  }
  return <>{children}</>;
}

/** 관리자 화면 — 메뉴는 숨기지만 주소로 들어와도 막는다 (실제 차단은 서버가 한다) */
function RequireAdmin({ children }: { children: ReactNode }) {
  const { me } = useAuth();
  if (!me?.admin) {
    return (
      <div className="main-inner">
        <Empty title="관리자만 볼 수 있는 화면입니다." message="설정 파일(portal.admins)에 등록된 관리자만 사용자·권한을 관리할 수 있습니다." />
      </div>
    );
  }
  return <>{children}</>;
}

export default function App() {
  return (
    <BrowserRouter>
      <ToastProvider>
        <AuthProvider>
          <Routes>
            <Route path="/login" element={<LoginScreen />} />
            <Route
              element={
                <RequireAuth>
                  <Layout />
                </RequireAuth>
              }
            >
              <Route path="/consumers" element={<ConsumersScreen />} />
              <Route path="/consumers/:env/:username" element={<ConsumerDetailScreen />} />
              <Route path="/routes" element={<RoutesScreen />} />
              <Route path="/routes/import" element={<RouteImportScreen />} />
              <Route path="/routes/:env/:id" element={<RouteDetailScreen />} />
              <Route path="/services" element={<ServicesScreen />} />
              <Route path="/services/:env/:id" element={<ServiceDetailScreen />} />
              <Route path="/upstreams" element={<UpstreamsScreen />} />
              <Route path="/upstreams/:env/:id" element={<UpstreamDetailScreen />} />
              <Route path="/me" element={<MyAccessScreen />} />
              <Route path="/faq" element={<FaqScreen />} />
              <Route path="/admin/users" element={<RequireAdmin><UsersScreen /></RequireAdmin>} />
              <Route path="/admin/groups" element={<RequireAdmin><GroupsScreen /></RequireAdmin>} />
              <Route path="/admin/audit" element={<RequireAdmin><AuditScreen /></RequireAdmin>} />
              <Route path="/admin/backups" element={<RequireAdmin><BackupScreen /></RequireAdmin>} />
              <Route path="/admin/wiki" element={<RequireAdmin><WikiScreen /></RequireAdmin>} />
              <Route path="/admin" element={<Navigate to="/admin/users" replace />} />
            </Route>
            <Route path="*" element={<Navigate to="/consumers" replace />} />
          </Routes>
        </AuthProvider>
      </ToastProvider>
    </BrowserRouter>
  );
}
