package com.litedoc.service;

import com.litedoc.common.PageResult;
import com.litedoc.security.AuthUser;
import com.litedoc.util.Ids;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Service
public class AuditService {
    private final JdbcTemplate jdbc;

    public AuditService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void log(AuthUser user, String action, String projectId, String targetType,
                    String targetId, String detail, String ip, String path) {
        Timestamp now = new Timestamp(System.currentTimeMillis());
        jdbc.update("INSERT INTO sd_doc_audit_log(id,user_id,login_name,action,project_id,target_type,target_id," +
                        "detail,ip_address,request_path,create_date) VALUES(?,?,?,?,?,?,?,?,?,?,?)",
                Ids.newId(), user == null ? null : user.getId(), user == null ? "anonymous" : user.getLoginName(),
                action, projectId, targetType, targetId, trim(detail, 900), ip, trim(path, 240), now);
    }

    public PageResult<Map<String, Object>> page(String action, String keyword, String projectId,
                                                int page, int size) {
        int safePage = Math.max(1, page);
        int safeSize = Math.min(100, Math.max(1, size));
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        List<Object> args = new ArrayList<Object>();
        if (action != null && !action.trim().isEmpty()) {
            where.append(" AND a.action=?");
            args.add(action.trim());
        }
        if (keyword != null && !keyword.trim().isEmpty()) {
            where.append(" AND (a.login_name LIKE ? ESCAPE '\\' OR a.detail LIKE ? ESCAPE '\\' OR a.project_id IN " +
                    "(SELECT id FROM sd_doc_project WHERE name LIKE ? ESCAPE '\\'))");
            String like = "%" + escapeLike(keyword.trim()) + "%";
            args.add(like);
            args.add(like);
            args.add(like);
        }
        if (projectId != null && !projectId.trim().isEmpty()) {
            where.append(" AND a.project_id=?");
            args.add(projectId.trim());
        }
        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM sd_doc_audit_log a" + where, Long.class, args.toArray());
        List<Object> queryArgs = new ArrayList<Object>(args);
        queryArgs.add(safeSize);
        queryArgs.add((safePage - 1) * safeSize);
        List<Map<String, Object>> items = jdbc.queryForList(
                "SELECT a.id, a.user_id AS userId, a.login_name AS loginName, a.action, a.project_id AS projectId, " +
                        "p.name AS projectName, a.target_type AS targetType, a.target_id AS targetId, a.detail, " +
                        "a.ip_address AS ipAddress, a.request_path AS requestPath, a.create_date AS createDate " +
                        "FROM sd_doc_audit_log a LEFT JOIN sd_doc_project p ON p.id=a.project_id" + where +
                        " ORDER BY a.create_date DESC LIMIT ? OFFSET ?", queryArgs.toArray());
        return new PageResult<Map<String, Object>>(items, total == null ? 0 : total, safePage, safeSize);
    }

    public static String escapeLike(String input) {
        return input.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private String trim(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }
}

