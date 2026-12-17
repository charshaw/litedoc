package com.litedoc.service;

import com.litedoc.common.ApiException;
import com.litedoc.domain.User;
import com.litedoc.security.AuthUser;
import com.litedoc.util.Hashes;
import com.litedoc.util.Ids;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.util.List;
import java.util.Map;

@Service
public class TokenService {
    private static final int TOKEN_TTL_MONTHS = 12;

    private final JdbcTemplate jdbc;
    private final UserService userService;

    public TokenService(JdbcTemplate jdbc, UserService userService) {
        this.jdbc = jdbc;
        this.userService = userService;
    }

    public Map<String, Object> create(AuthUser user, String name, int expireDays) {
        if (name == null || name.trim().isEmpty()) {
            throw ApiException.badRequest("请填写令牌用途");
        }
        String raw = "ldp_" + Hashes.randomToken(24);
        String prefix = raw.substring(0, 12);
        String id = Ids.newId();
        Timestamp now = new Timestamp(System.currentTimeMillis());
        Timestamp expire = expireDays > 0
                ? new Timestamp(now.getTime() + expireDays * 24L * 3600L * 1000L)
                : new Timestamp(now.getTime() + TOKEN_TTL_MONTHS * 30L * 24L * 3600L * 1000L);
        jdbc.update("INSERT INTO sd_doc_access_token(id,user_id,name,token_prefix,token_hash,expire_date," +
                        "create_by,create_date,update_by,update_date,del_flag) VALUES(?,?,?,?,?,?,?,?,?,?,0)",
                id, user.getId(), name.trim(), prefix, Hashes.sha256Hex(raw), expire,
                user.getId(), now, user.getId(), now);
        Map<String, Object> result = jdbc.queryForMap(
                "SELECT id,user_id AS userId,name,token_prefix AS tokenPrefix,expire_date AS expireDate," +
                        "last_used_date AS lastUsedDate,revoked_date AS revokedDate,create_date AS createDate " +
                        "FROM sd_doc_access_token WHERE id=?", id);
        result.put("token", raw);
        return result;
    }

    public List<Map<String, Object>> list(AuthUser user) {
        return jdbc.queryForList(
                "SELECT id,user_id AS userId,name,token_prefix AS tokenPrefix,expire_date AS expireDate," +
                        "last_used_date AS lastUsedDate,last_used_ip AS lastUsedIp,revoked_date AS revokedDate," +
                        "create_date AS createDate FROM sd_doc_access_token WHERE user_id=? AND del_flag=0 " +
                        "AND revoked_date IS NULL " +
                        "ORDER BY create_date DESC", user.getId());
    }

    public void revoke(AuthUser user, String id) {
        int changed;
        if (user.isAdmin()) {
            changed = jdbc.update("UPDATE sd_doc_access_token SET revoked_date=?,update_date=? WHERE id=? AND del_flag=0",
                    now(), now(), id);
        } else {
            changed = jdbc.update("UPDATE sd_doc_access_token SET revoked_date=?,update_date=? " +
                            "WHERE id=? AND user_id=? AND del_flag=0",
                    now(), now(), id, user.getId());
        }
        if (changed == 0) {
            throw ApiException.notFound("令牌不存在");
        }
    }

    public AuthUser authenticatePat(String loginName, String rawToken, String ip) {
        if (loginName == null || rawToken == null) {
            return null;
        }
        User user = userService.findByLoginName(loginName.trim());
        if (user == null || !"0".equals(user.getLoginFlag()) || !"ADMIN".equals(user.getSystemRole())) {
            return null;
        }
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT id,expire_date FROM sd_doc_access_token WHERE user_id=? AND token_hash=? " +
                        "AND revoked_date IS NULL AND del_flag=0", user.getId(), Hashes.sha256Hex(rawToken));
        if (rows.isEmpty()) {
            return null;
        }
        Object expire = rows.get(0).get("expire_date");
        if (expire != null && parseTimestamp(expire).getTime() < System.currentTimeMillis()) {
            return null;
        }
        Timestamp now = now();
        jdbc.update("UPDATE sd_doc_access_token SET last_used_date=?,last_used_ip=?,update_date=? WHERE id=?",
                now, ip, now, rows.get(0).get("id"));
        return UserService.toAuthUser(user);
    }

    private Timestamp parseTimestamp(Object value) {
        if (value instanceof Timestamp) {
            return (Timestamp) value;
        }
        if (value instanceof Number) {
            return new Timestamp(((Number) value).longValue());
        }
        try {
            return Timestamp.valueOf(String.valueOf(value));
        } catch (Exception ex) {
            return new Timestamp(0);
        }
    }

    private Timestamp now() {
        return new Timestamp(System.currentTimeMillis());
    }
}

