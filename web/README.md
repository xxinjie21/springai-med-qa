# Med-QA Web 聊天端

Vue 3 + Vite 的最小聊天界面，对接同仓库后端的 SSE 问诊接口。

## 运行

```bash
npm install
npm run dev
```

开发服务器默认 `http://localhost:5173`，`/api` 由 `vite.config.js` 代理到
`http://localhost:8080`（后端仍占 8080，前端不占）。

构建：

```bash
npm run build
```

产物在 `dist/`。

## 使用

1. 在顶部填写 API Key、租户、科室、患者；这些值保存在浏览器 localStorage。
2. 「新建会话」会调用 `POST /api/sessions`；左侧列表来自 `GET /api/sessions`。
3. 切换会话时通过 `GET /api/sessions/{id}/transcript` 恢复消息。
4. 输入问题后 `POST /api/chat/stream` 返回 SSE，回答逐字显示，「发送」在流式期间
   变成「停止」，用 AbortController 中断连接。

后端在流里发送 `message` / `sources` / `done` / `error` 四种事件；`sources` 是本轮命中的
引用来源（JSON 数组，无命中时不发），回答下方由 `SourceList` 展示，没有来源时显示「无引用」。
