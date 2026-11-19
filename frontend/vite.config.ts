import { defineConfig } from "vite";
import react from "@vitejs/plugin-react";

// 개발: `npm run dev` (http://localhost:5173) — API 와 mock Knox Agent 는 Spring Boot(8080)로 넘긴다.
// 배포: Gradle 이 `npm run build -- --outDir <build/frontend-dist>` 로 빌드해 jar 의 static/ 에 넣는다.
export default defineConfig({
  plugins: [react()],
  server: {
    port: 5173,
    strictPort: true,
    proxy: {
      "/api": { target: "http://localhost:8080", changeOrigin: true },
      "/mock-knox-agent": { target: "ws://localhost:8080", ws: true, changeOrigin: true },
    },
  },
  build: {
    target: "es2020",
    chunkSizeWarningLimit: 1024,
  },
});
