# Norhaven · 北港不夏

自己的 **邮箱、服务器和通知中心**，包含服务器端、网页版和安卓 App。

- **邮箱**：批量管理 `claw.163.com` 子邮箱、Mailpit 临时邮箱和 Duck 地址，实时收发，一键复制验证码。
- **服务器**：接入 Komari，在 App 里查看节点状态和历史曲线，掉线时提醒；登录后还能管理节点、流量和延迟监测。
- **反向代理**：登录 Nginx Proxy Manager，在 App 里管理站点、证书和访问控制，证书快到期或站点出错时提醒。
- **订阅管理**：接入 Sub-Store，在 App 里管理订阅、组合订阅和文件，预览节点、复制链接，流量快用完或快到期时提醒。
- **续费提醒**：登录 Renewlet，在 App 里管理各种订阅和续费日期，查看日历和花费统计，快到期时提醒。
- **Mailpit**：直接连接自建的 Mailpit，在 App 里按地址查看邮件、复制验证码，新邮件即时提醒。
- **通知**：接收脚本和其他软件的通知，兼容 Telegram Bot 接口，可以按来源设置提醒方式。

项目原名 ClawEmail。旧镜像 `ghcr.io/dear7575/clawemail` 已停止发布，还在使用的服务器要把镜像换成 `ghcr.io/dear7575/norhaven:latest`。App 从 2.7.1 起包名由 `app.clawemail` 改为 `com.norhaven.app`，手机会当作另一个 App：装好新版后重新登录，再卸载旧版，否则同一封邮件会提醒两次。各项服务和脚本保存在服务器上，不用重新添加；总览排列、图标等手机上的设置要重新选。

Claw 邮箱通过 Web UI 验证码登录 Claw，自动派生 Dashboard Cookie 与 API Key，为每个子邮箱维持长连接监听，新邮件实时入库并经 SSE 推送给前端，可在线发件、回复、删除（远端 + 本地双删）、下载附件。

仓库结构：

```text
backend/
  app/                   FastAPI 后端（SQLite + Claw/Duck/Telegram 集成）
    api/                 HTTP 路由
    core/                配置、日志、数据库会话
    db/                  SQLite 数据访问层
    services/            业务服务与外部接口封装
    main.py              FastAPI 应用入口
  requirements*.txt      后端依赖范围（生产 / 开发测试）
  requirements*.lock     锁定版本与哈希，供 Docker 和 CI 安装
frontend/
  app/                   Next.js App Router 前端
    App.tsx              主界面：布局、导航、连接与邮件状态
    api.ts               前端调用层
    components/          各页面、抽屉和弹窗组件
    hooks/               Duck、系统设置、登录绑定和偏好等业务状态
    styles/              按页面拆分的样式，由 globals.css 按顺序引入
  next.config.mjs        /api/* 转发到 FastAPI
scripts/
  dev.mjs                本地同时启动后端和前端
  docker-entrypoint.sh   Docker 单镜像启动脚本
```

## 1. 功能矩阵

| 模块 | 能力 | 实现位置 |
|---|---|---|
| Claw 绑定 | 邮箱 + 验证码两步登录；自动取 `auth/me` / `workspaces` / `mailboxes` / `api-keys`；写入 SQLite | `backend/app/api/claw_auth.py`、`backend/app/services/claw_auth.py` |
| Claw 邮箱 | 创建（前缀 `^[a-z0-9]{1,32}$`）、列表、`?sync=true` 与远端做差量同步、删除（拒绝删主邮箱） | `backend/app/api/mailboxes.py`、`backend/app/services/claw_dashboard.py` |
| 通讯规则 | 同步并保存 `commLevel` / `extReceiveType` / `extSendType`；邮箱页可配置个人 / 内部 / 外部通信范围 | `backend/app/api/mailboxes.py`、`frontend/app/components/CommunicationRulesDrawer.tsx` |
| 实时收件 | 每个 `active` 邮箱一条监听状态；邮件入库为 `mails` + `attachments`；SSE `event: mail` 推送 | `backend/app/services/listeners.py`、`backend/app/services/sse.py` |
| 收件同步 | `GET /api/mails?sync=true`：读取完整远端 INBOX 快照后对账；快照不完整时保留本地缓存 | `backend/app/services/mails.py`、`backend/app/services/claw_mail.py` |
| 邮件详情 | 返回邮件内容、解析后的原始 JSON 与附件元数据；打开详情只将该邮件标记为已读 | `backend/app/api/mails.py` |
| 删信 | 远端删除成功后再删除本地记录；失败项保留本地并返回错误 | `backend/app/services/mails.py`、`backend/app/api/mails.py` |
| 发件 | 仅允许 `from` 是本地已管理邮箱 | `backend/app/api/send.py` |
| 回信 | 基于本地 `mailId` 反查 `provider_mail_id` 调远端接口 | `backend/app/api/send.py` |
| 附件下载 | 不缓存原始字节，按需流式拉取 | `backend/app/api/mails.py` |
| 监听器诊断 | `/api/listeners` 输出 `email/connected/retry`；前端有侧栏摘要 + 抽屉详情 | `backend/app/api/events.py`、`frontend/app/components/ListenersDrawer.tsx` |
| Mailpit 邮箱 | 展示由 Mailpit 来信自动创建的临时邮箱；只能收信，移除时只删除本地记录，再次收信会自动恢复 | `backend/app/services/inbucket.py`、`frontend/app/components/InbucketView.tsx` |
| Duck 邮箱 | 保存 DuckDuckGo Email Protection Bearer Token；调用非官方邮箱生成接口；记录已生成 `@duck.com` 邮箱、备注和预期转发目标 | `backend/app/api/duck.py`、`backend/app/services/duck.py`、`frontend/app/App.tsx` |
| 消息通知 | 支持 Telegram HTML/纯文本邮件通知（邮箱接入前的历史邮件不通知，失败后约 24 小时内重试）、收件箱跳转按钮，以及 `/latest`、`/unread`、`/help` 命令 | `backend/app/api/telegram.py`、`backend/app/services/telegram.py`、`backend/app/services/telegram_bot.py` |
| 桌面应用与系统通知 | 可从浏览器安装到手机或电脑桌面；收到新邮件时弹出系统通知，标题直接显示验证码，点击打开对应邮件 | `frontend/app/manifest.ts`、`frontend/public/sw.js`、`backend/app/services/web_push.py` |
| 管理中心（安卓 App） | 接入 Komari 查看服务器状态和历史曲线，登录后管理节点、流量、延迟监测和站点设置；登录 Nginx Proxy Manager 管理站点、证书、访问控制和用户；接入 Sub-Store 管理订阅、组合订阅、文件、分享链接和同步任务；登录 Renewlet 管理续费项目、日历、花费统计和提醒；连接 Mailpit 查看、搜索和清空邮件；接收脚本和软件的通知，兼容 Telegram Bot 接口和普通 Webhook，可按来源设置响铃、静音或只进列表；打开脚本自带的机器人菜单并操作按钮 | `backend/app/api/hub.py`、`backend/app/services/npm.py`、`backend/app/services/substore.py`、`backend/app/services/mailpit.py`、`backend/app/api/notices.py`、`backend/app/services/bot_menu.py` |
| 前端体验 | 暗亮主题、拖拽栏宽（侧边栏 / 邮件列表）、登录态 localStorage 记忆 | `frontend/app/i18n.tsx`、`frontend/app/hooks/` |

## 2. Claw 验证码登录链

不收集任何 Claw 密码。`POST /api/auth/claw/verify-code` 内部串联以下接口：

```http
POST https://claw.163.com/mailserv-claw-dashboard/p/v1/auth/email/send-code
POST https://claw.163.com/mailserv-claw-dashboard/p/v1/auth/email/verify-code   → Set-Cookie: CLAW_SESS
GET  https://claw.163.com/mailserv-claw-dashboard/api/v1/auth/me
GET  https://claw.163.com/mailserv-claw-dashboard/api/v1/workspaces
GET  https://claw.163.com/mailserv-claw-dashboard/api/v1/mailboxes?workspaceId=<id>
GET  https://claw.163.com/mailserv-claw-dashboard/api/v1/api-keys
```

落库（SQLite `app_settings` 表）：

```text
claw.apiKey
claw.dashboardCookie
claw.userEmail
claw.workspaceId / claw.workspaceName
claw.parentMailboxId
claw.rootPrefix
claw.domain
```

`workspace` 取 `status=active`，`apiKey` 取 `defaultFlag=1` 优先。
绑定成功后会先 `stopAllMailboxListeners()` + `resetMailClients()` 再用新凭据 `startAllMailboxListeners()`，避免旧连接残留。

## 3. Dashboard 内部接口（仅后端调用）

| 用途 | 方法 / 路径 |
|---|---|
| 列出工作区下的邮箱树 | `GET /api/v1/mailboxes?workspaceId=<id>` |
| 创建子邮箱 | `POST /api/v1/mailboxes`（`{prefix, displayName, mailboxType:"sub", workspaceId, parentMailboxId}`） |
| 配置通讯规则 | `POST /api/v1/mailboxes/comm-settings?id=<mailboxId>`（`{commLevel, extReceiveType?, extSendType?}`） |
| 删除邮箱 | `POST /api/v1/mailboxes/delete?id=<mailboxId>` |

返回壳为 `{code, message, success, result}`，由 `parseDashboardResponse` 统一解包。

## 4. 本项目 HTTP API

### 4.1 鉴权

所有 `/api/*` 必须带：

```http
X-Admin-Password: <ADMIN_PASSWORD>
```

浏览器无法自定义头的场景（SSE、附件 `<a href>`）改用：

```http
?token=<ADMIN_PASSWORD>
```

`X-Admin-Password` 与 `query.token` 命中其一即放行（见 `backend/app/main.py` 中的鉴权中间件）。

### 4.2 端点清单

```http
GET    /health
GET    /health/sync

GET    /api/auth/claw/status
POST   /api/auth/claw/send-code
POST   /api/auth/claw/verify-code
POST   /api/auth/claw/refresh
POST   /api/auth/claw/logout
GET    /api/connections
GET    /api/connections/:id
POST   /api/connections/send-code
POST   /api/connections/verify-code
POST   /api/connections/:id/refresh
POST   /api/connections/:id/logout
DELETE /api/connections/:id

GET    /api/mailboxes                # ?sync=true 时与 Claw 同步
POST   /api/mailboxes                # { suffix }
POST   /api/mailboxes/:id/comm-settings
DELETE /api/mailboxes/:id

GET    /api/mails                    # 支持 mailbox、limit、offset、keyword、unread、codes（附带验证码）、sync
GET    /api/mails/:id                # 标记该邮件已读并返回详情
GET    /api/mails/:id/attachments/:partId
POST   /api/mails/mark-read
DELETE /api/mails                    # 按 mailbox、connectionId、keyword 批量删除
DELETE /api/mails/:id
POST   /api/send
POST   /api/reply

GET    /api/events                   # SSE，空闲时每 50 秒发送心跳
GET    /api/listeners
GET    /api/listener-settings
PUT    /api/listener-settings

GET    /api/system/network-settings
PUT    /api/system/network-settings
GET    /api/duck/network-settings
PUT    /api/duck/network-settings
GET    /api/duck/accounts
POST   /api/duck/accounts
PATCH  /api/duck/accounts/:id
DELETE /api/duck/accounts/:id
GET    /api/duck/addresses?accountId=
POST   /api/duck/accounts/:id/addresses
PATCH  /api/duck/addresses/:id
DELETE /api/duck/addresses/:id
GET    /api/duck/addresses/:id/openai-password
PATCH  /api/duck/addresses/:id/openai-password

GET    /api/telegram/settings
PUT    /api/telegram/settings
POST   /api/telegram/commands/install
DELETE /api/telegram/commands
POST   /api/telegram/send
POST   /api/telegram/webhook

GET    /api/hub/overview             # 已接入的服务和节点状态
POST   /api/hub/services/login       # 用账号或 Token 登录服务，需要验证码时返回编号
POST   /api/hub/services/login/{编号} # 提交两步验证的验证码
*      /api/hub/services/{id}/api/*  # 转给对应服务，只放行写明的接口
GET    /api/hub/services/{id}/actions # 在 App 里做过的修改，保留 90 天
GET    /api/hub/services
POST   /api/hub/services
PUT    /api/hub/services/:id
PATCH  /api/hub/services/:id        # 启用或停用，停用后不读取也不提醒
DELETE /api/hub/services/:id
POST   /api/hub/services/test
GET    /api/hub/services/:id/nodes/:nodeId/history?hours=1|24|168
GET    /api/notices?limit=&offset=&after=&unread=&alert=&sourceId=&keyword=
POST   /api/notices/read
DELETE /api/notices/:id
GET    /api/notice-sources
POST   /api/notice-sources
PATCH  /api/notice-sources/:id
DELETE /api/notice-sources/:id
POST   /api/notice-sources/:id/token
POST   /api/notice-sources/:id/test
POST   /api/notice-sources/:id/menu             # 打开脚本菜单或按下按钮，等脚本返回页面
GET    /api/notice-sources/:id/menu/:messageId  # 页面的最新内容

POST   /api/tg/bot<Token>/<方法>        # 兼容 Telegram，用来源自己的 Token
POST   /api/notify/<Token>              # Webhook，用来源自己的 Token
```

请求样例：

```jsonc
// POST /api/mailboxes
{ "suffix": "4" }

// POST /api/send
{
  "from": "vercel.4@claw.163.com",
  "to": ["target@example.com"],
  "cc": ["copy@example.com"],
  "subject": "hello",
  "body": "message body",
  "html": false
}

// POST /api/reply
{ "mailId": 123, "body": "reply body", "toAll": false, "html": false }
```

SSE 事件：

```text
event: mail
data: {"mailboxEmail":"vercel.4@claw.163.com","id":42,"providerMailId":"..."}
```

校验：所有入参经 Pydantic 解析；失败返回结构化 JSON 错误。

## 5. 数据持久化

SQLite 文件由 `DATABASE_PATH` 指定（默认 `./data/app.db`），使用 `journal_mode=TRUNCATE`（兼容容器挂载目录）、`busy_timeout=5000` 和 `foreign_keys=ON`。

```text
mailboxes      子邮箱：id / email(unique) / prefix / status / install_command / auth_url / comm_level ...
mails          邮件：mailbox_email + provider_mail_id 联合唯一，含 raw_json 全文、read_at 已读时间和 sort_at（UTC 排序时间）
attachments    附件元数据：mail_id 外键 → mails.id（ON DELETE CASCADE）
app_settings   key/value，存 Claw 凭据、监听设置、系统代理与 Telegram 配置
push_subscriptions   开启了系统通知的设备
duck_accounts  DuckDuckGo Email Protection Token（仅后端使用，API 返回时脱敏）
duck_addresses 已生成的 Private Duck Address、备注、预期转发目标和原始响应
```

### 凭据加密（可选）

默认情况下，API Key、Dashboard Cookie、Duck Token、OpenAI 密码、Telegram Bot Token 和 Mailpit 密码以明文保存在数据库中。设置 `CREDENTIAL_ENCRYPTION_KEY`（至少 16 位随机值）后，新写入的凭据会加密，已有明文在下次启动时自动转换。

- 启用前先备份数据库；转换后，旧版本镜像无法读取这些凭据。
- 密钥不要和数据库备份放在一起。密钥丢失或更换后，后端会拒绝启动，已加密的凭据无法恢复。

附件二进制**不入库**，下载时调 `client.mail.getAttachment` 流式回传给浏览器。

## 5.1 DuckDuckGo Email Protection 集成边界

Duck 邮箱是 DuckDuckGo Email Protection 的转发邮箱，官方没有提供稳定公开的第三方 API 文档；本项目只封装社区常用的邮箱生成请求：

```http
POST https://quack.duckduckgo.com/api/email/addresses
Authorization: Bearer <DDG_TOKEN>
```

成功响应通常为：

```json
{ "address": "example-private-address" }
```

本项目会规范化保存为 `example-private-address@duck.com`。Duck Token 属于敏感凭据，只保存在后端数据库中，前端只显示前后缀掩码。当前版本只支持**生成与本地记录**，不承诺远端停用、变更转发目标或读取 Duck 收件箱；Duck 邮箱没有独立收件箱，邮件会转发到你在 DuckDuckGo 里配置的真实邮箱。

## 6. 监听器与重连

`backend/app/services/listeners.py` 维护邮箱监听状态快照，`backend/app/services/sse.py` 提供 SSE 广播总线。

`/api/listeners` 当前返回字段：`{ connectionId, email, status, connected, retry, error }`。前端 `ListenersDrawer` 会展示运行状态、重试次数和异常摘要。

## 7. 环境变量

```env
NODE_ENV=production
HOST=127.0.0.1
PORT=8000
FRONTEND_HOST=0.0.0.0
FRONTEND_PORT=3000
BACKEND_URL=http://127.0.0.1:8000
LOG_LEVEL=info
ADMIN_PASSWORD=<your-strong-password>
HOST_PORT=3000
DATA_DIR=./data
DATABASE_PATH=./data/app.db
```

`ADMIN_PASSWORD` 必须自行设置；留空或使用旧默认值 `admin@123456` 时后端会拒绝启动。同一来源 5 分钟内输错 10 次密码会被暂时限制。

`.env` 只保留启动配置和本地数据库路径。Telegram Bot Token、Chat ID、通知格式和 Webhook 公网地址都通过 Web 的“系统设置”写入 SQLite。设置邮件命令前，在“系统设置”里填写外部可访问的 HTTPS 根地址，再到“消息通知”页面安装命令。命令只响应配置的 Chat ID；同一 Bot Token 已被其他 Webhook 使用时，安装会停止且不会覆盖。

### 安装到手机并开启系统通知

1. 用 HTTPS 域名在手机 Chrome 中打开 Norhaven 并登录（iPhone 使用 Safari，需 iOS 16.4 以上）。
2. 在“消息通知”页点击“安装到桌面”；没有该按钮时，从浏览器菜单选择“添加到主屏幕”。
3. 从桌面图标打开，在同一页面点击“开启通知”，再发送一条测试通知。

安卓 Chrome 通过谷歌推送服务送达，手机和服务器都需要能连接 `fcm.googleapis.com`；服务器会使用“系统设置”里的代理地址。通知内容端到端加密，推送服务无法读取。退出登录会同时关闭本机通知。

### 安卓 App

`android/` 是原生安卓客户端（Kotlin + Jetpack Compose，支持安卓 10 及以上），用网页版的地址和密码登录。App 名称是 Norhaven。网页版的功能都有：收发和清理邮件，一键复制验证码，管理 Claw 邮箱、Duck 地址和各项服务器设置；另外可以查看 Komari 的服务器状态，接收其他脚本和软件的通知。

- 服务器地址必须是 `https`；密码用系统密钥库加密后保存在手机上。
- 功能按模块分开：邮件、Komari、Nginx Proxy Manager、Sub-Store、Renewlet 和脚本，用哪个就加哪个，同一种可以加多个。从旧版升级后，原来用着的都还在。
  - 在总览底部点“添加模块”，或在“设置 → 模块”里点右上角的加号。
  - 停用：不显示、不读取，也不提醒，登录信息保留。移除：连登录信息一起删掉。两种都不影响服务本身，邮件和网页版也不受影响。停用服务和脚本需要 2.7 以上的服务器。
  - 邮件的停用和移除只对这部手机有效；其他模块保存在服务器上，所有手机一致。
- 总览是一张看板，每个模块一张卡片，显示最近的邮件和验证码、通知、要处理的问题、服务器状态、流量和快到期的续费。底部的“编辑看板”可以换顺序、关掉卡片、选择显示几条。
- 点左上角的名称切换模块。底部栏是当前模块的页面，只有图标，长按显示名称；最后一个齿轮是这个模块自己的设置，右边的加号新建当前页面的内容。
- 点左上角的图标进入 App 的设置：模块、通知、外观、桌面图标、指纹解锁和退出登录。“设置 → 模块”还可以调整顺序，选择打开 App 时先显示哪一个。
- 接入 Komari：在“添加模块”里添加，有两种方式，之后可以随时换。节点离线和恢复时都会发通知。
  - 只查看：填写域名，站点不公开时再填 API Key。密钥只保存在服务器上，由服务器去读取。
  - 登录管理：填写管理员的用户名和密码，开了两步验证时再输入验证码。可以新增、修改、排序和删除节点，获取接入命令，设置和校准流量，管理延迟监测，修改站点设置和 Komari 自己的通知，查看登录设备和日志。密码加密保存在服务器上，用来到期后自动重新登录，所以要先设置 `CREDENTIAL_ENCRYPTION_KEY`；开了两步验证时，大约每 30 天要再输一次验证码。终端、远程执行命令、文件管理、插件和主题仍然在网页上操作。
- 接入 Nginx Proxy Manager（需要 2.2 以上的服务器）：先在 `.env` 里设置 `CREDENTIAL_ENCRYPTION_KEY` 并重启，再到“添加模块”，填写后台地址、邮箱和密码；开了两步验证时接着输验证码，也可以直接粘贴 Token。
  - 可以新增、修改、启用停用和删除代理站点、重定向、端口转发和 404 站点，申请、续期和上传证书，管理访问控制、用户和默认站点，查看日志。
  - 密码只用来登录一次，不保存；服务器加密保存 30 天有效的 Token，并每天自动续期。App 不保存任何一项。
  - 所有请求都由服务器转发，只放行 App 用到的接口。请把地址填成服务器能访问的内网地址，不需要把 Nginx Proxy Manager 的后台开放到公网。
  - App 自己正在使用的站点不能停用、删除或改动转发，由服务器判断并拒绝。
  - 证书快到期、站点配置出错、登录失效或连不上时会发通知，同一件事只提醒一次。
- 接入 Sub-Store（需要 2.3 以上的服务器）：同样要先设置 `CREDENTIAL_ENCRYPTION_KEY`。后台地址要带上部署时设置的 `SUB_STORE_FRONTEND_BACKEND_PATH`，例如 `https://sub.example.com/后台路径`，也可以粘贴网页的一键配置链接。
  - 后台路径相当于密码，只加密保存在服务器上，不会传给手机；GitHub Token 同样只显示有没有设置。
  - 后台填的是内网地址时，再填一个客户端能打开的域名，用来生成分享链接。只需要把 `/share/` 开放到公网。
  - 整库备份和恢复、从文件导入要到网页上操作。
- 接入 Renewlet（需要 2.4 以上的服务器）：同样要先设置 `CREDENTIAL_ENCRYPTION_KEY`，再填写地址、邮箱和密码。
  - 可以新增、修改、续费、暂停和删除项目，查看日历和花费统计，修改分类、付款方式、货币、提醒设置和各个提醒渠道，管理只读 Token、日历订阅和公开状态页，把项目导出成 JSON 文件。
  - Renewlet 的登录 30 天后到期，服务器用加密保存的密码自动重新登录。开了两步验证时不能自动登录，到期后会通知你再输一次验证码，这期间仍然可以查看和收到续费提醒。
  - 登录后会在 Renewlet 里创建一个名为 Norhaven 的只读 Token，用来在登录到期或接口变化时继续查看；移除模块时会一起删除。
  - 也可以只填只读 Token，这时只能查看。Renewlet 开启了人机验证（Turnstile）时只能用这种方式。
  - 多种货币按当天汇率换算，由服务器从 Frankfurter、FloatRates 或 Exchange API 读取，请求里不带你的任何内容。
  - 快到期的提醒按 Renewlet 里设置的提前天数发送，不需要在 Renewlet 里另外配置渠道。
  - 通行密钥、单点登录、AI 识别、导入和云备份、账号和用户管理、程序更新要到网页上操作。
- 接入 Mailpit（需要 2.7.1 以上的服务器）：同样要先设置 `CREDENTIAL_ENCRYPTION_KEY`，再填写 Norhaven 服务器能访问的内网地址，例如 `http://mailpit:8025`；设置了访问验证时再填用户名和密码。不需要把 Mailpit 开放到公网。
  - 不用先建邮箱，发到哪个地址，“地址”页里就会出现哪个地址。可以按地址、未读和验证码筛选，搜索，下载附件，删除一封或清空。删除和清空的是 Mailpit 里的原邮件，无法恢复。
  - 新邮件由服务器即时发现并推送，提醒方式在模块设置里改。
  - 网页版同步的是同一个 Mailpit 时，这些邮件在 App 里只由 Mailpit 模块显示和提醒，不会在“邮件”里再出现一次；网页版和 Telegram 通知不变。没有添加这个模块时，仍然显示在“邮件”里。
  - 地址列表和验证码筛选只统计最近 500 封邮件。
- 接收其他通知：在“添加模块”里添加脚本。原来用 Telegram Bot 的脚本，把 `https://api.telegram.org` 换成 `https://<你的域名>/api/tg`，再换掉 Token 即可，Chat ID 不用改。其他软件可以把 JSON 发到 `https://<你的域名>/api/notify/<Token>`，例如 `{"title":"备份完成","message":"1.2 GB"}`，加上 `"alert": true` 按告警处理。
- 使用脚本的菜单：脚本如果带 Telegram 机器人菜单，并用长轮询（`getUpdates`）收指令，改好上面的接口地址和 Token 后，菜单会作为一个模块出现在 App 左上角的切换列表里，脚本不用另外开端口。打开时 App 发送 `/start`，再把脚本返回的标题、表格和按钮排成原生页面；内容和按钮都由脚本决定，改了脚本不用更新 App。支持 `sendMessage`、`sendRichMessage`、`editMessageText`、`editMessageReplyMarkup` 和 `answerCallbackQuery`，不支持 Webhook 方式的机器人。脚本没有连上时操作不会排队，恢复后也不会补执行。
- 新邮件通知默认走系统推送（谷歌服务），没有常驻通知。手机需要有谷歌服务，手机和服务器都要能连接 `fcm.googleapis.com`；服务器会使用“系统设置”里的代理地址。内容端到端加密。推送不可用时，设置里会显示原因，并改为每 15 分钟检查一次。“设置 → 推送记录”列出最近收到的推送，可与服务器日志里的 `mailId` 对照。
- 没有谷歌服务的手机可在“设置 → 接收方式”改为“常驻连接”：通过与服务器的长连接（`/api/events`）送达，但通知栏会一直有一条常驻通知，并需要允许后台运行和自启动。
- “验证码上岛”使用安卓 16 的实时通知，显示在哪里、是否显示由手机系统决定；可在邮件模块的“设置 → 提醒和验证码”发送示例通知试一下。
- 同一台手机如果还开着网页版的通知，会收到两次提醒，关掉其中一个即可。
- 服务器需要更新到包含 `/api/mails?codes=true` 的版本，否则列表和通知里不显示验证码；Komari 和通知中心需要 2.0 以上的服务器，登录 Komari 需要 2.6 以上，停用模块需要 2.7 以上，Mailpit 模块需要 2.7.1 以上。

构建需要 JDK 17 和 Android SDK：

```bash
cd android
./gradlew testDebugUnitTest assembleRelease
```

合并到 main 后，GitHub 会自动构建并把新版本的安装包放到 [Releases](https://github.com/dear7575/Norhaven/releases)。

自己构建时，安装包在 `android/app/build/outputs/apk/release/`。默认使用本机调试签名；正式签名通过环境变量 `NORHAVEN_KEYSTORE`、`NORHAVEN_KEYSTORE_PASSWORD`、`NORHAVEN_KEY_ALIAS`、`NORHAVEN_KEY_PASSWORD` 提供。换签名后需要先卸载旧版才能安装。

也可以让 GitHub 打包：合并到 `main` 且改动了 `android/` 时自动构建，或在 Actions 的 Android 里手动运行，完成后在运行页面底部下载 `norhaven-android`。需要先在仓库的 Settings → Secrets and variables → Actions 填写：

| 名称 | 内容 |
| --- | --- |
| `ANDROID_KEYSTORE_BASE64` | 签名文件转成的 Base64 文字 |
| `ANDROID_KEYSTORE_PASSWORD` | 签名文件的密码 |
| `ANDROID_KEY_ALIAS` | 签名的别名 |

没有填写时，下载到的是 `norhaven-android-test`，只能用来检查能否构建。构建时会核对签名，与已发布的版本不一致就会失败；自己 fork 后使用别的签名时，需要改掉 `android.yml` 里的 `EXPECTED`。

## 8. 本地运行

本地开发默认由前端目录的 `npm run dev` 同时启动 FastAPI 后端和 Next.js 前端。后端默认监听 `127.0.0.1:8000`，前端默认监听 `0.0.0.0:3001`，前端通过 `BACKEND_URL` 将 `/api/*` 转发到后端；`/health` 由前后端各自本地响应，避免健康检查依赖代理链路。

```powershell
cd backend
pip install -r requirements-dev.txt
python app/main.py
```

```powershell
cd frontend
npm install
npm run dev
```

仅调试前端静态界面、不需要 API 时可运行：

```bash
cd frontend
npm run dev:frontend
```

默认访问地址为 `http://localhost:3001`。生产 Docker 镜像内会同时启动两个进程，并只对外暴露前端端口 `3000`。

## 9. Docker 部署

服务器默认不构建源码，只拉取 GitHub Actions 发布到 GHCR 的镜像：

```text
ghcr.io/dear7575/norhaven:latest
```

镜像内同时运行 FastAPI 后端和 Next.js 前端：后端只监听容器内 `127.0.0.1:8000`，前端监听 `0.0.0.0:3000` 并转发 `/api/*` 到后端。宿主端口由 `HOST_PORT` 控制，SQLite 数据挂载到 `/app/data`。

### 服务器部署

```bash
git clone https://github.com/dear7575/Norhaven.git
cd Norhaven
cp .env.example .env
# 修改 .env 中的 ADMIN_PASSWORD
docker compose pull
docker compose up -d
curl http://localhost:3000/health
```

常用配置：

```env
ADMIN_PASSWORD=<your-strong-password>
HOST_PORT=3000
LOG_LEVEL=info
DATA_DIR=./data
HOST=127.0.0.1
PORT=8000
FRONTEND_HOST=0.0.0.0
FRONTEND_PORT=3000
BACKEND_URL=http://127.0.0.1:8000
DATABASE_PATH=./data/app.db
```

如果容器无法直连 DuckDuckGo 或 Telegram，可以在 Web 的“系统设置”里填写系统代理地址。

### 更新镜像

```bash
git pull
docker compose pull
docker compose up -d
```

### 本地构建镜像

只有需要在当前机器构建镜像时才使用覆盖文件：

```bash
docker compose -f docker-compose.yml -f docker-compose.build.yml up -d --build
```

### 手动运行镜像

```bash
docker run -d --name norhaven \
  -p 3000:3000 \
  -e ADMIN_PASSWORD='<your-strong-password>' \
  -e DATABASE_PATH=/app/data/app.db \
  -v $PWD/data:/app/data \
  ghcr.io/dear7575/norhaven:latest
```

`./data` 挂到 `/app/data` 持久化 SQLite。GitHub Actions 会在推送 `main` 后自动构建并推送 `latest` 镜像。

## 致谢与来源

本项目最初 fork 自 [WangXingFan/ClawEmail](https://github.com/WangXingFan/ClawEmail)，后续已独立维护，并在此基础上进行了功能扩展、架构调整和前后端迁移。

感谢原作者提供的项目基础，也感谢 [Linux.do](https://linux.do) 社区。
