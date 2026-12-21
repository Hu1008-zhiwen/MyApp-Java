# MyApp-Java

写的一些程序

# LinkChat 链聊

> 基于 **Spring Boot 3 + WebSocket + MySQL 8** 的实时聊天社交软件。后端 REST + WebSocket，前端原生 HTML/CSS/JS，**无需前端构建工具**，在 IntelliJ IDEA 中打开即可运行，支持本机和局域网多人联机聊天。

![登录页](docs/screenshots/01-login.png)

## 功能一览

| 模块 | 功能 |
| --- | --- |
| 用户认证 | 注册（用户名 / 昵称 / 密码校验）、登录、退出、自动登录、PBKDF2 加盐密码存储 |
| 好友 | 搜索用户、发送好友申请、接受 / 拒绝申请、删除好友、实时申请通知 |
| 私聊 | WebSocket 实时私聊、历史消息持久化（最近 200 条）、未读红点、消息发送回执 |
| 群聊 | 创建群聊（拉好友入群）、群成员列表、邀请好友、退出群聊（群主自动转让）、群消息实时广播 |
| 在线状态 | 在线用户列表、好友在线 / 离线标记、上下线实时广播、群内在线人数 |
| 界面体验 | 登录注册页 + 三栏式聊天界面、会话列表、群信息弹窗、Toast 通知、新消息动画、窄屏适配、断线自动重连 |

| 私聊 | 群聊 | 群信息 |
| --- | --- | --- |
| ![私聊](docs/screenshots/02-private-chat.png) | ![群聊](docs/screenshots/03-group-chat.png) | ![群信息](docs/screenshots/04-group-info.png) |

## 技术栈

- **后端**：Java 17+、Spring Boot 3.5.16、Spring Web、Spring WebSocket、Spring JDBC
- **数据库**：MySQL 8.x（`linkchat` 库，`schema.sql` 自动建表；驱动 `mysql-connector-j`）
- **前端**：原生 HTML + CSS + JavaScript（单页应用，无任何第三方依赖）
- **测试**：PowerShell 端到端冒烟测试脚本（REST + WebSocket 共 22 项断言）

## 用 IntelliJ IDEA 运行（傻瓜式步骤）

### 第 0 步：准备 MySQL（只需做一次）

1. 确认 MySQL 服务正在运行：按 `Win + R` 输入 `services.msc`，找到 **MySQL80**（或你安装的 MySQL 服务），状态应为“正在运行”。
2. 配置账号密码（密码不提交 Git）：打开 `src/main/resources/` 目录，把 `application-local.yml.example` 复制为 `application-local.yml`，填入你的 MySQL 账号密码：

   ```yaml
   spring:
     datasource:
       username: root
       password: "你的MySQL密码"
   ```

   - `application-local.yml` 已被 `.gitignore` 忽略，**不会进入 Git 仓库**；`.example` 模板不含真实密码，可以放心提交。
   - 也可以不建这个文件：在 IDEA 的运行配置 → **Environment variables** 里添加 `MYSQL_PASSWORD=你的密码`（账号不是 root 时再加 `MYSQL_USERNAME=你的账号`）。
3. 数据库和表不用手动创建：首次启动时 JDBC URL 的 `createDatabaseIfNotExist=true` 会自动创建 `linkchat` 库，并自动执行 `schema.sql` 建好 5 张表。
   - 如果你的 MySQL 账号没有建库权限：先用 root 执行一次 `scripts/init-mysql.sql`（`mysql -u root -p < scripts/init-mysql.sql`）。

### 第 1 步起：在 IDEA 中启动

1. 打开 IntelliJ IDEA → **File → Open** → 选择本项目的 `linkchat` 文件夹（里面包含 `pom.xml`）→ 点击 **Trust Project**。
2. 如果右下角提示加载 Maven，点击 **Load Maven Project**（若没有自动识别：右键 `pom.xml` → **Add as Maven Project**）。首次等待依赖下载完成。
3. 确认 JDK：**File → Project Structure → Project → SDK** 选择 JDK 17 或更高（本机为 JDK 25，可直接使用），Language level 选 17。
4. 打开 `src/main/java/com/linkchat/LinkChatApplication.java`，点击 `main` 方法左侧的绿色 ▶，选择 **Run 'LinkChatApplication'**。
5. 控制台出现如下输出即启动成功：

   ```text
   ==============================================================
     LinkChat 链聊 启动成功！
     本机访问地址  : http://localhost:8080
     局域网访问地址: http://10.40.183.133:8080
   ==============================================================
   ```

6. 浏览器打开 `http://localhost:8080`，注册账号即可开始聊天。

### 如何模拟多人聊天

> 同一个浏览器的多个标签页共享 `localStorage`（只能登录一个账号）。请用 **普通窗口 + 无痕窗口**（Chrome / Edge 按 `Ctrl+Shift+N`），或者两个不同的浏览器，或者**同一 Wi-Fi 下的同学电脑 / 手机**打开控制台打印的局域网地址。

推荐演示流程（2 分钟）：

1. 普通窗口注册 **小明**（`xiaoming` / `123456`），无痕窗口注册 **小红**（`xiaohong` / `123456`）。
2. 小红在左侧搜索框输入 `xiaoming` 回车 → 点击 **＋ 添加**。
3. 小明左下角「联系人」出现红点 → 联系人 → 新的朋友 → **接受**，双方立刻成为好友。
4. 小红：联系人 → 点击小明 → 发送消息，小明端实时弹出会话和未读红点，点开即可回复。
5. 小明：群聊 → **＋ 新建群聊** → 填群名、勾选小红 → 创建并发送群消息，小红端群聊列表实时出现新群并可回复。
6. 左侧「在线」面板可以查看所有在线用户；关闭某个窗口后，另一端的在线状态会实时变化。

### 命令行方式（可选）

```powershell
cd linkchat
mvn -DskipTests package
java -jar target/linkchat-1.0.0.jar
```

## 接口设计

### REST 接口（除注册 / 登录外均需请求头 `Authorization: Bearer <token>`）

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| POST | `/api/auth/register` | 注册并自动登录，返回 `{token, user}` |
| POST | `/api/auth/login` | 登录，返回 `{token, user}` |
| POST | `/api/auth/logout` | 退出登录（使 token 失效） |
| GET | `/api/auth/me` | 当前登录用户 |
| GET | `/api/users/search?keyword=` | 搜索用户（返回与我的关系：`none/friend/pending_out/pending_in`） |
| GET | `/api/users/online` | 当前在线用户列表 |
| GET | `/api/friends` | 我的好友列表（含在线状态） |
| GET | `/api/friends/requests` | 我收到的待处理好友申请 |
| POST | `/api/friends/requests` | 发送好友申请（若对方已申请过我则直接成为好友） |
| POST | `/api/friends/requests/{id}/accept` | 接受申请 |
| POST | `/api/friends/requests/{id}/reject` | 拒绝申请 |
| DELETE | `/api/friends/{userId}` | 删除好友 |
| GET | `/api/groups` | 我加入的群聊列表（含成员） |
| POST | `/api/groups` | 创建群聊 `{name, memberIds}` |
| GET | `/api/groups/{id}` | 群聊详情（仅群成员） |
| POST | `/api/groups/{id}/members` | 邀请好友入群 `{userIds}` |
| POST | `/api/groups/{id}/leave` | 退出群聊 |
| GET | `/api/messages?type=PRIVATE\|GROUP&targetId=` | 历史消息（最近 200 条，按时间正序） |

错误统一返回 `{ "error": "错误描述" }` 与对应 HTTP 状态码（400 / 401 / 403 / 404 / 409）。

### WebSocket 协议

连接地址：`ws://<host>:8080/ws?token=<登录令牌>`（握手拦截器校验 token，无效直接返回 401）。

客户端 → 服务端：

```json
{ "action": "private", "to": 2, "content": "你好", "tempId": "t_1" }
{ "action": "group", "groupId": 3, "content": "大家好", "tempId": "t_2" }
{ "action": "ping" }
```

服务端 → 客户端：

| type | 说明 |
| --- | --- |
| `message` | 新消息推送（私聊推给接收方，群聊推给所有在线成员） |
| `ack` | 发送成功回执，携带正式 `message`（含数据库 ID 与时间），前端用 `tempId` 替换“发送中”气泡 |
| `presence` | 在线用户 ID 列表变化广播 |
| `friend_request` / `friend_accepted` / `friends_changed` | 好友动态通知，前端收到后刷新列表 |
| `groups_changed` | 群聊动态通知（被拉群、有人入群 / 退群） |
| `error` | 错误提示（携带 `tempId` 时前端把对应气泡标记为“发送失败”） |
| `pong` | 心跳响应 |

## 数据库设计（MySQL 8.0，`src/main/resources/schema.sql` 自动建表）

| 表 | 关键字段 | 说明 |
| --- | --- | --- |
| `users` | id(AUTO_INCREMENT), username(唯一), nickname, password_hash, salt | 用户表，密码为 PBKDF2-HMAC-SHA256 哈希 |
| `friendships` | id, requester_id, addressee_id, status | 好友关系，两人之间最多一行；`PENDING` 申请中、`ACCEPTED` 好友 |
| `chat_groups` | id, name, owner_id | 群聊表 |
| `group_members` | (group_id, user_id) 联合主键, joined_at | 群成员表 |
| `messages` | id, msg_type, sender_id, target_id, content, created_at | 消息表：`PRIVATE` 时 target_id 为接收者，`GROUP` 时 target_id 为群 ID |

全部使用 `InnoDB` + `utf8mb4`，支持事务与外键级联前的字符集要求；常用查询列已建索引（`idx_friend_addressee`、`idx_group_members_user`、`idx_messages_private`、`idx_messages_group`）。

## 项目结构

```text
linkchat/
├── pom.xml
├── README.md
├── docs/screenshots/                    # 界面截图
├── scripts/
│   ├── smoke-test.ps1                   # 端到端冒烟测试脚本
│   └── init-mysql.sql                   # 手动建库建表脚本（可选）
└── src/main/
    ├── java/com/linkchat/
    │   ├── LinkChatApplication.java     # 启动类（IntelliJ 中运行它）
    │   ├── common/                      # ApiException、全局异常处理
    │   ├── config/                      # WebSocket 注册、启动地址打印
    │   ├── controller/                  # Auth / User / Friend / Group / Message 接口
    │   ├── dto/                         # 请求体与响应对象（record）
    │   ├── service/                     # 认证、用户、好友、群聊、消息、在线状态
    │   └── ws/                          # 握手鉴权拦截器、WebSocket 消息处理器
    └── resources/
        ├── application.yml              # 端口、MySQL 数据源、SQL 初始化配置
        ├── schema.sql                   # MySQL 建表脚本（幂等，每次启动自动执行）
        └── static/                      # 前端单页应用
            ├── index.html
            ├── css/style.css
            └── js/app.js
```

## 关键实现说明（答辩可用）

1. **密码安全**：注册时生成 16 字节随机盐，使用 `PBKDF2WithHmacSHA256` 迭代 120000 次得到 256 位哈希，数据库中不存明文密码；登录成功后签发随机 token（内存 `ConcurrentHashMap` 管理），REST 用请求头、WebSocket 用 URL 参数携带。
2. **实时通信**：WebSocket 会话由 `PresenceService` 统一管理（`userId → 多个 session`，同一账号可多标签页同时在线），发送前用 `ConcurrentWebSocketSessionDecorator` 包装保证线程安全；客户端每 25 秒发送 `ping` 心跳，断线后 3 秒自动重连并重新同步数据。
3. **消息可靠性**：前端发送时先插入本地“发送中”气泡（`tempId`），服务端落库成功后回 `ack` 替换为正式消息；失败则标记“发送失败”并提示原因，不会出现“消息丢了还以为发出去了”的情况。
4. **权限校验**：私聊要求双方必须是好友；群消息发送、群历史查询、邀请成员都校验群成员身份；只能邀请自己的好友入群。
5. **防 XSS**：前端所有动态文本均通过转义函数输出或 `textContent` 写入，不解析用户输入的 HTML。
6. **群主退出**：群主退出时自动把群主转让给最早加入的成员；最后一名成员退出则解散群聊并清理群消息。

## 自动化测试

确保服务已启动（`http://localhost:8080`），在项目根目录执行：

```powershell
pwsh scripts/smoke-test.ps1
```

脚本会真实走完：注册 → 登录 → 搜索 → 好友申请 / 接受 → 建群 → WebSocket 私聊 / 群聊 → 陌生人私聊被拒 → 非群成员查群历史被拒 → 历史消息持久化 → 在线列表 → 离线广播，共 22 项断言。最近一次运行结果：**通过 22，失败 0**。

## 常见问题

- **启动报 `Access denied for user 'root'@'localhost'`**：`application.yml` 里的 MySQL 密码不对（或环境变量 `MYSQL_PASSWORD` 没设置）。改好密码重启即可；忘记 root 密码可用 MySQL Installer 的 Reconfigure 功能重设。
- **启动报 `Communications link failure` / `Connection refused`**：MySQL 服务没启动。按 `Win + R` 输入 `services.msc`，启动 **MySQL80** 服务（或管理员命令行执行 `net start MySQL80`）。
- **启动报 `Unknown database 'linkchat'`**：账号没有建库权限。用 root 执行一次 `scripts/init-mysql.sql` 手动建库建表。
- **8080 端口被占用**：修改 `src/main/resources/application.yml` 中的 `server.port`，或在 IDEA 运行配置的 Environment variables 中添加 `SERVER_PORT=8081`。
- **同学/手机连不上局域网地址**：确认在同一 Wi-Fi；首次启动 Windows 防火墙弹窗要勾选“专用网络”并允许访问；使用控制台打印的那个 `192.168.x.x` / `10.x.x.x` 地址。
- **想清空所有数据重新开始**：停止程序 → 在 MySQL 中执行 `DROP DATABASE linkchat;` → 重新启动（应用会自动重建库和表）。也可以只删数据：`USE linkchat; TRUNCATE TABLE messages; TRUNCATE TABLE group_members; TRUNCATE TABLE chat_groups; TRUNCATE TABLE friendships; TRUNCATE TABLE users;`。
- **重启服务后需要重新登录**：登录令牌保存在内存中，服务端重启后旧 token 失效属正常现象，重新登录即可。
- **刷新后会话列表是空的**：会话列表仅在当前页面会话内维护，刷新后从「联系人」或「群聊」点进去即可，历史消息保存在 MySQL 中不会丢失。

## Git 提交规范（本次已按此拆分提交）

| 提交信息 | 内容 |
| --- | --- |
| `chore: 初始化 Maven 工程与配置文件` | `pom.xml`、`.gitignore`、`application.yml`、`schema.sql` |
| `feat(backend): 用户认证、好友、群聊与消息 REST 接口` | 启动类、common、dto、service（业务）、controller、启动信息打印 |
| `feat(websocket): 基于 WebSocket 的实时消息与在线状态` | `PresenceService`、`ws/*`、`WebSocketConfig` |
| `feat(frontend): 聊天社交前端页面` | `static/index.html`、`css/style.css`、`js/app.js` |
| `test: 添加端到端冒烟测试脚本` | `scripts/smoke-test.ps1` |
| `docs: 补充 README 与界面截图` | `README.md`、`docs/screenshots/*` |
| `refactor(db): 数据层从 H2 迁移到 MySQL 8` | 替换驱动、MySQL 版 `schema.sql`、`init-mysql.sql`、README |
| `chore(config): 本地私密配置分离，数据库密码不提交 Git` | `application-local.yml`（忽略）、`.example` 模板、`spring.config.import` |
|||
