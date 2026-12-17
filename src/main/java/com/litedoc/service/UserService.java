package com.litedoc.service;

import com.litedoc.common.ApiException;
import com.litedoc.domain.User;
import com.litedoc.security.AuthUser;
import com.litedoc.util.Ids;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

@Service
public class UserService {
    private static final Pattern LOGIN_PATTERN = Pattern.compile("^[A-Za-z0-9_.-]{3,32}$");
    private static final List<String> COLORS = Arrays.asList(
            "#6B7FA3", "#C47A59", "#7B72AD", "#B5894A", "#5F8798", "#A66478", "#64748B"
    );
    private static final String USER_SELECT =
            "SELECT u.id, u.login_name, u.password, u.name, u.email, u.phone, u.avatar_color, u.login_ip, " +
                    "u.login_date, u.login_fail_count, u.login_flag, u.create_date, u.update_date, " +
                    "COALESCE((SELECT r.enname FROM sd_doc_role r JOIN sd_doc_user_role ur ON ur.role_id=r.id " +
                    "WHERE ur.user_id=u.id AND ur.del_flag=0 AND r.del_flag=0 LIMIT 1),'USER') AS system_role " +
                    "FROM sd_doc_user u ";

    private final JdbcTemplate jdbc;
    private final PasswordEncoder passwordEncoder;

    public UserService(JdbcTemplate jdbc, PasswordEncoder passwordEncoder) {
        this.jdbc = jdbc;
        this.passwordEncoder = passwordEncoder;
    }

    private final RowMapper<User> mapper = new RowMapper<User>() {
        @Override
        public User mapRow(ResultSet rs, int rowNum) throws SQLException {
            User u = new User();
            u.setId(rs.getString("id"));
            u.setLoginName(rs.getString("login_name"));
            u.setPassword(rs.getString("password"));
            u.setName(rs.getString("name"));
            u.setEmail(rs.getString("email"));
            u.setPhone(rs.getString("phone"));
            u.setAvatarColor(rs.getString("avatar_color"));
            u.setLoginIp(rs.getString("login_ip"));
            u.setLoginDate(toLocal(rs.getTimestamp("login_date")));
            u.setLoginFailCount(rs.getInt("login_fail_count"));
            u.setLoginFlag(rs.getString("login_flag"));
            u.setSystemRole(rs.getString("system_role"));
            u.setCreateDate(toLocal(rs.getTimestamp("create_date")));
            u.setUpdateDate(toLocal(rs.getTimestamp("update_date")));
            return u;
        }
    };

    public User findById(String id) {
        List<User> list = jdbc.query(USER_SELECT + "WHERE u.id=? AND u.del_flag=0", mapper, id);
        return list.isEmpty() ? null : list.get(0);
    }

    public User findByLoginName(String loginName) {
        List<User> list = jdbc.query(USER_SELECT + "WHERE u.login_name=? AND u.del_flag=0", mapper, loginName);
        return list.isEmpty() ? null : list.get(0);
    }

    public AuthUser loadAuthUser(String id) {
        User user = findById(id);
        if (user == null || !"0".equals(user.getLoginFlag())) {
            return null;
        }
        return toAuthUser(user);
    }

    public AuthUser authenticate(String loginName, String password) {
        User user = findByLoginName(loginName);
        if (user == null || !passwordEncoder.matches(password == null ? "" : password, user.getPassword())) {
            if (user != null) {
                jdbc.update("UPDATE sd_doc_user SET login_fail_count=login_fail_count+1, update_date=? WHERE id=?",
                        now(), user.getId());
            }
            throw ApiException.unauthorized("账号或密码不正确");
        }
        if (!"0".equals(user.getLoginFlag())) {
            throw ApiException.forbidden("该账号已被停用，请联系管理员");
        }
        return toAuthUser(user);
    }

    public User create(String loginName, String rawPassword, String name, String email, String phone,
                       String systemRole, String createBy) {
        String cleanLogin = loginName == null ? "" : loginName.trim();
        if (!LOGIN_PATTERN.matcher(cleanLogin).matches()) {
            throw ApiException.badRequest("登录名需为 3-32 位字母、数字、点、下划线或短横线");
        }
        if (rawPassword == null || rawPassword.length() < 8) {
            throw ApiException.badRequest("密码至少需要 8 位");
        }
        if (findByLoginName(cleanLogin) != null) {
            throw ApiException.conflict("登录名已存在");
        }
        String id = Ids.newId();
        Timestamp now = now();
        String role = normalizeRole(systemRole);
        jdbc.update("INSERT INTO sd_doc_user(id,login_name,password,name,email,phone,avatar_color,login_flag," +
                        "create_by,create_date,update_by,update_date,del_flag) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,0)",
                id, cleanLogin, passwordEncoder.encode(rawPassword), clean(name, cleanLogin), clean(email, null),
                clean(phone, null), COLORS.get(Math.abs(cleanLogin.hashCode()) % COLORS.size()), "0",
                createBy, now, createBy, now);
        assignRole(id, role);
        return findById(id);
    }

    public User updateByAdmin(String id, String name, String email, String phone, String systemRole,
                              String loginFlag, String actorId) {
        User target = requireById(id);
        String newRole = normalizeRole(systemRole == null ? target.getSystemRole() : systemRole);
        String newFlag = "1".equals(loginFlag) ? "1" : "0";
        if (id.equals(actorId) && "1".equals(newFlag)) {
            throw ApiException.badRequest("不能停用当前登录账号");
        }
        if ("ADMIN".equals(target.getSystemRole()) &&
                (!"ADMIN".equals(newRole) || "1".equals(newFlag)) && activeAdminCount() <= 1) {
            throw ApiException.badRequest("系统至少需要保留一名可用管理员");
        }
        Timestamp now = now();
        jdbc.update("UPDATE sd_doc_user SET name=?,email=?,phone=?,login_flag=?,update_by=?,update_date=? WHERE id=?",
                clean(name, target.getName()), clean(email, null), clean(phone, null), newFlag,
                actorId, now, id);
        if (!newRole.equals(target.getSystemRole())) {
            assignRole(id, newRole);
        }
        return findById(id);
    }

    public void resetPassword(String id, String rawPassword) {
        requireById(id);
        if (rawPassword == null || rawPassword.length() < 8) {
            throw ApiException.badRequest("密码至少需要 8 位");
        }
        jdbc.update("UPDATE sd_doc_user SET password=?,login_fail_count=0,update_date=? WHERE id=?",
                passwordEncoder.encode(rawPassword), now(), id);
    }

    public AuthUser updateProfile(AuthUser actor, String name, String email, String phone) {
        if (name == null || name.trim().isEmpty()) {
            throw ApiException.badRequest("姓名不能为空");
        }
        jdbc.update("UPDATE sd_doc_user SET name=?,email=?,phone=?,update_by=?,update_date=? WHERE id=?",
                name.trim(), clean(email, null), clean(phone, null), actor.getId(), now(), actor.getId());
        return loadAuthUser(actor.getId());
    }

    public void changePassword(String userId, String oldPassword, String newPassword) {
        User user = requireById(userId);
        if (!passwordEncoder.matches(oldPassword == null ? "" : oldPassword, user.getPassword())) {
            throw ApiException.badRequest("原密码不正确");
        }
        if (newPassword == null || newPassword.length() < 8) {
            throw ApiException.badRequest("新密码至少需要 8 位");
        }
        jdbc.update("UPDATE sd_doc_user SET password=?,update_date=? WHERE id=?",
                passwordEncoder.encode(newPassword), now(), userId);
    }

    public List<Map<String, Object>> list(String keyword) {
        String q = keyword == null ? "" : keyword.trim();
        String like = "%" + AuditService.escapeLike(q) + "%";
        List<Map<String, Object>> rows = jdbc.queryForList(
                USER_SELECT + "WHERE u.del_flag=0 AND (u.login_name LIKE ? ESCAPE '\\' OR u.name LIKE ? ESCAPE '\\' " +
                        "OR COALESCE(u.email,'') LIKE ? ESCAPE '\\') ORDER BY u.create_date DESC", like, like, like);
        List<Map<String, Object>> result = new ArrayList<Map<String, Object>>();
        for (Map<String, Object> row : rows) {
            result.add(userView(row));
        }
        return result;
    }

    public User requireById(String id) {
        User user = findById(id);
        if (user == null) {
            throw ApiException.notFound("用户不存在");
        }
        return user;
    }

    public static Map<String, Object> toView(User user) {
        Map<String, Object> view = new LinkedHashMap<String, Object>();
        view.put("id", user.getId());
        view.put("loginName", user.getLoginName());
        view.put("name", user.getName());
        view.put("email", user.getEmail());
        view.put("phone", user.getPhone());
        view.put("avatarColor", user.getAvatarColor());
        view.put("loginFlag", user.getLoginFlag());
        view.put("systemRole", user.getSystemRole());
        view.put("loginIp", user.getLoginIp());
        view.put("loginDate", user.getLoginDate());
        view.put("createDate", user.getCreateDate());
        return view;
    }

    public static AuthUser toAuthUser(User user) {
        return new AuthUser(user.getId(), user.getLoginName(), user.getName(), user.getEmail(),
                user.getPhone(), user.getAvatarColor(), user.getSystemRole());
    }

    private Map<String, Object> userView(Map<String, Object> row) {
        Map<String, Object> view = new LinkedHashMap<String, Object>();
        view.put("id", row.get("id"));
        view.put("loginName", row.get("login_name"));
        view.put("name", row.get("name"));
        view.put("email", row.get("email"));
        view.put("phone", row.get("phone"));
        view.put("avatarColor", row.get("avatar_color"));
        view.put("loginFlag", row.get("login_flag"));
        view.put("systemRole", row.get("system_role"));
        view.put("loginIp", row.get("login_ip"));
        view.put("loginDate", row.get("login_date"));
        view.put("createDate", row.get("create_date"));
        return view;
    }

    private void assignRole(String userId, String roleName) {
        jdbc.update("UPDATE sd_doc_user_role SET del_flag=1, update_date=? WHERE user_id=?", now(), userId);
        String roleId = jdbc.queryForObject("SELECT id FROM sd_doc_role WHERE enname=? AND del_flag=0",
                String.class, roleName);
        Timestamp now = now();
        int updated = jdbc.update("UPDATE sd_doc_user_role SET del_flag=0,update_date=? WHERE user_id=? AND role_id=?",
                now, userId, roleId);
        if (updated == 0) {
            jdbc.update("INSERT INTO sd_doc_user_role(user_id,role_id,create_date,update_date,del_flag) VALUES(?,?,?,?,0)",
                    userId, roleId, now, now);
        }
    }

    private long activeAdminCount() {
        Long count = jdbc.queryForObject("SELECT COUNT(DISTINCT u.id) FROM sd_doc_user u " +
                        "JOIN sd_doc_user_role ur ON ur.user_id=u.id AND ur.del_flag=0 " +
                        "JOIN sd_doc_role r ON r.id=ur.role_id AND r.enname='ADMIN' " +
                        "WHERE u.del_flag=0 AND u.login_flag='0'", Long.class);
        return count == null ? 0 : count;
    }

    private String normalizeRole(String role) {
        return "ADMIN".equalsIgnoreCase(role) ? "ADMIN" : "USER";
    }

    private String clean(String value, String fallback) {
        return value == null || value.trim().isEmpty() ? fallback : value.trim();
    }

    private Timestamp now() {
        return new Timestamp(System.currentTimeMillis());
    }

    private java.time.LocalDateTime toLocal(Timestamp value) {
        return value == null ? null : value.toLocalDateTime();
    }
}

