package com.litedoc.service;

import com.litedoc.common.ApiException;
import com.litedoc.domain.User;
import com.litedoc.security.AuthUser;
import com.litedoc.util.Ids;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

@Service
public class ProjectService {
    private static final Pattern CODE_PATTERN = Pattern.compile("^[A-Za-z0-9_-]{2,32}$");
    private static final Pattern BRANCH_PATTERN = Pattern.compile("^[A-Za-z0-9._/-]{1,64}$");

    private final JdbcTemplate jdbc;
    private final GitRepositoryService git;
    private final LatestFileCopyService latestFiles;
    private final UserService userService;
    private final RoleService roles;
    private final AuditService audit;

    public ProjectService(JdbcTemplate jdbc, GitRepositoryService git, LatestFileCopyService latestFiles,
                          UserService userService, RoleService roles, AuditService audit) {
        this.jdbc = jdbc;
        this.git = git;
        this.latestFiles = latestFiles;
        this.userService = userService;
        this.roles = roles;
        this.audit = audit;
    }

    public List<Map<String, Object>> listAccessible(AuthUser actor, String keyword) {
        StringBuilder sql = new StringBuilder(
                "SELECT p.id,p.code,p.name,p.description,p.folder_id,p.owner_id,p.visibility,p.repo_key,p.default_branch," +
                        "p.repo_status,p.repo_size,p.last_commit_id,p.last_commit_message,p.last_commit_date," +
                        "p.create_date,p.update_date,u.name AS owner_name,u.avatar_color AS owner_color,pf.name AS folder_name," +
                        "(SELECT COUNT(*) FROM sd_doc_project_member m WHERE m.project_id=p.id AND m.del_flag=0) AS member_count," +
                        "(SELECT COUNT(*) FROM sd_doc_file f WHERE f.project_id=p.id AND f.del_flag=0) AS file_count " +
                        "FROM sd_doc_project p LEFT JOIN sd_doc_user u ON u.id=p.owner_id " +
                        "LEFT JOIN sd_doc_project_folder pf ON pf.id=p.folder_id WHERE p.del_flag=0");
        List<Object> args = new ArrayList<Object>();
        if (!actor.isAdmin()) {
            sql.append(" AND EXISTS(SELECT 1 FROM sd_doc_project_member m WHERE m.project_id=p.id AND m.user_id=? AND m.del_flag=0)");
            args.add(actor.getId());
        }
        if (keyword != null && !keyword.trim().isEmpty()) {
            String like = "%" + AuditService.escapeLike(keyword.trim()) + "%";
            sql.append(" AND (p.name LIKE ? ESCAPE '\\' OR p.code LIKE ? ESCAPE '\\' OR COALESCE(p.description,'') LIKE ? ESCAPE '\\')");
            args.add(like); args.add(like); args.add(like);
        }
        sql.append(" ORDER BY COALESCE(p.last_commit_date,p.update_date) DESC");
        List<Map<String, Object>> rows = jdbc.queryForList(sql.toString(), args.toArray());
        List<Map<String, Object>> result = new ArrayList<Map<String, Object>>();
        for (Map<String, Object> row : rows) {
            result.add(projectView(row, actor));
        }
        return result;
    }

    public Map<String, Object> create(AuthUser actor, String code, String name, String description, String defaultBranch) {
        return create(actor, code, name, description, defaultBranch, null);
    }

    public Map<String, Object> create(AuthUser actor, String code, String name, String description,
                                      String defaultBranch, String folderId) {
        String cleanCode = code == null ? "" : code.trim().toUpperCase();
        if (!CODE_PATTERN.matcher(cleanCode).matches()) {
            throw ApiException.badRequest("项目编码需为 2-32 位字母、数字、下划线或短横线");
        }
        if (name == null || name.trim().isEmpty()) throw ApiException.badRequest("项目名称不能为空");
        Long count = jdbc.queryForObject("SELECT COUNT(*) FROM sd_doc_project WHERE code=? AND del_flag=0",
                Long.class, cleanCode);
        if (count != null && count > 0) throw ApiException.conflict("项目编码已存在");
        String branch = normalizeBranch(defaultBranch);
        String folderKey = resolveProjectFolder(folderId, actor);
        String pmRoleId = String.valueOf(roles.defaultRoleByCode("PM").get("id"));
        String id = Ids.newId();
        String repoKey = Ids.newId();
        String commit = git.initRepository(repoKey, branch, actor);
        Timestamp now = now();
        try {
            latestFiles.initialize(repoKey);
            jdbc.update("INSERT INTO sd_doc_project(id,code,name,description,folder_id,owner_id,visibility,repo_key,default_branch," +
                            "repo_status,last_commit_id,last_commit_message,last_commit_date,create_by,create_date,update_by,update_date,del_flag) " +
                            "VALUES(?,?,?,?,?,?,'PRIVATE',?,?,'READY',?,?,?,?,?,?,?,0)",
                    id, cleanCode, name.trim(), clean(description), folderKey, actor.getId(), repoKey, branch,
                    commit, "chore: 初始化项目仓库", now, actor.getId(), now, actor.getId(), now);
            jdbc.update("INSERT INTO sd_doc_project_member(project_id,user_id,role_id,create_by,create_date,update_by,update_date,del_flag) " +
                            "VALUES(?,?,?,?,?,?,?,0)",
                    id, actor.getId(), pmRoleId, actor.getId(), now, actor.getId(), now);
        } catch (RuntimeException ex) {
            git.deleteRepository(repoKey);
            latestFiles.deleteProject(repoKey);
            throw ex;
        }
        audit.log(actor, "PROJECT_CREATE", id, "PROJECT", id, "创建项目 " + name.trim() + " 并初始化 Git 仓库", null, null);
        return get(id, actor);
    }

    public Map<String, Object> get(String id, AuthUser actor) {
        requirePermission(id, actor, "project:view");
        Map<String, Object> row = jdbc.queryForMap(
                "SELECT p.id,p.code,p.name,p.description,p.folder_id,p.owner_id,p.visibility,p.repo_key,p.default_branch," +
                        "p.repo_status,p.repo_size,p.last_commit_id,p.last_commit_message,p.last_commit_date," +
                        "p.create_date,p.update_date,u.name AS owner_name,u.avatar_color AS owner_color,pf.name AS folder_name," +
                        "(SELECT COUNT(*) FROM sd_doc_project_member m WHERE m.project_id=p.id AND m.del_flag=0) AS member_count," +
                        "(SELECT COUNT(*) FROM sd_doc_file f WHERE f.project_id=p.id AND f.del_flag=0) AS file_count " +
                        "FROM sd_doc_project p LEFT JOIN sd_doc_user u ON u.id=p.owner_id " +
                        "LEFT JOIN sd_doc_project_folder pf ON pf.id=p.folder_id WHERE p.id=? AND p.del_flag=0", id);
        return projectView(row, actor);
    }

    public Map<String, Object> update(String id, AuthUser actor, String name, String description, String defaultBranch) {
        return update(id, actor, name, description, defaultBranch, null, false);
    }

    public Map<String, Object> update(String id, AuthUser actor, String name, String description,
                                      String defaultBranch, String folderId, boolean changeFolder) {
        requirePermission(id, actor, "project:update");
        Map<String, Object> current = requireProject(id);
        String branch = defaultBranch == null || defaultBranch.trim().isEmpty()
                ? String.valueOf(current.get("default_branch")) : normalizeBranch(defaultBranch);
        if (!branch.equals(String.valueOf(current.get("default_branch")))
                && git.resolveBranch(String.valueOf(current.get("repo_key")), branch) == null) {
            throw ApiException.badRequest("目标默认分支不存在");
        }
        String folderKey = current.get("folder_id") == null ? null : String.valueOf(current.get("folder_id"));
        if (changeFolder) {
            if (!actor.isAdmin()) throw ApiException.forbidden("仅系统管理员可以调整项目目录");
            folderKey = resolveProjectFolder(folderId, actor);
        }
        jdbc.update("UPDATE sd_doc_project SET name=?,description=?,folder_id=?,default_branch=?,update_by=?,update_date=? WHERE id=?",
                name == null || name.trim().isEmpty() ? current.get("name") : name.trim(),
                description == null ? current.get("description") : clean(description),
                folderKey, branch, actor.getId(), now(), id);
        audit.log(actor, "PROJECT_UPDATE", id, "PROJECT", id, "更新项目设置", null, null);
        return get(id, actor);
    }

    private String resolveProjectFolder(String rawFolderId, AuthUser actor) {
        if (rawFolderId == null || rawFolderId.trim().isEmpty() || "0".equals(rawFolderId.trim())) {
            return null;
        }
        if (actor == null || !actor.isAdmin()) {
            throw ApiException.forbidden("仅系统管理员可以指定项目目录");
        }
        String folderId = rawFolderId.trim();
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT id FROM sd_doc_project_folder WHERE id=? AND del_flag=0", folderId);
        if (rows.isEmpty()) throw ApiException.badRequest("项目目录不存在或已删除");
        return folderId;
    }

    public void delete(String id, AuthUser actor) {
        requirePermission(id, actor, "project:delete");
        Map<String, Object> project = requireProject(id);
        Long activeFiles = jdbc.queryForObject(
                "SELECT COUNT(*) FROM sd_doc_file WHERE project_id=? AND del_flag=0", Long.class, id);
        if (activeFiles != null && activeFiles > 0) {
            throw ApiException.badRequest("请先删除项目中的全部文件，再删除项目");
        }
        String repoKey = String.valueOf(project.get("repo_key"));
        git.deleteRepository(repoKey);
        latestFiles.deleteProject(repoKey);
        Timestamp now = now();
        jdbc.update("UPDATE sd_doc_project SET del_flag=1,repo_status='DELETED',update_by=?,update_date=? WHERE id=?",
                actor.getId(), now, id);
        jdbc.update("UPDATE sd_doc_project_member SET del_flag=1,update_date=? WHERE project_id=?", now, id);
        jdbc.update("UPDATE sd_doc_file SET del_flag=1,update_date=? WHERE project_id=?", now, id);
        jdbc.update("UPDATE sd_doc_folder SET del_flag=1,update_date=? WHERE project_id=?", now, id);
        jdbc.update("UPDATE sd_doc_share SET revoked_date=?,del_flag=1,update_date=? WHERE project_id=?", now, now, id);
        audit.log(actor, "PROJECT_DELETE", id, "PROJECT", id, "删除项目及 Git 仓库 " + project.get("name"), null, null);
    }

    public List<Map<String, Object>> members(String projectId, AuthUser actor) {
        requirePermission(projectId, actor, "project:view");
        return jdbc.queryForList(
                "SELECT m.user_id AS userId,m.role_id AS roleId,r.enname AS roleCode,r.name AS roleName," +
                        "r.is_sys AS isSys,m.create_date AS createDate,u.login_name AS loginName,u.name,u.email," +
                        "u.avatar_color AS avatarColor,u.login_flag AS loginFlag " +
                        "FROM sd_doc_project_member m JOIN sd_doc_user u ON u.id=m.user_id " +
                        "JOIN sd_doc_role r ON r.id=m.role_id " +
                        "WHERE m.project_id=? AND m.del_flag=0 AND u.del_flag=0 ORDER BY " +
                        "CASE r.enname WHEN 'PM' THEN 1 WHEN 'EDITOR' THEN 2 WHEN 'READER' THEN 3 ELSE 4 END, u.name",
                projectId);
    }

    public Map<String, Object> addOrUpdateMember(String projectId, AuthUser actor, String userId,
                                                  String loginName, String roleId, String roleCode) {
        requirePermission(projectId, actor, "project:member");
        String targetRoleId = resolveAssignableRole(roleId, roleCode);
        User found = userId != null && !userId.isEmpty() ? userService.findById(userId)
                : userService.findByLoginName(loginName == null ? "" : loginName.trim());
        if (found == null || !"0".equals(found.getLoginFlag())) throw ApiException.notFound("可用的用户不存在");
        List<Map<String, Object>> existing = jdbc.queryForList(
                "SELECT role_id,del_flag FROM sd_doc_project_member WHERE project_id=? AND user_id=?",
                projectId, found.getId());
        Timestamp now = now();
        if (existing.isEmpty()) {
            jdbc.update("INSERT INTO sd_doc_project_member(project_id,user_id,role_id,create_by,create_date,update_by,update_date,del_flag) " +
                            "VALUES(?,?,?,?,?,?,?,0)",
                    projectId, found.getId(), targetRoleId, actor.getId(), now, actor.getId(), now);
        } else {
            String oldRoleId = String.valueOf(existing.get(0).get("role_id"));
            guardLastPm(projectId, oldRoleId, targetRoleId);
            jdbc.update("UPDATE sd_doc_project_member SET role_id=?,del_flag=0,update_by=?,update_date=? " +
                            "WHERE project_id=? AND user_id=?", targetRoleId, actor.getId(), now, projectId, found.getId());
        }
        audit.log(actor, "MEMBER_SET", projectId, "MEMBER", found.getId(),
                "设置成员 " + found.getLoginName() + " 的项目角色", null, null);
        return members(projectId, actor).stream().filter(item -> found.getId().equals(item.get("userId"))).findFirst()
                .orElseThrow(() -> ApiException.notFound("成员不存在"));
    }

    public Map<String, Object> updateMember(String projectId, String userId, AuthUser actor, String roleId) {
        requirePermission(projectId, actor, "project:member");
        List<Map<String, Object>> existing = jdbc.queryForList(
                "SELECT role_id FROM sd_doc_project_member WHERE project_id=? AND user_id=? AND del_flag=0",
                projectId, userId);
        if (existing.isEmpty()) throw ApiException.notFound("项目成员不存在");
        String oldRoleId = String.valueOf(existing.get(0).get("role_id"));
        String targetRoleId = resolveAssignableRole(roleId, null);
        guardLastPm(projectId, oldRoleId, targetRoleId);
        jdbc.update("UPDATE sd_doc_project_member SET role_id=?,update_by=?,update_date=? " +
                "WHERE project_id=? AND user_id=? AND del_flag=0", targetRoleId, actor.getId(), now(), projectId, userId);
        audit.log(actor, "MEMBER_UPDATE", projectId, "MEMBER", userId, "调整成员项目角色", null, null);
        return members(projectId, actor).stream().filter(item -> userId.equals(item.get("userId"))).findFirst()
                .orElseThrow(() -> ApiException.notFound("成员不存在"));
    }

    public void removeMember(String projectId, String userId, AuthUser actor) {
        ProjectAccess access = requirePermission(projectId, actor, "project:member");
        if (access.userId.equals(userId)) throw ApiException.badRequest("不能移除当前登录账号");
        List<Map<String, Object>> existing = jdbc.queryForList(
                "SELECT role_id FROM sd_doc_project_member WHERE project_id=? AND user_id=? AND del_flag=0",
                projectId, userId);
        if (existing.isEmpty()) throw ApiException.notFound("项目成员不存在");
        guardLastPm(projectId, String.valueOf(existing.get(0).get("role_id")), null);
        jdbc.update("UPDATE sd_doc_project_member SET del_flag=1,update_by=?,update_date=? WHERE project_id=? AND user_id=?",
                actor.getId(), now(), projectId, userId);
        audit.log(actor, "MEMBER_REMOVE", projectId, "MEMBER", userId, "移除项目成员", null, null);
    }

    public ProjectAccess requirePermission(String projectId, AuthUser actor, String permission) {
        Map<String, Object> project = requireProject(projectId);
        if (!roles.hasProjectPermission(projectId, actor, permission)) {
            if (roles.memberRole(projectId, actor.getId()) == null && !actor.isAdmin()) {
                throw ApiException.forbidden("你不是该项目成员，无法访问项目资源");
            }
            throw ApiException.forbidden("当前项目角色缺少权限：" + permissionName(permission));
        }
        return buildAccess(project, actor, roles.effectivePermissions(projectId, actor));
    }

    public ProjectAccess requireAnyPermission(String projectId, AuthUser actor, String... permissions) {
        Map<String, Object> project = requireProject(projectId);
        if (!roles.hasAnyProjectPermission(projectId, actor, permissions)) {
            if (roles.memberRole(projectId, actor.getId()) == null && !actor.isAdmin()) {
                throw ApiException.forbidden("你不是该项目成员，无法访问项目资源");
            }
            throw ApiException.forbidden("当前项目角色无权执行该操作");
        }
        return buildAccess(project, actor, roles.effectivePermissions(projectId, actor));
    }

    public ProjectAccess requireAccess(String projectId, AuthUser actor, String level) {
        if ("READ".equals(level)) return requirePermission(projectId, actor, "project:view");
        if ("EDIT".equals(level)) {
            return requireAnyPermission(projectId, actor, "file:upload", "file:update", "file:delete", "file:restore");
        }
        return requireAnyPermission(projectId, actor, "project:update", "project:delete", "project:member");
    }

    public boolean canAccessRepo(String repoKey, AuthUser actor) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT id FROM sd_doc_project WHERE repo_key=? AND del_flag=0", repoKey);
        if (rows.isEmpty()) return false;
        return roles.hasProjectPermission(String.valueOf(rows.get(0).get("id")), actor, "project:view");
    }

    public Map<String, Object> findByRepoKey(String repoKey) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT * FROM sd_doc_project WHERE repo_key=? AND del_flag=0", repoKey);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public void updateRepoHead(String projectId, GitRepositoryService.CommitInfo info, long repoSize) {
        jdbc.update("UPDATE sd_doc_project SET last_commit_id=?,last_commit_message=?,last_commit_date=?," +
                        "repo_size=?,repo_status='READY',update_date=? WHERE id=?",
                info.sha, trim(info.message.trim(), 450), new Timestamp(info.timeMillis), repoSize, now(), projectId);
    }

    public void refreshRepoSize(String projectId, String repoKey) {
        try {
            jdbc.update("UPDATE sd_doc_project SET repo_size=? WHERE id=?", git.repoSize(repoKey), projectId);
        } catch (Exception ignored) {
        }
    }

    private ProjectAccess buildAccess(Map<String, Object> project, AuthUser actor, List<String> permissions) {
        String projectId = String.valueOf(project.get("id"));
        Map<String, Object> role = roles.memberRole(projectId, actor.getId());
        String roleId = role == null ? "ADMIN" : String.valueOf(role.get("roleId"));
        String roleCode = role == null ? "ADMIN" : String.valueOf(role.get("roleCode"));
        String roleName = role == null ? "系统管理员" : String.valueOf(role.get("roleName"));
        return new ProjectAccess(projectId, actor.getId(), roleId, roleCode, roleName,
                String.valueOf(project.get("repo_key")), String.valueOf(project.get("default_branch")), permissions);
    }

    private Map<String, Object> projectView(Map<String, Object> row, AuthUser actor) {
        String projectId = String.valueOf(row.get("id"));
        Map<String, Object> role = actor.isAdmin() ? null : roles.memberRole(projectId, actor.getId());
        List<String> perms = actor.isAdmin() ? roles.allPermissionCodes() : roles.effectivePermissions(projectId, actor);
        Map<String, Object> view = new LinkedHashMap<String, Object>();
        view.put("id", projectId);
        view.put("code", row.get("code"));
        view.put("name", row.get("name"));
        view.put("description", row.get("description"));
        view.put("folderId", row.get("folder_id"));
        view.put("folderName", row.get("folder_name"));
        view.put("ownerId", row.get("owner_id"));
        view.put("ownerName", row.get("owner_name"));
        view.put("ownerColor", row.get("owner_color"));
        view.put("repoKey", row.get("repo_key"));
        view.put("defaultBranch", row.get("default_branch"));
        view.put("repoStatus", row.get("repo_status"));
        view.put("repoSize", row.get("repo_size"));
        view.put("lastCommitId", row.get("last_commit_id"));
        view.put("lastCommitMessage", row.get("last_commit_message"));
        view.put("lastCommitDate", row.get("last_commit_date"));
        view.put("createDate", row.get("create_date"));
        view.put("updateDate", row.get("update_date"));
        view.put("memberCount", number(row.get("member_count")));
        view.put("fileCount", number(row.get("file_count")));
        view.put("currentRole", actor.isAdmin() ? "ADMIN" : (role == null ? null : role.get("roleCode")));
        view.put("currentRoleName", actor.isAdmin() ? "系统管理员" : (role == null ? "非成员" : role.get("roleName")));
        view.put("permissions", perms);
        view.put("canEdit", hasAny(perms, "file:upload", "file:update", "file:delete", "file:restore"));
        view.put("canManage", hasAny(perms, "project:update", "project:delete", "project:member"));
        return view;
    }

    private boolean hasAny(List<String> values, String... candidates) {
        for (String candidate : candidates) {
            if (values.contains(candidate)) return true;
        }
        return false;
    }

    private String resolveAssignableRole(String roleId, String roleCode) {
        String id;
        if (roleId != null && !roleId.trim().isEmpty()) {
            id = roleId.trim();
            List<String> ids = jdbc.queryForList(
                    "SELECT id FROM sd_doc_role WHERE id=? AND role_type='PROJECT' AND del_flag=0 AND useable='1'",
                    String.class, id);
            if (ids.isEmpty()) throw ApiException.badRequest("项目角色不存在或已停用");
        } else {
            String code = roleCode == null || roleCode.trim().isEmpty() ? "READER" : roleCode.trim().toUpperCase();
            id = String.valueOf(roles.defaultRoleByCode(code).get("id"));
        }
        return id;
    }

    private void guardLastPm(String projectId, String oldRoleId, String newRoleId) {
        String pmId = String.valueOf(roles.defaultRoleByCode("PM").get("id"));
        if (!pmId.equals(oldRoleId) || pmId.equals(newRoleId)) return;
        Long count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM sd_doc_project_member WHERE project_id=? AND role_id=? AND del_flag=0",
                Long.class, projectId, pmId);
        if (count != null && count <= 1) throw ApiException.badRequest("项目至少需要保留一名 PM");
    }

    private Map<String, Object> requireProject(String id) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT * FROM sd_doc_project WHERE id=? AND del_flag=0", id);
        if (rows.isEmpty()) throw ApiException.notFound("项目不存在或已删除");
        return rows.get(0);
    }

    private String permissionName(String code) {
        for (Map<String, Object> item : roles.catalog()) {
            if (code.equals(item.get("code"))) return String.valueOf(item.get("name"));
        }
        return code;
    }

    private String normalizeBranch(String raw) {
        String value = raw == null || raw.trim().isEmpty() ? "master" : raw.trim();
        if (!BRANCH_PATTERN.matcher(value).matches() || value.contains("..") || value.startsWith("/")
                || value.endsWith("/") || value.endsWith(".lock")) {
            throw ApiException.badRequest("默认分支名称不合法");
        }
        return value;
    }

    private long number(Object value) {
        return value instanceof Number ? ((Number) value).longValue() : 0L;
    }

    private String clean(String value) {
        return value == null || value.trim().isEmpty() ? null : trim(value.trim(), 590);
    }

    private String trim(String value, int max) {
        if (value == null) return null;
        return value.length() <= max ? value : value.substring(0, max);
    }

    private Timestamp now() {
        return new Timestamp(System.currentTimeMillis());
    }

    public static final class ProjectAccess {
        public final String projectId;
        public final String userId;
        public final String roleId;
        public final String memberRole;
        public final String roleName;
        public final String repoKey;
        public final String defaultBranch;
        public final List<String> permissions;

        public ProjectAccess(String projectId, String userId, String roleId, String memberRole,
                             String roleName, String repoKey, String defaultBranch, List<String> permissions) {
            this.projectId = projectId;
            this.userId = userId;
            this.roleId = roleId;
            this.memberRole = memberRole;
            this.roleName = roleName;
            this.repoKey = repoKey;
            this.defaultBranch = defaultBranch;
            this.permissions = permissions;
        }
    }
}
