# 详细设计文档（DDD）

| 项目 | 内容 |
|---|---|
| 文档代号 | DDD-v1.0 |
| 日期 | 2026-12-14 |
| 关联文档 | 01~03 |
| 状态 | 评审中 |

---

## 一、系统架构

### 1.1 整体架构（分层 + 人机协同视角）

```
┌─────────────────────────────────────────────────────────────────────┐
│  前端层                                                              │
│                                                                     │
│  ┌─────────────┐   ┌──────────────────────┐                         │
│  │ Vue 3        │   │ Vue 3 管理员端       │                         │
│  │ 学生端        │   │ Element Plus         │                         │
│  │ (响应式)      │   │                     │                         │
│  └──────┬──────┘   └──────────┬───────────┘                         │
│         │                      │                                    │
└─────────┼──────────────────────┼────────────────────────────────────┘
          │ HTTP / JSON           │ HTTP / JSON
          ▼                      ▼
┌─────────────────────────────────────────────────────────────────────┐
│  网关层（Spring Boot）                                                │
│                                                                     │
│  ┌─────────────────────┐   ┌──────────────────────┐                │
│  │ /api/v1/student/*   │   │ /api/v1/admin/*       │                │
│  │ 学生端 Controller    │   │ 管理员端 Controller   │                │
│  └────────┬────────────┘   └──────────┬───────────┘                │
│           │                            │                            │
│           ▼                            ▼                            │
│  ┌──────────────────────────────────────────────────┐               │
│  │            JWT 认证拦截器                          │               │
│  └──────────────────────┬───────────────────────────┘               │
│                         │                                           │
└─────────────────────────┼───────────────────────────────────────────┘
                          │
                          ▼
┌─────────────────────────────────────────────────────────────────────┐
│  业务服务层                                                          │
│                                                                     │
│  ┌────────────┐ ┌────────────┐ ┌──────────────┐ ┌─────────────────────┐  ┌──────────────────────┐ │
│  │FeedbackSvc │ │  AdminSvc  │ │  EmailSvc    │ │ MaskingService (SHA-256) │ │ EncryptionService (AES-256-GCM) │ │
│  │ 意见 CRUD   │ │ 管理逻辑   │ │ 邮件发送     │ │ 不可逆哈希，匿名标识     │ │ 可逆加密，邮箱（发邮件时解密） │ │
│  └─────┬──────┘ └─────┬──────┘ └──────┬───────┘ └────────────┬────────┘  └──────────┬───────────┘ │
│        │              │               │                             │
│        ▼              ▼               ▼                             │
│  ┌─────────────────────────────────────────────┐                    │
│  │          AiService（AI 网关层）               │                    │
│  │  ┌────────┐ ┌────────┐ ┌────────┐         │                    │
│  │  │ 分类   │ │ 情绪   │ │ 草稿   │  ← 统一接口 │                    │
│  │  │ 聚类   │ │ 敏感词 │ │        │           │                    │
│  │  └───┬────┘ └───┬────┘ └───┬────┘           │                    │
│  │      │           │          │               │                    │
│  │  ┌───▼───────────▼──────────▼─────┐         │                    │
│  │  │ 大模型 API（配置可切换）        │         │                    │
│  │  │   降级方案内置                  │         │                    │
│  │  └────────────────────────────────┘         │                    │
│  └─────────────────────────────────────────────┘                    │
│                                                                     │
│  ┌──────────────────────┐                                           │
│  │ 审计日志拦截器        │ ← 记录所有 AI 调用和人工修改              │
│  └──────────────────────┘                                           │
└─────────────────────────────────┬───────────────────────────────────┘
                                  │
                                  ▼
┌─────────────────────────────────────────────────────────────────────┐
│  持久化层                                                            │
│                                                                     │
│  ┌────────────────────────┐  ┌─────────────────┐  ┌─────────────┐  │
│  │  MySQL 8               │  │ MinIO 图片存储    │  │ 大模型 API    │  │
│  │  MyBatis-Plus          │  │ (本地 / S3 兼容) │  │ (外部服务)    │  │
│  └────────────────────────┘  └─────────────────┘  └─────────────┘  │
└─────────────────────────────────────────────────────────────────────┘
```

### 1.2 模块结构

```
campus-voice/
├── src/main/java/com/campusvoice/
│   ├── CampusVoiceServerApplication.java # 启动类
│   ├── config/                            # 配置类
│   │   ├── SecurityConfig.java            # JWT / 拦截器
│   │   ├── WebConfig.java                 # 跨域白名单 + JWT 拦截器注册
│   │   ├── AiConfig.java                  # AI 供应商配置
│   │   └── MinioConfig.java               # MinIO 配置
│   ├── controller/
│   │   ├── student/
│   │   │   └── StudentFeedbackController.java
│   │   └── admin/
│   │       ├── AdminFeedbackController.java
│   │       └── AdminStatController.java
│   ├── service/
│   │   ├── FeedbackService.java
│   │   ├── AdminService.java
│   │   ├── EmailService.java
│   │   ├── MaskingService.java            # SHA-256 + per-user salt 不可逆哈希 ⭐
│   │   ├── EncryptionService.java         # AES-256-GCM 可逆加密（仅邮箱）⭐
│   │   └── ai/
│   │       ├── AiService.java             # AI 网关接口 ⭐
│   │       ├── impl/
│   │       │   ├── LlmAiService.java      # 大模型实现
│   │       │   └── FallbackAiService.java # 降级实现
│   │       └── dto/
│   ├── entity/                            # MyBatis-Plus 实体
│   ├── mapper/                            # Mapper 接口
│   ├── dto/                               # 请求/响应 DTO
│   ├── vo/                                # 视图对象
│   ├── interceptor/
│   │   ├── JwtAuthInterceptor.java
│   │   └── AuditLogInterceptor.java       # 审计日志 ⭐
│   ├── filter/
│   │   └── XssFilter.java
│   ├── exception/                         # 全局异常处理
│   ├── util/
│   └── constant/
├── src/main/resources/
│   ├── application.yaml
│   ├── schema.sql                         # 建表 DDL
│   └── data.sql                           # 初始化数据（管理员账号等）
└── build.gradle                           # Gradle 9.9.4 构建脚本（gradlew wrapper 随仓库提供）
```

---

## 二、数据库设计

### 2.1 ER 图

```
┌──────────────┐     ┌───────────────┐     ┌──────────────┐
│  student_user │     │  feedback      │     │  ai_audit_log │
│  学生/匿名身份 │────►│  意见主表      │◄────│  审计日志     │
└──────────────┘1:N   └───────────────┘     └──────────────┘
                           │
                           │1:N
                           ▼
                    ┌──────────────┐     ┌──────────────┐
                    │  feedback_reply│    │  feedback_tag│
                    │  回复记录       │    │  分类标签     │
                    └──────────────┘     └──────────────┘

┌──────────────┐     ┌───────────────┐
│  admin_user  │     │ feedback_image│
│  管理员       │────►│  意见关联图片   │
└──────────────┘     └───────────────┘
```

### 2.2 建表 DDL（`schema.sql`）

```sql
-- ============ 学生用户表（脱敏存储 v2 — SHA-256 哈希 + AES-256-GCM 加密） ============
CREATE TABLE student_user (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '自增主键',
    anonymous_id    VARCHAR(128) NOT NULL UNIQUE COMMENT 'SHA-256(student_id + per-user salt) 哈希；v1=MD5, v2=SHA-256',
    nickname_hash   VARCHAR(128) NOT NULL COMMENT 'SHA-256(昵称 + per-user salt) 哈希；展示时一律"同学A"',
    email_hash      VARCHAR(128) NULL COMMENT 'SHA-256(email + pepper)，仅用于查找/查重（唯一索引允许 NULL）',
    email_cipher    VARCHAR(512) NOT NULL COMMENT 'AES-256-GCM 加密后的邮箱（Base64），发邮件时解密',
    email_iv        VARCHAR(64)  NOT NULL COMMENT 'AES-GCM 的 12 字节 IV，Base64 存',
    algo_version    VARCHAR(16)  NOT NULL DEFAULT 'v2' COMMENT 'v1=MD5+salt, v2=SHA-256+per-user-salt, aes_v2=AES-256-GCM',
    salt            VARCHAR(64)  NOT NULL COMMENT 'per-user 随机盐，64 hex，SHA-256 哈希时使用',
    email_verified  TINYINT(1)   NOT NULL DEFAULT 1,
    token_version   INT          NOT NULL DEFAULT 0 COMMENT 'refresh token 轮转版本（可吊销）',
    created_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    INDEX idx_anonymous_id (anonymous_id),
    UNIQUE KEY uk_email_hash (email_hash)
) COMMENT '学生用户（匿名/脱敏存储 — 哈希字段不可逆，邮箱 AES 加密可逆）';

-- ============ 管理员表 ============
CREATE TABLE admin_user (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    username        VARCHAR(64)  NOT NULL UNIQUE,
    password_bcrypt VARCHAR(128) NOT NULL COMMENT 'BCrypt 哈希',
    display_name    VARCHAR(64)  NOT NULL,
    role            VARCHAR(32)  NOT NULL DEFAULT 'ADMIN',
    failed_attempts INT          NOT NULL DEFAULT 0 COMMENT '连续登录失败次数（原子 SQL 计数）',
    locked          TINYINT(1)   NOT NULL DEFAULT 0 COMMENT '5次失败后锁定30分钟',
    locked_until    DATETIME     NULL,
    token_version   INT          NOT NULL DEFAULT 0 COMMENT 'refresh token 轮转版本（可吊销）',
    created_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
) COMMENT '管理员账号';

-- ============ 分类标签 ============
CREATE TABLE feedback_tag (
    id          TINYINT PRIMARY KEY,
    name        VARCHAR(32) NOT NULL UNIQUE COMMENT '后勤/教学/设施/安全/其他',
    color       VARCHAR(16) DEFAULT '#0FDC78',
    created_at  DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP
) COMMENT '分类标签（预置 5 条）';

-- ============ 意见主表（核心） ============
CREATE TABLE feedback (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    student_id      BIGINT       NOT NULL COMMENT '关联 student_user.id',
    title           VARCHAR(100) NOT NULL COMMENT '意见标题',
    content         TEXT         NOT NULL COMMENT '意见正文',
    tag_id          TINYINT      NULL     COMMENT 'AI 自动分类结果（可被人工修改）',
    emotion         VARCHAR(16)  NULL     COMMENT 'AI 情绪：POSITIVE/NEGATIVE/NEUTRAL',
    emotion_score   DECIMAL(3,2) NULL     COMMENT '情绪强度 0-1',
    status          VARCHAR(16)  NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING/HANDLING/REPLIED/CLOSED/REJECTED/MERGED',
    ai_confidence   DECIMAL(3,2) NULL     COMMENT 'AI 分类置信度（<0.7 标记待人工）',
    merged_from_id  BIGINT       NULL     COMMENT '如果是被合并的意见，指向主意见',
    ai_flagged      VARCHAR(255) NULL     COMMENT 'AI 敏感词检测命中，逗号分隔',
    created_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    INDEX idx_student_id (student_id),
    INDEX idx_tag_id (tag_id),
    INDEX idx_status (status),
    INDEX idx_emotion (emotion),
    INDEX idx_created_at (created_at)
) COMMENT '意见主表';

-- ============ 回复记录（每次回复 / 补充都写一条） ============
CREATE TABLE feedback_reply (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    feedback_id     BIGINT      NOT NULL,
    sender_role     VARCHAR(16) NOT NULL COMMENT 'ADMIN / STUDENT',
    reply_content   TEXT        NOT NULL,
    reply_type      VARCHAR(16) NOT NULL DEFAULT 'MANUAL' COMMENT 'MANUAL / AI_DRAFT / HUMAN_EDITED',
    ai_draft_ref    VARCHAR(64) NULL     COMMENT '如果基于 AI 草稿，关联 AI 审计日志 ID',
    created_at      DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_feedback_id (feedback_id)
) COMMENT '回复历史（支持多轮）';

-- ============ 意见关联图片 ============
CREATE TABLE feedback_image (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    feedback_id     BIGINT      NOT NULL,
    minio_path      VARCHAR(512) NOT NULL COMMENT 'MinIO 存储路径',
    file_name       VARCHAR(128) NULL,
    file_size       INT         NULL,
    mime_type       VARCHAR(64) NULL,
    created_at      DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_feedback_id (feedback_id)
) COMMENT '意见图片（MVP 每张意见 1 张）';

-- ============ AI 审计日志（核心证据链） ============
CREATE TABLE ai_audit_log (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    feedback_id     BIGINT      NULL     COMMENT '关联意见 ID（可为空，定时任务等）',
    action_type     VARCHAR(32) NOT NULL COMMENT 'CLASSIFY/EMOTION/SIMILAR/DRAFT/MODIFY_CLASS...',
    target_field    VARCHAR(64) NULL     COMMENT '修改的字段（修改场景）',
    ai_output       JSON        NULL     COMMENT 'AI 原始输出（可追溯）',
    old_value       VARCHAR(512) NULL     COMMENT '修改前的值（人工修改场景）',
    human_input     VARCHAR(1024) NULL    COMMENT '人工修改后的值（修改场景）',
    human_action    VARCHAR(16) NOT NULL DEFAULT 'CONFIRMED' COMMENT 'CONFIRMED/MODIFIED/DISMISSED',
    executed_by     BIGINT      NULL     COMMENT '操作人 ID（管理员 ID 或系统）',
    ai_provider     VARCHAR(32) NULL     COMMENT '调用的大模型供应商',
    duration_ms     INT         NULL     COMMENT 'AI 调用耗时',
    success         TINYINT(1)  NOT NULL DEFAULT 1,
    error_msg       VARCHAR(512) NULL,
    prompt_snippet  VARCHAR(1024) NULL   COMMENT '调用时的 Prompt 片段（留痕）',
    created_at      DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_feedback_id (feedback_id),
    INDEX idx_action_type (action_type),
    INDEX idx_created_at (created_at)
) COMMENT 'AI 审计日志（人机协同全过程可追溯）';

-- ============ 邮箱验证码（v1.1：HMAC-SHA256(pepper) 哈希 + 持久化错误次数） ============
CREATE TABLE email_code (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    email_hash  VARCHAR(128) NOT NULL COMMENT '邮箱哈希',
    code_hash   VARCHAR(128) NOT NULL COMMENT 'HMAC-SHA256(pepper, code)，不明文存',
    attempts    INT          NOT NULL DEFAULT 0 COMMENT '连续校验失败次数（持久化，达上限作废）',
    expires_at  DATETIME     NOT NULL,
    used        TINYINT(1)   NOT NULL DEFAULT 0,
    created_at  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_email_hash_2 (email_hash),
    INDEX idx_expires_at (expires_at)
) COMMENT '邮箱验证码';

-- ============ 登录会话（refresh token 轮转单位：每个登录会话独立版本，支持多设备/多标签页并行） ============
CREATE TABLE auth_session (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    session_id      VARCHAR(64)  NOT NULL COMMENT '会话 ID（refresh token sid claim）',
    user_id         BIGINT       NOT NULL,
    user_type       VARCHAR(16)  NOT NULL COMMENT 'STUDENT / ADMIN',
    token_version   INT          NOT NULL DEFAULT 0 COMMENT '该会话当前 refresh token 版本',
    expires_at      DATETIME     NOT NULL,
    revoked         TINYINT(1)   NOT NULL DEFAULT 0,
    created_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE KEY uk_session_id (session_id),
    INDEX idx_auth_session_user (user_id, user_type),
    INDEX idx_auth_session_expires (expires_at)
) COMMENT '登录会话';

-- ============ 初始化数据（data.sql 仅预置分类标签；管理员由 AdminInitializer 按环境变量创建，不再内置弱口令） ============
INSERT INTO feedback_tag (id, name, color) VALUES
    (1, '教学',  '#3B82F6'),
    (2, '后勤',  '#EFAA17'),
    (3, '设施',  '#27D2BF'),
    (4, '安全',  '#E8463A'),
    (5, '其他',  '#85FABF');
```

### 2.3 脱敏字段映射表（v2 — 哈希 + AES 分工）

| 实体 | 字段 | 类型 | 存储内容 | 可解密？ | 脱敏方式 | 选这个的理由 |
|---|---|---|---|---|---|---|
| student_user | anonymous_id | VARCHAR(128) | SHA-256(学生标识 + **per-user salt**) | ❌ **不可逆** | SHA-256 + 随机盐 | 永远不需要还原；哈希固定长度；比 MD5 抗碰撞 |
| student_user | nickname_hash | VARCHAR(128) | SHA-256(昵称 + 同 per-user salt) | ❌ 不可逆 | SHA-256 + 同 per-user salt | 同上 |
| student_user | salt | VARCHAR(64) | 64 hex 随机数 | ❌ 不敏感 | SecureRandom 生成 | per-user 盐，防彩虹表 |
| student_user | email_cipher | VARCHAR(512) | **AES-256-GCM 加密后的邮箱**（Base64） | ✅ **可逆** | AES-256-GCM | 发邮件通知时必须解密；GCM 自带完整性校验，比 CBC 好 |
| student_user | email_iv | VARCHAR(64) | AES-GCM 的 12 字节 IV（Base64） | — | SecureRandom | 每次加密随机生成，防止相同明文密文相同 |
| student_user | algo_version | VARCHAR(16) | `v2` | — | 常量 | 版本位，经验 804042 教训：升级算法不破坏老数据 |
| admin_user | password_bcrypt | VARCHAR(128) | BCrypt(密码) | ❌ | BCrypt | 专为密码设计的慢哈希，抗暴力破解 |

**核心区分**：哈希字段存了就再也不想还原（脱敏展示用"同学A"），加密字段存了以后还要读出来（发邮件时解密）。**AES 是可逆加密，不是哈希**，专门给"存了还要解密"的场景用。

---

## 三、脱敏方案详细设计（v2）

### 3.1 核心原则

```
        原始值
          │
    ┌─────┴─────┐
    │           │
    ▼           ▼
 MaskingService  EncryptionService
 （不可逆哈希）    （可逆加密）
    │           │
    │ 为什么选哈希？    │ 为什么选加密？
    │ 存了不想还原      │ 存了还要读出来
    │ 例：匿名标识      │ 例：邮箱（发通知邮件）
    │           │
    ▼           ▼
 SHA-256      AES-256-GCM
 + per-user   + 随机 IV
   salt       + 服务器密钥（环境变量）
    │           │
    └─────┬─────┘
          ▼
    存入数据库
```

**设计依据**：
- **SHA-256 取代 MD5**：MD5 存在碰撞风险，被安全扫描工具判为弱哈希（经验 804042 明确指出了这个问题）；SHA-256 是当前主流选择，足够轻量
- **per-user 盐取代应用级固定盐**：每个学生一条独立盐，防彩虹表批量破解
- **AES-256-GCM 取代"明文存邮箱"**：用户原始决定"明文存"其实留了拖库漏邮箱的风险；AES-GCM 是 AEAD 模式（加密+完整性校验一体化），当前推荐的对称加密方案
- **algo_version 版本位**：经验 804042 教训——升级算法不能拍脑袋改现有数据格式，加版本位让老数据（若有 MD5 遗留）和新数据能共存

### 3.2 MaskingService — SHA-256 + per-user salt（不可逆）

所有"永远不需要还原"的脱敏写入路径一律走这里，禁止散落在业务代码里手写哈希。

```java
@Service
public class MaskingService {

    // 应用级固定 pepper（额外增加强度，配置文件 / 环境变量管理）
    @Value("${masking.pepper:campus-voice-pepper-2026}")
    private String pepper;

    /**
     * 生成 per-user 随机盐（注册/创建用户时调用一次）
     * 64 hex = 32 字节随机数
     */
    public String generatePerUserSalt() {
        byte[] salt = new byte[32];
        SecureRandom.getInstanceStrong().nextBytes(salt);
        return HexFormat.of().formatHex(salt);
    }

    /**
     * 不可逆哈希：SHA-256(pepper + ":" + raw + ":" + perUserSalt)
     * 所有"存了不想还原"的字段都走这里
     */
    public String hash(String raw, String perUserSalt) {
        if (raw == null || raw.isBlank()) {
            return raw;
        }
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            String compound = pepper + ":" + raw + ":" + perUserSalt;
            md.update(compound.getBytes(StandardCharsets.UTF_8));
            byte[] digest = md.digest();
            return HexFormat.of().formatHex(digest);  // 64 位小写 hex
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }

    /**
     * 判断值是否已是哈希（64 位 hex = SHA-256；32 位 = 老 MD5）
     * 编辑场景调用，防止二次哈希（经验 184881 教训）
     */
    public boolean isAlreadyHashed(String value) {
        return value != null && value.matches("^[0-9a-f]{32}$")  // 老 v1 MD5
                             || value.matches("^[0-9a-f]{64}$"); // v2 SHA-256
    }

    // 业务语义便捷方法（接收 per-user salt）
    public String hashStudentId(String studentId, String perUserSalt) {
        return hash("sid:" + studentId, perUserSalt);
    }
    public String hashNickname(String nickname, String perUserSalt) {
        return hash("nick:" + nickname, perUserSalt);
    }
    public String hashPhone(String phone, String perUserSalt) {
        return hash("phn:" + phone, perUserSalt);
    }
}
```

### 3.3 EncryptionService — AES-256-GCM（可逆，仅用于邮箱）

只有"存了以后还要解密读出来"的场景才能用加密，目前只有邮箱发通知这一个场景。

```java
@Service
public class EncryptionService {

    // 主密钥 256 位（32 字节），从环境变量读取，不硬编码
    // 初始化用 SecureRandom 生成，保存到服务器 secrets manager
    private final SecretKey masterKey;  // AES-256
    private static final int GCM_IV_LENGTH = 12;  // GCM 推荐 12 字节 IV
    private static final String GCM_TRANSFORMATION = "AES/GCM/NoPadding";

    public EncryptionService(
            @Value("${encryption.master-key}") String masterKeyBase64) {
        byte[] keyBytes = Base64.getDecoder().decode(masterKeyBase64);
        if (keyBytes.length != 32) {
            throw new IllegalStateException("AES-256 密钥必须是 32 字节");
        }
        this.masterKey = new SecretKeySpec(keyBytes, "AES");
    }

    /**
     * 加密：返回 [Base64密文, Base64-IV]
     * IV 每次加密随机生成（GCM 安全前提）
     */
    public String[] encrypt(String plaintext) {
        if (plaintext == null || plaintext.isBlank()) {
            return new String[]{null, null};
        }
        try {
            byte[] iv = new byte[GCM_IV_LENGTH];
            SecureRandom.getInstanceStrong().nextBytes(iv);

            Cipher cipher = Cipher.getInstance(GCM_TRANSFORMATION);
            GCMParameterSpec spec = new GCMParameterSpec(128, iv);  // 128 位认证标签
            cipher.init(Cipher.ENCRYPT_MODE, masterKey, spec);

            byte[] encrypted = cipher.doFinal(
                    plaintext.getBytes(StandardCharsets.UTF_8));

            return new String[]{
                Base64.getEncoder().encodeToString(encrypted),
                Base64.getEncoder().encodeToString(iv)
            };
        } catch (Exception e) {
            throw new IllegalStateException("AES-GCM 加密失败", e);
        }
    }

    /**
     * 解密：输入密文 + IV（Base64）
     * 用于发送邮件时还原邮箱原文
     */
    public String decrypt(String cipherBase64, String ivBase64) {
        if (cipherBase64 == null || cipherBase64.isBlank()) {
            return null;
        }
        try {
            byte[] encrypted = Base64.getDecoder().decode(cipherBase64);
            byte[] iv = Base64.getDecoder().decode(ivBase64);

            Cipher cipher = Cipher.getInstance(GCM_TRANSFORMATION);
            GCMParameterSpec spec = new GCMParameterSpec(128, iv);
            cipher.init(Cipher.DECRYPT_MODE, masterKey, spec);

            byte[] plaintext = cipher.doFinal(encrypted);
            return new String(plaintext, StandardCharsets.UTF_8);
        } catch (AEADBadTagException e) {
            // GCM 认证标签校验失败 = 密文被篡改或密钥不对
            throw new SecurityException("邮箱密文校验失败，可能被篡改", e);
        } catch (Exception e) {
            throw new IllegalStateException("AES-GCM 解密失败", e);
        }
    }
}
```

### 3.4 写入路径完整示例（经验 184881 的教训融入）

```java
// UserService.java — 创建用户（注册流程）
public StudentUser createUser(String email, String rawNickname, String rawStudentId) {
    // 1. 生成 per-user 随机盐
    String perUserSalt = maskingService.generatePerUserSalt();

    StudentUser user = new StudentUser();
    user.setAlgoVersion("v2");
    user.setSalt(perUserSalt);

    // 2. 不可逆哈希（匿名标识 + 昵称）
    user.setAnonymousId(maskingService.hashStudentId(rawStudentId, perUserSalt));
    user.setNicknameHash(maskingService.hashNickname(rawNickname, perUserSalt));

    // 3. AES-GCM 加密邮箱（可逆，用于后续发邮件）
    String[] encryptedEmail = encryptionService.encrypt(email);
    user.setEmailCipher(encryptedEmail[0]);
    user.setEmailIv(encryptedEmail[1]);

    return studentUserMapper.insert(user);
}

// UserService.java — 编辑场景（经验 184881：防止二次哈希）
public void updateUser(Long id, String newNicknameOrHash) {
    StudentUser user = studentUserMapper.selectById(id);
    // 编辑回填场景：前端可能回传已哈希值，跳过不二次哈希
    if (maskingService.isAlreadyHashed(newNicknameOrHash)) {
        return;
    }
    // 用用户自己的 salt 重新哈希
    user.setNicknameHash(maskingService.hashNickname(newNicknameOrHash, user.getSalt()));
    studentUserMapper.updateById(user);
}

// EmailService.java — 发邮件时解密
public void sendNotification(StudentUser user, String content) {
    // 从密文 + IV 解密出邮箱原文
    String plainEmail = encryptionService.decrypt(user.getEmailCipher(), user.getEmailIv());
    mailSender.send(plainEmail, "意见回复通知", content);
}
```

### 3.5 完整约束清单（踩过的坑都在这里）

| 约束 | 来源 |
|---|---|
| **编辑场景不得二次哈希** | 经验 184881：前端回填已哈希值，后端如果再哈希就变成 `SHA-256(SHA-256(...))` |
| **所有写入路径走统一入口** | 经验 184881：注册/编辑/批量导入都要过 MaskingService，不能散落手写 |
| **哈希只负责不可逆，加密只负责可逆** | 混淆 AES/MD5 是新手最常见的方向性错误；本项目哈希字段一律用 MaskingService，加密字段一律用 EncryptionService，绝对不能交叉 |
| **AES 密钥不硬编码** | 从环境变量读，初始化时用 SecureRandom 生成，保存到 secrets manager（MVP 阶段环境变量够用） |
| **AES-GCM IV 每次随机** | 固定 IV = 安全性严重下降；每次 encrypt 都 SecureRandom 生成 12 字节 |
| **algo_version 必须记录** | 经验 804042：升级 MD5→SHA-256 不能拍脑袋，加版本位让老数据可识别可迁移 |
| **per-user salt 不能省** | 应用级固定盐 + 批量彩虹表 = 一锅端；per-user 盐让每条数据独立 |

---

## 四、AI 服务网关设计

### 4.1 AiService 接口（统一抽象）

```java
public interface AiService {

    // A1 文本分类：返回标签 + 置信度
    ClassificationResult classify(String text);

    // A2 情绪分析：返回正/负/中性 + 强度
    EmotionResult analyzeEmotion(String text);

    // A3 相似意见检测：向量相似度列表
    List<SimilarFeedback> findSimilar(String text, Long excludeId);

    // A4 敏感词检测：命中列表
    List<String> detectSensitive(String text);

    // A5 回复草稿生成
    String generateReplyDraft(String feedbackContent, List<String> historicalReplies);

    // A6 标签自动补全（前端输入框建议）
    List<String> suggestTags(String prefix);

    // 统一健康检查（用于降级判断）
    boolean isHealthy();
}
```

**两种实现**：
- `LlmAiService`：调用大模型 API（配置文件切换供应商）
- `FallbackAiService`：规则引擎 + 关键词匹配，大模型挂了自动切过来

### 4.2 审计日志拦截器

所有 AI 调用由 `AiGateway` 统一写入 `ai_audit_log`（含成功、降级与人工修改）：

```
Controller → Service → AiService.classify()
                              │
                 ┌────────────┴────────────┐
                 │                         │
          LlmAiService                 FallbackAiService
          （调 API，记录耗时）            （本地规则，快速返回）
                 │                         │
                 └────────────┬────────────┘
                              │
                              ▼
                 AiGateway 执行后写 ai_audit_log
                 （成功/降级/人工修改均留痕）
```

**审计字段与容错（v1.1 加固）**：

- `feedback_id`：提交链路改为先插入意见取得 ID，再在事务外调用 AI（分类/情绪/敏感词）并回填，审计携带真实意见 ID；人工修改携带管理员 ID 至 `executed_by`。
- 人工修改：`target_field`、`old_value`（改前）、`human_input`（改后）全部落库；提交时 `old_value` 为空。
- 列宽保护：`old_value` 截断 500、`human_input` 截断 1000、`prompt_snippet` 截断 1000、`ai_output` 保留 JSON；插入失败重试一次，仍失败记录 ERROR 日志（不再静默吞掉）。

### 4.3 认证与安全基线（v1.1 加固）

| 主题 | 设计 |
|---|---|
| 管理员登录防爆破 | `@Transactional(noRollbackFor = BizException.class)`；失败计数/锁定由原子 SQL（`incrementFailedAttempts`）落库，成功或锁定到期由 `resetLoginFailures` 清零；达 5 次返回 429 + `Retry-After` |
| 验证码 | 存储 `HMAC-SHA256(pepper, code)`；`attempts` 持久化并由条件 SQL 原子自增，达 5 次置 `used=1`（独立事务 + noRollbackFor，抛异常不回滚作废）；校验使用常量时间比较；默认值 `MAIL_DEV_SHOW_CODE=false`，仅 dev profile 显式开启才回显 `devCode` |
| refresh token | 携带 `sid`（登录会话）+ `ver`（该会话版本）claim；登录时在 `auth_session` 创建独立会话，刷新仅原子轮转当前会话版本（同一会话旧 refresh 立即失效；同账号多设备/多标签页互不影响），校验账号存在/管理员未锁定/域匹配；旧版无 `sid` token 兼容用户级 `token_version` 轮转（旧库需先执行 `sql/migration_v1.1.sql`） |
| Access token 吊销兜底 | 拦截器对管理员 token 额外校验账号存在且未锁定（旧弱口令停用、异常锁定、删除账号后立即 401，不必等 access token 12 小时过期） |
| 登录计数 SQL 方言 | `AdminUserMapper.incrementFailedAttempts` / `EmailCodeMapper.incrementAttempts` 将 CASE 判断写在自增列赋值之前，兼容 MySQL 单表 UPDATE 从左到右求值语义与 H2 标准语义，恰好第 5 次触发锁定/作废 |
| 图片 | 魔数 + 可解码校验（PNG/JPEG/GIF 用 ImageIO，WebP 校验 RIFF 长度）仅允许 PNG/JPEG/GIF/WebP（拒绝 SVG）；单张 ≤5MB、每单最多 5 张、累计 ≤25MB，落库前事务内对意见行 `FOR UPDATE` 复核并插入；私有 bucket 下详情返回按 `MINIO_PUBLIC_URL`（未配置回退 `MINIO_ENDPOINT`）Host 签名的 SigV4 预签名 GET URL（默认 300 秒）；DB 写入失败补偿删除对象；上传接口返回 `ImageVO` 不泄露 `minioPath` |
| AI 网关 | 健康状态 TTL 缓存 + 失败退避，单次调用只解析一次 provider；LLM 输出 clamp 到 0~1 并做分类/情绪白名单；提交链路分类/情绪/敏感词并行调用（单项失败降级不阻塞其他字段），AI 回填仅 `LambdaUpdateWrapper` 更新 AI 字段避免覆盖管理员并发状态；`/actuator/ai-health` 需管理员 token 且只读缓存 |
| 初始管理员 | `AdminInitializer` 仅在 `admin_user` 为空时按 `ADMIN_INIT_PASSWORD(_HASH)` 创建，未配置则跳过并告警，不再内置 `admin/admin123` |

---

## 五、API 接口清单

### 5.1 学生端

| 方法 | 路径 | 认证 | 说明 |
|---|---|---|---|
| POST | `/api/v1/student/auth/send-code` | ❌ | 发送邮箱验证码 |
| POST | `/api/v1/student/auth/verify-code` | ❌ | 验证后返回匿名 token |
| POST | `/api/v1/student/auth/refresh-token` | ❌ | 刷新 token（body 传 refreshToken，仅学生域） |
| POST | `/api/v1/student/auth/logout` | ✅ | 退出登录：吊销当前会话，access/refresh 立即失效 |
| POST | `/api/v1/student/auth/login/code/send` | ❌ | v1.3 发送登录验证码（identifier 手机号或邮箱，自动识别短信/邮件） |
| POST | `/api/v1/student/auth/login/code` | ❌ | v1.3 验证码登录/注册（手机号或邮箱） |
| POST | `/api/v1/student/auth/login/password` | ❌ | v1.3 密码登录（手机号或邮箱 + 密码） |
| GET | `/api/v1/student/auth/account` | ✅ | v1.3 账号安全信息（脱敏邮箱/手机号、是否已设密码） |
| POST | `/api/v1/student/auth/password` | ✅ | v1.3 设置/修改登录密码（已有密码需当前密码） |
| POST | `/api/v1/student/auth/email/send-code` | ✅ | v1.3 换绑邮箱验证码（发往新邮箱） |
| POST | `/api/v1/student/auth/email/change` | ✅ | v1.3 换绑/绑定登录邮箱 |
| POST | `/api/v1/student/feedback` | ✅ | 提交意见（JSON；图片走独立上传接口） |
| GET  | `/api/v1/student/feedback/mine` | ✅ | 我的意见列表 |
| GET  | `/api/v1/student/feedback/{id}` | ✅ | 意见详情（本人或广场公开展示中的意见，含 `images` 数组） |
| GET  | `/api/v1/student/feedback/square` | ✅ | 意见广场分页（`sort=hot` 按代催数权重 / `latest`） |
| POST | `/api/v1/student/feedback/{id}/urge` | ✅ | 代催/附议提权（仅已绑定非本人学生，每人每条一次） |
| GET/POST/DELETE | `/api/v1/student/feedback/{id}/comments[/{commentId}]` | ✅ | 广场评论列表/发表/删除本人评论（需绑定） |
| POST | `/api/v1/student/auth/sms/send-code` | ✅ | 发送绑定手机短信验证码（学生 token） |
| POST | `/api/v1/student/auth/identity/bind` | ✅ | 学号/姓名/手机绑定（手机号必填并短信验证） |
| GET  | `/api/v1/student/auth/identity` | ✅ | 查询脱敏绑定状态 |
| GET  | `/api/v1/student/feedback/{id}/replies` | ✅ | 回复历史 |
| POST | `/api/v1/student/feedback/{id}/reply` | ✅ | 补充反馈 |
| POST | `/api/v1/student/feedback/{id}/upload` | ✅ | 上传图片到 MinIO（multipart 字段 `file`，先建单后传图） |
| GET  | `/api/v1/student/tags/suggest` | ✅ | 标签建议（`string[]`） |

> v1.2 响应字段增补：`FeedbackSquareVO` 含 `urgedByMe`（是否已代催）与 `mine`（是否当前学生本人意见）；`FeedbackCommentVO` 含 `mine`（是否当前登录人评论，不暴露作者 ID）；CORS 暴露 `Retry-After` / `WWW-Authenticate` 响应头供前端读取。

### 5.1.1 公共接口

| 方法 | 路径 | 认证 | 说明 |
|---|---|---|---|
| GET | `/api/v1/tags` | ❌ | 全部分类 `[{id,name,color}]` |

### 5.2 管理员端

| 方法 | 路径 | 认证 | 说明 |
|---|---|---|---|
| POST | `/api/v1/admin/auth/login` | ❌ | 管理员登录 |
| POST | `/api/v1/admin/auth/refresh-token` | ❌ | 刷新 token（body 传 refreshToken，仅管理员域） |
| POST | `/api/v1/admin/auth/logout` | ✅ | 退出登录：吊销当前会话，access/refresh 立即失效 |
| GET  | `/api/v1/admin/feedback` | ✅ | 意见列表（支持筛选） |
| GET  | `/api/v1/admin/feedback/{id}` | ✅ | 意见详情（含 `images` 数组） |
| GET  | `/api/v1/admin/feedback/{id}/replies` | ✅ | 回复历史 |
| GET  | `/api/v1/admin/feedback/{id}/similar` | ✅ | 相似意见 |
| PUT  | `/api/v1/admin/feedback/{id}/tag` | ✅ | 修改分类标签（人工确认 AI） |
| PUT  | `/api/v1/admin/feedback/{id}/emotion` | ✅ | 修改情绪极性 |
| PUT  | `/api/v1/admin/feedback/{id}/status` | ✅ | 状态流转 |
| POST | `/api/v1/admin/feedback/{id}/ai-draft` | ✅ | AI 生成回复草稿 |
| POST | `/api/v1/admin/feedback/{id}/reply` | ✅ | 发送最终回复 |
| POST | `/api/v1/admin/feedback/{id}/merge` | ✅ | 合并相似意见 |
| POST | `/api/v1/admin/feedback/{id}/revoke` | ✅ | **撤销已发布提交**进入公示期 PUBLICITY（原 `/reject` 驳回已移除） |
| GET/POST/DELETE | `/api/v1/admin/feedback/{id}/comments[/{commentId}]` | ✅ | 管理员查看/发表/删除评论（评论管理与审计） |
| GET  | `/api/v1/admin/stats/overview` | ✅ | 基础统计面板 |

### 5.3 健康检查

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/actuator/health` | 服务存活（`show-details: never`） |
| GET | `/actuator/ai-health` | AI 网关缓存健康状态（需管理员 Bearer token；不触发模型请求） |

---

## 六、状态流转 API 约束

```
PUT /api/v1/admin/feedback/{id}/status
{
    "targetStatus": "HANDLING",
    "reason": "管理员审核通过"
}
```

后端校验目标状态是否符合状态机规则，不符合返回 400。

**v1.2 状态机调整**：移除管理员「驳回」（不再产生 `REJECTED`）；新增 `PUBLICITY`（公示期）：
- `PENDING/HANDLING/REPLIED/CLOSED → PUBLICITY`（管理员撤销已发布提交，写 `publicity_start_at/publicity_until/revoked_at/revoke_reason`，默认公示 7 天）；
- `PUBLICITY → CLOSED`（结束公示归档）或 `PUBLICITY → PENDING`（恢复待处理）；
- 公示期内广场只读展示（未过期），不可代催/评论；过期后广场与普通学生详情不可见（管理员仍可见）；
- 历史 `REJECTED` 仅保留兼容（`REJECTED → PENDING`），管理员不再有驳回入口。

---

## 七、AI Prompt 模板（详见 05_人机协同记录.md）

| 任务 | Prompt 要点 |
|---|---|
| 文本分类 | "将以下学生意见归入以下类别之一：{教学,后勤,设施,安全,其他}。只返回类别名和置信度 0-1。" |
| 情绪分析 | "判断以下意见的情绪极性：正面/负面/中性，给出强度分数 0-1。" |
| 回复草稿 | "参考以下历史回复模板 {templates}，为这条学生意见生成回复草稿。要求：语气友好、不承诺无法兑现的事、不编造学校政策。" |
| 敏感词检测 | "判断以下意见是否包含人身攻击、谣言、极端言论，列出关键词；不含则返回空列表。" |

**所有 Prompt 和调用结果都在 `ai_audit_log.prompt_snippet` 和 `ai_output` 字段留痕**。


---

## 八、v1.2 匿名标识绑定与意见广场设计

### 8.1 脱敏服务拆分（`MaskingService`）

| 能力 | 算法 | 用途 | 是否可跨账号一致 |
|---|---|---|---|
| 全局身份摘要 | `HMAC-SHA256(pepper, kind + ":" + 归一化值)` | 学号/姓名/手机判重绑定（`student_identity.*_hmac`，学号与手机唯一），内容去重指纹 | 是（全局 pepper） |
| 脱敏展示摘要 | `SHA-256(pepper + ":" + kind + ":" + 值 + ":" + per-user salt)` | `student_identity.*_display_hash`、匿名展示码 `displayCode`，仅脱敏展示 | 否（per-user salt） |
| 邮箱查重/邮箱哈希 | SHA-256（兼容既有 `email_hash` 唯一索引） | 邮箱登录查找 | 是 |
| 验证码 | `HMAC-SHA256(pepper, code)` + 常量时间比较 | 邮箱/短信验证码存储校验 | — |

**归一化**：学号 NFKC + 去空白 + 大写；姓名 NFKC + 去空白 + 拉丁小写；手机 NFKC + 去空格/连字符/括号 + 去 `+86/86` 前缀并校验 `^1[3-9]\d{9}$`。不存学号/姓名/手机明文，仅存 HMAC 与 per-user salt 展示哈希。

### 8.2 新增数据表/字段

- `student_identity`：`student_user_id` 唯一；`student_no_hmac/name_hmac/phone_hmac`（学号/手机唯一、姓名索引）；`*_display_hash`；`bound_ip/bound_device`。
- `sms_code`：`phone_hmac` + `code_hash` + `attempts` + `expires_at/used`；错误次数原子累加，达上限作废，一次性 `markUsed`。
- `risk_action_log`：`action/student_id/ip/device_id/detail/created_at`，用于发送验证码小时频控、绑定失败限流、每日提交/代催/评论配额（学生/IP/设备）。
- `feedback_urge`：`(feedback_id, student_id)` 唯一，代催记录；`feedback.urge_count` 原子累加，作为广场/管理员队列排序第一权重（其次 `comment_count`、`created_at`）。
- `feedback_comment`：`author_role(STUDENT/ADMIN)/author_id/content(≤500)/deleted`；评论数 `feedback.comment_count` 原子维护，删除为逻辑删除。
- `feedback` 新增列：`urge_count`、`comment_count`、`content_hash`、`publicity_start_at`、`publicity_until`、`revoked_at`、`revoke_reason`。

### 8.3 绑定与风控流程

1. 邮箱验证码登录（`verify-code`）→ 返回学生 token（未绑定状态）；
2. 未绑定调用 `POST /student/feedback`（以及代催/评论/补充）→ **403** 引导绑定；
3. `POST /student/auth/sms/send-code`（带 `X-Device-Id` 头更佳）→ 短信验证码（dev profile + `SMS_DEV_SHOW_CODE=true` 可回显 `devCode`；生产配置 `SMS_WEBHOOK_URL`）；同手机号 60s 冷却，IP/设备/学生小时频控；
4. `POST /student/auth/identity/bind` → 校验短信验证码（错误 5 次作废 + 记录绑定失败）→ 归一化 + 全局 HMAC → 学号/手机重复返回 409 → 写入绑定；
5. 绑定失败 5 次/15 分钟 → 429 限流；
6. 一次性邮箱黑名单（内置常见临时邮箱 + `security.disposable-email-domains` 追加）在发送/校验邮箱验证码时拦截（400）；
7. 提交意见：每日学生配额 + IP/设备配额 + 24h 内容去重（全局归一化标题+正文 HMAC）+ 尚未绑定 403；绑定成功后写入 `student_identity` 并记风控日志。

### 8.4 管理员权限调整

- **移除驳回**：删除 `/api/v1/admin/feedback/{id}/reject` 与 `FeedbackService.reject`；审计动作 `REJECT` 移除。
- **撤销已发布提交**：`POST /api/v1/admin/feedback/{id}/revoke`（body `{reason?}`）→ `PUBLICITY` 公示期，仅更新状态/公示字段（防止覆盖并发代催/评论计数），写 `REVOKE_PUBLISHED` 审计（`old_value=旧状态`、`human_input=PUBLICITY:原因`、`executed_by=管理员ID`）。
- **评论管理**：管理员可查看/发表/删除任意评论；管理员评论写 `COMMENT` 审计、删除写 `DELETE_COMMENT` 审计；学生仅可删除自己的评论，管理员评论返回展示名「管理员」、学生评论返回脱敏匿名名。


### 8.5 账号封禁、阿里云短信与编码说明（v1.2 补充）

- **自动封禁**：`FeedbackService.revokePublished` 在更新状态为 `PUBLICITY` 后统计该学生 `feedback` 中被撤销发布/历史驳回的数量（`FeedbackMapper.countRevokedByStudent`），达到 `security.revoke-ban-threshold`（默认 3）时调用 `StudentUserMapper.ban` 写入 `banned=1/banned_at/banned_reason`，并 `AuthSessionMapper.revokeAll(userId, STUDENT)` 吊销全部会话，写 `BAN_USER` 审计。`AuthService.verifyCode` 返回 403、`refresh` 返回 401、`JwtAuthInterceptor` 对已封禁学生 token 实时返回 403、`StudentIdentityService.requireBound` 也做封禁兜底；管理员通过 `PUT /api/v1/admin/students/{id}/unban` 解封。
- **阿里云短信**：`SmsService` 默认 `sms.provider=aliyun`，使用 Dysmsapi `SendSms`（Version 2017-05-25，RPC 风格 HMAC-SHA1 签名、UTC Timestamp、SignatureNonce、TemplateParam `{"code":"xxxxxx"}`）；配置 `sms.aliyun.access-key-id/access-key-secret/sign-name/template-code/region-id/endpoint`（环境变量 `ALIYUN_SMS_*`）。响应 JSON `Code=OK` 视为成功，否则 503 并清理验证码记录；本地无 key 可用 dev profile + `SMS_DEV_SHOW_CODE=true` 回显；`SMS_WEBHOOK_URL` 保留为自定义网关兼容。
- **初始化编码**：`spring.sql.init.encoding: UTF-8` 固定 SQL 初始化脚本按 UTF-8 读取，修复中文 Windows（JDK 默认 GBK）把预置分类名写成 `鏁欏` 等乱码的问题；旧库执行 `sql/fix_feedback_tag_encoding.sql`（`SET NAMES utf8mb4` + 5 条 UPDATE）修复，无需重建库；启动建议附加 `-Dfile.encoding=UTF-8`。
