import React from "react";
import ReactDOM from "react-dom/client";

// 폰트 — 디자인 토큰(--font-sans / --font-mono)과 같은 패밀리. 로컬 번들이라 외부망 없이 뜬다.
import "@fontsource/noto-sans-kr/400.css";
import "@fontsource/noto-sans-kr/500.css";
import "@fontsource/noto-sans-kr/600.css";
import "@fontsource/noto-sans-kr/700.css";
import "@fontsource/roboto-mono/400.css";
import "@fontsource/roboto-mono/700.css";

// 순서 주의: app.css 가 kit.css 를 덮어쓴다 (api-gateway-manager 와 같은 순서)
import "./styles/colors_and_type.css";
import "./styles/kit.css";
import "./styles/app.css";
import "./styles/ai-answer.css";
import "./styles/motion.css";

import App from "./App";

ReactDOM.createRoot(document.getElementById("root")!).render(
  <React.StrictMode>
    <App />
  </React.StrictMode>,
);
