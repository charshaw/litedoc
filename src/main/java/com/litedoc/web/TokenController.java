package com.litedoc.web;

import com.litedoc.common.ApiResponse;
import com.litedoc.security.AuthUser;
import com.litedoc.security.SecurityUtils;
import com.litedoc.service.TokenService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/sd/api/tokens")
public class TokenController {
    private final TokenService tokens;

    public TokenController(TokenService tokens) {
        this.tokens = tokens;
    }

    @GetMapping
    public ApiResponse<List<Map<String, Object>>> list() {
        return ApiResponse.ok(tokens.list(SecurityUtils.current()));
    }

    @PostMapping
    public ApiResponse<Map<String, Object>> create(@RequestBody Map<String, Object> body) {
        int days = WebUtils.integer(body, "expireDays", 365);
        return ApiResponse.ok("访问令牌已生成，请立即保存", tokens.create(SecurityUtils.current(),
                WebUtils.required(body, "name", "请填写令牌用途"), days));
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Void> revoke(@PathVariable String id) {
        tokens.revoke(SecurityUtils.current(), id);
        return ApiResponse.ok("访问令牌已撤销", null);
    }
}

