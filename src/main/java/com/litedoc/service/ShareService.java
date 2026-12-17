package com.litedoc.service;

import com.litedoc.common.ApiException;
import com.litedoc.security.AuthUser;
import com.litedoc.security.JwtService;
import com.litedoc.util.Hashes;
import com.litedoc.util.Ids;
import io.jsonwebtoken.Claims;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class ShareService {
    private final JdbcTemplate jdbc;
    private final ProjectService projects;
    private final FileTreeService files;
    private final DocumentTextService textService;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final AuditService audit;

    public ShareService(JdbcTemplate jdbc, ProjectService projects, FileTreeService files,
                        DocumentTextService textService, PasswordEncoder passwordEncoder,
                        JwtService jwtService, AuditService audit) {
        this.jdbc = jdbc;
        this.projects = projects;
        this.files = files;
        this.textService = textService;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.audit = audit;
    }

    public Map<String, Object> create(AuthUser actor, String fileId, String password,
                                      String expireDate, Boolean allowDownload) {
        Map<String, Object> doc = requireFile(fileId);
        String projectId = String.valueOf(doc.get("project_id"));
        projects.requirePermission(projectId, actor, "share:manage");
        String id = Ids.newId();
        String token = Hashes.randomToken(18);
        String hash = password == null || password.trim().isEmpty() ? null : passwordEncoder.encode(password.trim());
        Timestamp expire = parseExpire(expireDate);
        Timestamp now = now();
        jdbc.update("INSERT INTO sd_doc_share(id,project_id,file_id,token,password,allow_download,expire_date," +
                        "visit_count,create_by,create_date,update_by,update_date,del_flag) VALUES(?,?,?,?,?,?,?,0,?,?,?,?,0)",
                id, projectId, fileId, token, hash, allowDownload == null || allowDownload, expire,
                actor.getId(), now, actor.getId(), now);
        audit.log(actor, "SHARE_CREATE", projectId, "SHARE", id, "创建分享：" + doc.get("file_name"), null, null);
        return shareRow(id);
    }

    public List<Map<String, Object>> list(AuthUser actor) {
        String sql = "SELECT s.id,s.project_id AS projectId,p.name AS projectName,s.file_id AS fileId," +
                "f.name AS fileName,f.extension,s.token,s.allow_download AS allowDownload,s.expire_date AS expireDate," +
                "s.visit_count AS visitCount,s.created_date,s.create_date AS createDate,s.create_by AS createdBy," +
                "s.revoked_date AS revokedDate,u.name AS creatorName," +
                "CASE WHEN s.revoked_date IS NOT NULL THEN 0 ELSE 1 END AS allowDownloadRaw," +
                "(s.password IS NOT NULL) AS hasPassword FROM sd_doc_share s " +
                "JOIN sd_doc_project p ON p.id=s.project_id JOIN sd_doc_file f ON f.id=s.file_id " +
                "LEFT JOIN sd_doc_user u ON u.id=s.create_by WHERE s.del_flag=0 AND p.del_flag=0";
        List<Map<String, Object>> rows;
        if (actor.isAdmin()) {
            rows = jdbc.queryForList(sql.replace("s.created_date,", "") + " ORDER BY s.create_date DESC");
        } else {
            rows = jdbc.queryForList(sql.replace("s.created_date,", "") + " AND s.create_by=? ORDER BY s.create_date DESC",
                    actor.getId());
        }
        for (Map<String, Object> row : rows) {
            row.put("allowDownload", ((Number) row.get("allowDownloadRaw")).intValue() == 1);
            row.put("hasPassword", ((Number) row.get("hasPassword")).intValue() == 1);
            row.remove("allowDownloadRaw");
            row.put("active", row.get("revokedDate") == null && !isExpired(row.get("expireDate")));
            row.put("shareUrl", "/sd/s/" + row.get("token"));
        }
        return rows;
    }

    public void revoke(AuthUser actor, String shareId) {
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT * FROM sd_doc_share WHERE id=? AND del_flag=0", shareId);
        if (rows.isEmpty()) throw ApiException.notFound("分享不存在");
        Map<String, Object> share = rows.get(0);
        boolean canRevoke = actor.isAdmin() || actor.getId().equals(share.get("create_by"));
        if (!canRevoke) {
            if (projects.requireAccess(String.valueOf(share.get("project_id")), actor, "READ") != null
                    && ("PM".equals(projects.requireAccess(String.valueOf(share.get("project_id")), actor, "READ").memberRole)
                    || "ADMIN".equals(projects.requireAccess(String.valueOf(share.get("project_id")), actor, "READ").memberRole))) {
                canRevoke = true;
            }
        }
        if (!canRevoke) throw ApiException.forbidden("无权撤销该分享");
        Timestamp now = now();
        jdbc.update("UPDATE sd_doc_share SET revoked_date=?,update_by=?,update_date=? WHERE id=?",
                now, actor.getId(), now, shareId);
        audit.log(actor, "SHARE_REVOKE", String.valueOf(share.get("project_id")), "SHARE", shareId, "撤销分享", null, null);
    }

    public Map<String, Object> publicInfo(String token) {
        Map<String, Object> share = requireActiveShare(token);
        Map<String, Object> doc = requireFile(String.valueOf(share.get("file_id")));
        Map<String, Object> result = new LinkedHashMap<String, Object>();
        result.put("id", share.get("id"));
        result.put("token", token);
        result.put("fileName", doc.get("file_name"));
        result.put("title", doc.get("name"));
        result.put("extension", doc.get("extension"));
        result.put("sizeBytes", doc.get("size_bytes"));
        result.put("updateDate", doc.get("update_date"));
        result.put("needPassword", share.get("password") != null);
        result.put("allowDownload", bool(share.get("allow_download")));
        result.put("expireDate", share.get("expire_date"));
        result.put("visitCount", share.get("visit_count"));
        result.put("projectName", jdbc.queryForObject("SELECT name FROM sd_doc_project WHERE id=?",
                String.class, share.get("project_id")));
        return result;
    }

    public Map<String, Object> unlock(String token, String password) {
        Map<String, Object> share = requireActiveShare(token);
        Object hash = share.get("password");
        if (hash != null && !passwordEncoder.matches(password == null ? "" : password, String.valueOf(hash))) {
            throw ApiException.forbidden("访问密码不正确");
        }
        jdbc.update("UPDATE sd_doc_share SET visit_count=visit_count+1 WHERE id=?", share.get("id"));
        String access = jwtService.createShareAccessToken(String.valueOf(share.get("id")), token);
        Map<String, Object> info = publicInfo(token);
        info.put("visitCount", ((Number) share.get("visit_count")).longValue() + 1);
        Map<String, Object> preview = publicPreview(token, access);
        Map<String, Object> result = new LinkedHashMap<String, Object>();
        result.put("accessToken", access);
        result.put("share", info);
        result.put("preview", preview);
        return result;
    }

    public Map<String, Object> publicPreview(String token, String access) {
        Map<String, Object> share = verifyAccess(token, access);
        FileTreeService.DocumentContent content = files.loadContent(String.valueOf(share.get("file_id")), null);
        Map<String, Object> result = new LinkedHashMap<String, Object>();
        result.putAll(textService.preview(content.extension, content.bytes));
        result.put("fileName", content.fileName);
        result.put("sizeBytes", content.bytes.length);
        String kind = String.valueOf(result.get("kind"));
        if ("image".equals(kind) || "pdf".equals(kind) || "audio".equals(kind) || "video".equals(kind)) {
            result.put("contentUrl", "/sd/api/public/shares/" + token + "/content?access=" + access);
        }
        return result;
    }

    public FileTreeService.DocumentContent publicContent(String token, String access, boolean download) {
        Map<String, Object> share = verifyAccess(token, access);
        if (download && !bool(share.get("allow_download"))) {
            throw ApiException.forbidden("该分享未开放下载");
        }
        return files.loadContent(String.valueOf(share.get("file_id")), null);
    }

    private Map<String, Object> requireActiveShare(String token) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT s.* FROM sd_doc_share s JOIN sd_doc_project p ON p.id=s.project_id " +
                        "JOIN sd_doc_file f ON f.id=s.file_id WHERE s.token=? AND s.del_flag=0 " +
                        "AND p.del_flag=0 AND f.del_flag=0", token);
        if (rows.isEmpty()) throw ApiException.notFound("分享链接不存在或已失效");
        Map<String, Object> share = rows.get(0);
        if (share.get("revoked_date") != null) throw new ApiException(org.springframework.http.HttpStatus.GONE, "分享链接已撤销");
        if (isExpired(share.get("expire_date"))) throw new ApiException(org.springframework.http.HttpStatus.GONE, "分享链接已过期");
        return share;
    }

    private Map<String, Object> verifyAccess(String token, String access) {
        Claims claims = jwtService.parse(access);
        if (claims == null || !"share".equals(claims.get("type")) || !token.equals(claims.get("token"))) {
            throw ApiException.unauthorized("分享访问凭证无效，请重新验证密码");
        }
        Map<String, Object> share = requireActiveShare(token);
        if (!String.valueOf(share.get("id")).equals(claims.getSubject())) {
            throw ApiException.unauthorized("分享访问凭证不匹配");
        }
        return share;
    }

    private Map<String, Object> requireFile(String fileId) {
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT * FROM sd_doc_file WHERE id=? AND del_flag=0", fileId);
        if (rows.isEmpty()) throw ApiException.notFound("文档不存在");
        return rows.get(0);
    }

    private Map<String, Object> shareRow(String id) {
        Map<String, Object> row = jdbc.queryForMap(
                "SELECT s.id,s.project_id AS projectId,p.name AS projectName,s.file_id AS fileId," +
                        "f.name AS fileName,f.extension,s.token,s.allow_download AS allowDownload,s.expire_date AS expireDate," +
                        "s.visit_count AS visitCount,s.create_date AS createDate,s.create_by AS createdBy," +
                        "s.revoked_date AS revokedDate,(s.password IS NOT NULL) AS hasPassword " +
                        "FROM sd_doc_share s JOIN sd_doc_project p ON p.id=s.project_id " +
                        "JOIN sd_doc_file f ON f.id=s.file_id WHERE s.id=?", id);
        row.put("allowDownload", bool(row.get("allowDownload")));
        row.put("hasPassword", bool(row.get("hasPassword")));
        row.put("active", true);
        row.put("shareUrl", "/sd/s/" + row.get("token"));
        return row;
    }

    private Timestamp parseExpire(String raw) {
        if (raw == null || raw.trim().isEmpty()) return null;
        String value = raw.trim();
        try {
            if (value.length() == 10) {
                LocalDateTime dt = LocalDate.parse(value, DateTimeFormatter.ISO_LOCAL_DATE).atTime(LocalTime.MAX);
                return Timestamp.valueOf(dt);
            }
            String normalized = value.replace(' ', 'T');
            if (normalized.length() == 16) normalized += ":00";
            return Timestamp.valueOf(LocalDateTime.parse(normalized, DateTimeFormatter.ISO_LOCAL_DATE_TIME));
        } catch (Exception ex) {
            throw ApiException.badRequest("分享过期时间格式不正确");
        }
    }

    private boolean isExpired(Object value) {
        if (value == null) return false;
        Timestamp ts;
        if (value instanceof Timestamp) ts = (Timestamp) value;
        else if (value instanceof Number) ts = new Timestamp(((Number) value).longValue());
        else ts = Timestamp.valueOf(String.valueOf(value));
        return ts.getTime() < System.currentTimeMillis();
    }

    private boolean bool(Object value) {
        if (value instanceof Boolean) return (Boolean) value;
        if (value instanceof Number) return ((Number) value).intValue() != 0;
        return value != null && ("1".equals(String.valueOf(value)) || "true".equalsIgnoreCase(String.valueOf(value)));
    }

    private Timestamp now() {
        return new Timestamp(System.currentTimeMillis());
    }
}
