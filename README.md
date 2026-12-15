# CampusVoice Server · 校园意见反馈平台

[![License: MPL 2.0](https://img.shields.io/badge/License-MPL%202.0-brightgreen.svg)](LICENSE)
![Java](https://img.shields.io/badge/Java-17-orange)
![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.2-6DB33F)

> 学生提意见 → AI 自动分类/情绪/聚类 → 管理员审核回复 → 学生收到闭环通知。

**CampusVoice** 是一个轻量、低摩擦、有闭环的校园意见收集与处理系统。
本仓库同时包含**服务端**与**前端**：服务端负责匿名身份、意见状态机、AI 服务网关、脱敏存储、
邮件通知与审计留痕；前端是学生端与管理端两个界面。

---

## 仓库结构

```
campus-voice/
├── src/          # Spring Boot 服务端
├── docs/         # 系统设计文档（01~08、99）
└── web/          # Vue 3 前端（学生端 + 管理端）
```

- 前端启动方式见 [web/README.md](web/README.md)，前端设计文档在 [web/docs](web/docs/)。
- 前后端接口以 [docs/08_前后端接口对接契约.md](docs/08_前后端接口对接契约.md) 为准。

---

## 为什么做这个

现有渠道都跑不通"收意见"这件事：

| 渠道 | 问题 |
|---|---|
| 辅导员 / 班主任微信 | 职责内事务已超负荷，意见被淹没、无闭环 |
| 校长信箱 | 层级高、入口隐蔽、处理周期长 |
| 匿名树洞 / 贴吧 | 无官方背书，无人跟进，容易变成吐槽墙 |
| 智慧校园平台 | 功能全但重且贵，单点工具用不上 |

痛点很具体：**不知道找谁、提交后石沉大海、同类意见重复提交、怕报复不敢实名、人工分类效率低**。
本项目的差异化是 **轻量 + AI 自动化 + 闭环反馈**。

---

## 核心设计：人机协同

这是本项目的核心。**AI 只做标准化、可自动化的部分，价值判断与最终措辞交给人。**

### AI 承担

| 任务 | 触发时机 | 出错降级 |
|---|---|---|
| 意见文本自动分类（教学/后勤/设施/安全/其他） | 学生提交后 | 置信度 < 70% 标记"待人工确认" |
| 情绪极性分析（正/负/中性 + 强度） | 学生提交后 | 降级为默认中性 |
| 相似意见聚类（向量相似度） | 学生提交后 | 降级为关键词精确匹配 |
| 敏感词检测 | 学生提交后 | 规则引擎 + AI 双保险，只标记不自动下架 |
| 回复草稿生成（引用历史模板，抑制幻觉） | 管理员点击生成 | 降级为历史模板填充 |
| 标签自动补全 | 学生输入时 | 降级为静态标签库 |

### 人负责

| 任务 | 说明 |
|---|---|
| 最终分类确认 | AI 可能误判（如把"体育课设施问题"归为教学） |
| 意见价值判断 | 什么该上报、什么该归档，需要业务理解 |
| 回复最终措辞 | AI 草稿需人工定稿才能发出 |
| 敏感内容判定 | 负面事实陈述 ≠ 人身攻击，人来判断 |
| 相似意见合并决策 | 85% 相似度 ≠ 同一件事 |

### AI 可信度保障（每条都有落地实现）

- **人工确认**：AI 分类/情绪旁提供"修改"入口，改前值/改后值/操作人/时间全部入库
- **交叉校验**：相似意见合并必须人工点"确认合并"才生效
- **操作留痕**：所有 AI 调用与人工修改写入 `ai_audit_log`，全生命周期可追溯
- **防幻觉**：生成草稿时 Prompt 约束"参考历史回复模板，不自由发挥"
- **防误判**：敏感词先标记"待人工审核"，不自动下架

---

## 意见状态机

```
                  ┌──────────┐
     提交成功 ──►  │ pending  │ 待审核
                  └────┬─────┘
            审核通过 ──┤── 驳回/下架 ──► rejected（已下架）
                       ▼
                  ┌──────────┐
                  │ handling │ 处理中
                  └────┬─────┘
            发送回复 ──┤
                       ▼
                  ┌──────────┐
                  │ replied  │ 已回复  ── 学生补充信息 ──► handling
                  └────┬─────┘
            确认解决 ──┤
                       ▼
                  ┌──────────┐
                  │  closed  │ 已归档
                  └──────────┘
```

状态流转只有管理员可操作，每次流转均落审计日志。

---

## 技术栈

| 层次 | 选型 | 说明 |
|---|---|---|
| 语言 / 运行时 | Java 17 | Gradle Toolchain 固定 |
| 后端框架 | Spring Boot 4.2 | `spring-boot-starter-webmvc` |
| 持久层 | MyBatis-Plus + MySQL 8 | 参数化查询，禁止 SQL 拼接 |
| 对象存储 | MinIO（S3 兼容） | 存意见截图，可无缝换对象存储 |
| 认证 | JWT | 学生匿名 token + 管理员登录 token 两套 |
| 邮件 | SMTP | 验证码 + 回复通知（事务提交后发送）；生产 SMTP 失败返回 503，仅 dev profile 显式开启时回显验证码 |
| 前端（本仓 `web/`） | Vue 3 + Vite + Element Plus + Pinia | 学生端响应式 / 管理端后台 |
| 构建 | Gradle（含 GraalVM Native 插件） | `gradlew` 已随仓库提供 |

AI 调用统一封装在 `AiService` 接口之后，**改配置即可切换大模型供应商**，业务代码不依赖具体厂商。

---

## 安全与隐私

这是面向真实学生的系统，匿名的可信度决定了意见是否有价值。

| 项 | 做法 |
|---|---|
| 匿名标识（学号/姓名/手机） | `MaskingService`：SHA-256 + per-user salt，**不可逆** |
| 邮箱 | `EncryptionService`：AES-256-GCM **可逆**加密（发通知时解密），不落明文 |
| 管理员密码 | BCrypt；初始管理员由 `ADMIN_INIT_PASSWORD(_HASH)` 创建，旧库遗留默认弱口令会被自动重置或停用 |
| 账号封禁 | 同一学生意见被多次撤销发布/驳回达到阈值（默认 3 次）自动封禁，登录/刷新/提交/代催/评论均拒绝；管理员可 `PUT /api/v1/admin/students/{id}/unban` 解封 |
| 学生数据可见性 | 只能通过匿名 token 查询自己提交的意见 |
| 敏感内容 | 参数/Header 过滤（`XssFilter`）、参数化查询防注入；后端原样存储文本，XSS 由前端输出编码负责 |
| 防刷 | 验证码 10 分钟有效、单验证码最多错误 5 次即作废（持久化 `email_code.attempts`）、每日提交/代催/评论配额（学生/IP/设备）、一次性邮箱黑名单、IP/设备小时频控、绑定失败 5 次/15 分钟限流、24h 内容去重、验证码接口 60s 冷却 |
| 防爆破 | 管理员登录 5 次失败锁定 30 分钟（原子 SQL 计数，事务异常不回滚）；refresh token 按登录会话单次轮转（同账号多设备/多标签页各自独立，不互踢下线），管理员被锁定/删除后 access token 也立即失效 |
| 图片 | 上传按魔数 + 可解码校验仅允许 PNG/JPEG/GIF/WebP（拒绝 SVG 与伪装文件）、单张 ≤5MB、每单最多 5 张/累计 25MB（落库前加行锁复核）；私有 bucket 下详情返回按对外 Host 签名的短时效预签名 URL |
| 匿名身份绑定 | 邮箱登录后须绑定学号/姓名/手机（手机号必填且短信验证码验证）；学号/姓名/手机归一化后以全局 pepper HMAC-SHA256 判重，per-user salt SHA-256 仅脱敏展示；未绑定提交/代催/评论返回 403 引导绑定 |
| 意见广场 | 已绑定学生可代催他人意见（每人每条一次，代催数计入广场/管理员队列排序权重）并评论；管理员可撤销已发布提交进入 PUBLICITY 公示期（移除原驳回权限） |
| AI 审计 | 所有 AI 调用与人工修改写 `ai_audit_log`（`feedback_id`、`old_value`、`executed_by` 等完整留痕，写入失败重试并 ERROR 告警） |

> 代码审查与前端联调发现的阻断/高危问题已按 [10 后端修改文档](docs/10_后端修改文档.md)（BACKEND-FIX-v1.0）全部修复；第二轮审查（C1/M1-M5/Minor）修复也已完成，回归测试见 `src/test/`（全量通过）。

> 早期草案使用 MD5 + 盐（课堂快速实现），详细设计已升级为 **SHA-256/不可逆 + AES-GCM/可逆** 的分工方案，
> 相关权衡与遗留项记录在开发文档的技术债清单中。

---

## 快速开始

### 前置要求

- JDK 17+
- MySQL 8（本地或容器）
- 可选：MinIO（未启用时上传返回 503，前端可跳过图片）；SMTP（生产需配置，未配置时发送验证码返回 503；本地无 SMTP 演示可用 dev profile 回显验证码，见下）

### 构建与运行

```bash
# 克隆
git clone https://github.com/zgxhzhr/campus-voice.git
cd campus-voice

# 打包
./gradlew build          # Windows: gradlew.bat build

# 运行
./gradlew bootRun        # Windows: gradlew.bat bootRun
```

默认端口 `8080`，配置文件位于 `src/main/resources/application.yaml`。
数据库连接、AI API Key、邮件与 MinIO 配置均在配置文件中维护，**不硬编码**。

启动前必须通过环境变量提供敏感配置（`application.yaml` 已移除默认值，缺失会启动失败）：

```bash
MYSQL_PASSWORD=你的MySQL密码
JWT_SECRET=至少32字节随机字符串
MASKING_PEPPER=脱敏固定盐（非空且长度≥16，否则启动失败）
# 短信验证码默认阿里云短信 Dysmsapi（创建 key 后注入即可生效）
ALIYUN_SMS_ACCESS_KEY_ID=xxx
ALIYUN_SMS_ACCESS_KEY_SECRET=xxx
ALIYUN_SMS_SIGN_NAME=校园之声
ALIYUN_SMS_TEMPLATE_CODE=SMS_123456789   # 模板变量名 code
SMS_DEV_SHOW_CODE=false      # 仅 dev profile 显式 true 才回显短信验证码
# 可选：SMS_WEBHOOK_URL/SMS_API_KEY（自定义网关，优先于阿里云）、REVOKE_BAN_THRESHOLD=3
ENCRYPTION_MASTER_KEY=Base64编码的32字节AES密钥
SQL_INIT_MODE=always          # 仅首次启动建表与初始化，之后改为 never
MAIL_DEV_SHOW_CODE=false      # 生产必须关闭验证码回显（默认 false；仅 dev profile 显式开启才回显）
ADMIN_INIT_PASSWORD=至少8位的初始管理员密码   # 首次启动且 admin_user 为空时创建 admin 账号；也可用 ADMIN_INIT_PASSWORD_HASH 传 BCrypt 哈希
# 可选：ADMIN_INIT_USERNAME=admin
# 可选：CORS_ALLOWED_ORIGINS=http://localhost:5173,http://127.0.0.1:5173
# 可选：MINIO_ENDPOINT=http://localhost:9000（内部上传地址）
# 可选：MINIO_PUBLIC_URL=https://cdn.example.com（浏览器访问图片的对外地址，预签名 URL 按该 Host 签名；生产必填）+ MINIO_PRESIGN_EXPIRY_SECONDS=300
```

> 不再预置 `admin/admin123` 默认账号：`data.sql` 仅保留分类标签，管理员由 `AdminInitializer` 在表为空时按环境变量创建；未配置密码则跳过并打印 WARN。
> 旧库遗留的 `admin/admin123` 弱口令会在启动时被识别：配置了 `ADMIN_INIT_PASSWORD(_HASH)` 则自动重置并吊销旧 token，未配置则停用该账号并输出 ERROR。

**本地无 SMTP 演示（仅限本地开发/答辩，切勿用于生产）**：启用 `dev` profile 且显式允许回显验证码，`send-code` 响应才会带 `devCode`（日志仍不打印明文）：

```bash
# Linux / macOS
SPRING_PROFILES_ACTIVE=dev MAIL_DEV_SHOW_CODE=true MANAGEMENT_HEALTH_MAIL_ENABLED=false ./gradlew bootRun
# Windows cmd（Git Bash 同理）
set SPRING_PROFILES_ACTIVE=dev && set MAIL_DEV_SHOW_CODE=true && set MANAGEMENT_HEALTH_MAIL_ENABLED=false && gradlew.bat bootRun
```

> 生产/非 dev 环境 SMTP 失败时 `send-code` 明确返回 503 且不含 `devCode`，不再降级回显。未配置 SMTP 时 `/actuator/health` 会因 MailHealthIndicator 连接失败而返回 503/DOWN，本地演示可加 `MANAGEMENT_HEALTH_MAIL_ENABLED=false` 关闭邮件健康项。

**旧库升级**：旧数据库（使用 22dcbb3/4831187 期 `schema.sql` 初始化）需按顺序执行迁移脚本 `sql/migration_v1.1.sql`、`sql/migration_v1.2.sql`（后者新增 `student_identity/sms_code/risk_action_log/feedback_urge/feedback_comment` 表与 `feedback` 代催/评论/去重/公示期字段），再启动应用；新库直接使用更新后的 `schema.sql`（14 张表）即可。

**中文乱码修复**：`application.yaml` 已固定 `spring.sql.init.encoding: UTF-8`；建议启动加 `-Dfile.encoding=UTF-8`。已初始化旧库若分类名显示 `鏁欏` 等乱码，执行 `mysql --default-character-set=utf8mb4 -u root -p campus_voice < sql/fix_feedback_tag_encoding.sql`。详细说明见部署手册。

```bash
# 测试
./gradlew test

# GraalVM Native 镜像（构建插件已引入）
./gradlew nativeCompile
```

> 数据库 DDL（`schema.sql`）与初始化数据（`data.sql`）随详细设计文档一并维护，位于 `src/main/resources/`；旧库迁移脚本位于 `sql/migration_v1.1.sql`。
> 首次启动需设置 `SQL_INIT_MODE=always` 建表与预置数据，之后改回 `never`（见[部署手册](docs/07_部署手册.md)）。

---

## 目录结构

```
campus-voice/
├── src/main/java/com/campusvoice/
│   ├── CampusVoiceServerApplication.java   # 启动类
│   ├── config/          # Security / CORS / AI 供应商 / MinIO
│   ├── controller/
│   │   ├── student/     # 学生端接口
│   │   └── admin/       # 管理员端接口
│   ├── service/
│   │   ├── FeedbackService / AdminService / EmailService
│   │   ├── MaskingService        # SHA-256 + salt（不可逆）
│   │   ├── EncryptionService     # AES-256-GCM（仅邮箱）
│   │   └── ai/                   # AiService 网关 + 大模型/降级实现
│   ├── entity/ mapper/ dto/ vo/
│   ├── interceptor/     # JwtAuthInterceptor / AuthContext
│   ├── filter/          # XssFilter
│   └── exception/ util/ constant/
├── src/main/resources/
│   ├── application.yaml
│   ├── schema.sql       # 建表 DDL
│   └── data.sql         # 初始化数据
├── web/                 # Vue 3 前端（学生端 + 管理端）
└── build.gradle
```

---

## API 概览

> 路径以 **[04 详细设计文档 DDD §5](docs/04_详细设计文档_DDD.md)** 为唯一真源，前端按此对接。
> 学生端统一带 `/student` 前缀；"修正 AI 分类"接口为 `/tag`（非 `/category`）。

**学生端**

| 方法 | 路径 | 说明 |
|---|---|---|
| `POST` | `/api/v1/student/auth/send-code` | 发送邮箱验证码（SMTP 失败返回 503；仅 dev profile 显式开启才回显 `devCode`） |
| `POST` | `/api/v1/student/auth/verify-code` | 验证码校验 → 返回匿名 token + refreshToken |
| `POST` | `/api/v1/student/auth/refresh-token` | 刷新 token（按登录会话单次轮转，多设备互不影响） |
| `POST` | `/api/v1/student/auth/sms/send-code` | 发送绑定手机短信验证码（需学生 token；dev 显式开启可回显） |
| `POST` | `/api/v1/student/auth/identity/bind` | 完成学号/姓名/手机（短信验证）绑定 |
| `GET` | `/api/v1/student/auth/identity` | 查询脱敏绑定状态 |
| `POST` | `/api/v1/student/feedback` | 提交意见（自动触发 AI 分类/情绪/敏感词） |
| `GET` | `/api/v1/student/feedback/mine` | 我的意见列表（凭匿名 token） |
| `GET` | `/api/v1/student/feedback/square` | 意见广场列表（`sort=hot` 按代催数权重） |
| `POST` | `/api/v1/student/feedback/{id}/urge` | 代催/附议提权（已绑定、非本人、每人一次） |
| `GET`/`POST`/`DELETE` | `/api/v1/student/feedback/{id}/comments[/{commentId}]` | 广场评论列表/发表/删除本人评论 |
| `GET` | `/api/v1/student/feedback/{id}` | 意见详情（含 `images`；回复历史另调 `/replies`） |
| `POST` | `/api/v1/student/feedback/{id}/reply` | 学生补充反馈 |
| `GET` | `/api/v1/student/tags/suggest` | AI 标签补全 |
| `POST` | `/api/v1/student/feedback/{id}/upload` | 图片上传（字段 `file`；魔数+可解码校验、最多 5 张/累计 25MB，返回 `{id,fileName,fileSize,mimeType,url,createdAt}`，MinIO 未配置返回 503） |

**公共**

| 方法 | 路径 | 说明 |
|---|---|---|
| `GET` | `/api/v1/tags` | 全部分类（`[{id,name,color}]`，前端动态加载） |

**管理端**

| 方法 | 路径 | 说明 |
|---|---|---|
| `POST` | `/api/v1/admin/auth/login` | 管理员登录 |
| `POST` | `/api/v1/admin/auth/refresh-token` | 刷新 token（按登录会话单次轮转，多设备互不影响） |
| `GET` | `/api/v1/admin/feedback` | 意见列表（按分类/状态/时间/情绪筛选） |
| `GET` | `/api/v1/admin/feedback/{id}` | 意见详情 + AI 辅助面板 |
| `GET` | `/api/v1/admin/feedback/{id}/replies` | 回复历史 |
| `GET` | `/api/v1/admin/feedback/{id}/similar` | 相似意见 |
| `PUT` | `/api/v1/admin/feedback/{id}/tag` | 修正 AI 分类（写审计） |
| `PUT` | `/api/v1/admin/feedback/{id}/emotion` | 修正情绪极性（写审计） |
| `PUT` | `/api/v1/admin/feedback/{id}/status` | 状态流转（走状态机校验） |
| `POST` | `/api/v1/admin/feedback/{id}/ai-draft` | 生成回复草稿 |
| `POST` | `/api/v1/admin/feedback/{id}/reply` | 发送最终回复 |
| `POST` | `/api/v1/admin/feedback/{id}/merge` | 合并相似意见 |
| `POST` | `/api/v1/admin/feedback/{id}/revoke` | 撤销已发布提交进入 PUBLICITY 公示期（替代原驳回；同一学生多次违规自动封禁） |
| `PUT` | `/api/v1/admin/students/{id}/unban` | 管理员解除自动封禁 |
| `GET`/`POST`/`DELETE` | `/api/v1/admin/feedback/{id}/comments[/{commentId}]` | 管理员查看/发表/删除评论 |
| `GET` | `/api/v1/admin/stats/overview` | 基础统计面板 |

**运维**

| 方法 | 路径 | 说明 |
|---|---|---|
| `GET` | `/actuator/health` | 健康检查（不暴露内部细节） |
| `GET` | `/actuator/ai-health` | AI 网关缓存健康状态与当前 provider（仅管理员 Bearer token 可访问） |

---

## 开发状态与路线图

- [x] 立项调研 / BRD / SRS / 详细设计 / 测试计划 / 部署手册
- [x] 工程脚手架（Gradle + Spring Boot + 启动类 + 测试骨架）
- [x] 数据库建表与实体/Mapper（`schema.sql` / `data.sql` + 8 张表）
- [x] 匿名身份与 JWT 认证链路（验证码登录 / 管理员登录 / 双 token 刷新）
- [x] 意见 CRUD 与状态机（提交 / 回复 / 合并 / 下架 / 状态流转）
- [x] `MaskingService` / `EncryptionService` 脱敏与加密
- [x] `AiService` 网关（分类 / 情绪 / 聚类 / 草稿 / 敏感词 / 标签补全）+ 降级实现 + 审计留痕
- [x] 审计日志修复与补全（改前值/操作人/feedbackId 完整留痕，超长字段截断 + 重试，见 10）
- [x] 邮件通知（SMTP 失败返回 503 并清理记录；仅 dev profile 显式开启才回显验证码；回复通知事务提交后发送）
- [x] 统计面板接口（分类/情绪/状态聚合 + 处理时效首次回复去重口径）
- [x] 图片上传 MinIO 实连（魔数校验 + 数量/大小限制 + SigV4 + 预签名 URL；前端提交后逐张上传并在详情展示）
- [x] 前端学生端 / 管理端（同仓 `web/`，Vue 3 + Vite + Element Plus + Pinia）
- [x] 后端安全与数据完整性修复（[10 后端修改文档](docs/10_后端修改文档.md) P0-1~P2-6 全部完成，49 项回归测试通过）

### MVP 明确不做

多级审批与部门流转 · 实时聊天 · 独立移动 App · 点赞/支持 · 校级跨部门分发 · 商业化

---

## 开发文档

完整设计文档就在本仓库 [`docs/`](docs/)，**与代码同仓维护、随代码一起提交**：

| 文档 | 内容 |
|---|---|
| [01 立项与调研](docs/01_立项与调研.md) | 项目背景、目标用户、人机分工、MVP 边界 |
| [02 业务需求规格书 BRD](docs/02_业务需求规格书_BRD.md) | 用户故事、核心流程、意见状态机 |
| [03 系统需求规格书 SRS](docs/03_系统需求规格书_SRS.md) | 功能与非功能需求、追溯矩阵 |
| [04 详细设计文档 DDD](docs/04_详细设计文档_DDD.md) | 分层架构、表结构、脱敏与加密、AI 网关、API |
| [05 人机协同记录](docs/05_人机协同记录.md) | Prompt 全文、AI 输出样本、人工干预与决策留痕 |
| [06 测试计划与用例](docs/06_测试计划与用例.md) | 测试策略、核心用例与通过标准 |
| [07 部署手册](docs/07_部署手册.md) | 环境依赖、构建启动、内网穿透、排障 |
| [08 前后端接口对接契约](docs/08_前后端接口对接契约.md) | 响应包/错误码/分页/枚举/图片上传的前端对接约定（前端必读） |
| [10 后端修改文档](docs/10_后端修改文档.md) | 前端联调后后端修复清单（P0/P1/P2）及完成记录（BACKEND-FIX-v1.0） |
| [99 技术债与改进方向](docs/99_技术债与改进方向.md) | 已知妥协、升级路径与答辩口径 |

文档索引、阅读顺序，以及「改代码时该同步哪份文档」的对照表见 **[docs/README.md](docs/README.md)**。

## 贡献

课程项目，暂不接受外部 PR；欢迎通过 Issue 提出意见与建议。

## 许可证

本项目以 **Mozilla Public License 2.0 (MPL-2.0)** 开源，全文见 [LICENSE](LICENSE)。

简言之：你可以自由使用、修改、分发本项目，修改过的**文件**需以 MPL-2.0 同样开源；
可以与闭源代码组合成更大作品（文件级 copyleft，非项目级）。MPL-2.0 与 GPL/LGPL/AGPL 兼容。
