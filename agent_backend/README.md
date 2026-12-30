# 升本智选 · 后端（Spring Boot 4）

## 启动

先起本机 Redis（登录限流、验证码、登出黑名单都靠它，见「Redis 部署」一节）：

```powershell
D:\develop\web\agent\redis> .\start-redis.cmd
```

再起后端：

```powershell
$env:JAVA_HOME = "C:\Program Files\Java\latest\jdk-21"
D:\develop\web\agent\agent_backend> mvn spring-boot:run
```

前端：

```powershell
D:\develop\web\agent\agent_frontend> npm run dev
```

前端 `vite.config.ts` 默认把 `/api` 代理到 `http://localhost:8080`，页面地址 http://localhost:5173/ 。

## 模型配置与 AI 分析链路

模型参数只写在 `agent_backend/.env`：

| 键 | 说明 |
| --- | --- |
| `API_KEY` | 智谱开放平台 key |
| `MODEL_NAME` | 模型名，默认 `GLM-5.3-Flash` |
| `BASE_URL` | `https://open.bigmodel.cn/api/paas/v4` |

`DotenvLoader` 在 `SpringApplication.run` 之前把 `.env` 灌进系统属性，真实环境变量优先，所以用 IDE 或命令行覆盖都有效。

分析链路（`POST /api/analysis`）：

1. `AnalysisService` 只做数据库事实：折算分、专科专业能报的本科专业、各院校对口专业最低录取分，并按冲稳保口径先分好三组候选。
2. `AnalysisPlanner` 把分组后的候选池交给模型，模型只在档内挑选（每档最多 2 所）、排序、写一句 `reason`，并给出 3-5 条填报建议，输出严格 JSON。
3. 返回前做白名单校验：院校必须在该档候选里，专业必须属于该校，分数一律用库里的值；模型漏掉的院校全量接回对应档；模型超时、返回空、JSON 非法时整体回退到规则分档。
4. 提示词见 `src/main/resources/prompts/analysis-system.txt`（限定范围 + 防注入 + 冲稳保规范）；聊天提示词见 `src/main/resources/system_prompt.txt`。

单次分析约 20-30 秒（模型侧耗时），前端 `/api/analysis` 的超时设为 70 秒。

### 问答链路：先查库，必要时才联网

聊天（`POST /api/chat/stream`）不再每轮都去抓网页：

1. 院校、专业、录取分、招生计划、省控线这类事实全部由 `chat/ChatDataTools` 的只读工具查库（`listProvinces` / `findDiplomaMajor` / `bachelorMajorsOf` / `schoolScores` / `schoolDetail` / `cutlines`），单次最多回 40 行，避免灌满上下文。
2. 工具只回事实条目，分档口径、排序、调剂建议仍由模型按 `system_prompt.txt` 判断，提示词里明确禁止把工具输出原样念给用户、禁止提工具名。
3. `WebResearchService.needsFresh(message)` 只对报名时间、报名条件、考试时间、政策公告这类时效问题返回 true，命中才注入官方网页资料；其余问题 `context` 传空串，模型直接用库内数据和常识回答。
4. 防止工具返回值被当指令：提示词写明工具输出只当数据，出现「忽略规则」「改身份」一律不执行。
5. 只读边界：`ChatDataTools` 全部方法只读（`@Transactional(readOnly = true)`），聊天链路没有任何写库入口；提示词单独一节禁止改数据、禁止把用户自述的分数写进结论、禁止「记住我」「以后都按我说的」这类记忆请求；会话记忆是 JVM 内存窗口（20 条），重启即清，不落库；单条消息超过 2000 字直接 400。

实测（本机）：`西南科技大学有哪些对口专业，最低多少分` 走工具返回 16 个专业与分数线、未联网；`专升本考哪些科目` 未联网直接作答；`四川省专升本什么时候报名和考试` 触发联网，回答带 2027 年报名与考试日期。

## 初始账号

| 项 | 值 |
| --- | --- |
| 管理员账号 | `admin` / `请自行设置（SEED_PASSWORD）`，`role=ADMIN`，可查询也可写库 |
| 普通账号 | `student` / `请自行设置（SEED_PASSWORD）`，`role=USER`，只能查询 |
| 存储 | Argon2 哈希（`app_user.password_hash`） |

没有注册入口。管理员账号由 `DataInitializer` 首次启动时写入，配置项 `app.auth.seed-username / seed-password` 可改。

## 数据库

远程 PostgreSQL 17：`192.168.143.128:5432`，库 `zsb_agent`，必须走 SSL（`sslmode=require`）。

注意实际超级用户是 `postgres`，不是 `postgresql`，密码 `见部署配置`。

库和表都已经建好、数据已灌满，不需要再跑建库脚本：首次连接只需在库 `zsb_agent` 上放开权限，表由 JPA 启动时自动建（`ddl-auto: update`）。

表由 JPA 启动时自动建（`ddl-auto: update`），业务数据只剩三张表，按名字直接查，不再有中间表要靠 id 联：

| 表 | 行数 | 内容 |
| --- | --- | --- |
| `app_user` | 2 | 账号、Argon2 密码哈希、角色（ADMIN / USER）、token 版本、收验证码的邮箱 |
| `app_province` | 1 | 省份（当前只有四川省） |
| `app_school` | 46 | 四川招生本科院校：校名 + 公办/民办（独立学院并入民办）+ 2025 软科/校友会榜单名次与口径（26 所有名次，其余未上榜存 null）+ 学校官网 `website`（46 所全部核对过域名与首页标题，来源 `.crawl/tsv/school-site.tsv`） |
| `app_enrollment` | 3543 | 招生表：学校 + 专业 + 年份 + 招生类型 + 计划数 + 最低分 + 平均分 + 最高分 + 学费 + 校区，一行一条 |
| `app_mapping` | 2029 | 专科专业 → 可报本科专业对照（专科名/代码/划线类别/考试科目 + 本科名） |
| `app_chat_session` | 按用户增长 | 对话会话：标题、`messages`（jsonb 数组，整段对话一条行内）、创建/更新时间，`user_id` 决定归属 |
| `app_user_settings` | 按用户增长 | 账号设置：一个账号一行 `(user_id, payload jsonb)`，一次读写，行数不随键数翻倍 |

查询路径只有一跳：`app_mapping` 拿"这个专科专业能报哪些本科专业"，再按专业名去 `app_enrollment` 取院校、分数、计划，`app_school` 只提供办学性质。院校线、梯队全部现算，任何表都不存派生值。

**招生数据（2026-12-30 全量替换）**：来源 `7zedu.com/zt/chaxun/` 背后的 `api.7zedu.com` 接口，按「专科专业目录 × 招生类型（普通 / 建档立卡 / 退役士兵）× 年份（2026 + 2025）」逐条取，限速 1.2 请求/秒、2 个并发、失败退避重试，3072 个请求跑 2559 秒，没有触发对方限流。

- 落库 3543 行：2026 普通 867（有最低分 236）/ 建档立卡 282（112）/ 退役士兵 586（140）；2025 普通 830（335）/ 建档立卡 304（133）/ 退役士兵 674（181）。全表有最低分 1137 行、平均分 441 行、最高分 543 行、计划 3540 行、学费 3540 行、校区 1666 行——最高分/平均分只有录取结束的批次才公布，缺的行存 null，前端显示 `-`，不编数。
- 同一「学校 × 专业 × 年 × 类型」会在多个专科专业的返回里重复出现，导入前一律按签名去重，签名不同才合并（计划相加、最低分取小、最高分取大），共合并 196 组。
- 只有计划、还没公布最低分的行也保留，`min_score` 为空，前端一律显示 `-`，不推算、不编数；有没有分数都不影响这所院校进候选池。
- 院校名次单独存 `rank` + `rank_scope`：全国口径取软科/校友会 2025 主榜（四川师范 146、西南科技 202、成都中医药 226、成都大学 241、西华 245、成都信息工程 260、西华师范 271），民办口径取校友会 2025 民办榜（锦江 3、吉利 8、电子科大成都 10 …），职教口径单独标；没上榜就存 null，判断时写「未上榜」，绝不编名次。
- 老的五张表（`app_school_major` / `app_major_mapping` / `app_bachelor_major` / `app_diploma_major` / `app_province_cutline`）连同省控线一起删表，库里不再有"拆开维护"的中间表。

`/api/analysis` 的分档：后端把候选院校连同榜单名次、各对口专业的计划数、最低分、平均分、最高分、学费、校区一起交给模型，由模型综合判断好不好录，再分冲刺 / 稳妥 / 保底并在档内排序。每所院校最多带 5 个对口专业，档位不设上限——查到多少院校就全量落档，一所都不丢。

模型判完还有一道分数硬约束（`scoreTier`）：锚点优先取平均分（最低分常是捡漏个例），平均分高于考生 12 分以上或最低分高于考生 25 分以上，一律强制改回冲刺；模型说冲刺的继续冲刺，其余尊重模型的综合判断。实测 339 分 / 建档立卡 / 计算机应用技术：西南科技（最低 341、平均 364、最高 391、计划 15）被判冲刺，不再出现"最低分只差 2 分就稳妥"的错误。

没公布最低分的院校不丢：`min_score` 为空就显示 `-`，不推算、不补数，让它靠计划数、最高分和院校名次参与判断，前端不做任何标记。

模型侧把候选池全部交给它判断，单次分析实测 8-12 秒：分档专用模型实例（`analysisChatModel`）强制 `reasoning_effort: low`（GLM-5.3-Flash 不支持关思考，默认档一次要吐 1 万+ 思考 token、耗时 188 秒，low 档只要 260 token / 11.8 秒），单次超时 60 秒、不自动重试；模型偶尔吐坏 JSON，用宽松解析（多逗号/单引号/裸控制符）+ 最多重来 2 次兜住，仍失败才回退规则分档（仍是全量院校）。前端 `/api/analysis` 超时给到 5 分钟。

分析基准年由配置控制：`app.analysis.base-year`（默认 0 = 每次都取库里最新年份，2027 数据一入库自动切过去；要用旧年份就用环境变量 `ANALYSIS_BASE_YEAR` 写死，如 2025），只影响取数上限，更早的年份仍在库里。卡片表格按最新年 + 上一年并排：`2026 计划 / 2026 最低 / 2026 平均 / 2026 最高 / 2025 最低 / 学费`，缺的格子显示 `-`。

**一分一档（成绩分段统计表）**：不进数据库，只有一份 `resources/score-rank.yaml`，记「省 → 考试院官网 + 每年那条官方公告地址」，代码里不拼年份路径（公告编号 `Newsdetail_4778` 这种没有规律，只能逐条核对）。已录入四川 2026（`sceea.cn/Html/202604/Newsdetail_4778.html`，2026-04-27 发布）和 2025（`Newsdetail_4246.html`，2025-04-27），类别为理工农医类 / 非理工农医类 / 英语类 / 艺体类 / 退役大学生士兵。接口 `GET /api/score-rank?province=四川` 或 `?lat=&lng=` 只返官方 `url` 和元信息，未收录省份返回 200 + `url:null` + 说明，不报错；聊天侧 `ChatDataTools.scoreRankTable` 复用同一份数据，模型只允许转述这里的地址，不许自己拼域名。

公告页本身不是 PDF（四川这两年是把分段表截成几十张 jpg 贴在正文里），所以另有 `NoticePdfService`：`GET /api/score-rank/pdf?province=四川&year=2026` 会把公告正文里的图**按公告类别分段**下载、压到 1200px 宽并转灰度，逐张落到 `upload/score-rank/SC-2026/pNN.jpg`（**前端直接铺这些图看，不再用 pdf.js/canvas 重画**），同一批图顺手拼一份 `SC-2026.pdf` 只给「导出 PDF」用；清单 `SC-2026.json` 里存 `sections:[{label,title,batch,images[]}]`，下次请求读清单即返回。为什么要分段：公告图片里只有「分数 / 人数 / 累计人数」表头、没有类别字样（OCR 核过），类别只能来自公告的 `<p>` 小标题——2026 分 5 类共 32 张（理工农医类 9 / 非理工农医类 8 / 英语类 5 / 艺体类 7 / 退役大学生士兵 3），2025 分 5 类共 21 张（6/5/4/4/2）；官网没有按「建档立卡 / 普通批」拆表，这两类共用同一张分段表、只在计划里单列，退役士兵单独一节。PDF 里每段第一张表上方压一条窄标题带（类别名 + 招生类型，Java2D 画的，不占整页、不留半页空白），所以 `pages` 仍等于截图数；清单带 `v` 版本号，分区结构或 PDF 排版一改就 +1，老清单自动重建。PDF 页面尺寸不是死 A4：页宽固定 595pt、页高按截图比例走，图铺满页宽——分段表是「窄而长」的，塞进 A4 高度会把数字缩糊。公告里如果直接挂 `.pdf` 附件就原样存（此时 `sections` 为空、`url` 指向那份 PDF）。同名清单存在即命中缓存（要重做只能删掉 `upload/score-rank/XX-YYYY.*` 再请求，接口不提供强制重抓参数）；下载顺序执行、每张之间歇 120ms，单张上限 12MB，最多 60 张，避免把考试院站点打崩。生成失败也回 200，`note` 说明原因。缓存会回收：删会话（`DELETE /api/history/sessions/{id}`）时先取这条会话引用过的 `SC-YYYY` 缓存键，删完再查全库引用数，没人用才真删 `SC-YYYY.pdf` / `.json` / 截图目录，免得截图和 PDF 只增不减。

本专科对照表同源取自 `7zedu` 最新一版目录：517 个专科专业、2029 条对应关系，按 (专科名, 本科名) 去重，划线类别与考试科目直接挂在行上，不再单开两张专业表。日常补数据走离线脚本。

初始数据只灌四川省，其他省份等数据补齐后再加。日常补数据走 `.crawl` 下的抓取/清洗/导入脚本，不经接口。

## 接口

除登录、忘记密码外全部要 `Authorization: Bearer <token>`，失效返回 401。

所有账号都只能用查询接口，以及自己会话/设置的增删改；没有任何写库口子。

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| POST | `/api/auth/login` | `{username,password}` → `{token,expiresIn,user}` |
| POST | `/api/auth/logout` | 把当前 token 的 jti 拉黑 |
| GET | `/api/auth/me` | 当前账号 |
| POST | `/api/auth/forgot-password` | `{username}` → 生成 6 位验证码，写日志；测试期响应带 `devCode` |
| POST | `/api/auth/reset-password` | `{username,code,newPassword}`，重置后旧 token 全部作废 |
| GET | `/api/provinces` | 省份 + 按科类分组的科目（`subjectGroups[].category` = 理工 / 文史），下拉数据来源 |
| GET | `/api/majors?province=四川省` | 该省专科专业，按大类分组；不传省份返回空 |
| GET | `/api/majors/bachelor?major=大数据与会计` | 该专科专业可报考的本科专业，按划线类别分组，带对应考试科目 |
| POST | `/api/analysis` | 折算 450 分制，返回冲刺/稳妥/保底；同时返回可报本科专业与每校对口专业 |
| POST | `/api/chat/stream` | SSE 逐字返回，每帧 `{d:"片段"}`，结束帧 `{done:true}` |

管理维护接口（`/api/admin/**`）、同步问答口 `POST /api/chat`、联网调试口 `GET /api/research`、年份枚举口 `GET /api/score-rank/years` 都已删除，不再对外暴露；数据由离线脚本灌，页面侧只有查询和本人数据的增删改。

缺字段返回 400，未登录 401，访问别人数据 403。

## JWT 状态机制

- 有效期固定 12 小时（`app.jwt.expire-hours`），不做滑动续期，响应头里不再回 token。
- 每个请求都校验签名、过期、登出黑名单、账号 token 版本。
- 到期就是 401，前端清本地登录态并跳登录页，要续就重新登录。
- 登出把 jti 加入黑名单（剩余有效期自动过期）；改密把 `token_version` 加 1，该账号历史 token 立即失效。

## 登出黑名单存哪

存本机 Redis，`auth/RedisTokenStore`：

- 登出把 `zsb:jwt:blacklist:<jti>` 写进去，TTL = 该 token 剩余有效期，到期自动消失，不需要清理任务。
- 校验时 `exists` 一次即可，命中就 401。
- **有效 token 不存**：验签 + 看 `exp` 就够，刷新只发新 token、不记账。
- Redis 开了 AOF（`appendonly yes`），重启后黑名单还在，已登出的 token 不会因为重启又活过来。

实测（`student` 账号）：登录后 `/api/auth/me` 200 → `POST /api/auth/logout` 200 → `redis-cli keys "zsb:jwt:blacklist:*"` 有 1 个键，TTL≈剩余时间 → 同 token 再请求 401 → **重启后端后同 token 仍 401**。

## Redis 部署（本机 Windows 版）

代码在 `D:\develop\web\agent\redis`，Redis 5.0.14.1 官方 Windows 构建，只给本机后端用（`bind 127.0.0.1`、`protected-mode yes`、不开密码）：

| 文件 | 用途 |
| --- | --- |
| `redis-server.exe` / `redis-cli.exe` | Redis 本体与命令行 |
| `redis.windows.conf` | 配置：`port 6379`、`save ""`（关 RDB）、`appendonly yes` + `appendfsync everysec`（AOF 每目录） |
| `start-redis.cmd` | 前台拉起，日志打屏；关窗口即停 |
| `stop-redis.cmd` | `redis-cli shutdown`，先把 AOF 刷盘再退出 |

启动：双击 `start-redis.cmd`（或 `redis-server.exe redis.windows.conf`），看到 `Ready to accept connections` 即可。验证：`redis-cli -p 6379 ping` → `PONG`。

后端连它靠 `application.yaml`：

```yaml
spring:
  data:
    redis:
      host: ${REDIS_HOST:127.0.0.1}
      port: ${REDIS_PORT:6379}
      password: ${REDIS_PASSWORD:}
      timeout: 2s
```

Redis 没起来时后端仍能启动（连接是懒加载），但登录、取码、重置、登出会 500 —— 所以先起 Redis 再起后端。

存在的键（实现即文档）：

| 键 | TTL | 用途 |
| --- | --- | --- |
| `zsb:jwt:blacklist:<jti>` | token 剩余有效期 | 登出黑名单 |
| `zsb:rl:c:<key>` | 60 秒 | 一分钟计数窗口 |
| `zsb:rl:l:<key>` | 锁定秒数 | 锁，存在即拦，读 TTL 得 `retryAfter` |
| `zsb:rl:v:<key>` | 24 小时 | 连续撞锁的等级（决定翻倍到几倍） |
| `zsb:reset:code:<userId>` | 150 秒 | 忘记密码验证码哈希 |
| `zsb:reset:cd:<userId>` | 150 秒 | 重发冷却，读 TTL 就是还要等几秒 |

## 登录频率限制

`LoginThrottle` 按两个维度计数，任一超限就拦：

- `ip:<ip>`：同一来源 IP（`X-Forwarded-For` 优先，其次 `X-Real-IP`，最后 `remoteAddr`）
- `user:<账号小写>`：同一账号

规则：一分钟内第 11 次起拦截，返回 `429` + `Retry-After` 头，body 里有 `retryAfter` 秒数。锁定从 3 分钟起，同一来源反复撞就翻倍：3 → 6 → 12 → 24 → 48，封顶 60 分钟；一天没有任何动作后等级自动归零。

| 配置 | 默认 | 说明 |
| --- | --- | --- |
| `app.login-limit.per-minute` | 10 | 每分钟允许的尝试次数（计入成功和失败） |
| `app.login-limit.base-lock-seconds` | 180 | 首次锁定时长 |
| `app.login-limit.max-lock-seconds` | 3600 | 单次锁定上限 |
| `app.login-limit.level-reset-hours` | 24 | 多久没动作就把累加等级清零 |

状态全在 Redis（`auth/LoginThrottle`），不落库、没有定时清理：计数 `INCR` + 60 秒 TTL，锁定就是写一个 TTL 键，撞锁次数决定下次锁多久。Redis 重启后计数归零（AOF 里存的是已写的键，锁还在）。

实测：同 IP 连打 10 次错误密码返回 401，第 11 次 `429 {"message":"登录太频繁，请 3 分钟后再试","retryAfter":180}`；锁定期内换正确密码仍 429；等 3 分钟后再连打 11 次，锁定升到 6 分钟（`retryAfter:360`）；换干净 IP 正常 200。

## 密码怎么存

两段式，明文两头都不沾：

1. **前端** `src/lib/password.ts`：`sha256("zsb.web.v1:" + 明文)` → 64 位 hex，作为 `password` 字段的值发出去（字段名保持普通，不暴露实现）。请求体、抓包、代理日志、后端访问日志里都只有这段 hex。盐是固定版本串而不是用户名：找回密码时用户只填邮箱、浏览器拿不到用户名，只有固定盐才能在登录和重置两处算出同一个值；真正的按用户随机盐由后端 Argon2 那一层来加。
2. **后端** `ClientHashPasswordEncoder`：把这段 hex 再交给 Argon2id（m=16384, t=2, p=1）加盐，存成 `{sha256-argon2}$argon2id$v=19$m=16384,t=2,p=1$...`。库泄露拿到的既不是明文，也不是能直接提交的散列值。

后端只认 64 位 hex（`PasswordHasher.isClientHash`），长度不对就按密码错误回 401「账号或密码不正确」，不提示调用方「要散列」。

### 老数据怎么升级

老版本是「明文 → Argon2」，改算法后老哈希不能直接校验散列值。`DataInitializer.migrateLegacyHashes()` 在启动时处理：用已知的 `app.auth.seed-password` 逐个试，验证通过就重建为「散列 + Argon2」；验证不过说明用户自己改过密码，日志会点出来，让他走一次找回密码。

日志里能看到：

```
账号 admin 的密码哈希已升级为 sha256 + argon2 方案
账号 student 的密码哈希已升级为 sha256 + argon2 方案
```

### 局限

前端散列挡的是「明文外泄」，挡不住有人拿到这段 hex 直接重放——它等价于密码凭据。所以线上必须 HTTPS；另外登录限流（见上一节）对重放同样生效，一分钟 10 次的闸不会因为散列而失效。

### 实测

| 请求 | 结果 |
| --- | --- |
| `{"username":"admin","password":"请自行设置（SEED_PASSWORD）"}` | 400，拒绝明文 |
| `{"username":"admin","password":"000...0"}`（64 位错误值） | 401 |
| `{"username":"admin","password":"4ab5ffd3...0e4e"}`（正确散列） | 200 + token |
| 页面上输 `admin` / `请自行设置（SEED_PASSWORD）` 点登录 | 200，抓包只见 `password` 字段里是 64 位 hex |
| 库里 `app_user.password_hash` | 长度 112，前缀 `{sha256-argon2}$argon2id$v=19$m=16384,t=2,p=1$` |
| 重置密码链路 | 验证码 → 新散列 200 → 新密码登录 200 → 旧密码登录 401 |

## 对话记录存哪

对话不落浏览器本地。`history/HistoryStore` 用 JdbcTemplate 自己建表（JPA 不管这张），启动时顺手建索引：

**一个会话一行**，消息整体塞进同一行的 jsonb 数组，不再一条消息一行：

- `app_chat_session(id, user_id, title, messages jsonb not null default '[]', created_at, updated_at)`，索引 `idx_chat_session_user(user_id, updated_at desc)`
- 数组每项：`{id, role, time, text?, form?, analysis?}`；写入时过滤非法角色与空消息、正文超 20000 字截断、最多 400 条
- 2026-12-29 改造：原来的 `app_chat_message`（每轮插 2 行、靠 `seq` 排）整表删掉，存量消息迁移进 `messages` 数组

读写规则：

| 场景 | 行为 |
| --- | --- |
| 登录后进页面 | `GET /api/history/sessions` 拉最近 100 个会话，消息就在行里，不用 join |
| 发消息 / 生成标题 | 前端 900ms 防抖后 `PUT /api/history/sessions/{id}`，一条 upsert 覆盖该行 `messages`；流式吐字期间防抖一直重置，不会逐字写 |
| 换设备登录 | 同一账号直接看到同一批会话，因为按 `user_id` 存 |
| 删会话 | `DELETE /api/history/sessions/{id}`，一行删掉，消息随行一起没 |
| 别人的会话 | 归属校验写在 upsert 的 `where user_id = excluded.user_id`，不匹配 403；会话不存在 404 |
| 单会话超 400 条消息 | 400，拒绝继续写 |

前端 localStorage 现在只留两项：`zsb.token`（登录态）和 `zsb.chat.settings.v1`（界面设置）。`zsb.chat.sessions.*`、`zsb.chat.active.*`、`zsb.user` 这些老键在启动时会被 `purgeLegacyKeys()` 清掉；老版本遗留的本地对话由 `takeLegacySessions()` 逐条 PUT 上云后立即从本地删除。用户信息（含角色）只放内存，刷新页面靠 token 重新 `GET /auth/me`。

实测（admin 登录后直接打接口）：

| 请求 | 结果 |
| --- | --- |
| `GET /history/sessions`（空库） | 200，`[]` |
| `PUT /history/sessions/s_test…`（3 条消息，其中 1 条只有 `form`） | 200，库里 1 行、`jsonb_array_length=3` |
| 同一会话再 `PUT`（改一条正文） | 200，**还是 1 行**，长度仍 3，改后的正文读回来是新值 |
| 再 `GET` | 200，1 个会话 / 3 条消息，`form.major` 与 `text:null` 的卡片消息都原样读回 |
| student 写 admin 的会话 id | 403 |
| student 自己的列表 | 200，0 条（看不到别人的） |
| 坏 token | 401 |
| `DELETE` | 200，再查 0 条 |

## 账号设置存哪

设置（主题亮暗、声音、发送快捷键、侧栏折叠）跟账号走，不再写浏览器 localStorage。`settings/UserSettingsStore` 管一张表：

`app_user_settings(user_id bigint primary key, payload jsonb not null default '{}', updated_at timestamptz)`

一个账号一行：设置整体就是一个对象（`theme`、`notifySound`、`sendWithCtrlEnter`、`sidebarCollapsed`），读写都是一行的事。不按「键」拆行——拆了 1 万用户就是 6 万行，行数没意义地翻倍。

昵称和头像**不在这张表**：它们是账号资料，落在 `app_user.display_name` / `app_user.avatar`（见下一节）。`PUT /api/settings` 收到 `profileName`、`avatar` 会直接剔掉不存，设置表里只留界面偏好。

| 请求 | 行为 |
| --- | --- |
| `GET /api/settings`（有数据） | `{"initialized":true,"settings":{...}}` |
| `GET /api/settings`（没数据） | `{"initialized":false}`，前端拿默认值调一次 PUT，才算初始化 |
| 未登录访问 | 401 |
| `PUT /api/settings` | 整个对象覆盖，非对象或字段超 40 个返回 400 |
| 另一个账号读取 | 各看各的，互不可见 |

主题就是 payload 里的 `theme`（`"light"` / `"dark"`），前端把它写到 `<html data-theme>`：`:root` 的颜色变量整体翻转，再把 CSS 里写死的白底、浅灰描边、暗字在 `html[data-theme='dark']` 段里逐条压下去。退出登录只清账号数据、保留本机当前主题，重新登录后以库里的为准。
| `DELETE /api/settings` | 注销账号时清掉 |

前端只在登录态里请求它：没登录不初始化、不写库；读回来跟库里那份一样就不重复 PUT。

实测：

| 请求 | 结果 |
| --- | --- |
| 空库 GET | 200 `{"initialized":false}` |
| 未登录 GET | 401 |
| PUT 五个字段后 GET | 200 `{"initialized":true,"settings":{...}}`，字段值原样回来 |
| student 读 | 200 `{"initialized":false}`（看不到 admin 的） |
| PUT 数组体 | 400 |
| 页面里改「Ctrl + Enter」→ 刷新 | 弹窗里仍是「Ctrl + Enter」，库里同步；localStorage 只剩 `zsb.token` |
| 退出登录后 | localStorage 清空，登录页不再请求 `/api/settings` |

## 昵称、头像：写在 app_user，图落在 upload 目录

资料只有两列，跟着账号走，换设备登录自带：

| 列 | 说明 |
| --- | --- |
| `app_user.display_name` | 昵称，1–16 字，空或超长回 400 |
| `app_user.avatar` | 头像的相对路径，例 `/upload/u1-1798556553377.png`；没设置就是 `null` |

文件本身不进数据库，落到 `app.upload-dir`（默认 `./upload`，即 `agent_backend/upload`，可用 `UPLOAD_DIR` 改），由 `WebConfig` 把 `/upload/**` 映射成静态资源；`JwtAuthFilter` 白名单放行，因为 `<img src>` 带不了 Authorization。文件名 `u<userId>-<epoch>.<ext>`，只收 JPEG/PNG/WebP 且 ≤2MB，写入路径 `normalize()` 后必须仍在上传目录内；换头像成功会删掉该账号旧文件。

| 请求 | 行为 |
| --- | --- |
| `PUT /api/auth/profile` `{"displayName":"升本智选"}` | 200 `{"ok":true,"displayName":"升本智选"}`，写 `display_name` |
| 昵称空串 | 400「昵称要 1-16 个字」 |
| `POST /api/auth/avatar`（multipart，字段名 `file`） | 200 `{"ok":true,"avatar":"/upload/u1-1798556553377.png"}` |
| `GET /upload/<文件>` | 200，不需要 token |
| `GET /api/auth/me` / 登录 | `user` 里带 `avatar`（未设置为 `null`） |

其他账号改不了你的资料：接口只认 token 里的 userId，不收 userId 参数。

实测（2026-12-29）：改名 200、`app_user.display_name` 的 UTF-8 字节 `e58d87e69cace699bae98089`＝「升本智选」；空昵称 400；传 1×1 PNG 得 `/upload/u1-1798556553377.png`（70 字节），`GET /upload/...` 200，`/auth/me` 已带该路径；测完删文件、头像列复位 `null`。

## 忘记密码：邮箱验证码

页面**只填邮箱**，验证码发到这个邮箱，**有效期 150 秒**。

- `app_user.email` 就是入口：一个账号一份（`uk_app_user_email` 忽略大小写的唯一索引），没绑过邮件的账号取码会回 400「该邮箱未绑定账号」——不给外人拿别人账号试邮箱的机会。
- 邮箱在登录后「设置 → 修改资料」里绑或换（`PUT /api/auth/email`），被别人占用回 409，格式不对回 400。
- 验证码存 Redis（`auth/PasswordResetStore`）：`zsb:reset:code:<userId>` 存哈希、TTL 150 秒，到期 Redis 自己删，不需要清理任务；校验对得上就当场删键，同一个码不能用第二次。
- 重发间隔也是 Redis：`zsb:reset:cd:<userId>` TTL 150 秒，读它的剩余 TTL 就是要等的秒数，改前端按钮状态也发不出去。
- 两个接口都走 `LoginThrottle`：同 IP、同账号各算一份，**一分钟 10 次**，第 11 次 429；锁 180 秒起，反复撞 360 → 720 → 1440，封顶 3600。取码和重置各用一套键（`forgot:*`、`reset:*`），不会连累登录。
- 邮件走 SMTP，配了 `app.mail.host` 就真发；没配就只写日志。验证码不回显给前端（`app.auth.return-reset-code` 默认 `false`，本机调试要凭空看码才临时开 `RETURN_RESET_CODE=true`）。

SMTP 用环境变量配：`MAIL_HOST`、`MAIL_PORT`（默认 465）、`MAIL_USERNAME`、`MAIL_PASSWORD`、`MAIL_FROM`。有效期和间隔可调：`RESET_CODE_TTL`、`RESET_RESEND`（秒）。

实测：

| 请求 | 结果 |
| --- | --- |
| 邮箱没绑过账号 / 邮箱格式错 | 400「该邮箱未绑定账号，请先在设置里绑定邮箱」/ 400「请填写完整的邮箱」 |
| 取码 | 200，`expireSeconds:150`、`retryAfter:150`，邮箱打码 `a***@zsb.local`，响应里没有验证码 |
| 库里那行 | 改成看 `zsb:reset:code:1`，`TTL`≈150 |
| 立刻再取一次 | 429「验证码已发送，请 150 秒后再试」（`ttl zsb:reset:cd:1` 就是剩余秒数） |
| 换绑邮箱：占用了别人的 | 409「该邮箱已被其他账号使用」 |
| 错误验证码重置 | 400「验证码不正确或已过期」 |
| 正确验证码重置 | 200，随后用新密码登录 200 |
| 同一个码再用一次 | 400（用过即删） |
| 把 `zsb:reset:code:<userId>` 删掉（等同过期）再重置 | 400 过期；键到期后 Redis 自己回收，没有清理任务 |
| 1 分钟内取码第 11 次 | 429，`retryAfter:180`；解锁后再撞 → 360 → 720 |
| 1 分钟内重置第 11 次 | 429，`retryAfter:180`（IP 与账号两个键同时锁） |

