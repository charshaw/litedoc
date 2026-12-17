package com.litedoc.web;

import com.litedoc.common.ApiResponse;
import com.litedoc.config.AppProperties;
import com.litedoc.domain.User;
import com.litedoc.security.AuthUser;
import com.litedoc.security.JwtService;
import com.litedoc.security.SecurityUtils;
import com.litedoc.service.AuditService;
import com.litedoc.service.UserService;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.sql.Timestamp;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/sd/api/auth")
public class AuthController {
    private final UserService users;
    private final JwtService jwt;
    private final AuditService audit;
    private final JdbcTemplate jdbc;
    private final AppProperties properties;

    public AuthController(UserService users, JwtService jwt, AuditService audit,
                          JdbcTemplate jdbc, AppProperties properties) {
        this.users = users;
        this.jwt = jwt;
        this.audit = audit;
        this.jdbc = jdbc;
        this.properties = properties;
    }

    @PostMapping("/login")
    public ApiResponse<Map<String, Object>> login(@RequestBody Map<String, Object> body,
                                                   HttpServletRequest request,
                                                   HttpServletResponse response) {
        String loginName = WebUtils.required(body, "loginName", "请输入登录名");
        String password = WebUtils.required(body, "password", "请输入密码");
        String ip = WebUtils.ip(request);
        AuthUser actor = users.authenticate(loginName, password);
        Timestamp now = new Timestamp(System.currentTimeMillis());
        jdbc.update("UPDATE sd_doc_user SET login_ip=?,login_date=?,login_fail_count=0,update_date=? WHERE id=?",
                ip, now, now, actor.getId());
        audit.log(actor, "LOGIN", null, "USER", actor.getId(), "登录系统", ip, request.getRequestURI());
        ResponseCookie cookie = ResponseCookie.from("LD_TOKEN", jwt.createUserToken(actor))
                .httpOnly(true).sameSite("Lax").secure(properties.isCookieSecure()).path("/")
                .maxAge(Duration.ofDays(properties.getJwtExpiryDays())).build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
        Map<String, Object> result = new LinkedHashMap<String, Object>();
        result.put("user", users.toView(users.requireById(actor.getId())));
        return ApiResponse.ok("登录成功", result);
    }

    @PostMapping("/logout")
    public ApiResponse<Void> logout(HttpServletRequest request, HttpServletResponse response) {
        try {
            AuthUser actor = SecurityUtils.current();
            audit.log(actor, "LOGOUT", null, "USER", actor.getId(), "退出系统",
                    WebUtils.ip(request), request.getRequestURI());
        } catch (Exception ignored) {
        }
        ResponseCookie cookie = ResponseCookie.from("LD_TOKEN", "")
                .httpOnly(true).sameSite("Lax").secure(properties.isCookieSecure()).path("/").maxAge(0).build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
        return ApiResponse.ok("已退出登录", null);
    }

    @GetMapping("/me")
    public ApiResponse<Map<String, Object>> me() {
        AuthUser actor = SecurityUtils.current();
        return ApiResponse.ok(UserService.toView(users.requireById(actor.getId())));
    }

    @PutMapping("/profile")
    public ApiResponse<Map<String, Object>> profile(@RequestBody Map<String, Object> body) {
        AuthUser actor = SecurityUtils.current();
        AuthUser updated = users.updateProfile(actor, WebUtils.required(body, "name", "姓名不能为空"),
                WebUtils.str(body, "email"), WebUtils.str(body, "phone"));
        return ApiResponse.ok("个人资料已更新", UserService.toView(users.requireById(updated.getId())));
    }

    @PutMapping("/password")
    public ApiResponse<Void> password(@RequestBody Map<String, Object> body) {
        AuthUser actor = SecurityUtils.current();
        users.changePassword(actor.getId(), WebUtils.str(body, "oldPassword"), WebUtils.str(body, "newPassword"));
        return ApiResponse.ok("密码已修改", null);
    }
}

