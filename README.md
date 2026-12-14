# CampusVoice Web · 校园意见反馈平台前端

> 30 秒说清楚，留下邮箱就能收到回音。

学生端与管理端的前端实现。**本仓库只做前端**，后端与系统级设计文档在
[campus-voice-server](https://github.com/zgxhzhr/campus-voice-server)，由其他成员维护。

> **当前是两个仓库的临时状态。** 计划在后端业务代码推送后，把本仓库以 `web/` 子目录并入后端仓库，
> 形成单仓库（后端文件位置不变）。原因与执行方式见 [docs/README.md](docs/README.md) 的「仓库状态」。

---

## 现在能跑什么

| 端 | 页面 | 状态 |
|---|---|---|
| 学生 | 提交意见（含邮箱验证码验证） | 可用 |
| 学生 | 我的意见列表 / 详情 / 补充反馈 | 可用 |
| 管理 | 登录 | 可用 |
| 管理 | 待办队列（分类/状态/情绪筛选、搜索、统计） | 可用 |
| 管理 | 卷宗：AI 判断可改、相似合并、生成草稿、发送回复、下架、归档 | 可用 |

后端尚未联调，开发期用 **MSW** 按契约模拟，数据可交互（提交、改分类、回复都会真的改内存里的数据）。

- 验证码（学生端）：`123456`
- 管理端账号：`admin` / `admin123`

---

## 快速开始

```bash
npm install
npm run dev        # http://localhost:5173
```

```bash
npm run build      # 类型检查 + 生产构建
npm run preview
```

联调真实后端时，把 `.env` 里的 `VITE_USE_MOCK` 改成 `false`，`VITE_API_TARGET` 指向后端地址
（默认 `http://localhost:8080`，Vite 已配 `/api` 与 `/actuator` 代理）。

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
| 语言 | TypeScript（`noUnusedLocals`、`noErasableSyntax` 全开） |
| 构建 | Vite 8 |
| 路由 | Vue Router 5（懒加载，管理端独立分块） |
| 状态 | Pinia 4 |
| 组件 | Element Plus（仅管理端，随管理端分包加载） |
| 请求 | Axios（统一拆包、401 清理、错误归一化） |
| 模拟 | MSW 3 |

---

## 目录结构

```
docs/                  # 前端设计文档与接口契约
src/
├── api/               # 端点、类型、axios 封装（后端口径变更只改这里）
├── mocks/             # MSW 处理器与种子数据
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

- 前端**不判断**业务规则（状态机合法性、AI 结果可信度），一律以后端返回为准。
- 所有请求路径集中在 `src/api/endpoints.ts`。
- **接口口径存在待确认冲突**：后端 SRS 与 DDD 对同一批接口给了两套路径
  （如 `/api/v1/feedback` vs `/api/v1/student/feedback`）。
  当前按 DDD 实现，详见 [docs/02_接口契约.md](docs/02_接口契约.md) §二。**需要后端作者拍板。**

---

## 待办

- [ ] 图片上传（后端 MinIO 接口就绪后接入，前端已留位置）
- [ ] 真实后端联调，替换 MSW
- [ ] 统计面板独立页（当前统计条在队列顶部）
- [ ] 统一错误页（404 / 403）
