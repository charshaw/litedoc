package com.litedoc.service;

import com.litedoc.common.ApiException;
import com.litedoc.security.AuthUser;
import com.litedoc.util.FileNames;
import com.litedoc.util.Ids;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
public class ProjectFolderService {
    private final JdbcTemplate jdbc;
    private final ProjectService projects;
    private final AuditService audit;

    public ProjectFolderService(JdbcTemplate jdbc, ProjectService projects, AuditService audit) {
        this.jdbc = jdbc;
        this.projects = projects;
        this.audit = audit;
    }

    public List<Map<String, Object>> tree(AuthUser actor) {
        List<Map<String, Object>> folders = jdbc.queryForList(
                "SELECT id,parent_id AS parentId,parent_ids AS parentIds,name,path,sort," +
                        "create_date AS createDate,update_date AS updateDate " +
                        "FROM sd_doc_project_folder WHERE del_flag=0 ORDER BY path");
        Map<String, Long> directCounts = new HashMap<String, Long>();
        if (actor.isAdmin()) {
            List<Map<String, Object>> counts = jdbc.queryForList(
                    "SELECT folder_id AS folderId,COUNT(*) AS count FROM sd_doc_project " +
                            "WHERE del_flag=0 AND folder_id IS NOT NULL AND folder_id<>'' GROUP BY folder_id");
            for (Map<String, Object> row : counts) {
                directCounts.put(String.valueOf(row.get("folderId")), number(row.get("count")));
            }
        } else {
            for (Map<String, Object> project : projects.listAccessible(actor, null)) {
                Object folderId = project.get("folderId");
                if (folderId != null && !String.valueOf(folderId).isEmpty() && !"0".equals(String.valueOf(folderId))) {
                    String key = String.valueOf(folderId);
                    directCounts.put(key, directCounts.containsKey(key) ? directCounts.get(key) + 1L : 1L);
                }
            }
        }

        Map<String, Long> totals = new HashMap<String, Long>(directCounts);
        for (Map<String, Object> folder : folders) {
            totals.putIfAbsent(String.valueOf(folder.get("id")), 0L);
        }
        List<Map<String, Object>> byDepth = new ArrayList<Map<String, Object>>(folders);
        byDepth.sort((a, b) -> Integer.compare(depth(String.valueOf(b.get("path"))), depth(String.valueOf(a.get("path")))));
        for (Map<String, Object> folder : byDepth) {
            String id = String.valueOf(folder.get("id"));
            String parentId = String.valueOf(folder.get("parentId"));
            long total = totals.containsKey(id) ? totals.get(id) : 0L;
            if (!"0".equals(parentId) && totals.containsKey(parentId)) {
                totals.put(parentId, totals.get(parentId) + total);
            }
        }

        Set<String> parents = new HashSet<String>();
        for (Map<String, Object> folder : folders) {
            parents.add(String.valueOf(folder.get("parentId")));
        }
        List<Map<String, Object>> result = new ArrayList<Map<String, Object>>();
        for (Map<String, Object> folder : folders) {
            String id = String.valueOf(folder.get("id"));
            long direct = directCounts.containsKey(id) ? directCounts.get(id) : 0L;
            long total = totals.containsKey(id) ? totals.get(id) : direct;
            if (!actor.isAdmin() && total <= 0) {
                continue;
            }
            Map<String, Object> view = new LinkedHashMap<String, Object>(folder);
            view.put("directProjectCount", direct);
            view.put("projectCount", total);
            view.put("hasChildren", parents.contains(id));
            result.add(view);
        }
        return result;
    }

    @Transactional
    public Map<String, Object> create(AuthUser actor, String rawName, String parentId) {
        requireAdmin(actor);
        String name = FileNames.cleanFolderName(rawName);
        String parentKey = normalizeParent(parentId);
        Map<String, Object> parent = requireParent(parentKey);
        String parentPath = parent == null ? "" : String.valueOf(parent.get("path"));
        String parentIds = parent == null ? "0," : String.valueOf(parent.get("parent_ids")) + parent.get("id") + ",";
        String path = FileNames.joinPath(parentPath, name);
        ensurePathAvailable(path, null);
        String id = Ids.newId();
        Timestamp now = now();
        jdbc.update("INSERT INTO sd_doc_project_folder(id,parent_id,parent_ids,name,path,sort," +
                        "create_by,create_date,update_by,update_date,del_flag) VALUES(?,?,?,?,?,0,?,?,?,?,0)",
                id, parentKey, parentIds, name, path, actor.getId(), now, actor.getId(), now);
        audit.log(actor, "PROJECT_FOLDER_CREATE", null, "PROJECT_FOLDER", id,
                "新建项目目录 " + path, null, null);
        return folderById(id);
    }

    @Transactional
    public Map<String, Object> update(AuthUser actor, String id, String rawName, String parentId) {
        requireAdmin(actor);
        Map<String, Object> folder = requireFolder(id);
        String oldPath = String.valueOf(folder.get("path"));
        String newName = rawName == null || rawName.trim().isEmpty()
                ? String.valueOf(folder.get("name")) : FileNames.cleanFolderName(rawName);
        String parentKey = parentId == null ? String.valueOf(folder.get("parent_id")) : normalizeParent(parentId);
        if (id.equals(parentKey)) throw ApiException.badRequest("目录不能移动到自身");
        Map<String, Object> parent = requireParent(parentKey);
        if (parent != null) {
            String parentPath = String.valueOf(parent.get("path"));
            if (parentPath.equals(oldPath) || parentPath.startsWith(oldPath + "/")) {
                throw ApiException.badRequest("目录不能移动到自己的子目录中");
            }
        }
        String parentPath = parent == null ? "" : String.valueOf(parent.get("path"));
        String newRootPath = FileNames.joinPath(parentPath, newName);
        if (newRootPath.equals(oldPath)) {
            return folderById(id);
        }
        ensurePathAvailable(newRootPath, id);
        List<Map<String, Object>> subFolders = jdbc.queryForList(
                "SELECT * FROM sd_doc_project_folder WHERE del_flag=0 AND (path=? OR path LIKE ?) ORDER BY path",
                oldPath, oldPath + "/%");
        Timestamp now = now();
        String newParentIds = parent == null ? "0," : String.valueOf(parent.get("parent_ids")) + parentKey + ",";
        String oldChildPrefix = String.valueOf(folder.get("parent_ids")) + id + ",";
        String newChildPrefix = newParentIds + id + ",";
        jdbc.update("UPDATE sd_doc_project_folder SET name=?,path=?,parent_id=?,parent_ids=?," +
                        "update_by=?,update_date=? WHERE id=?",
                newName, newRootPath, parentKey, newParentIds, actor.getId(), now, id);
        for (Map<String, Object> sub : subFolders) {
            String subId = String.valueOf(sub.get("id"));
            if (id.equals(subId)) continue;
            String subOldPath = String.valueOf(sub.get("path"));
            String subNewPath = newRootPath + subOldPath.substring(oldPath.length());
            String parentIdsValue = String.valueOf(sub.get("parent_ids"));
            if (parentIdsValue.startsWith(oldChildPrefix)) {
                parentIdsValue = newChildPrefix + parentIdsValue.substring(oldChildPrefix.length());
            }
            jdbc.update("UPDATE sd_doc_project_folder SET path=?,parent_ids=?,update_by=?,update_date=? WHERE id=?",
                    subNewPath, parentIdsValue, actor.getId(), now, subId);
        }
        audit.log(actor, "PROJECT_FOLDER_UPDATE", null, "PROJECT_FOLDER", id,
                "调整项目目录 " + oldPath + " -> " + newRootPath, null, null);
        return folderById(id);
    }

    @Transactional
    public void delete(AuthUser actor, String id) {
        requireAdmin(actor);
        Map<String, Object> folder = requireFolder(id);
        Long children = jdbc.queryForObject(
                "SELECT COUNT(*) FROM sd_doc_project_folder WHERE parent_id=? AND del_flag=0", Long.class, id);
        if (children != null && children > 0) {
            throw ApiException.badRequest("请先删除或移走子目录");
        }
        Long assigned = jdbc.queryForObject(
                "SELECT COUNT(*) FROM sd_doc_project WHERE folder_id=? AND del_flag=0", Long.class, id);
        if (assigned != null && assigned > 0) {
            throw ApiException.badRequest("目录下仍有项目，请先移动项目");
        }
        Timestamp now = now();
        jdbc.update("UPDATE sd_doc_project_folder SET del_flag=1,update_by=?,update_date=? WHERE id=?",
                actor.getId(), now, id);
        audit.log(actor, "PROJECT_FOLDER_DELETE", null, "PROJECT_FOLDER", id,
                "删除项目目录 " + folder.get("path"), null, null);
    }

    private Map<String, Object> requireFolder(String id) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT * FROM sd_doc_project_folder WHERE id=? AND del_flag=0", id);
        if (rows.isEmpty()) throw ApiException.notFound("项目目录不存在");
        return rows.get(0);
    }

    private Map<String, Object> requireParent(String parentId) {
        if ("0".equals(parentId)) return null;
        return requireFolder(parentId);
    }

    private Map<String, Object> folderById(String id) {
        Map<String, Object> row = requireFolder(id);
        Map<String, Object> view = new LinkedHashMap<String, Object>();
        view.put("id", row.get("id"));
        view.put("parentId", row.get("parent_id"));
        view.put("parentIds", row.get("parent_ids"));
        view.put("name", row.get("name"));
        view.put("path", row.get("path"));
        view.put("sort", row.get("sort"));
        view.put("createDate", row.get("create_date"));
        view.put("updateDate", row.get("update_date"));
        return view;
    }

    private void ensurePathAvailable(String path, String excludeId) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT id FROM sd_doc_project_folder WHERE path=? AND del_flag=0", path);
        for (Map<String, Object> row : rows) {
            if (excludeId == null || !excludeId.equals(row.get("id"))) {
                throw ApiException.conflict("同名项目目录已存在: " + path);
            }
        }
    }

    private String normalizeParent(String parentId) {
        return parentId == null || parentId.trim().isEmpty() ? "0" : parentId.trim();
    }

    private void requireAdmin(AuthUser actor) {
        if (actor == null || !actor.isAdmin()) {
            throw ApiException.forbidden("仅系统管理员可以维护项目目录");
        }
    }

    private int depth(String path) {
        return path == null || path.isEmpty() ? 0 : path.split("/").length;
    }

    private long number(Object value) {
        return value instanceof Number ? ((Number) value).longValue() : 0L;
    }

    private Timestamp now() {
        return new Timestamp(System.currentTimeMillis());
    }
}
