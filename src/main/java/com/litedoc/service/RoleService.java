package com.litedoc.service;

import com.litedoc.common.ApiException;
import com.litedoc.security.AuthUser;
import com.litedoc.util.Ids;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

@Service
public class RoleService {
    private static final Pattern CODE_PATTERN = Pattern.compile("^[A-Z][A-Z0-9_]{1,31}$");

    private final JdbcTemplate jdbc;
    private final AuditService audit;
    private final List<Map<String, Object>> permissions;

    public RoleService(JdbcTemplate jdbc, AuditService audit) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.permissions = buildCatalog();
    }

    public List<Map<String, Object>> catalog() {
        return permissions;
    }

    public List<String> allPermissionCodes() {
        List<String> codes = new ArrayList<String>();
        for (Map<String, Object> p : permissions) codes.add(String.valueOf(p.get("code")));
        return codes;
    }

    public List<Map<String, Object>> listRoles() {
        List<Map<String, Object>> roles = jdbc.queryForList(
                "SELECT r.id,r.name,r.enname AS code,r.role_type AS roleType,r.useable,r.is_sys AS isSys," +
                        "r.remarks,r.create_date AS createDate,r.update_date AS updateDate," +
                        "(SELECT COUNT(*) FROM sd_doc_project_member m WHERE m.role_id=r.id AND m.del_flag=0) AS memberCount " +
                        "FROM sd_doc_role r WHERE r.role_type='PROJECT' AND r.del_flag=0 ORDER BY " +
                        "CASE r.enname WHEN 'PM' THEN 1 WHEN 'EDITOR' THEN 2 WHEN 'READER' THEN 3 ELSE 4 END, r.name");
        for (Map<String, Object> role : roles) {
            role.put("permissionCodes", permissionsForRole(String.valueOf(role.get("id"))));
            role.put("useable", bool(role.get("useable")));
            role.put("isSys", bool(role.get("isSys")));
        }
        return roles;
    }

    @Transactional
    public Map<String, Object> createRole(AuthUser actor, String name, String code, List<String> permissionCodes,
                                          Boolean useable) {
        String cleanName = cleanName(name);
        String cleanCode = cleanCode(code);
        ensureCodeAvailable(cleanCode, null);
        String id = Ids.newId();
        Timestamp now = now();
        jdbc.update("INSERT INTO sd_doc_role(id,name,enname,role_type,useable,is_sys,create_by,create_date,update_by,update_date,del_flag) " +
                        "VALUES(?,?,?,'PROJECT',?, '0',?,?,?,?,0)",
                id, cleanName, cleanCode, useable == null || useable ? "1" : "0",
                actor.getId(), now, actor.getId(), now);
        replacePermissions(id, permissionCodes, actor.getId());
        audit.log(actor, "ROLE_CREATE", null, "ROLE", id, "新增项目角色 " + cleanName + " (" + cleanCode + ")", null, null);
        return roleById(id);
    }

    @Transactional
    public Map<String, Object> updateRole(AuthUser actor, String id, String name, String code,
                                          List<String> permissionCodes, String useable) {
        Map<String, Object> role = requireRole(id);
        String cleanName = name == null || name.trim().isEmpty() ? String.valueOf(role.get("name")) : cleanName(name);
        String cleanCode = code == null || code.trim().isEmpty() ? String.valueOf(role.get("enname")) : cleanCode(code);
        ensureCodeAvailable(cleanCode, id);
        String enabled = useable == null ? String.valueOf(role.get("useable")) : (bool(useable) ? "1" : "0");
        Timestamp now = now();
        jdbc.update("UPDATE sd_doc_role SET name=?,enname=?,useable=?,update_by=?,update_date=? WHERE id=?",
                cleanName, cleanCode, enabled, actor.getId(), now, id);
        if (permissionCodes != null) {
            replacePermissions(id, permissionCodes, actor.getId());
        }
        audit.log(actor, "ROLE_UPDATE", null, "ROLE", id, "修改角色 " + cleanName + " 及授权", null, null);
        return roleById(id);
    }

    @Transactional
    public void deleteRole(AuthUser actor, String id) {
        Map<String, Object> role = requireRole(id);
        if (bool(role.get("is_sys"))) {
            throw ApiException.badRequest("内置角色不能删除，可以停用或调整权限");
        }
        Long count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM sd_doc_project_member WHERE role_id=? AND del_flag=0", Long.class, id);
        if (count != null && count > 0) {
            throw ApiException.conflict("该角色仍被 " + count + " 个项目成员使用，不能删除");
        }
        jdbc.update("UPDATE sd_doc_role SET del_flag=1,useable='0',update_by=?,update_date=? WHERE id=?",
                actor.getId(), now(), id);
        audit.log(actor, "ROLE_DELETE", null, "ROLE", id, "删除自定义角色 " + role.get("name"), null, null);
    }

    public boolean hasProjectPermission(String projectId, AuthUser actor, String permission) {
        if (actor == null) return false;
        if (actor.isAdmin()) return true;
        Long count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM sd_doc_project_member m " +
                        "JOIN sd_doc_role r ON r.id=m.role_id AND r.del_flag=0 AND r.useable='1' " +
                        "JOIN sd_doc_role_permission rp ON rp.role_id=r.id AND rp.del_flag=0 " +
                        "WHERE m.project_id=? AND m.user_id=? AND m.del_flag=0 AND rp.permission_code=?",
                Long.class, projectId, actor.getId(), permission);
        return count != null && count > 0;
    }

    public boolean hasAnyProjectPermission(String projectId, AuthUser actor, String... permissionCodes) {
        for (String code : permissionCodes) {
            if (hasProjectPermission(projectId, actor, code)) return true;
        }
        return false;
    }

    public List<String> effectivePermissions(String projectId, AuthUser actor) {
        if (actor.isAdmin()) return allPermissionCodes();
        return jdbc.queryForList(
                "SELECT DISTINCT rp.permission_code FROM sd_doc_project_member m " +
                        "JOIN sd_doc_role r ON r.id=m.role_id AND r.del_flag=0 AND r.useable='1' " +
                        "JOIN sd_doc_role_permission rp ON rp.role_id=r.id AND rp.del_flag=0 " +
                        "WHERE m.project_id=? AND m.user_id=? AND m.del_flag=0 ORDER BY rp.permission_code",
                String.class, projectId, actor.getId());
    }

    public Map<String, Object> memberRole(String projectId, String userId) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT r.id AS roleId,r.enname AS roleCode,r.name AS roleName,r.is_sys AS isSys,r.useable AS useable " +
                        "FROM sd_doc_project_member m JOIN sd_doc_role r ON r.id=m.role_id " +
                        "WHERE m.project_id=? AND m.user_id=? AND m.del_flag=0 AND r.del_flag=0 "
                        + "LIMIT 1", projectId, userId);
        if (rows.isEmpty()) return null;
        Map<String, Object> role = rows.get(0);
        role.put("isSys", bool(role.get("isSys")));
        role.put("useable", bool(role.get("useable")));
        role.put("permissions", effectivePermissions(projectId,
                new AuthUser(userId, "", "", null, null, null, "USER")));
        return role;
    }

    public Map<String, Object> defaultRoleByCode(String code) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT id,name,enname AS code FROM sd_doc_role WHERE enname=? AND role_type='PROJECT' " +
                        "AND del_flag=0 AND useable='1'", code);
        if (rows.isEmpty()) throw ApiException.badRequest("内置角色 " + code + " 不存在或已停用");
        return rows.get(0);
    }

    private Map<String, Object> roleById(String id) {
        for (Map<String, Object> role : listRoles()) {
            if (id.equals(role.get("id"))) return role;
        }
        throw ApiException.notFound("角色不存在");
    }

    private Map<String, Object> requireRole(String id) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT * FROM sd_doc_role WHERE id=? AND role_type='PROJECT' AND del_flag=0", id);
        if (rows.isEmpty()) throw ApiException.notFound("项目角色不存在");
        return rows.get(0);
    }

    private List<String> permissionsForRole(String roleId) {
        return jdbc.queryForList(
                "SELECT permission_code FROM sd_doc_role_permission WHERE role_id=? AND del_flag=0 ORDER BY permission_code",
                String.class, roleId);
    }

    private void replacePermissions(String roleId, List<String> codes, String actorId) {
        Timestamp now = now();
        jdbc.update("DELETE FROM sd_doc_role_permission WHERE role_id=?", roleId);
        if (codes == null) return;
        Set<String> valid = new LinkedHashSet<String>(allPermissionCodes());
        for (String raw : codes) {
            String code = raw == null ? "" : raw.trim();
            if (!valid.contains(code)) throw ApiException.badRequest("未知权限点: " + code);
            jdbc.update("INSERT INTO sd_doc_role_permission(role_id,permission_code,create_by,create_date,update_by,update_date,del_flag) " +
                            "VALUES(?,?,?,?,?,?,0)", roleId, code, actorId, now, actorId, now);
        }
    }

    private void ensureCodeAvailable(String code, String excludeId) {
        List<String> ids = jdbc.queryForList(
                "SELECT id FROM sd_doc_role WHERE enname=? AND del_flag=0", String.class, code);
        for (String id : ids) {
            if (!id.equals(excludeId)) throw ApiException.conflict("角色编码已存在: " + code);
        }
    }

    private String cleanName(String value) {
        if (value == null || value.trim().isEmpty()) throw ApiException.badRequest("角色名称不能为空");
        String name = value.trim();
        if (name.length() > 50) throw ApiException.badRequest("角色名称不能超过 50 个字符");
        return name;
    }

    private String cleanCode(String value) {
        String code = value == null ? "" : value.trim().toUpperCase();
        if (!CODE_PATTERN.matcher(code).matches()) {
            throw ApiException.badRequest("角色编码需为 2-32 位大写字母、数字或下划线，且以字母开头");
        }
        return code;
    }

    private boolean bool(Object value) {
        if (value instanceof Boolean) return (Boolean) value;
        if (value instanceof Number) return ((Number) value).intValue() != 0;
        return value != null && ("1".equals(String.valueOf(value)) || "true".equalsIgnoreCase(String.valueOf(value)));
    }

    private Timestamp now() {
        return new Timestamp(System.currentTimeMillis());
    }

    private List<Map<String, Object>> buildCatalog() {
        List<Map<String, Object>> list = new ArrayList<Map<String, Object>>();
        list.add(permission("project:view", "查看项目", "项目", "浏览项目资料、成员和仓库"));
        list.add(permission("project:update", "修改项目", "项目", "修改项目名称、说明和默认分支"));
        list.add(permission("project:delete", "删除项目", "项目", "删除项目及对应 Git 仓库"));
        list.add(permission("project:member", "管理成员", "项目", "添加、调整和移除项目成员"));
        list.add(permission("file:view", "查看文件", "文件", "查看文件列表、详情、版本和预览"));
        list.add(permission("file:download", "下载文件", "文件", "下载当前或历史版本文件"));
        list.add(permission("file:upload", "上传文件", "文件", "向项目仓库上传新文档"));
        list.add(permission("file:update", "编辑文件", "文件", "上传新版本、重命名、移动和编辑元数据"));
        list.add(permission("file:delete", "删除文件", "文件", "删除文件和目录到回收站、彻底清理"));
        list.add(permission("file:restore", "恢复文件", "文件", "从版本历史或回收站恢复文件"));
        list.add(permission("share:manage", "管理分享", "协作", "创建和撤销文档分享链接"));
        list.add(permission("admin:user", "用户管理", "系统", "新增、编辑、启停用户和重置密码"));
        list.add(permission("admin:role", "角色管理", "系统", "新增角色并配置内置权限"));
        list.add(permission("admin:audit", "查看审计", "系统", "查看全局操作日志"));
        return Collections.unmodifiableList(list);
    }

    private Map<String, Object> permission(String code, String name, String group, String description) {
        Map<String, Object> item = new LinkedHashMap<String, Object>();
        item.put("code", code);
        item.put("name", name);
        item.put("group", group);
        item.put("description", description);
        return item;
    }
}
