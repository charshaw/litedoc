# LiteDoc 轻量文档管理系统设计文档

> 版本：v1.3  
> 日期：2026-12-14  
> 参考项目：[RainyGao-GitHub/DocSys](https://github.com/RainyGao-GitHub/DocSys)  
> 文档状态：设计基线（已确认项目隔离与 PM 管理角色）

## 1. 项目背景与目标

### 1.1 背景

DocSys（MxsDoc）提供多仓库、Git/SVN 历史版本、Office 编辑、全文检索、分享、回收站等完整能力。LiteDoc 借鉴其“项目仓库 + 文档管理 + 历史版本 + 预览 + 检索 + 分享 + 回收站”的核心产品思路，重新实现一个适合中小团队、可以独立部署的简化版系统。

LiteDoc 只参考 DocSys 公开的功能概念，不复制其 GPL 源码。

### 1.2 核心目标

1. B/S 架构：浏览器完成日常文档管理，Vue 前端打入 Spring Boot 可执行 JAR。
2. 每个项目对应一个标准 Git 仓库，文档的新增、更新、移动、重命名、删除和恢复都形成 Git 提交。
3. Spring Boot 内嵌 Git Smart HTTP 服务，其他用户可以使用原生 Git 客户端直接 `git clone`、`git fetch`。
4. 系统内提供“仓库浏览”页面，可查看仓库目录树、README、提交历史和文件差异。
5. 每个项目在服务器上额外保留一份与当前 HEAD 一致的原始文件副本，只保存最新内容，不保存普通文件历史副本。
6. 仓库采用标准 Git 对象和引用格式，未来可整体迁移到 Gitea、GitLab、Gitee 或其他 Git 服务。
7. 默认使用 SQLite 和预构建前端，服务器只要 JDK、Maven 即可一键构建和启动。
8. 表结构借鉴现有系统的字段风格：`varchar(64)` 主键、创建/更新审计字段、逻辑删除字段和扩展字段，便于后续迁移 MySQL 或接入现有平台。

### 1.3 非目标范围

以下能力不纳入 v1.0：

- Office/WPS 多人实时协同编辑、OnlyOffice/LibreOffice 转换服务。
- AI 智能体、知识库问答和大模型接入。
- Git Pull Request、Issue、Release、CI/CD 等完整代码托管平台能力。
- 通过 `git push` 直接写入仓库；v1.0 开放只读 `clone/fetch`，仓库写入统一经过 LiteDoc 页面。
- Git LFS、Git 子模块管理。
- 多节点集群部署和分布式锁。
- 自动异地备份；v1.0 提供备份脚本和镜像仓库迁移命令。

## 2. 总体设计

### 2.1 技术选型

| 层级 | 选型 | 说明 |
| --- | --- | --- |
| 后端框架 | Spring Boot 2.7.18 | 兼容 Java 8，独立运行 |
| Web 安全 | Spring Security + JWT + PAT | 页面使用 HttpOnly Cookie；系统管理员使用个人访问令牌进行 Git Basic Auth |
| 数据库 | SQLite 3 | WAL 模式，单文件存储；字段命名与现有 MySQL 系统风格对齐 |
| Git 引擎 | Eclipse JGit 5.13 | 服务端提交、读取、历史查询和仓库打包 |
| Git 协议 | JGit HTTP Server | 内嵌 Smart HTTP，支持 `clone/fetch/ls-remote` |
| 文档解析 | Apache POI + PDFBox | Office 结构预览、PDF 和文档正文提取 |
| 前端 | Vue 3 + Vue Router + Vite | 单页应用，Lucide 图标，原生 Fetch |
| 部署产物 | 可执行 JAR | 前端静态资源和后端类打入同一个 JAR |
| 服务器环境 | JDK 8+、Maven 3.5+ | 默认不需要 Node、Git CLI、MySQL 或独立 Git 服务 |

SQLite 方案减少部署组件，适合单节点团队文档场景。业务表统一使用字符串主键和 MySQL 风格公共字段，后续如有高并发或集群需求，可将 JDBC 数据访问迁移至 MySQL。

### 2.2 系统架构

```mermaid
flowchart LR
    B[浏览器<br/>Vue 3 管理页面] -->|HTTP / JSON / Cookie| A[Spring Boot 单体应用]
    G[Git 客户端<br/>clone / fetch / ls-remote] -->|Git Smart HTTP<br/>/sd/git/{repoKey}.git| A

    subgraph APP[Spring Boot 进程]
        A --> WEB[文档管理 REST API]
        A --> GITHTTP[内嵌 JGit GitServlet]
        A --> REPO[项目仓库浏览 API]
        WEB --> SVC[项目与文档 Service]
        REPO --> GITSVC[GitRepositoryService]
        GITHTTP --> GITSVC
        SVC --> GITSVC
    end

    SVC --> DB[(data/litedoc.db<br/>SQLite WAL)]
    GITSVC --> BARE[data/git-repos/<br/>按项目划分的标准 Git 裸仓库]
```

一个 Spring Boot 进程同时承担：

- 文档管理网站与 REST API。
- 项目仓库浏览器。
- Git Smart HTTP 服务。

不需要额外启动 Gitea、GitLab 或其他 Git 服务。

### 2.3 核心领域模型

| 领域对象 | 说明 | 存储方式 |
| --- | --- | --- |
| 项目 `Project` | 一个文档库，对应一个独立 Git 仓库 | 元数据在 DB，文件内容与历史在 Git |
| 目录 `Folder` | 项目内的逻辑目录；允许创建尚未上传文件的空目录 | DB 保存目录和路径；有文件时自动体现在 Git tree |
| 文档 `File` | 项目内某个路径下的文件及其业务元数据 | DB 保存描述、标签、当前提交、检索正文等；文件内容仅在 Git |
| 版本 `Version` | 某个文件的历史版本索引 | Git 保存真实历史；DB 保存版本号、提交号、备注、校验和 |
| 成员 `ProjectMember` | 项目内 PM / EDITOR / READER 角色 | DB |
| 分享 `Share` | 对外只读访问链接 | DB |
| 访问令牌 `AccessToken` | 仅系统管理员可管理的 Git 个人访问令牌 PAT | DB 只保存哈希和前缀 |

## 3. Git 仓库与服务设计

### 3.1 仓库存储目录

```text
data/
├─ litedoc.db
├─ git-repos/
│  ├─ {repoKey-1}.git/                # 项目 A 的完整标准裸 Git 仓库
│  ├─ {repoKey-2}.git/                # 项目 B 的完整标准裸 Git 仓库
│  └─ ...
├─ files/
│  ├─ {repoKey-1}/                    # 项目 A 当前最新原始文件的目录镜像
│  └─ {repoKey-2}/
└─ backups/
   └─ litedoc-backup-{timestamp}.tar.gz
```

说明：

- `repoKey` 是系统生成的随机 UUID，不使用项目名称拼接文件路径。
- 一个项目只创建一个裸仓库，项目内全部目录、文档、历史版本、分支和标签都位于该仓库。
- `data/files/{repoKey}` 保存最新原始文件镜像，路径与项目当前 HEAD 文件树一致。
- 上传、更新、移动、删除和恢复后同步更新原始文件镜像；同一文件只覆盖保存最新内容，不生成 `v1`、`v2` 历史副本。
- Git 对象库仍是历史版本的权威副本；服务器应用启动时会根据当前 HEAD 重建缺失或过期的原始文件镜像。
- 文档下载、预览时按 commit 和路径从 Git 读取 blob，确保历史版本读取不受最新原始文件覆盖影响。
- 需要人工查看时，可通过 `git clone` 获得完整工作区，或通过管理页面的仓库浏览功能查看。

### 3.2 项目与 Git 的映射

建议裸仓库中的提交树保持干净，只包含用户文档，不写入额外的隐藏框架文件：

```text
项目“产品文档”仓库
├─ README.md
├─ 01-产品规划/
│  ├─ 产品路线图.md
│  └─ 需求说明.docx
├─ 02-接口文档/
│  └─ API-v2.md
└─ 会议纪要/
   └─ 2026-12-14.md
```

项目标识与 Git 的对应关系：

| 字段 | 示例 | 说明 |
| --- | --- | --- |
| `sd_doc_project.id` | `8f0d...` | 数据库内部主键 |
| `sd_doc_project.code` | `PRD` | 页面展示和检索用项目编码 |
| `sd_doc_project.repo_key` | `a62c...` | Git 目录名和克隆 URL 的稳定标识，创建后不变 |
| 克隆地址 | `http://host:8080/git/a62c....git` | 固定使用 `repoKey`，项目改名不影响已克隆仓库 |

### 3.3 文档操作与 Git 提交映射

所有会改变文档内容的操作都经过 `GitRepositoryService`，在对应项目仓库形成一个提交：

| 页面操作 | Git 行为 | 提交信息示例 |
| --- | --- | --- |
| 新建项目 | 初始化裸仓库，创建空的首个提交或初始 README | `chore: 初始化项目仓库` |
| 上传文档 | 将文件写入指定路径并提交，可一次提交多个文件 | `docs: 上传《产品路线图.md》` |
| 上传新版本 | 同一路径覆盖 blob，产生新 commit，旧 blob 保留 | `docs: 更新《产品路线图.md》到 v2` |
| 重命名/移动文件 | 在新路径写入相同或新 blob，旧路径移除 | `refactor: 移动 产品路线图.md 到 01-产品规划/` |
| 新建/移动目录 | 目录中文件路径整体变更；纯空目录只记录在 DB | `refactor: 调整目录 02-接口文档` |
| 删除到回收站 | 从当前 HEAD 移除路径并提交；历史仍可恢复 | `chore: 删除《旧版说明.md》到回收站` |
| 恢复文件 | 从历史提交读取目标 blob，在当前 HEAD 重新写入路径并提交 | `restore: 恢复《旧版说明.md》` |
| 恢复历史版本 | 将指定历史 blob 写回同一路径，产生新提交 | `restore: 恢复《产品路线图.md》到 v2` |
| 彻底删除元数据 | 清理 DB 记录与分享；当前 HEAD 已不包含该路径 | `chore: 清理文档记录` |

版本号是面向业务页面的展示概念：

- 文件首次上传记为 `v1`，每次更新或恢复递增一个版本号。
- 对文件的真实历史可通过 Git 命令查看：

```bash
git log --follow -- 01-产品规划/产品路线图.md
git show <commit>:01-产品规划/产品路线图.md
```

### 3.4 空目录处理

Git 本身不跟踪空目录。LiteDoc 采用以下折中：

- 页面允许创建空目录，目录信息保存在数据库。
- 目录内上传第一个文件时，提交会自然在 Git tree 中生成该目录。
- 空目录在 LiteDoc 页面可见，但在其他人的 `git clone` 工作区中不会凭空出现，这是标准 Git 行为。
- 不通过 `.gitkeep` 污染用户仓库，使迁移到其他 Git 服务时保持仓库结构干净。

### 3.5 内嵌 Git Smart HTTP 服务

Spring Boot 中注册 JGit `GitServlet`，挂载到：

```text
/sd/git/{repoKey}.git
```

支持的原生 Git 操作：

```bash
# 系统管理员使用 LiteDoc 登录名 + 个人访问令牌
git clone http://<loginName>:<accessToken>@server:8080/git/<repoKey>.git
git fetch origin
git ls-remote http://<loginName>:<accessToken>@server:8080/git/<repoKey>.git
```

协议范围：

| 操作 | v1.0 | 说明 |
| --- | --- | --- |
| `git clone` | 支持 | 下载完整提交历史和当前分支 |
| `git fetch` / `git pull` | 支持 | 仓库更新后拉取新提交 |
| `git ls-remote` | 支持 | 查询引用 |
| 浏览历史、分支、标签 | 支持 | LiteDoc 仓库页和 Git 客户端均可 |
| `git push` / receive-pack | 默认关闭 | 防止绕过业务校验、搜索索引和审计 |

选择只读 Git 服务的原因：

- LiteDoc 页面写文档时，需要同时更新 Git、文档元数据、全文检索正文、版本表和审计日志。
- 若直接开放 `git push`，外部提交可能绕过上述流程，导致页面数据与 Git HEAD 不一致。
- 用户需要参与编辑时，可在 LiteDoc 上传新版本；需要批量构建或自动化时，后续可增加受控的 Git 写入接口或服务端 Hook 同步机制。

### 3.6 Git 客户端鉴权

浏览器页面使用登录 Cookie；Git 客户端使用 HTTP Basic Auth：

- 用户名：LiteDoc `login_name`。
- 密码：系统管理员在“Git 访问令牌”页面生成的个人访问令牌 PAT，不推荐直接使用登录密码。
- 项目按项目隔离，不开放匿名克隆；Git HTTP 仅允许系统管理员使用有效 PAT 访问。
- PAT 只在生成时显示一次，数据库保存 `token_prefix` 和 SHA-256 哈希。
- PAT 可设置名称、过期时间并随时撤销；所有 Git HTTP 请求校验用户状态、令牌状态和项目访问权限。

### 3.7 Web 仓库浏览页面

“仓库”页面是 LiteDoc 内置的轻量 Git 浏览器，不追求替代 Gitea/GitLab：

| 页面 | 内容 |
| --- | --- |
| `/projects` | 项目仓库卡片：名称、编码、成员数、最后提交、更新时间、默认分支、克隆按钮 |
| `/projects/:id/repo` | 分支选择、目录树、README 展示、文件内容、当前提交信息 |
| `/projects/:id/commits` | 提交历史：短 SHA、作者、时间、提交信息、变更文件数 |
| `/projects/:id/commits/:sha` | 指定提交的文件变更列表和文本 diff |
| `/settings/tokens` | 仅系统管理员生成、查看和撤销 Git 个人访问令牌 |

页面提供“复制克隆地址”和完整的 Git 凭据使用提示。

### 3.8 迁移到其他 Git 服务

由于底层是完全标准的裸 Git 仓库，未来迁移不需要转换专有格式。

使用 Git 镜像迁移：

```bash
# 1. 从 LiteDoc 完整镜像克隆
git clone --mirror http://<loginName>:<accessToken>@server:8080/git/<repoKey>.git project.git

# 2. 推送到 Gitea / GitLab / Gitee 等目标服务
cd project.git
git remote set-url --push origin https://git.example.com/team/project.git
git push --mirror
```

离线打包迁移：

```bash
git --git-dir=data/git-repos/<repoKey>.git bundle create project.bundle --all
git clone project.bundle project
```

迁移后分支、标签、提交历史、作者信息、blob 内容和 SHA 保持不变。后续如需让 LiteDoc 对接外部 Git 服务，可在项目表增加 `repo_mode=EXTERNAL` 和 `remote_url`，让文档页读取外部仓库。

### 3.9 并发、一致性与回收站

- 每个项目仓库在应用内使用项目级锁，防止同一时刻的页面写操作互相覆盖。
- JGit 更新分支引用时校验旧 `ObjectId`，采用比较后更新，避免静默覆盖并发提交。
- 写操作顺序：校验参数和权限 → Git 提交 → DB 更新当前提交、版本和索引 → 记录审计。
- DB 更新失败时尝试将项目分支回退到原 `ObjectId`；若回退失败则记录高优先级修复日志，管理员可用 Git 仓库浏览与重新索引工具校正。
- 删除文档/目录时先从当前分支提交删除，再将 DB 记录标记为 `del_flag=1`。回收站恢复时从历史提交取回内容并形成新提交。
- Git 历史只追加不重写。即使从当前分支删除文件，旧提交中仍可能存在该文件；若需要彻底清除敏感历史，需要管理员执行 Git 历史重写并重新计算提交号，本功能不放入普通界面。
- 删除项目前必须先删除项目内的全部有效文件；只要仍存在未删除文件，后端拒绝删除项目及仓库。
- 彻底删除整个项目时，同时删除项目 DB 记录、对应裸仓库目录及 `data/files/{repoKey}` 最新原始文件目录；路径必须位于 `data/` 内。

### 3.10 备份策略

备份目标包括：

```text
data/litedoc.db
data/git-repos/*.git
data/files/*
```

- 每个项目的 Git 裸仓库包含全部历史版本；`data/files` 仅保留当前最新原始文件，不保存历史副本。
- 备份脚本生成 `data/backups/litedoc-backup-{timestamp}.tar.gz`。
- SQLite 通过 SQLite Online Backup API 生成一致性快照，不直接复制可能尚未合并的 WAL 文件。
- 所有项目也可通过 `git clone --mirror` 实时复制到其他服务器或 Git 托管平台，这本身就是异地备份。
- 恢复时解压备份到 `data/` 后启动应用；应用会依据 Git HEAD 校正最新原始文件镜像。若只恢复某个项目，将对应 `{repoKey}.git` 放回 `git-repos` 并恢复数据库快照即可，原始文件镜像随后自动重建。

## 4. 数据库设计

### 4.1 表结构风格

参考现有系统的 MySQL 表结构，LiteDoc 统一采用以下风格：

- 主键使用 `varchar(64)` UUID，不使用自增整数。
- 时间字段使用 `create_date`、`update_date`，不再使用 `created_at`、`updated_at`。
- 操作人字段使用 `create_by`、`update_by`。
- 逻辑删除统一使用 `del_flag`，`0` 为正常，`1` 为已删除。
- 可能跨越数据库的平台字段使用 `varchar` 和标准 `datetime`，不依赖 MySQL 专有类型。
- 核心业务表保留 `remarks`、`ext1` 到 `ext10`，便于对接现有平台或扩展属性。
- LiteDoc 自有表统一使用 `doc_` 前缀，避免与现有系统的 `sys_user`、`sys_role`、`sys_office` 等表冲突。

公共字段：

| 字段 | 类型 | 说明 |
| --- | --- | --- |
| create_by | varchar(64) | 创建人 ID |
| create_date | datetime | 创建时间 |
| update_by | varchar(64) | 更新人 ID |
| update_date | datetime | 更新时间 |
| remarks | varchar(255) | 备注 |
| del_flag | int | 0 正常，1 删除 |
| ext1 ~ ext10 | varchar(255) | 扩展属性 |

SQLite 默认实现使用等价类型，SQL 写法可平滑迁移到 MySQL InnoDB / utf8mb4。

### 4.2 关系概览

```mermaid
erDiagram
    sd_doc_USER ||--o{ sd_doc_USER_ROLE : has
    sd_doc_ROLE ||--o{ sd_doc_USER_ROLE : maps
    sd_doc_USER ||--o{ sd_doc_PROJECT : owns
    sd_doc_PROJECT ||--o{ sd_doc_PROJECT_MEMBER : has
    sd_doc_USER ||--o{ sd_doc_PROJECT_MEMBER : joins
    sd_doc_PROJECT ||--o{ sd_doc_FOLDER : contains
    sd_doc_PROJECT ||--o{ sd_doc_FILE : contains
    sd_doc_FILE ||--|{ sd_doc_FILE_VERSION : records
    sd_doc_PROJECT ||--o{ sd_doc_SHARE : shares
    sd_doc_USER ||--o{ sd_doc_ACCESS_TOKEN : creates
    sd_doc_USER ||--o{ sd_doc_AUDIT_LOG : performs
```

### 4.3 核心表

#### 4.3.1 `sd_doc_user` 用户表

| 字段 | 类型 | 说明 |
| --- | --- | --- |
| id | varchar(64) PK | 用户编号 |
| login_name | varchar(100) | 登录名，唯一 |
| password | varchar(100) | BCrypt 密码哈希 |
| name | varchar(100) | 姓名/显示名 |
| email | varchar(200) | 邮箱 |
| phone | varchar(200) | 电话 |
| avatar_color | varchar(20) | 头像主题色 |
| login_ip | varchar(100) | 最后登录 IP |
| login_date | datetime | 最后登录时间 |
| login_fail_count | int | 连续登录失败次数 |
| login_flag | varchar(16) | `0` 可登录，`1` 禁止登录 |
| 公共字段 | - | create/update、remarks、del_flag、ext1~ext10 |

#### 4.3.2 `sd_doc_role` 与 `sd_doc_user_role`

`sd_doc_role`：

| 字段 | 类型 | 说明 |
| --- | --- | --- |
| id | varchar(64) PK | 角色编号 |
| name | varchar(100) | 角色名称 |
| enname | varchar(64) | `ADMIN` / `USER` |
| role_type | varchar(32) | `SYSTEM` / `BUSINESS` |
| useable | varchar(16) | 是否可用 |
| is_sys | varchar(16) | 是否系统内置 |
| 公共字段 | - | 同上 |

`sd_doc_user_role`：

| 字段 | 类型 | 说明 |
| --- | --- | --- |
| user_id | varchar(64) PK/FK | 用户编号 |
| role_id | varchar(64) PK/FK | 角色编号 |
| 公共字段 | - | create/update、remarks、del_flag、ext1~ext10 |

#### 4.3.3 `sd_doc_project` 项目表

| 字段 | 类型 | 说明 |
| --- | --- | --- |
| id | varchar(64) PK | 项目编号 |
| code | varchar(64) | 项目编码，唯一 |
| name | varchar(150) | 项目名称 |
| description | varchar(600) | 项目说明 |
| folder_id | varchar(64) | 所属项目目录，空表示直接挂在项目根目录 |
| owner_id | varchar(64) | 项目负责人/创建人 |
| visibility | varchar(16) | 固定为 `PRIVATE`，只有项目成员及系统管理员可访问 |
| repo_key | varchar(64) | 裸仓库名和克隆标识，唯一且不可变 |
| default_branch | varchar(64) | 默认 `master` |
| repo_status | varchar(16) | `READY` / `ERROR` |
| repo_size | bigint | 仓库占用字节数缓存 |
| last_commit_id | varchar(40) | 当前默认分支最新提交 |
| last_commit_message | varchar(500) | 最新提交说明 |
| last_commit_date | datetime | 最新提交时间 |
| 公共字段 | - | 同上 |

示例 DDL（SQLite）：

```sql
CREATE TABLE IF NOT EXISTS sd_doc_project (
    id                  VARCHAR(64) PRIMARY KEY,
    code                VARCHAR(64) NOT NULL,
    name                VARCHAR(150) NOT NULL,
    description         VARCHAR(600),
    folder_id           VARCHAR(64),
    owner_id            VARCHAR(64),
    visibility          VARCHAR(16) NOT NULL DEFAULT 'PRIVATE',
    repo_key            VARCHAR(64) NOT NULL,
    default_branch      VARCHAR(64) NOT NULL DEFAULT 'master',
    repo_status         VARCHAR(16) NOT NULL DEFAULT 'READY',
    repo_size           BIGINT NOT NULL DEFAULT 0,
    last_commit_id      VARCHAR(40),
    last_commit_message VARCHAR(500),
    last_commit_date    DATETIME,
    create_by           VARCHAR(64),
    create_date         DATETIME NOT NULL,
    update_by           VARCHAR(64),
    update_date         DATETIME NOT NULL,
    remarks             VARCHAR(255),
    del_flag            INTEGER NOT NULL DEFAULT 0,
    ext1 VARCHAR(255), ext2 VARCHAR(255), ext3 VARCHAR(255), ext4 VARCHAR(255), ext5 VARCHAR(255),
    ext6 VARCHAR(255), ext7 VARCHAR(255), ext8 VARCHAR(255), ext9 VARCHAR(255), ext10 VARCHAR(255)
);
CREATE UNIQUE INDEX IF NOT EXISTS uk_sd_doc_project_code ON sd_doc_project(code);
CREATE UNIQUE INDEX IF NOT EXISTS uk_sd_doc_project_repo_key ON sd_doc_project(repo_key);
```

项目组织目录使用 `sd_doc_project_folder` 表，支持多级父子关系、`parent_ids` 路径链、`path` 完整路径和逻辑删除。仅系统管理员可维护项目目录和移动项目；普通用户只能看到包含其可访问项目的目录。

#### 4.3.4 `sd_doc_project_member` 项目成员表

| 字段 | 类型 | 说明 |
| --- | --- | --- |
| project_id | varchar(64) | 项目编号 |
| user_id | varchar(64) | 用户编号 |
| member_role | varchar(16) | `PM` / `EDITOR` / `READER` |
| 公共字段 | - | 同上 |

项目严格按项目隔离，只有项目成员和系统管理员可以浏览、克隆和访问文件资源。`PM` 是项目经理/项目负责人角色，具备项目管理权限；每个项目至少保留一名 PM。

#### 4.3.5 `sd_doc_folder` 目录表

| 字段 | 类型 | 说明 |
| --- | --- | --- |
| id | varchar(64) PK | 目录编号 |
| project_id | varchar(64) | 所属项目 |
| parent_id | varchar(64) | 父目录，根目录为 `0` |
| parent_ids | varchar(2000) | 父级路径链，便于查询子树 |
| name | varchar(150) | 目录名称 |
| path | varchar(1000) | 相对项目根目录路径，如 `01-产品规划/需求` |
| sort | int | 排序 |
| 公共字段 | - | 同上 |

目录表只保存逻辑结构和业务元数据；Git tree 由实际文件路径生成。

#### 4.3.6 `sd_doc_file` 文档表

| 字段 | 类型 | 说明 |
| --- | --- | --- |
| id | varchar(64) PK | 文档编号 |
| project_id | varchar(64) | 所属项目 |
| folder_id | varchar(64) | 所属目录，根目录为 `0` |
| name | varchar(255) | 文档标题/页面显示名 |
| file_name | varchar(255) | 文件名 |
| path | varchar(1000) | 项目内仓库路径，如 `01-产品规划/产品路线图.md` |
| extension | varchar(20) | 小写扩展名 |
| mime_type | varchar(150) | MIME 类型 |
| size_bytes | bigint | 当前大小 |
| checksum_sha256 | varchar(64) | 当前 blob 内容 SHA-256 |
| git_commit | varchar(40) | 当前版本提交 |
| git_blob_id | varchar(40) | Git blob SHA-1 |
| current_version_no | int | 当前业务版本号 |
| description | varchar(600) | 文档说明 |
| tags | varchar(500) | 逗号分隔标签 |
| extracted_text | text | 当前版本提取正文，用于搜索和简单预览 |
| download_count | bigint | 下载次数 |
| 公共字段 | - | 同上 |

#### 4.3.7 `sd_doc_file_version` 文件版本表

| 字段 | 类型 | 说明 |
| --- | --- | --- |
| id | varchar(64) PK | 版本编号 |
| project_id | varchar(64) | 所属项目 |
| file_id | varchar(64) | 所属文档 |
| path | varchar(1000) | 该版本路径 |
| version_no | int | 递增版本号 |
| git_commit | varchar(40) | 对应 Git 提交 |
| git_blob_id | varchar(40) | 对应 blob |
| file_name | varchar(255) | 该版本文件名 |
| size_bytes | bigint | 大小 |
| mime_type | varchar(150) | MIME 类型 |
| checksum_sha256 | varchar(64) | 内容 SHA-256 |
| note | varchar(255) | 版本说明 |
| 公共字段 | - | 同上 |

文件版本内容不复制到数据库，只保存 Git 定位信息和业务元数据。Git 提交历史是版本内容的事实依据。

#### 4.3.8 `sd_doc_share` 分享表

| 字段 | 类型 | 说明 |
| --- | --- | --- |
| id | varchar(64) PK | 分享编号 |
| project_id | varchar(64) | 项目编号 |
| file_id | varchar(64) | 被分享文档 |
| token | varchar(96) | 对外令牌，唯一 |
| password | varchar(100) | 可选访问密码哈希 |
| allow_download | tinyint/boolean | 是否允许下载 |
| expire_date | datetime | 过期时间 |
| visit_count | bigint | 访问次数 |
| revoked_date | datetime | 撤销时间 |
| 公共字段 | - | 同上 |

#### 4.3.9 `sd_doc_access_token` Git 访问令牌表

| 字段 | 类型 | 说明 |
| --- | --- | --- |
| id | varchar(64) PK | 令牌编号 |
| user_id | varchar(64) | 所属用户 |
| name | varchar(100) | 用途名称 |
| token_prefix | varchar(16) | 用于定位和页面展示的前缀 |
| token_hash | varchar(128) | 令牌 SHA-256 哈希 |
| expire_date | datetime | 可选过期时间 |
| last_used_date | datetime | 最后使用时间 |
| last_used_ip | varchar(100) | 最后使用 IP |
| revoked_date | datetime | 撤销时间 |
| 公共字段 | - | 同上 |

#### 4.3.10 `sd_doc_audit_log` 操作日志表

| 字段 | 类型 | 说明 |
| --- | --- | --- |
| id | varchar(64) PK | 日志编号 |
| user_id | varchar(64) | 操作用户 ID |
| login_name | varchar(100) | 登录名快照 |
| action | varchar(64) | 操作编码 |
| project_id | varchar(64) | 关联项目 |
| target_type | varchar(32) | `PROJECT` / `FILE` / `FOLDER` / `SHARE` / `USER` / `TOKEN` |
| target_id | varchar(64) | 目标对象 ID |
| detail | varchar(1000) | 操作说明 |
| ip_address | varchar(100) | 来源 IP |
| request_path | varchar(255) | 请求路径 |
| create_date | datetime | 操作时间 |
| ext1~ext5 | varchar(255) | 扩展信息，例如 commit SHA |

## 5. 功能与页面设计

### 5.1 权限模型

系统角色：

| 系统角色 | 权限 |
| --- | --- |
| ADMIN | 用户与角色管理、所有项目查看和管理、操作日志、系统和仓库维护 |
| USER | 创建项目、访问自己负责或参与的项目；不能访问 Git 访问令牌管理 |

系统管理员（全局 `ADMIN`）无需加入具体项目成员，默认可以查看、克隆和管理系统中所有未删除项目。

项目角色：

| 项目角色 | 浏览/克隆 | 上传/编辑/移动/删除/恢复 | 分享 | 管理成员/设置 | 删除项目 |
| --- | --- | --- | --- | --- | --- |
| PM | 是 | 是 | 是 | 是 | 是 |
| EDITOR | 是 | 是 | 是 | 否 | 否 |
| READER | 是 | 否 | 否 | 否 | 否 |
| 非项目成员 | 否 | 否 | 否 | 否 | 否 |

### 5.2 页面清单

| 路由 | 页面 | 关键内容 |
| --- | --- | --- |
| `/login` | 登录页 | 空白账号密码表单、品牌展示；不预填或展示任何凭据 |
| `/dashboard` | 工作台 | 项目数、文档数、仓库占用、类型分布、最近提交和文档 |
| `/projects` | 项目/仓库列表 | 左侧以“全部项目”为根的可折叠项目目录树、项目卡片、管理员维护项目目录并移动项目 |
| `/projects/:id/library` | 项目文档库 | 目录树、面包屑、上传、拖拽、批量移动、删除、筛选 |
| `/projects/:id/repo` | Git 仓库浏览 | 分支、目录树、README、文件内容、最新提交、克隆地址 |
| `/projects/:id/commits` | 提交历史 | SHA、作者、时间、提交信息、变更文件 |
| `/projects/:id/commits/:sha` | 提交详情 | 文件变更列表、文本 diff |
| `/projects/:id/members` | 项目成员 | 添加成员、角色调整、移除成员 |
| `/shares` | 我的分享 | 链接复制、访问次数、有效期、撤销 |
| `/trash` | 回收站 | 已删除文档/目录、恢复、彻底清理元数据 |
| `/admin/users` | 用户管理 | 新增、编辑、启用/禁用、角色、重置密码 |
| `/admin/audits` | 操作日志 | 用户、项目、动作、时间筛选和分页 |
| `/settings/tokens` | Git 访问令牌 | 仅系统管理员可见；生成、复制一次、查看前缀、过期时间、撤销 |
| `/s/:token` | 公开分享页 | 密码验证、只读预览、允许时下载 |

### 5.3 文档和版本交互

`lnk` 是内置的超链接文本文件类型：文件内容本身就是一行 URL 文本，MIME 类型为 `text/plain`。用户填写名称和 `http/https` 链接即可创建 `.lnk` 文件；编辑链接会生成新版本和新的 Git 提交；在文件列表中点击“查看”时直接在新浏览器页签打开该链接。

“导入 ZIP”是独立于“上传文件”的操作：导入 ZIP 会将压缩包内容解压到当前选中目录，递归补齐目录树，同名文件形成新版本。普通上传按钮如果选择 `.zip`，仍只是把该 ZIP 作为一个普通二进制文档提交，不会自动解压。

文档详情抽屉包含：

- “预览”：文本、Markdown、CSV、图片、PDF、音视频、Office 内容级预览。
- “版本”：时间线展示版本号、commit 短 SHA、操作人、时间、备注、大小；提供下载和“恢复到此版本”。
- “信息”：路径、原始文件名、标签、说明、SHA-256、Git commit/blob、下载次数。

上传新版本：

1. 选择文档对应路径的新文件。
2. 服务端读取当前分支 HEAD。
3. 将新文件写入同一路径并提交。
4. 提取新版本正文并更新全文检索。
5. 新增版本记录并更新文档当前指针。

恢复历史版本：

1. 读取目标版本 commit 的 blob。
2. 以当前 HEAD 为父提交，将历史 blob 写回同一路径。
3. 创建新的恢复提交和递增版本号，备注“恢复自 vX”。
4. 不移动分支历史，不强制推送，不改变旧提交号。

### 5.4 文档预览

| 类型 | 预览方式 |
| --- | --- |
| txt / log / json / xml / yaml / 源码 | 等宽文本 |
| md | Markdown 安全渲染 |
| csv | 表格解析展示 |
| docx | POI 提取标题、段落、表格 |
| xlsx | POI 读取工作表并展示网格 |
| pptx | POI 按幻灯片展示文本 |
| pdf | 浏览器内联 PDF 查看器 |
| png / jpg / gif / webp / bmp | 图片查看 |
| mp3 / wav / ogg / mp4 / webm | 浏览器音视频播放器 |
| 其他 | 文件信息、可提取正文（如有）与下载入口 |

Office 预览定位为“内容级只读预览”，不保证与 Microsoft Office 排版逐像素一致。预览直接从 Git blob 读取，版本参数可以指定历史 commit。

### 5.5 搜索

- 支持项目、目录、关键词、扩展名、更新日期范围过滤。
- 关键词检索文档名称、说明、标签和当前版本提取正文。
- 中文关键词使用 SQLite `LIKE` 子串检索，不依赖分词插件。
- `%`、`_` 和转义符在查询前显式转义。
- 搜索结果返回命中片段，点击后跳到项目文档库并打开预览。

### 5.6 分享

1. 项目 PM/EDITOR 或系统管理员创建分享，可设密码、过期时间和下载开关。
2. 分享页先读取公开元数据，不直接暴露内容。
3. 密码校验成功后签发 2 小时有效的临时访问令牌。
4. 内容接口同时校验访问令牌、分享撤销状态、过期时间和项目是否仍存在。
5. 关闭下载时只能预览，隐藏下载入口，并在服务端拒绝下载参数。

## 6. REST API 与 Git HTTP 设计

统一响应：

```json
{
  "success": true,
  "message": "ok",
  "data": {}
}
```

统一分页：

```json
{
  "items": [],
  "total": 0,
  "page": 1,
  "size": 20,
  "totalPages": 0
}
```

### 6.1 认证与用户

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| POST | `/sd/api/auth/login` | 登录并设置 HttpOnly Cookie |
| POST | `/sd/api/auth/logout` | 退出并清理 Cookie |
| GET | `/sd/api/auth/me` | 当前用户与系统角色 |
| PUT | `/sd/api/auth/profile` | 修改姓名、邮箱、电话 |
| PUT | `/sd/api/auth/password` | 修改密码 |
| GET | `/sd/api/tokens` | 管理员查看 Git 访问令牌列表 |
| POST | `/sd/api/tokens` | 管理员生成访问令牌，仅本次返回明文 |
| DELETE | `/sd/api/tokens/{id}` | 管理员撤销访问令牌 |

### 6.2 项目和成员

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/sd/api/projects` | 项目列表、筛选、最后提交和克隆地址 |
| POST | `/sd/api/projects` | 创建项目并初始化 Git 裸仓库 |
| GET | `/sd/api/projects/{id}` | 项目详情、权限和仓库状态 |
| PUT | `/sd/api/projects/{id}` | PM 修改项目名称、说明、默认分支 |
| DELETE | `/sd/api/projects/{id}` | 删除项目（要求项目内无未删除文件，同时移除仓库和最新原始文件副本） |
| GET | `/sd/api/project-folders` | 当前用户可见的项目目录树及项目数量统计 |
| POST | `/sd/api/admin/project-folders` | 管理员新建项目目录 |
| PUT | `/sd/api/admin/project-folders/{id}` | 管理员重命名或移动项目目录 |
| DELETE | `/sd/api/admin/project-folders/{id}` | 管理员删除空项目目录 |
| GET | `/sd/api/projects/{id}/members` | 项目成员 |
| POST | `/sd/api/projects/{id}/members` | 添加成员 |
| PUT | `/sd/api/projects/{id}/members/{userId}` | 调整成员角色 |
| DELETE | `/sd/api/projects/{id}/members/{userId}` | 移除成员 |

### 6.3 目录、文档和版本

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/sd/api/projects/{projectId}/folders/tree` | 项目目录树 |
| POST | `/sd/api/projects/{projectId}/folders` | 新建目录 |
| PUT | `/sd/api/projects/{projectId}/folders/{id}` | 重命名/移动目录并提交 |
| DELETE | `/sd/api/projects/{projectId}/folders/{id}` | 目录移入回收站并提交 |
| GET | `/sd/api/projects/{projectId}/documents` | 文档筛选、排序、分页 |
| POST | `/sd/api/projects/{projectId}/documents/upload` | 上传一个或多个文件，一次提交；同目录同名文件自动追加文档新版本 |
| POST | `/sd/api/projects/{projectId}/import-zip` | 将 ZIP 内容安全解压并导入当前目录，递归创建目录，同名文件追加新版本；普通上传接口不解压 ZIP |
| POST | `/sd/api/projects/{projectId}/links` | 创建 `.lnk` 超链接文件，将 `http/https` URL 作为文本写入 Git |
| POST | `/sd/api/projects/{id}/export` | 按勾选的 `documentIds` 与 `folderIds` 打包 ZIP；目录会递归包含其子目录中的当前文件，需要 `file:download` 权限 |
| GET | `/sd/api/documents/{id}` | 文档详情和当前版本 |
| PUT | `/sd/api/documents/{id}` | 名称、说明、标签或路径修改 |
| PUT | `/sd/api/documents/{id}/link` | 更新 `.lnk` 文件的跳转链接并形成新版本 |
| DELETE | `/sd/api/documents/{id}` | 移入回收站并提交删除 |
| POST | `/sd/api/documents/batch-move` | 批量移动，一次提交 |
| POST | `/sd/api/documents/batch-delete` | 批量删除，一次提交 |
| GET | `/sd/api/documents/{id}/versions` | 文件历史版本 |
| POST | `/sd/api/documents/{id}/versions` | 上传新版本 |
| POST | `/sd/api/documents/{id}/versions/{versionId}/restore` | 恢复历史版本并追加提交 |
| GET | `/sd/api/documents/{id}/preview` | 当前或指定版本预览 |
| GET | `/sd/api/documents/{id}/download` | 下载当前或指定版本 |

### 6.4 Git 仓库浏览

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/sd/api/projects/{id}/repo/tree` | 指定分支/提交的目录树 |
| GET | `/sd/api/projects/{id}/repo/blob` | 指定路径和提交的文件元数据/文本 |
| GET | `/sd/api/projects/{id}/repo/raw` | 原始 blob 下载 |
| GET | `/sd/api/projects/{id}/repo/commits` | 分页提交历史 |
| GET | `/sd/api/projects/{id}/repo/commits/{sha}` | 提交详情与变更文件 |
| GET | `/sd/api/projects/{id}/repo/commits/{sha}/diff` | 文本 diff |
| GET | `/sd/api/projects/{id}/repo/branches` | 分支与标签 |
| GET | `/sd/api/projects/{id}/clone-info` | 克隆地址、成员权限和认证说明 |

### 6.5 Git Smart HTTP

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/sd/sd/git/{repoKey}.git/info/refs?service=git-upload-pack` | 引用发现 |
| POST | `/sd/sd/git/{repoKey}.git/git-upload-pack` | clone/fetch 数据传输 |
| GET/POST | `/sd/sd/git/{repoKey}.git/HEAD`、`objects/**` | 协议所需资源 |
| receive-pack | `/sd/sd/git/{repoKey}.git/git-receive-pack` | v1.0 默认关闭，返回 403 |

### 6.6 搜索、工作台、回收站、分享和管理

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/sd/api/dashboard` | 工作台统计、最近提交和文档 |
| GET | `/sd/api/search` | 全文和筛选条件搜索 |
| GET | `/sd/api/trash` | 当前用户可管理的回收站内容 |
| POST | `/sd/api/trash/documents/{id}/restore` | 恢复文档并生成恢复提交 |
| POST | `/sd/api/trash/folders/{id}/restore` | 恢复目录及内容 |
| DELETE | `/sd/api/trash/documents/{id}` | 清理已删除文档元数据 |
| GET | `/sd/api/shares` | 我的分享/管理员全部分享 |
| POST | `/sd/api/shares` | 创建分享 |
| DELETE | `/sd/api/shares/{id}` | 撤销分享 |
| GET | `/sd/api/public/shares/{token}` | 公开分享元数据 |
| POST | `/sd/api/public/shares/{token}/unlock` | 校验密码并返回临时访问令牌 |
| GET | `/sd/api/public/shares/{token}/content` | 分享预览/下载 |
| GET | `/sd/api/admin/users` | 用户列表 |
| POST | `/sd/api/admin/users` | 新增用户 |
| PUT | `/sd/api/admin/users/{id}` | 修改用户 |
| PUT | `/sd/api/admin/users/{id}/password` | 重置密码 |
| GET | `/sd/api/admin/roles` | 系统角色 |
| GET | `/sd/api/admin/audits` | 操作日志 |

## 7. 安全设计

1. 密码、分享密码、PAT 均不作为明文存储；密码使用 BCrypt，PAT 使用随机高熵令牌并保存 SHA-256。
2. 网页登录 JWT 写入 `HttpOnly`、`SameSite=Lax` Cookie；HTTPS 环境启用 `COOKIE_SECURE=true`。
3. `/sd/api/**` 校验登录态与系统角色；项目接口额外校验项目成员角色，非项目成员一律拒绝。
4. `/sd/git/**` 使用独立的 Basic Auth 过滤逻辑：只允许状态正常的系统管理员使用有效 PAT 访问。
5. 文件路径按 Git path 规则规范化，不允许绝对路径、`..`、空段、控制字符以及 Windows 不兼容字符；同一项目内大小写冲突需要拒绝。
6. 上传限制默认 50MB/文件；禁止可执行文件扩展名。
7. 仓库名使用随机 `repoKey`；所有仓库目录必须校验位于 `data/git-repos` 根目录下。
8. `receive-pack` 关闭，防止跳过业务层和权限校验直接写仓库。
9. Markdown 预览使用 DOMPurify 清洗；下载设置 `X-Content-Type-Options: nosniff` 与 RFC 5987 文件名。
10. 系统不使用固定默认密码：首次创建管理员时必须通过 `ADMIN_PASSWORD` 提供至少 8 位的初始密码；启动脚本未收到该变量时会生成随机密码并保存到 `data/.admin_password`。登录页不预填账号或密码，也不展示任何演示凭据。

## 8. 前端与视觉设计

- 品牌：LiteDoc 轻文档。
- 墨绿 `#17382D`、翡翠绿 `#1E7051`、青柠黄 `#DDF28A`、暖灰白 `#F4F6F2`。
- 左侧深色导航，右侧浅色工作区；移动端折叠导航。
- 项目列表使用项目卡片，仓库页面采用类似代码托管的目录树 + README + 提交信息布局。
- 上传、拖拽、新建项目、复制克隆地址、生成 PAT 等高频操作保持在两级点击内完成。

前端构建目录为 `frontend/dist`，Maven 将其作为静态资源打入 JAR。服务端运行不依赖 Node.js；仅修改前端源码后需要重新构建。

## 9. 部署、启动与备份

### 9.1 运行前提

- JDK 8+。
- Maven 3.5+（优先使用平台自带 Maven）。
- 不需要 Node.js、Git CLI、MySQL 或独立 Git 服务。

### 9.2 一键启动

```bash
chmod +x scripts/*.sh
./scripts/run.sh
```

Windows：

```powershell
.\scripts\run.ps1
```

执行流程：

1. 检查 Java 和 Maven。
2. 运行 `mvn -DskipTests package`，打包后端和预构建前端。
3. 创建 `data/git-repos`、`data/backups`、`logs`。
4. 运行 `java -jar target/litedoc-server.jar`。
5. 首次启动初始化 SQLite 表、系统角色、管理员及可选演示项目。
6. 页面地址：`http://server:8080`；Git 仓库根地址：`http://server:8080/git/`。

### 9.3 环境变量

| 变量 | 默认值 | 说明 |
| --- | --- | --- |
| `SERVER_PORT` | `8080` | 页面、API、Git HTTP 共用端口 |
| `SQLITE_PATH` | `./data/litedoc.db` | SQLite 文件 |
| `STORAGE_ROOT` | `./data` | 数据和 Git 裸仓库根目录 |
| `JWT_SECRET` | 开发默认值 | 生产必须替换 |
| `JWT_EXPIRY_DAYS` | `7` | 页面登录有效期 |
| `COOKIE_SECURE` | `false` | HTTPS 时设为 `true` |
| `SEED_DEMO` | `false` | 是否生成演示项目 |
| `PUBLIC_BASE_URL` | 自动取请求 Host | 生成克隆地址时使用的对外地址，可直接配置为 `http://服务器IP:8080` |
| `LOG_FILE` | `./logs/litedoc.log` | 日志文件 |

### 9.4 直接访问与进程约束

- 不依赖 Nginx 或其他反向代理，Spring Boot 直接监听 `8080`，同时提供页面、REST API 和 Git Smart HTTP。
- 防火墙或云安全组只需放行 `8080` 端口，访问 `http://服务器IP:8080/sd/`。
- 单实例部署；不要同时启动两个应用写同一 SQLite 和 `data/git-repos`。

### 9.5 备份与迁移

- `scripts/backup.sh`：在线备份 SQLite，打包所有 Git 裸仓库及最新原始文件副本，输出到 `data/backups/`。
- 单项目迁移：`git clone --mirror` 后 `git push --mirror` 到目标 Git 服务。
- 离线迁移：使用 `git bundle` 导出所有引用。
- 完整灾难恢复：解压备份到新的 `data/` 目录并启动应用。

## 10. 测试与验收

### 10.1 自动化测试

- Git 存储：初始化仓库、批量上传提交、更新版本、移动重命名、删除、恢复、分支回退和引用并发校验。
- Git 历史：确认 commit 父子链、blob 内容、作者与提交信息、文件版本恢复不重写旧历史。
- Git HTTP：启动真实端口后使用 `git clone`、`git fetch`、`git ls-remote` 验证成员授权和非成员拒绝。
- 仓库浏览：目录树、文件 blob、commit 列表和 diff API。
- 权限：系统角色、项目角色、项目隔离、PAT 克隆鉴权、PAT 过期和撤销。
- 文档：上传、预览、检索、标签、简介、分享、回收站、彻底清理。
- 数据：SQLite 重启持久化、仓库大小统计、备份归档。
- 构建：检查 JAR 内存在前端 `index.html`、`assets` 和全部后端类。

### 10.2 核心验收用例

| 编号 | 场景 | 预期 |
| --- | --- | --- |
| AC-01 | 首次一键启动 | 自动创建 `litedoc.db` 和 Git 目录；管理员使用 `ADMIN_PASSWORD` 或脚本生成的随机密码登录，页面不出现任何预填凭据 |
| AC-02 | 创建项目 | 生成项目记录和标准裸仓库，仓库页可打开，克隆地址可复制 |
| AC-03 | 上传文档 | 项目仓库新增 commit，Git blob 与上传文件字节一致，DB 路径和 commit 正确 |
| AC-04 | 上传新版本 | 同路径产生新 commit，旧版本仍可按 commit 读取 |
| AC-05 | 恢复 v1 | 生成 `v3=恢复自 v1` 的追加提交，内容与 v1 一致，历史完整 |
| AC-06 | 目录/文件移动重命名 | 当前 HEAD 路径变化，DB 和检索结果同步；历史仍可追溯 |
| AC-07 | 直接 Git clone | 普通用户或无效 PAT 失败；系统管理员使用有效 PAT 成功 |
| AC-08 | 推送限制 | `git push` 被拒绝，页面写入正常 |
| AC-09 | 仓库浏览 | 页面展示分支、目录树、README、提交历史和 diff |
| AC-10 | 搜索/预览 | 名称、标签、说明和正文可搜；主要格式按设计预览 |
| AC-11 | 分享 | 密码、过期、撤销、下载开关均在服务端生效 |
| AC-12 | 回收站 | 删除后 HEAD 不包含路径，恢复后重新出现；历史未重写 |
| AC-13 | 迁移 | `git clone --mirror` 后推送到其他 Git 服务，分支/历史/blob SHA 一致 |
| AC-14 | 备份恢复 | 只保留备份包可在新环境恢复 DB 与全部项目仓库 |
| AC-15 | 权限 | 普通用户不能访问管理接口；READER 不能写入；最后一名 PM 不能移除或降级 |

## 11. 工程结构

```text
doc_git/
├─ pom.xml
├─ scripts/
│  ├─ run.sh / run.ps1             # 一键启动
│  ├─ server.sh                    # 后台启动、停止、状态、日志
│  ├─ backup.sh / backup.ps1       # 在线备份
│  └─ api-smoke.ps1                # 端到端验收脚本
├─ frontend/
│  ├─ src/
│  └─ dist/                       # 预构建静态资源，Maven 打入 JAR
├─ src/main/java/com/litedoc/
│  ├─ LiteDocApplication.java
│  ├─ common/                     # 响应、分页、异常
│  ├─ config/                     # 安全、GitServlet、应用配置
│  ├─ domain/                     # 领域对象
│  ├─ repository/                 # SQLite JDBC 访问
│  ├─ security/                   # JWT、PAT、Basic Auth
│  ├─ git/                        # GitRepositoryService、Smart HTTP 鉴权
│  ├─ service/                    # 项目、文档、版本、预览、分享、备份
│  └─ web/                        # REST Controller、SPA 转发
├─ src/main/resources/
│  ├─ application.yml
│  └─ sqlite-schema.sql
├─ data/                          # 运行生成，不提交版本库
└─ docs/DESIGN.md
```

关键边界：

- 所有 JGit 操作集中在 `com.litedoc.git`，业务层不直接调用 JGit。
- 数据库不保存文件二进制，文件内容和历史只存在项目 Git 仓库。
- 页面操作和 Git 仓库通过项目级锁、提交 SHA 和审计日志保持可追溯。
- 仓库浏览与 Smart HTTP 复用同一 `RepositoryResolver`，避免两套仓库定位逻辑。

## 12. 实施阶段

### 阶段一：按新模型重整基础

- 将 v1.0 草稿的 `ld_*` 整数主键表替换为 `doc_*` 字符串主键表。
- 建立用户、角色、项目、成员、目录、文档、版本、分享、PAT、审计模型。
- Spring Security、登录 Cookie、PAT 和权限校验。

### 阶段二：项目 Git 仓库核心

- 项目创建时初始化裸仓库。
- 上传、更新、移动、重命名、删除、恢复均映射到 Git 提交。
- 内嵌 JGit Smart HTTP，完成公共/私有克隆鉴权。
- 仓库树、blob、提交历史、diff 查询。
- 搜索、预览、分享、回收站、工作台 API。

### 阶段三：Vue 页面

- 登录、工作台、项目列表、文档库、详情/版本面板。
- 仓库浏览、提交历史、成员管理、PAT 设置。
- 分享、回收站、用户管理、日志、公开分享页。

### 阶段四：一键部署与验收

- 前端构建并打入 JAR。
- 一键启动和备份脚本。
- 自动测试与真实 `git clone` 验收。
- 浏览器端关键流程检查。

## 13. 关键取舍

| 取舍 | 结论 |
| --- | --- |
| 普通文件副本 | 每个项目保留一份当前最新原始文件镜像，不保存历史副本；历史版本只由 Git 管理 |
| Git 写入方式 | 页面统一写入；外层 Git 服务只读 clone/fetch，避免绕过索引和权限 |
| Web Git 页面 | LiteDoc 内置仓库浏览；不实现 Issue/PR/Release 等 Gitea 完整功能 |
| 数据库 | 默认 SQLite，字段风格兼容后续 MySQL 迁移 |
| 空目录 | DB 保留逻辑空目录，实际克隆遵循 Git 不跟踪空目录的规则 |
| Office 在线编辑 | 不实现；提供内容级只读预览和版本管理 |
| 历史彻底清除 | 普通删除保留 Git 历史；敏感历史清除需要单独的管理员重写流程 |

最终标准：每个项目的文件、历史与版本都完整落在标准 Git 仓库中；LiteDoc 数据库即使受损，项目文件历史仍可通过 Git 客户端读取、克隆和迁移。
