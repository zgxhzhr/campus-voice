# CampusVoice Web · 校园意见反馈平台前端

> 30 秒说清楚，留下邮箱就能收到回音。

学生端与管理端的前端实现。本目录是 `campus-voice` 仓库的 `web/`：
后端代码在同仓 `../src/`，系统文档在 `../docs/`。

- 前端设计文档：[docs/01_前端设计文档.md](docs/01_前端设计文档.md)
- 接口契约真源：[../docs/08_前后端接口对接契约.md](../docs/08_前后端接口对接契约.md)
- 后端待修复清单：[../docs/10_后端修改文档.md](../docs/10_后端修改文档.md)

---

## 现在能跑什么

| 端 | 页面 | 状态 |
|---|---|---|
| 学生 | 提交意见（邮箱验证码、可选分类、最多 5MB 多图上传） | 可用 |
| 学生 | 我的意见列表（分页加载）/ 详情（图片展示、补传图片）/ 补充反馈 | 可用 |
| 管理 | 登录 | 可用 |
| 管理 | 待办队列（分类/状态/情绪筛选、统计） | 可用 |
| 管理 | 卷宗：AI 判断可改、相似意见逐条勾选并确认合并、生成草稿、发送回复、下架、归档、图片查看 | 可用 |

开发期默认使用 **MSW** 按契约模拟，数据可交互（提交、改分类、回复都会真的改内存里的数据）；
mock 会校验后端的错误码与状态机约束。联调真实后端时切换 `VITE_USE_MOCK=false`。

- mock 模式验证码（学生端）：`123456`
- mock 模式管理端账号：`admin` / `admin123`
- 真实后端的初始管理员见 `../src/main/resources/data.sql`（生产必须更换）

---

## 快速开始

```bash
cd web             # 在 campus-voice 仓库根目录下
npm install
npm run dev        # http://localhost:5173
```

```bash
npm run build      # 类型检查 + 生产构建
npm run preview
```

联调真实后端时，把 `.env` 里的 `VITE_USE_MOCK` 改成 `false`，`VITE_API_TARGET` 指向后端地址
（默认 `http://localhost:8080`，Vite 已配 `/api` 与 `/actuator` 代理）。
mock 只在 `import.meta.env.DEV` 下启用，生产构建不会加载 MSW。

---

## 设计方向

不是通用 SaaS 后台，而是**意见箱与公文**的视觉语言：

- **结构用线**：层级靠留白、字重、发丝线，全局无卡片、无投影。
- **状态用章**：每条意见的状态是一枚略微倾斜的印章，颜色只编码状态，不编码情绪或分类。
- **两种处境两套密度**：学生端一屏一决策（560px 单列），管理端双栏高密度队列 + 卷宗。
- **离线可用**：不引外链字体与 CDN，断网演示也正常。

完整令牌、布局与交互约定见 [docs/01_前端设计文档.md](docs/01_前端设计文档.md)。

---

## 技术栈

| 层 | 选型 |
|---|---|
| 框架 | Vue 3.5（`<script setup>` + Composition API） |
| 语言 | TypeScript（`noUnusedLocals`、`erasableSyntaxOnly` 全开） |
| 构建 | Vite 8 |
| 路由 | Vue Router 5（懒加载，管理端独立分块） |
| 状态 | Pinia 4 |
| 组件 | Element Plus（仅管理端，随管理端分包加载） |
| 请求 | Axios（统一拆包、401 自动续期、错误归一化） |
| 模拟 | MSW 3 |

---

## 目录结构

```
docs/                  # 前端设计文档
src/
├── api/               # 端点、类型、axios 封装（后端口径变更只改这里）
├── mocks/             # MSW 处理器与种子数据（仅开发环境）
├── stores/            # 登录态
├── router/            # 路由表 + 守卫
├── styles/            # 设计令牌与基础样式
├── components/        # 印章、字段行、空状态、队列面板
├── layouts/           # 学生端 / 管理端外壳
└── views/
    ├── student/       # Submit / MyList / Detail
    └── admin/         # Login / QueueIndex / Dossier
```

---

## 与后端的边界

- 所有请求路径集中在 `src/api/endpoints.ts`，类型集中在 `src/api/types.ts`。
- 分类通过 `GET /api/v1/tags` 动态加载（失败时回退内置 5 个分类）；前端不再写死 tagId→名称映射。
- 前端按接口契约控制操作入口：仅 `HANDLING` 可回复/退回待处理、仅 `PENDING` 可受理/下架、仅 `REPLIED` 可补充信息。
  状态机最终校验仍以后端返回为准。
- 提交意见时分类可不选（`tagId: null`），由后端 AI 自动分类；管理员在卷宗中确认或修正。

---

## 待办

- [ ] 等待后端按 [10_后端修改文档](../docs/10_后端修改文档.md) 修复安全与数据完整性问题后完成真实后端联调
- [ ] 统一错误页（404 / 403）
- [ ] 前端自动化测试
