package com.litedoc.web;

import com.litedoc.common.ApiResponse;
import com.litedoc.common.PageResult;
import com.litedoc.security.AuthUser;
import com.litedoc.security.SecurityUtils;
import com.litedoc.service.AuditService;
import com.litedoc.service.ProjectService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/sd/api")
public class DashboardController {
    private final ProjectService projects;
    private final JdbcTemplate jdbc;

    public DashboardController(ProjectService projects, JdbcTemplate jdbc) {
        this.projects = projects;
        this.jdbc = jdbc;
    }

    @GetMapping("/dashboard")
    public ApiResponse<Map<String, Object>> dashboard() {
        AuthUser actor = SecurityUtils.current();
        List<Map<String, Object>> accessible = projects.listAccessible(actor, null);
        List<String> ids = new ArrayList<String>();
        long repoSize = 0;
        for (Map<String, Object> project : accessible) {
            ids.add(String.valueOf(project.get("id")));
            Object size = project.get("repoSize");
            if (size instanceof Number) repoSize += ((Number) size).longValue();
        }
        Map<String, Object> result = new LinkedHashMap<String, Object>();
        result.put("projectCount", accessible.size());
        result.put("fileCount", countFiles(ids));
        result.put("repoSize", repoSize);
        result.put("activeShares", activeShares(actor));
        result.put("recentProjects", accessible.subList(0, Math.min(5, accessible.size())));
        result.put("recentDocuments", recentDocuments(ids));
        result.put("typeDistribution", typeDistribution(ids));
        result.put("recentCommits", recentCommits(accessible));
        return ApiResponse.ok(result);
    }

    @GetMapping("/search")
    public ApiResponse<PageResult<Map<String, Object>>> search(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String extension,
            @RequestParam(required = false) String projectId,
            @RequestParam(required = false) String dateFrom,
            @RequestParam(required = false) String dateTo,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        AuthUser actor = SecurityUtils.current();
        List<Map<String, Object>> accessible = projects.listAccessible(actor, null);
        List<String> ids = new ArrayList<String>();
        for (Map<String, Object> project : accessible) {
            if (projectId == null || projectId.trim().isEmpty() || projectId.equals(project.get("id"))) {
                ids.add(String.valueOf(project.get("id")));
            }
        }
        int safePage = Math.max(1, page);
        int safeSize = Math.min(100, Math.max(1, size));
        if (ids.isEmpty()) return ApiResponse.ok(new PageResult<Map<String, Object>>(
                Collections.<Map<String, Object>>emptyList(), 0, safePage, safeSize));
        StringBuilder where = new StringBuilder(" WHERE f.del_flag=0 AND f.project_id IN (" +
                String.join(",", Collections.nCopies(ids.size(), "?")) + ")");
        List<Object> args = new ArrayList<Object>(ids);
        if (q != null && !q.trim().isEmpty()) {
            String like = "%" + AuditService.escapeLike(q.trim()) + "%";
            where.append(" AND (f.name LIKE ? ESCAPE '\\' OR f.file_name LIKE ? ESCAPE '\\' " +
                    "OR COALESCE(f.description,'') LIKE ? ESCAPE '\\' OR COALESCE(f.tags,'') LIKE ? ESCAPE '\\' " +
                    "OR COALESCE(f.extracted_text,'') LIKE ? ESCAPE '\\')");
            for (int i = 0; i < 5; i++) args.add(like);
        }
        if (extension != null && !extension.trim().isEmpty()) {
            where.append(" AND f.extension=?");
            args.add(extension.trim().toLowerCase());
        }
        if (dateFrom != null && !dateFrom.trim().isEmpty()) {
            where.append(" AND f.update_date>=?");
            args.add(dateFrom.trim() + " 00:00:00");
        }
        if (dateTo != null && !dateTo.trim().isEmpty()) {
            where.append(" AND f.update_date<=?");
            args.add(dateTo.trim() + " 23:59:59");
        }
        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM sd_doc_file f" + where, Long.class, args.toArray());
        List<Object> queryArgs = new ArrayList<Object>(args);
        queryArgs.add(safeSize);
        queryArgs.add((safePage - 1) * safeSize);
        List<Map<String, Object>> items = jdbc.queryForList(
                "SELECT f.id,f.project_id AS projectId,p.name AS projectName,p.code AS projectCode,f.name," +
                        "f.file_name AS fileName,f.path,f.extension,f.size_bytes AS sizeBytes," +
                        "f.current_version_no AS currentVersionNo,f.description,f.tags,f.extracted_text AS body," +
                        "f.update_date AS updateDate,u.name AS updaterName " +
                        "FROM sd_doc_file f JOIN sd_doc_project p ON p.id=f.project_id " +
                        "LEFT JOIN sd_doc_user u ON u.id=f.update_by" + where +
                        " ORDER BY f.update_date DESC LIMIT ? OFFSET ?", queryArgs.toArray());
        for (Map<String, Object> item : items) {
            Object body = item.remove("body");
            item.put("snippet", snippet(body == null ? "" : String.valueOf(body), q));
        }
        return ApiResponse.ok(new PageResult<Map<String, Object>>(items, total == null ? 0 : total,
                safePage, safeSize));
    }

    private long countFiles(List<String> ids) {
        if (ids.isEmpty()) return 0;
        Long count = jdbc.queryForObject("SELECT COUNT(*) FROM sd_doc_file WHERE del_flag=0 AND project_id IN (" +
                String.join(",", Collections.nCopies(ids.size(), "?")) + ")", Long.class, ids.toArray());
        return count == null ? 0 : count;
    }

    private long activeShares(AuthUser actor) {
        Long count;
        String base = "SELECT COUNT(*) FROM sd_doc_share WHERE del_flag=0 AND revoked_date IS NULL " +
                "AND (expire_date IS NULL OR expire_date > datetime('now','localtime'))";
        if (actor.isAdmin()) count = jdbc.queryForObject(base, Long.class);
        else count = jdbc.queryForObject(base + " AND create_by=?", Long.class, actor.getId());
        return count == null ? 0 : count;
    }

    private List<Map<String, Object>> recentDocuments(List<String> ids) {
        if (ids.isEmpty()) return Collections.emptyList();
        return jdbc.queryForList(
                "SELECT f.id,f.project_id AS projectId,p.name AS projectName,f.name,f.file_name AS fileName," +
                        "f.path,f.extension,f.size_bytes AS sizeBytes,f.current_version_no AS currentVersionNo," +
                        "f.update_date AS updateDate,u.name AS updaterName " +
                        "FROM sd_doc_file f JOIN sd_doc_project p ON p.id=f.project_id " +
                        "LEFT JOIN sd_doc_user u ON u.id=f.update_by WHERE f.del_flag=0 AND f.project_id IN (" +
                        String.join(",", Collections.nCopies(ids.size(), "?")) + ") " +
                        "ORDER BY f.update_date DESC LIMIT 8", ids.toArray());
    }

    private List<Map<String, Object>> typeDistribution(List<String> ids) {
        if (ids.isEmpty()) return Collections.emptyList();
        return jdbc.queryForList(
                "SELECT CASE WHEN extension='' THEN 'other' ELSE extension END AS extension,COUNT(*) AS count," +
                        "SUM(size_bytes) AS sizeBytes FROM sd_doc_file WHERE del_flag=0 AND project_id IN (" +
                        String.join(",", Collections.nCopies(ids.size(), "?")) + ") GROUP BY extension ORDER BY count DESC LIMIT 8",
                ids.toArray());
    }

    private List<Map<String, Object>> recentCommits(List<Map<String, Object>> projects) {
        List<Map<String, Object>> result = new ArrayList<Map<String, Object>>();
        for (Map<String, Object> project : projects) {
            if (project.get("lastCommitId") == null) continue;
            Map<String, Object> item = new LinkedHashMap<String, Object>();
            item.put("projectId", project.get("id"));
            item.put("projectName", project.get("name"));
            item.put("sha", project.get("lastCommitId"));
            item.put("message", project.get("lastCommitMessage"));
            item.put("date", project.get("lastCommitDate"));
            result.add(item);
        }
        result.sort((a, b) -> String.valueOf(b.get("date")).compareTo(String.valueOf(a.get("date"))));
        return result.subList(0, Math.min(6, result.size()));
    }

    private String snippet(String body, String keyword) {
        String compact = body.replaceAll("\\s+", " ").trim();
        if (compact.isEmpty()) return "";
        if (keyword == null || keyword.trim().isEmpty()) {
            return compact.length() <= 120 ? compact : compact.substring(0, 120) + "...";
        }
        int index = compact.toLowerCase().indexOf(keyword.trim().toLowerCase());
        if (index < 0) return compact.length() <= 120 ? compact : compact.substring(0, 120) + "...";
        int start = Math.max(0, index - 40);
        int end = Math.min(compact.length(), index + keyword.trim().length() + 80);
        return (start > 0 ? "..." : "") + compact.substring(start, end) + (end < compact.length() ? "..." : "");
    }
}
