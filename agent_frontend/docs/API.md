# 升本智选 · 前端接口对接说明

> 更新时间：2026-12-29
> 前端：`agent_frontend`（Vite 8 + React 19 + TypeScript）
> 后端：`agent_backend`（Java 17 + Spring Boot 4 + PostgreSQL 17）

接口契约以 `agent_backend/README.md` 为准，这里只写前端怎么接。

## 1. 地址与代理

- `src/lib/api.ts` 里 `API_BASE` 默认 `/api`，可用 `VITE_API_BASE_URL` 覆盖。
- 开发期 `vite.config.ts` 把 `/api` 代理到 `http://localhost:8080`（`VITE_API_PROXY_TARGET` 可改）。
- 所有请求 `Content-Type: application/json`，超时 20 秒。

## 2. 登录态

| 环节 | 行为 |
| --- | --- |
| 登录成功 | `localStorage` 只存 `zsb.token`（登录人放内存，刷新后靠 `/auth/me` 取回），回 `expiresIn`（秒） |
| 每次请求 | 自动带 `Authorization: Bearer <token>` |
| 有效期 | 固定 12 小时，**不做滑动续期**，响应头里不再回 token，避免被抓包提取 |
| 到期 | 接口直接 401，前端清登录态、派发 `zsb:auth-expired`，回登录页重新登录 |
| 登出 | `POST /auth/logout` 把该 token 的 jti 记进 Redis 黑名单，到期自动过期；黑名单里的 token 立刻失效 |

登录、忘记密码、重置密码三个接口不带 token，401 也不跳转（用于提示「账号或密码不正确」）。

### 密码怎么传

明文密码不出浏览器。`src/lib/password.ts` 先算 `sha256(用户名小写 + ":" + 密码)`，得到 64 位小写 hex，仍然放在 `password` / `newPassword` 字段里提交（字段名不暴露实现）：

| 接口 | 提交字段 |
| --- | --- |
| `POST /auth/login` | `{ "username": "admin", "password": "<64 位 hex>" }` |
| `PUT /auth/email` | `{ "email": "a@b.com" }`，登录后给自己绑/换邮箱 |
| `PUT /auth/profile` | `{ "displayName": "升本智选" }`，改昵称（写 `app_user.display_name`） |
| `POST /auth/avatar` | multipart，字段名 `file`，回 `{ ok, avatar: "/upload/xxx.jpg" }` |
| `POST /auth/reset-password` | `{ "email", "code", "newPassword": "<64 位 hex>" }` |

后端只认 64 位 hex，长度不对按密码错误回 401，不提示「要散列」；落库前再套一层 Argon2id 加盐（库里的值形如 `{sha256-argon2}$argon2id$v=19$m=16384,t=2,p=1$...`）。前端 SHA-256 在 `crypto.subtle` 不可用（http 且非 localhost）时自动退回纯 JS 实现，内网访问也能登。

curl 联调要先自己算散列：

```bash
node -e "console.log(require('crypto').createHash('sha256').update('admin:请自行设置（SEED_PASSWORD）').digest('hex'))"
```

## 3. 页面

| 文件 | 作用 |
| --- | --- |
| `src/components/LoginPage.tsx` | 登录 / 找回密码两态，没有注册 |
| `src/lib/api.ts` | 请求封装、token 读写、401 处理 |
| `src/lib/catalog.ts` | 登录后拉 `/provinces`、`/majors`，下拉只显示后端有数据的省份（当前只有四川），失败回退本地四川 |
| `src/components/ScoreRankCard.tsx` | 挂在聊天回答下面的一分一档卡片：左上公告标题 + 标签区（发布日期 / 官方公告，**不显示张数**）+ 公告截图预览 + 「查看全部」 |
| `src/components/NoticeThumb.tsx` | 预览块：直接铺公告第 1 张原图（不走 canvas），按原图像素宽摆在灰底纸面上，底部渐隐；屏蔽右键/拖拽 |
| `src/components/NoticeReader.tsx` | 本站自己的公告阅读器：图片连续滚动、`loading="lazy"`、缩放（基础宽=原图宽，避免放大糊）+ 放大后拖动平移、导出 PDF；工具栏不显示张数；只有右上角叉能关 |

找回密码流程：只填**邮箱** → `POST /auth/forgot-password`（`{email}`）→ 验证码发到该邮箱，**150 秒有效**，接口回 `expireSeconds` 与 `retryAfter`（同为 150），页面按钮按 `retryAfter` 倒计时，期间不能再发；服务端按「同 IP / 同邮箱一分钟 10 次」限流，第 11 次 429 并给 `retryAfter`，锁 180 秒起、反复撞翻倍。邮箱必须是账号上已经绑好的（登录后「设置 → 修改资料」里绑，`PUT /auth/email`），没绑过回「该邮箱未绑定账号」。填码 + 新密码（前端校验 ≥8 位且四类字符里至少三类）→ `POST /auth/reset-password` → 成功后回登录页；重置接口同样是 10 次/分钟。生产语义下接口不回显验证码，没配 SMTP 时验证码只写后端日志。

## 4. 接口清单

| 方法 | 路径 | 前端函数 |
| --- | --- | --- |
| POST | `/auth/login` | `login` |
| POST | `/auth/logout` | `logout` |
| GET | `/auth/me` | `fetchMe` |
| POST | `/auth/forgot-password` | `forgotPassword` |
| POST | `/auth/reset-password` | `resetPassword` |
| GET | `/provinces` | `getProvinces`（只回省份名，不带科目） |
| GET | `/majors?province=四川省` | `getMajors` |
| GET | `/majors/bachelor?major=计算机应用技术&province=四川省` | `getBachelorMajors` |
| GET | `/subjects?major=计算机应用技术` | `getSubjects`（选完专业后取该专业的科类与考试科目） |
| POST | `/analysis` | `postAnalysis` |
| GET | `/score-rank?province=四川&year=2026` | `getScoreRank` |
| GET | `/score-rank?lat=30.66&lng=104.07` | 按定位判省份后给一分一档入口 |
| GET | `/score-rank/pdf?province=四川&year=2026` | `getScoreRankPdf`（整理公告为本地 PDF） |
| GET | `/history/sessions` | `getHistory` |
| PUT | `/history/sessions/{id}` | `saveHistorySession` |
| DELETE | `/history/sessions/{id}` | `deleteHistorySession`（顺手清掉只被这条会话用的一分一档缓存） |
| GET | `/settings` | `getSettings` |
| PUT | `/settings` | `saveSettings` |
| DELETE | `/settings` | `deleteSettings` |
| PUT | `/auth/profile` | `updateProfile` |
| POST | `/auth/avatar` | `uploadAvatar`（multipart，字段名 `file`） |

对话记录存在服务端，按登录人隔离：`app_chat_session` **一个会话一行**，整段消息放在该行的 `messages` jsonb 数组里（不再一条消息一行，也就不会越存越乱）。前端不把对话写进 localStorage，登录后拉一次历史，改动防抖 900ms 整体提交一次（流式吐字期间防抖一直重置，不逐字写）；写入别人会话返回 403，删除不存在返回 404，单会话上限 400 条消息。

设置（主题亮暗、发送快捷键、提示音、侧栏折叠）跟账号走，存在 `app_user_settings`。`GET /settings` 返回 `{initialized, settings}`：没登录不请求；登录后 `initialized=false` 才把默认值写一次，`true` 就直接用库里的，前端不再落 localStorage。改设置防抖 600ms PUT，值没变不写。注销账号时一并 DELETE。

昵称和头像不在设置里：`PUT /auth/profile` 改昵称（1–16 字，写 `app_user.display_name`），`POST /auth/avatar` 传图片（前端先本地裁成 128×128 JPEG，点保存才上传），文件落到后端 `upload/` 目录，库里 `app_user.avatar` 只存 `/upload/xxx.jpg` 这种路径，页面直接用这个路径当 `<img src>`（分域部署时前端会把 `/upload/...` 补成后端绝对地址，开发期由 Vite 把 `/upload` 代理到后端）。`/auth/me` 返回的 `user.avatar` 才是头像的唯一来源，设置里的 `profileName` / `avatar` 只是渲染镜像，`saveSettings` 提交前会剔掉这两个键。

`/auth/me` 与 `PUT /auth/email` 只回界面需要的字段：`id / username / displayName / avatar / email`，**不下发 `role`**；`email` 一律脱敏成 `a***n@zsb.local` 形式（换绑成功回执同样脱敏），编辑资料时要换绑就重新输入完整邮箱，留空表示不改。

后端只暴露前端真正在用的读写口，没有管理维护接口、没有调试口：库里数据由离线脚本灌，页面侧全部只读（会话与设置的增删改仅限本人数据）。

响应既支持裸对象，也支持 `{ code, message, data }` 包裹；错误统一抛 `ApiError`（含 `status` 与 `message`）。

科目口径按四川实际分科类下发，科目表随专业走：

- `/provinces` 只回 `[{ name, short }]`，不再带科目：省份在选专业之前就有，把两套科目一起下发既提前暴露也无法对应到具体专业。
- `/subjects?major=计算机应用技术` 返回 `{ category: "理工", subjects: [{ name, full }] }`：理工为高等数学 / 计算机基础 / 大学英语，文史为大学语文 / 计算机基础 / 大学英语，各 150 分；科目名取自 `app_mapping` 里该专业记录的考试科目，接口失败时前端按本地科类兜底同一套三门。
- `/majors?province=四川省` 返回 `[{ group, category, majors: [...] }]`，`category` 是该大类的科类标志；当前 19 个专业大类、517 个专科专业。
- 表单流程：选省份 → 选专科专业 → 调 `/subjects` 取该专业的三门科目并铺表，换专业重铺，同名科目保留已填分数。

## 5. 专科专业 → 可报本科专业

数据来自 7zedu 最新一版本专科对应目录：517 个专科专业、2029 条对应关系，整张对照落在一张 `app_mapping`（专科名 / 代码 / 划线类别 / 考试科目 / 本科名），职业学院问"我能报什么"只读这一张表。

`GET /majors/bachelor` 返回：

```json
{
  "major": "大数据与会计",
  "total": 7,
  "groups": [
    {
      "cutCategory": "非理工农医类",
      "examSubjects": "大学语文、计算机基础、大学英语",
      "bachelor": [{ "code": "120203", "name": "会计学" }]
    }
  ]
}
```

`POST /analysis` 的响应同步新增两处字段，前端分析卡直接渲染：

- 顶层 `bachelorMajors` / `bachelorTotal`：该专科专业可报考的本科专业，按划线类别分组并带对应考试科目。
- 每所院校的 `majors: [{ name, category, stats }]`：与你的专科专业对口、且该校有招生数据的本科专业，按最新一年最低分升序，每校最多 5 条。`stats` 是最多两年的 `{ year, plan, minScore, avgScore, maxScore, tuition, campus }`，卡片按年份排版成「专业 | 当年计划 | 当年最低 | 当年平均 | 当年最高 | 学费」（有上一年数据时多一列「上一年最低」）。`minScore` / `avgScore` / `maxScore` 没公布就是 `null`，前端显示 `-`，不推算；`tuition` 是元/年；`campus` 是就读校区。
- 院校对象带 `{ name, line, type, campus, website, reason, majors }`：`line` 是对口专业里最新一年已公布的最低分，一个都没公布就是 `null`；`campus` 只在这些对口专业同属一个校区时才下发，前端拼成「西南科技大学（西山校区）」，多校区则不下发、改由每个专业自己带校区；`website` 是学校官网（46 所全部有值），前端在办学性质后面渲染成一个「官网 ↗」小链接，新窗口打开。计划数只按「专业 + 年份 + 招生类型」下发在 `majors[].stats[]` 里，院校级合计不存在。`reason` 是模型给的分档理由，当前卡片不渲染。
- 卡片头部另给「X 所院校 · Y 个专业行」：Y 就是这些院校下所有专业行的条数，和 7zedu 表格的行数对齐（一所院校可能占多行）。

分档口径：后端把候选院校连同榜单名次（软科/校友会 2025，26 所有名次，其余未上榜）、各专业计划数、最低分、平均分、最高分、学费、校区交给模型综合判断后分冲刺 / 稳妥 / 保底并排序；档位不设上限，全量落档，一所不丢。模型判完还有分数硬约束：平均分高于考生 12 分以上、或最低分高于考生 25 分以上一律强制冲刺（西南科技 341/平均 364/计划 15 对 339 分就是冲刺），其余尊重模型判断。分档走专用模型实例（`reasoning_effort: low`），单次分析实测 8-12 秒，前端 `/analysis` 超时设为 5 分钟。当前 `app_enrollment` 覆盖 46 所院校、3543 条（2026 / 2025 × 普通 / 建档立卡 / 退役士兵）。

展示口径：默认按库里最新年份出卡（`app.analysis.base-year: 0`，2027 数据入库自动切换），表格是「2026 计划 | 2026 最低 | 2026 平均 | 2026 最高 | 2025 最低 | 学费」；某专业当年没招生行就让当年几列显示 `-`，不拿旧年数据冒充当年。

### AI 分析（当前实现）

`POST /analysis` 现在分两步：后端先把库里的院校与对口专业录取分按冲稳保口径分好三组候选，再交给模型在档内挑选、排序、写 `reason`，并生成 `advice`。前端只负责渲染。

- `tiers[].schools[].reason`：模型给出的一句话分档理由，可能为空（模型不可用回退规则时）。
- 模型受白名单约束：不能新增院校、不能改分数、不能跨档挪院校；某档模型挑漏时按规则补齐。
- 请求超时设为 **70 秒**（模型侧单次约 20-30 秒），超时或失败时前端退回本地 `analyzeForm` 演示数据。

### `GET /api/score-rank`（一分一档 / 成绩分段统计表）

返回本省考试院发布的官方公告地址，前端只拿 `url` 自己决定是给外链还是内嵌预览（PDF 阅览等展示形态先不定）。

- 参数：`province`（四川 / 四川省 都认）或 `lat` + `lng`（按定位判省份，与 `/location` 同一套离线城市表）；`year` 可省，省了给最新一年。
- 命中年份：`{year, title, url, published, categories}`；`categories` 是该公告里的分数类别（四川为 理工农医类 / 非理工农医类 / 英语类 / 艺体类 / 退役大学生士兵）。
- 全量年份：`tables: [{year,title,url,published,categories}]`，按年份倒序，前端可做年份切换。
- 其他字段：`authority`（四川省教育考试院）、`homepage`（考试院官网）、`noticeHint`（官网里到哪找）、`note`（一句话说明，例如官方还没发某年时会说明降级到哪一年）。
- 未收录省份不报错：照样 200，`url` 为 `null`，`note` 写明「目前只收录了四川」，前端显示「暂未收录」即可。
- 数据源只有 `agent_backend/src/main/resources/score-rank.yaml`，每条地址都是核对过的考试院公告页（公告里带 PDF 附件），不爬第三方整理版，代码里不拼年份路径。接口只保留这一条和下面的 `/score-rank/pdf`，不再提供额外的年份/省份枚举口。

### `GET /api/score-rank/pdf`（把官方公告整理成能直接看的图 + 一份可导出的 PDF）

考试院发的是公告页，四川这两年是直接贴分段表截图，没有 PDF 附件。后端按需抓一遍公告：把每张分段表截图落到 `agent_backend/upload/score-rank/XX-2026/pNN.jpg`（按公告顺序），同一批图顺手拼成 `XX-2026.pdf`，顺序/宽高/PDF 地址写进 `XX-2026.json` 清单。都由 `/upload/**` 静态供给，前端拿到的就是同源地址，不需要 token。

- 参数：`province`（或 `lat`+`lng`）、`year`。已生成过的直接复用，不对外提供强制重抓口子。
- 返回：`{ province, year, title, noticeUrl, url, pages, bytes, sections[], note }`。
  - `sections`：`[{label, title, batch, images:[{url,w,h}]}]`，**按公告类别分段**：`label` 是短标签（理工农医类 / 非理工农医类 / 英语类 / 艺体类 / 退役大学生士兵），`title` 是公告原话，`batch` 是这一段适用的招生类型（`普通 / 建档立卡` 或 `退役大学生士兵`），`images` 是同源截图与原始宽高。**前端直接铺图，不再用 pdf.js/canvas 重画**。
  - 为什么按类别分：公告正文图片里只有「分数 / 人数 / 累计人数」表头、没有类别字样（OCR 核过 p01），类别只能来自公告的 `<p>` 小标题；官网 2026 分 5 类 32 张（9/8/5/7/3），2025 分 5 类 21 张（6/5/4/4/2）。官网**没有**按「建档立卡 / 普通批」拆表，这两类共用同一张分段表、只在计划里单列；退役士兵单独一节。
  - `url`：`/upload/score-rank/SC-2026.pdf`，只给阅读器里的「导出 PDF」按钮下载；PDF 里每段第一张表上方压一条窄标题带（类别名 + 招生类型，不是整页大标题），`pages` 仍等于截图数。
  - 清单里带 `v`（缓存版本）：分区结构或 PDF 排版一改就 +1，老清单自动作废重建，不会让人继续看上一版 PDF。
  - 公告本身是 PDF 附件时 `sections` 为空、`url` 指向那份 PDF，卡片退化成「打开 PDF」。
- 首次生成要等十几到几十秒（顺序下载截图，间隔 120ms，不并发轰对方站点），之后命中清单直接返回；要重做只能在服务器上删掉 `upload/score-rank/XX-YYYY.*` 再请求。
- 缓存回收：删会话时（`DELETE /api/history/sessions/{id}`）先记下这条会话引用过哪些 `XX-YYYY` 缓存键，删完再查全库还有没有会话引用，没人用才真删 `XX-YYYY.pdf` / `.json` / 截图目录——不然聊天记录删了、盘上还留着一堆没人看的图，只会越堆越多；别的账号的卡片不会跟着坏。
- 抓取口径：只保留宽度 ≥600px 的正文图（站点图标/装饰图丢掉），统一压到 1200px 以内、转 8 位灰度：给前端的 jpg 用 q0.82，PDF 内嵌用 q0.7（2026 实测 32 张 / 10.7MB 图 + 9.0MB PDF；2025 实测 21 张 + 3.9MB）。
- PDF 页面尺寸：页宽固定 A4（595pt），页高按截图比例走，图铺满页宽——分段表本来就是「窄而长」，硬塞 A4 高度会把数字缩糊。
- 前端展示：卡片在聊天回答下面，左上角公告标题（不再重复「2026 年」标签），**预览保持原样**——直接铺公告第一张原图（灰底纸面、原图像素宽、底部渐隐）；点「查看全部」进 `NoticeReader` 后才**按官网那套类别分段**：每段先一条类别标题（`理工农医类 / 非理工农医类（不含英语类、艺体类）/ 英语类 / 艺体类 / 退役大学生士兵职业适应性综合考查`，右侧标「招生类型」），接着是这一类下面那几张表，整体竖着连续滚动、不分页，`loading="lazy"`；基准宽取「原图宽」和「框宽」的小者（原图约 770px，铺满 1400 只会糊），放大 1–2.5 倍后横向拖动平移，`overflow-x` 关闭不留横向滚动条；滚动条与 `.messages` 同一套 `::-webkit-scrollbar`（8px、`#d5dae4` 圆角 thumb，别写 `scrollbar-width`，Chrome 见到它会退回系统滚动条）；窗口宽 `min(1480px, 96vw)`；只有右上角叉能关。
- 卡片状态会跟着历史对话一起存进 `app_chat_session.messages`（`HistoryDtos.MessageDto` 有 `rank` 字段），刷新后图片还在；改动之前存下的老回答没有 `rank`，前端读到「说了一分一档但没有卡片」会按上一条用户问句自动补挂一次。
- 防另存：预览与阅读器里的图都 `pointer-events: none` + `draggable=false` + 屏蔽 `contextmenu`，阅读器每张图再盖一层透明 `shield`，右键/长按/拖拽都落不到图上。
- 文案：日期统一说成 `2026年4月27日`（后端把 yaml 里的日期规范成 `2026-04-27`，前端再本地化），底部只写「来源：四川省教育考试院」，不写「整理自…与原文一致」。


## 6. 本地兜底

`/chat/stream`、`/analysis` 请求失败时仍会退回 `buildReply` / `analyzeForm`，保证后端未启动时页面能演示；登录不可降级，必须连后端。

## 7. 聊天流式与联网

### `POST /api/chat/stream`

SSE，逐字返回。请求体（后端不再提供同步版 `/chat`）：`{ sessionId, message, province?, city?, lat?, lng? }`。

- 帧格式 `data: {"d":"片段"}`，结束帧 `data: {"done":true}`。
- 服务端开场先发一段 4KB 注释帧（`: stream-open:ppp...`），用于冲开浏览器/代理缓冲，客户端按 `data:` 解析时会自动忽略。
- **前端不要带 `Accept: text/event-stream`**：内置浏览器会把该请求整个挂住（实测 12s 读到 0 字节），去掉后首帧 0ms、逐帧到达。
- 空闲 180 秒后服务端关闭连接。

### `POST /api/chat/title`

会话标题生成。请求 `{ message, province? }`，返回 `{ title }`。

- 后端 `TitleService` 让模型把第一句话概括成 6–10 字名词短语（不照抄原句），15 秒超时；模型失败或超时退回规则标题（去掉疑问词尾、截 12 字）。
- 实测：`西南科技大学在哪里 → 西南科技大学位置`（3.4s）、`我是软件技术专业的可以报考这个学校吗 → 软件技术专业可报院校`（2.5s）、`专升本什么时候报名和考试 → 报名与考试时间`（2.0s）。
- 前端只在会话标题还是「新的院校分析」时请求一次，成功后同时替换顶栏 h1 与侧栏条目标题；失败保持原名。

### `GET /api/location?lat=&lng=`

离线最近市州换算（四川 21 个市州坐标，Haversine）。返回 `{ province, city, distanceKm }`，超过 400km 视为不在四川。

联网取料的调试口（`/research`）已撤掉，只在问答链路内部用，不再对外暴露。

### 联网取料与耗时

- 主源直抓四川省教育考试院专升本栏目 `https://www.sceea.cn/Html/ExamEnrollment.html`（`data-exam="zhuanshengben"` 面板），按问题关键词给公告打分取 2 条抓正文。
- 正文并行抓、按 URL 缓存 30 分钟，请求线程最多等 1.5 秒，抓不回来先用标题兜底、后台补齐；栏目列表缓存 30 分钟，过期先用旧值再后台刷新。
- 启动后台预热四个热点问题（报名时间 / 报名条件 / 考试科目 / 毕业证），并每 15 分钟刷新一次。
- 上下文按「问题 + 省份 + 城市」缓存 20 分钟；无关闲聊不触发联网（`needsFresh` 关键词判定）。
- 首字耗时主要由模型侧决定：实测智谱接口顺畅时 0.6–1.0 秒出完整答复，接口拥塞时会到 10 秒以上，前端在等待气泡上显示已等秒数。
