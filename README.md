# LiteDoc

LiteDoc 是一个基于 Spring Boot、Vue 3、SQLite 和 JGit 的轻量文档管理系统。每个项目对应一个独立标准 Git 仓库，支持文件管理、历史版本、成员角色、仓库浏览、Git HTTP 克隆和选择性 ZIP 导出。

## 本地或服务器启动

Linux：

```bash
chmod +x scripts/run.sh scripts/server.sh scripts/backup.sh
./scripts/run.sh
```

Windows PowerShell：

```powershell
.\scripts\run.ps1
```

Linux 后台运行：

```bash
./scripts/server.sh start
./scripts/server.sh status
./scripts/server.sh logs
./scripts/server.sh stop
```

部署预构建 JAR 时不需要 Nginx、MySQL、Node.js 或 Git 客户端。直接访问：

```text
http://服务器IP:8080/sd/
```

## 服务器部署文件

推荐直接部署预构建 JAR：

```text
litedoc-server.jar
scripts/run.sh
scripts/server.sh
scripts/backup.sh
```

Windows 可额外携带 `scripts/run.ps1` 和 `scripts/backup.ps1`。目录示例：

```text
/opt/litedoc/
├─ litedoc-server.jar
├─ scripts/
│  ├─ run.sh
│  ├─ server.sh
│  └─ backup.sh
├─ data/
└─ logs/
```

如果需要服务器自行构建，再携带：

```text
pom.xml
src/
frontend/
```

从源码构建需要 JDK 8+、Maven、Node.js 和 npm。`frontend/dist` 是本地构建产物，不纳入 Git 仓库；执行 `./scripts/run.sh`、`./scripts/server.sh start` 或 `.\scripts\run.ps1` 时会自动安装前端依赖、构建前端，再打包 JAR。

手动构建命令：

```bash
cd frontend
npm ci
npm run build
cd ..
mvn -DskipTests package
```

## 在线编辑

文件列表提供“预览”和“编辑”两个入口。拥有 `file:update` 权限的成员可以直接在线编辑以下文件：

- `.docx`：使用 [SuperDoc](https://github.com/superdoc/docx-editor) 进行 Word 排版和正文编辑，并导出为标准 DOCX；工具栏、右键菜单、查找替换和标尺设置均使用中文界面。
- `.xlsx`：使用 [Univer](https://github.com/dream-num/univer) 在线编辑，支持多工作表、公式、合并单元格、行高列宽、基础样式、筛选以及隐藏/取消隐藏行列；筛选入口位于表格“数据”工具栏，行列隐藏与取消隐藏在行号/列标右键菜单中操作。保存时通过内置适配层导出标准 XLSX，并保留筛选条件与隐藏状态。
- `.md` / `.markdown`：使用 `md-editor-v3` 进行 Markdown 编辑，编辑页提供“编辑 / 预览”两个页签查看渲染效果。
- `.json`：使用 CodeMirror 6 编辑并提供 JSON 语法高亮。
- `.txt` 以及常见文本/代码文件：全部按纯文本处理，仅提供基础文本编辑。

编辑内容不会自动保存。点击“保存并提交”或按 `Ctrl+S` 才会生成一个新版本并写入一次 Git commit。每次保存都不会覆盖已有历史，可在版本页下载、对比或恢复。

所有文件详情抽屉使用统一宽度；抽屉右上角可切换全屏预览或全屏编辑，按 `Esc` 退出全屏。

项目文件页的“新建文档”支持 `txt`、`md`、`json` 三种文本类型，并可填写可选初始内容；创建时会生成 v1 和一次 Git commit，完成后停留在文件列表页。桌面端左侧导航栏可通过顶栏按钮收起或展开，状态会保存在浏览器中。

Word 文档预览直接使用 SuperDoc 只读分页渲染，PPTX 预览使用浏览器内 `@aiden0z/pptx-renderer` 渲染，不需要在服务器安装 Office、LibreOffice 或额外文档服务，保持单 JAR 一键部署。

SuperDoc 使用 AGPL-3.0 许可证；如用于闭源商业部署，请按其官方许可说明评估商业授权。Univer、`@aiden0z/pptx-renderer` 使用 Apache-2.0 许可证；`md-editor-v3` 与 CodeMirror 使用 MIT 许可证。

## 环境变量

| 变量 | 默认值 | 说明 |
| --- | --- | --- |
| `SERVER_PORT` | `8080` | HTTP 页面、API 和 Git 服务端口 |
| `STORAGE_ROOT` | `./data` | 数据根目录 |
| `SQLITE_PATH` | `$STORAGE_ROOT/litedoc.db` | SQLite 数据库文件 |
| `LOG_FILE` | `./logs/litedoc.log` | 应用日志 |
| `JWT_SECRET` | 自动生成并保存 | 生产环境也可显式指定至少 32 字节的密钥 |
| `ADMIN_PASSWORD` | 首次启动自动生成 | 管理员 `admin` 的初始密码，至少 8 位 |
| `SEED_DEMO` | 脚本默认 `false` | 是否生成演示项目 |
| `COOKIE_SECURE` | `false` | 直接 HTTP 访问时保持 `false` |
| `PUBLIC_BASE_URL` | 自动识别 | 克隆地址的对外基础地址，例如 `http://服务器IP:8080` |
| `JAVA_OPTS` | `-Xms256m -Xmx512m` | JVM 参数 |

首次启动会自动创建管理员账号 `admin`，不会使用固定默认密码：

- 推荐显式设置 `ADMIN_PASSWORD` 环境变量；
- 未设置时，`scripts/run.sh` / `scripts/run.ps1` 会生成随机密码并保存到 `data/.admin_password`（Linux 下权限为 `600`）；
- 登录后请立即修改管理员密码，并可删除初始密码文件。

登录页不会预填账号、密码，也不会展示任何演示凭据。

## 数据与备份

长期数据全部位于 `data/`：

```text
data/litedoc.db          # SQLite 元数据
data/git-repos/*.git     # 每项目一个标准 Git 裸仓库
data/files/*             # 每项目一份最新原始文件镜像
data/.jwt_secret         # 脚本自动生成的登录密钥
data/.admin_password     # 首次启动自动生成的管理员初始密码
```

升级时只替换 `litedoc-server.jar`，保留 `data/` 和 `logs/`。

升级前必须先停止服务再替换 JAR，不要覆盖正在运行进程使用的 JAR：

```bash
./scripts/upgrade.sh /path/to/new/litedoc-server.jar
```

`upgrade.sh` 会依次校验新 JAR、停止旧服务、检查是否仍有旧 Java 进程、归档旧日志、原子替换 JAR、启动新版本并打印最新日志。

如果在服务运行中直接执行 Maven 打包或覆盖 JAR，Linux 上旧进程仍持有已被替换的文件；退出时可能报 `NoClassDefFoundError: ch/qos/logback/classic/spi/ThrowableProxy`。这不是数据损坏，先停止旧进程，再检查 JAR 完整性并重新启动即可。

如果升级后仍看到旧时间戳、旧 PID，或仍出现 `Using generated security password`，说明当前运行或查看的仍是旧版本。可按下面顺序确认：

```bash
./scripts/server.sh stop
ps -ef | grep '[l]itedoc-server.jar'
# 确认没有旧进程；如为手工启动，使用 kill <PID> 停止

jar tf ./litedoc-server.jar > /dev/null && echo "JAR OK"
sha256sum ./litedoc-server.jar

mv logs/litedoc.log logs/litedoc.log.before-upgrade
./scripts/server.sh start
./scripts/server.sh status
tail -n 80 logs/litedoc.log
```

应用日志写入 `logs/litedoc.log`，并按大小和日期自动轮转：

- 单个日志文件最大 `10MB`
- 保留最近 `14` 天历史
- 历史文件为 `litedoc.log.YYYY-MM-DD.N.gz`
- 所有日志文件总占用上限 `500MB`

后台脚本不再额外写入不轮转的 `console.log`，`./scripts/server.sh logs` 直接查看应用日志。

## 在线备份

Linux：

```bash
./scripts/backup.sh
```

Windows PowerShell：

```powershell
.\scripts\backup.ps1
```

备份脚本可在服务运行期间执行，会使用 SQLite 在线快照生成一致性备份，默认输出：

```text
data/backups/litedoc-backup-YYYYMMDD-HHMMSS.zip
```

ZIP 内包含：

```text
litedoc.db        # SQLite 一致性快照
git-repos/*.git   # 全部项目 Git 历史
files/*           # 全部项目最新原始文件副本
```

可通过 `BACKUP_DIR` 指定其他备份目录。备份包不包含 `.jwt_secret` 和 `.admin_password` 等运行时密钥文件。

恢复备份时先停止服务，将备份 ZIP 解压到空的 `data/` 目录，再重新启动：

```bash
./scripts/server.sh stop
unzip /path/to/litedoc-backup-YYYYMMDD-HHMMSS.zip -d data/
./scripts/server.sh start
```

## 开发构建

后端：

```bash
mvn -DskipTests package
```

前端：

```bash
cd frontend
npm install
npm run build
```

默认配置、插件和 Web 路由统一使用 `/sd` 前缀：

- 页面：`/sd/**`
- REST API：`/sd/api/**`
- Git Smart HTTP：`/sd/git/{repoKey}.git`
