<p align="center">
  <img src="agent_frontend/public/icon-192.png" width="128" alt="升本智选" />
</p>

<h1 align="center">升本智选</h1>

<p align="center">专升本院校分析助手：按省份整理招生计划与录取分，折算 450 分制，给出冲刺 / 稳妥 / 保底三档院校。</p>

---

## 目录结构

```text
zsb_agent/
├── README.md                    # 安装、运行、备份与部署说明
├── LICENSE
├── .gitignore                   # 排除 node_modules / dist / target / build / .env
│
├── agent_frontend/              # 前端：React + TypeScript + Vite
│   ├── public/                  # 静态资源（favicon、应用图标、webmanifest）
│   ├── src/
│   │   ├── components/          # 会话列表、消息、分数表、一分一档阅读器、设置等
│   │   ├── lib/                 # 接口封装（api.ts）、专业与科目目录、分析算法
│   │   ├── data/                # 省份等常量
│   │   └── styles/              # 全局样式
│   ├── docs/API.md              # 接口约定与口径说明
│   └── index.html
│
├── agent_backend/               # 后端：Spring Boot 3 + PostgreSQL + Redis
│   ├── pom.xml
│   ├── src/main/java/.../       # auth / web / school / analysis / score / history / chat
│   ├── src/main/resources/
│   │   ├── application.yaml     # 端口、数据源、模型、JWT、CORS、上传目录
│   │   └── system_prompt.txt    # 问答系统提示词
│   └── upload/                  # 运行时上传目录（不入库）
│
└── db/backup/
    └── zsb_agent_20261230.sql   # 测试数据库快照（结构 + 全量数据，含账号），用来自建本地库
```

## 环境要求

| 依赖 | 版本 |
| --- | --- |
| JDK | 21 |
| Maven | 3.9+ |
| Node.js | 18+ |
| PostgreSQL | 14+（库名 `zsb_agent`） |
| Redis | 6+（登录黑名单、限流、缓存） |

## 后端

```bash
cd agent_backend
mvn -DskipTests package
java -jar target/agent_backend-1.0.0.jar
```

默认监听 `8080`。配置通过环境变量注入，程序启动时会顺带读同目录的 `.env`：

| 变量 | 说明 |
| --- | --- |
| `DB_URL` / `DB_USERNAME` / `DB_PASSWORD` | 数据库连接，默认 `jdbc:postgresql://localhost:5432/zsb_agent` |
| `REDIS_HOST` / `REDIS_PORT` / `REDIS_PASSWORD` | Redis 连接，默认 `127.0.0.1:6379` |
| `API_KEY` / `MODEL_NAME` / `BASE_URL` | 大模型接口凭据与模型名 |
| `JWT_SECRET` | 签发 JWT 的密钥，生产环境务必替换 |
| `CORS_ORIGINS` | 允许的前端来源，逗号分隔 |
| `UPLOAD_DIR` | 头像、一分一档图片与 PDF 的落盘目录，默认 `./upload` |
| `SEED_USERNAME` / `SEED_PASSWORD` / `SEED_EMAIL` | 首次启动时创建的管理员账号 |
| `MAIL_HOST` / `MAIL_PORT` / `MAIL_USERNAME` / `MAIL_PASSWORD` / `MAIL_FROM` | 找回密码邮件通道，留空则验证码只写日志 |

> 仓库不包含任何 `.env` 文件，请自行按上表准备。

## 前端

```bash
cd agent_frontend
npm install
npm run dev        # 开发：http://localhost:5173，/api 代理到 8080
npm run build      # 生产：产物在 dist/
```

构建期环境变量（仓库同样不包含 `.env*`，需自行创建）：

| 变量 | 说明 |
| --- | --- |
| `VITE_API_BASE_URL` | 后端接口根地址，如 `http://<服务器IP>:8080/api`；留空则用 `/api` |
| `VITE_MEDIA_BASE_URL` | 静态资源根地址，留空自动取上面地址去掉 `/api` |
| `VITE_API_PROXY_TARGET` | 仅开发期 `/api` 代理目标，默认 `http://localhost:8080` |

## 测试数据库

`db/backup/zsb_agent_20261230.sql` 是 `zsb_agent` 库的**完整快照**（PostgreSQL 17，7 张表 5661 行），给开发者本地起库、跑通全流程用，不必自己造数据。

| 表 | 行数 | 说明 |
| --- | --- | --- |
| `app_enrollment` | 3543 | 各院校专业招生计划、最高/最低/平均分、学费、校区 |
| `app_mapping` | 2029 | 专科专业与本科专业对照 |
| `app_school` | 46 | 院校基础信息 |
| `app_province` | 1 | 省份与科目组配置 |
| `app_user` | 2 | 账号（含密码哈希，管理员 + 普通用户各一） |
| `app_chat_session` | 1 | 一条历史会话 |
| `app_user_settings` | 1 | 用户偏好 |

恢复：

```bash
createdb -U postgres zsb_agent
psql -U postgres -d zsb_agent -f db/backup/zsb_agent_20261230.sql
```

脚本自带 `CREATE SEQUENCE` 与末尾 `setval`，序列值与原库一致（`app_enrollment_id_seq=10629`、`app_school_id_seq=46`），恢复后继续新增记录不会主键冲突。假定目标库为空，重复执行需先 DROP 对应表。

> 这份快照含真实账号哈希与聊天内容，仅用于本地开发和测试环境，别拿去当生产库或对外发布。

## 部署要点

- 前端只发静态文件，交给 nginx 托管，站点根目录指向 `dist/` 的拷贝。
- 后端 jar 独立端口运行，前端跨域直连后端；因此 `CORS_ORIGINS` 必须包含前端页面的 Origin，否则登录会被 403。
- 后端建议用 systemd 常驻（`Restart=always`），`UPLOAD_DIR` 指向持久目录，避免重启丢头像。
- JWT 有效期固定 12 小时，不做滑动续期；到期后接口返回 401，前端自动回登录页。

## 许可

见 [LICENSE](LICENSE)。
