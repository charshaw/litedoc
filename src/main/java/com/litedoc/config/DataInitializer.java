package com.litedoc.config;

import com.litedoc.domain.User;
import com.litedoc.security.AuthUser;
import com.litedoc.service.FileTreeService;
import com.litedoc.service.GitRepositoryService;
import com.litedoc.service.LatestFileCopyService;
import com.litedoc.service.ProjectService;
import com.litedoc.service.RoleService;
import com.litedoc.service.UserService;
import com.litedoc.util.Ids;
import org.springframework.boot.CommandLineRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Component
public class DataInitializer implements CommandLineRunner {
    private static final Logger log = LoggerFactory.getLogger(DataInitializer.class);
    private final JdbcTemplate jdbc;
    private final AppProperties properties;
    private final UserService users;
    private final RoleService roles;
    private final ProjectService projects;
    private final FileTreeService files;
    private final GitRepositoryService git;
    private final LatestFileCopyService latestFiles;

    public DataInitializer(JdbcTemplate jdbc, AppProperties properties, UserService users,
                           RoleService roles, ProjectService projects, FileTreeService files,
                           GitRepositoryService git, LatestFileCopyService latestFiles) {
        this.jdbc = jdbc;
        this.properties = properties;
        this.users = users;
        this.roles = roles;
        this.projects = projects;
        this.files = files;
        this.git = git;
        this.latestFiles = latestFiles;
    }

    @Override
    public void run(String... args) {
        ensureProjectFolderSchema();
        jdbc.update("UPDATE sd_doc_user SET avatar_color='#6B7FA3' " +
                "WHERE avatar_color IN ('#1E7051','#2E8764','#2F8765')");
        seedRoles();
        seedUsers();
        if (properties.isSeedDemo() && count("SELECT COUNT(*) FROM sd_doc_project WHERE del_flag=0") == 0) {
            seedDemoProject();
        }
        rebuildLatestFiles();
        log.info("LiteDoc BUILD_ID={}", com.litedoc.LiteDocApplication.BUILD_ID);
    }

    private void ensureProjectFolderSchema() {
        boolean hasFolderId = false;
        for (Map<String, Object> column : jdbc.queryForList("PRAGMA table_info(sd_doc_project)")) {
            if ("folder_id".equalsIgnoreCase(String.valueOf(column.get("name")))) {
                hasFolderId = true;
                break;
            }
        }
        if (!hasFolderId) {
            jdbc.execute("ALTER TABLE sd_doc_project ADD COLUMN folder_id VARCHAR(64)");
        }
        jdbc.execute("CREATE INDEX IF NOT EXISTS idx_sd_doc_project_folder ON sd_doc_project(folder_id)");
    }

    private void rebuildLatestFiles() {
        List<Map<String, Object>> projects = jdbc.queryForList(
                "SELECT repo_key,default_branch FROM sd_doc_project WHERE del_flag=0");
        for (Map<String, Object> project : projects) {
            String repoKey = String.valueOf(project.get("repo_key"));
            String branch = String.valueOf(project.get("default_branch"));
            try {
                latestFiles.rebuild(repoKey, git.headFiles(repoKey, branch));
            } catch (Exception ex) {
                log.warn("重建项目 {} 的服务器原始文件副本失败", repoKey, ex);
            }
        }
    }

    private void seedRoles() {
        Map<String, String> projectRoles = new LinkedHashMap<String, String>();
        projectRoles.put("PM", "项目经理");
        projectRoles.put("EDITOR", "项目编辑");
        projectRoles.put("READER", "只读成员");
        for (Map.Entry<String, String> item : projectRoles.entrySet()) {
            if (roleExists(item.getKey())) continue;
            insertRole(item.getValue(), item.getKey(), "PROJECT", "1");
        }
        if (!roleExists("ADMIN")) insertRole("系统管理员", "ADMIN", "SYSTEM", "1");
        if (!roleExists("USER")) insertRole("普通用户", "USER", "SYSTEM", "1");

        List<String> read = Arrays.asList("project:view", "file:view", "file:download");
        List<String> editor = Arrays.asList("project:view", "file:view", "file:download", "file:upload",
                "file:update", "file:delete", "file:restore", "share:manage");
        List<String> pm = Arrays.asList("project:view", "project:update", "project:delete", "project:member",
                "file:view", "file:download", "file:upload", "file:update", "file:delete", "file:restore",
                "share:manage");
        assignIfEmpty("PM", pm);
        assignIfEmpty("EDITOR", editor);
        assignIfEmpty("READER", read);
    }

    private void seedUsers() {
        if (count("SELECT COUNT(*) FROM sd_doc_user WHERE del_flag=0") > 0) return;
        String adminPassword = System.getenv("ADMIN_PASSWORD");
        if (adminPassword == null) adminPassword = System.getProperty("ADMIN_PASSWORD");
        if (adminPassword == null || adminPassword.trim().length() < 8) {
            throw new IllegalStateException("首次启动必须通过 ADMIN_PASSWORD 设置至少 8 位的管理员初始密码");
        }
        users.create("admin", adminPassword.trim(), "系统管理员", "admin@litedoc.local", null, "ADMIN", "system");
    }

    private void seedDemoProject() {
        AuthUser admin = UserService.toAuthUser(users.findByLoginName("admin"));
        Map<String, Object> project = projects.create(admin, "DEMO", "产品研发文档库",
                "用于体验项目隔离、Git 版本管理、仓库克隆和成员协作的示例项目。", "master");
        String projectId = String.valueOf(project.get("id"));
        User demo = users.findByLoginName("demo");
        if (demo != null) {
            projects.addOrUpdateMember(projectId, admin, demo.getId(), null, null, "EDITOR");
        }
        Map<String, Object> plan = files.createFolder(projectId, admin, "01-产品规划", "0");
        Map<String, Object> tech = files.createFolder(projectId, admin, "02-技术文档", "0");
        files.createFolder(projectId, admin, "03-会议纪要", "0");

        String readme = "# LiteDoc 产品研发文档库\n\n"
                + "欢迎使用 LiteDoc。本项目是一个独立 Git 仓库，页面中的上传、编辑、删除与恢复都会形成 Git 提交。\n\n"
                + "## 使用方式\n\n"
                + "- 在“文件”页管理项目目录和文档。\n"
                + "- 在“Git 仓库”页浏览目录树、README 和提交历史。\n"
                + "- 在“个人设置 → 访问令牌”生成 PAT 后，直接克隆本项目仓库。\n"
                + "- 所有文档只对项目成员可见。\n";
        upload(projectId, admin, "0", "README.md", readme, "项目仓库使用说明", "入门,说明", "初始化项目说明");

        String roadmap = "# 2026 Q4 产品路线图\n\n"
                + "## 目标\n\n"
                + "1. 完成项目级 Git 仓库与文档树管理。\n"
                + "2. 打通历史版本、在线预览和成员权限。\n"
                + "3. 支持个人访问令牌与标准 Git 客户端克隆。\n\n"
                + "## 里程碑\n\n"
                + "| 阶段 | 内容 | 时间 |\n"
                + "| --- | --- | --- |\n"
                + "| M1 | 项目、仓库、文件树 | 第 1-2 周 |\n"
                + "| M2 | 版本、检索、分享 | 第 3-4 周 |\n"
                + "| M3 | 权限、审计、部署 | 第 5-6 周 |\n";
        upload(projectId, admin, String.valueOf(plan.get("id")), "产品路线图.md", roadmap,
                "当前季度的目标和交付里程碑", "路线图,规划", "补充 Q4 产品路线图");

        String api = "# LiteDoc REST API 说明\n\n"
                + "## 前缀约定\n\n"
                + "- 页面路由：`/sd/**`\n"
                + "- REST 接口：`/sd/api/**`\n"
                + "- Git Smart HTTP：`/sd/git/{repoKey}.git`\n\n"
                + "## 认证\n\n"
                + "浏览器登录后使用 HttpOnly Cookie；Git 客户端使用 `loginName:accessToken`。\n";
        upload(projectId, admin, String.valueOf(tech.get("id")), "API说明.md", api,
                "接口前缀、认证方式和 Git 克隆说明", "API,Git", "初始化 API 文档");
    }

    private void upload(String projectId, AuthUser actor, String folderId, String fileName,
                        String content, String description, String tags, String note) {
        files.upload(projectId, actor, folderId, new MultipartFile[]{new BytesMultipartFile(fileName, content)},
                description, tags, note);
    }

    private boolean roleExists(String code) {
        return count("SELECT COUNT(*) FROM sd_doc_role WHERE enname='" + code.replace("'", "") + "' AND del_flag=0") > 0;
    }

    private void insertRole(String name, String code, String type, String isSys) {
        Timestamp now = new Timestamp(System.currentTimeMillis());
        jdbc.update("INSERT INTO sd_doc_role(id,name,enname,role_type,useable,is_sys,create_by,create_date,update_by,update_date,del_flag) " +
                        "VALUES(?,?,?,?, '1',?, 'system',?, 'system',?,0)",
                Ids.newId(), name, code, type, isSys, now, now);
    }

    private void assignIfEmpty(String code, List<String> permissionCodes) {
        List<String> roleIds = jdbc.queryForList("SELECT id FROM sd_doc_role WHERE enname=? AND del_flag=0",
                String.class, code);
        if (roleIds.isEmpty()) return;
        String roleId = roleIds.get(0);
        Long existing = jdbc.queryForObject("SELECT COUNT(*) FROM sd_doc_role_permission WHERE role_id=? AND del_flag=0",
                Long.class, roleId);
        if (existing != null && existing > 0) return;
        Timestamp now = new Timestamp(System.currentTimeMillis());
        for (String permission : permissionCodes) {
            jdbc.update("INSERT INTO sd_doc_role_permission(role_id,permission_code,create_by,create_date,update_by,update_date,del_flag) " +
                    "VALUES(?,?,'system',?,'system',?,0)", roleId, permission, now, now);
        }
    }

    private long count(String sql) {
        Long value = jdbc.queryForObject(sql, Long.class);
        return value == null ? 0 : value;
    }

    private static final class BytesMultipartFile implements MultipartFile {
        private final String name;
        private final byte[] bytes;

        private BytesMultipartFile(String name, String content) {
            this.name = name;
            this.bytes = content.getBytes(StandardCharsets.UTF_8);
        }

        @Override public String getName() { return "files"; }
        @Override public String getOriginalFilename() { return name; }
        @Override public String getContentType() { return "text/plain"; }
        @Override public boolean isEmpty() { return bytes.length == 0; }
        @Override public long getSize() { return bytes.length; }
        @Override public byte[] getBytes() { return bytes; }
        @Override public InputStream getInputStream() { return new ByteArrayInputStream(bytes); }
        @Override public void transferTo(File dest) throws IOException {
            java.nio.file.Files.write(dest.toPath(), bytes);
        }
    }
}
