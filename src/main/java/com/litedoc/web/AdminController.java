package com.litedoc.web;

import com.litedoc.common.ApiResponse;
import com.litedoc.common.PageResult;
import com.litedoc.domain.User;
import com.litedoc.security.SecurityUtils;
import com.litedoc.service.AuditService;
import com.litedoc.service.RoleService;
import com.litedoc.service.UserService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/sd/api/admin")
public class AdminController {
    private final UserService users;
    private final AuditService audit;
    private final RoleService roles;
    private final JdbcTemplate jdbc;

    public AdminController(UserService users, AuditService audit, RoleService roles, JdbcTemplate jdbc) {
        this.users = users;
        this.audit = audit;
        this.roles = roles;
        this.jdbc = jdbc;
    }

    @GetMapping("/users")
    public ApiResponse<List<Map<String, Object>>> users(@RequestParam(required = false) String keyword) {
        return ApiResponse.ok(users.list(keyword));
    }

    @PostMapping("/users")
    public ApiResponse<Map<String, Object>> createUser(@RequestBody Map<String, Object> body) {
        User user = users.create(WebUtils.required(body, "loginName", "请输入登录名"),
                WebUtils.required(body, "password", "请输入密码"),
                WebUtils.required(body, "name", "请输入姓名"),
                WebUtils.str(body, "email"), WebUtils.str(body, "phone"),
                WebUtils.str(body, "systemRole"), SecurityUtils.current().getId());
        return ApiResponse.ok("用户已创建", UserService.toView(user));
    }

    @PutMapping("/users/{id}")
    public ApiResponse<Map<String, Object>> updateUser(@PathVariable String id, @RequestBody Map<String, Object> body) {
        User user = users.updateByAdmin(id, WebUtils.required(body, "name", "姓名不能为空"),
                WebUtils.str(body, "email"), WebUtils.str(body, "phone"),
                WebUtils.str(body, "systemRole"), WebUtils.str(body, "loginFlag"),
                SecurityUtils.current().getId());
        return ApiResponse.ok("用户已更新", UserService.toView(user));
    }

    @PutMapping("/users/{id}/password")
    public ApiResponse<Void> resetPassword(@PathVariable String id, @RequestBody Map<String, Object> body) {
        users.resetPassword(id, WebUtils.required(body, "password", "请输入新密码"));
        return ApiResponse.ok("密码已重置", null);
    }

    @GetMapping("/roles")
    public ApiResponse<List<Map<String, Object>>> roles() {
        return ApiResponse.ok(roles.listRoles());
    }

    @GetMapping("/permissions")
    public ApiResponse<List<Map<String, Object>>> permissions() {
        return ApiResponse.ok(roles.catalog());
    }

    @PostMapping("/roles")
    public ApiResponse<Map<String, Object>> createRole(@RequestBody Map<String, Object> body) {
        return ApiResponse.ok("角色已创建", roles.createRole(SecurityUtils.current(),
                WebUtils.str(body, "name"), WebUtils.str(body, "code"),
                stringList(body.get("permissionCodes")), WebUtils.bool(body, "useable")));
    }

    @PutMapping("/roles/{id}")
    public ApiResponse<Map<String, Object>> updateRole(@PathVariable String id, @RequestBody Map<String, Object> body) {
        return ApiResponse.ok("角色及授权已更新", roles.updateRole(SecurityUtils.current(), id,
                WebUtils.str(body, "name"), WebUtils.str(body, "code"),
                body.containsKey("permissionCodes") ? stringList(body.get("permissionCodes")) : null,
                WebUtils.str(body, "useable")));
    }

    @DeleteMapping("/roles/{id}")
    public ApiResponse<Void> deleteRole(@PathVariable String id) {
        roles.deleteRole(SecurityUtils.current(), id);
        return ApiResponse.ok("角色已删除", null);
    }

    @GetMapping("/audits")
    public ApiResponse<PageResult<Map<String, Object>>> audits(
            @RequestParam(required = false) String action,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String projectId,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.ok(audit.page(action, keyword, projectId, page, size));
    }

    @SuppressWarnings("unchecked")
    private List<String> stringList(Object value) {
        if (!(value instanceof List)) return new java.util.ArrayList<String>();
        List<String> result = new java.util.ArrayList<String>();
        for (Object item : (List<Object>) value) {
            if (item != null) result.add(String.valueOf(item));
        }
        return result;
    }
}
