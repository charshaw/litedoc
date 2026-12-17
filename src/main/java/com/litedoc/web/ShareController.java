package com.litedoc.web;

import com.litedoc.common.ApiResponse;
import com.litedoc.security.SecurityUtils;
import com.litedoc.service.FileTreeService;
import com.litedoc.service.ShareService;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/sd/api")
public class ShareController {
    private final ShareService shares;

    public ShareController(ShareService shares) {
        this.shares = shares;
    }

    @GetMapping("/shares")
    public ApiResponse<List<Map<String, Object>>> list() {
        return ApiResponse.ok(shares.list(SecurityUtils.current()));
    }

    @PostMapping("/shares")
    public ApiResponse<Map<String, Object>> create(@RequestBody Map<String, Object> body) {
        return ApiResponse.ok("分享链接已创建", shares.create(SecurityUtils.current(),
                WebUtils.required(body, "fileId", "请选择要分享的文档"),
                WebUtils.str(body, "password"), WebUtils.str(body, "expireDate"),
                WebUtils.bool(body, "allowDownload")));
    }

    @DeleteMapping("/shares/{id}")
    public ApiResponse<Void> revoke(@PathVariable String id) {
        shares.revoke(SecurityUtils.current(), id);
        return ApiResponse.ok("分享已撤销", null);
    }

    @GetMapping("/public/shares/{token}")
    public ApiResponse<Map<String, Object>> publicInfo(@PathVariable String token) {
        return ApiResponse.ok(shares.publicInfo(token));
    }

    @PostMapping("/public/shares/{token}/unlock")
    public ApiResponse<Map<String, Object>> unlock(@PathVariable String token,
                                                   @RequestBody(required = false) Map<String, Object> body) {
        return ApiResponse.ok(shares.unlock(token, WebUtils.str(body, "password")));
    }

    @GetMapping("/public/shares/{token}/content")
    public ResponseEntity<byte[]> content(@PathVariable String token,
                                          @RequestParam String access,
                                          @RequestParam(defaultValue = "false") boolean download) {
        FileTreeService.DocumentContent content = shares.publicContent(token, access, download);
        String encoded;
        try {
            encoded = URLEncoder.encode(content.fileName, StandardCharsets.UTF_8.name()).replace("+", "%20");
        } catch (Exception ex) {
            encoded = "document";
        }
        HttpHeaders headers = new HttpHeaders();
        try {
            headers.setContentType(MediaType.parseMediaType(content.mimeType));
        } catch (Exception ex) {
            headers.setContentType(MediaType.APPLICATION_OCTET_STREAM);
        }
        headers.set("Content-Disposition", (download ? "attachment" : "inline") + "; filename*=UTF-8''" + encoded);
        headers.set("X-Content-Type-Options", "nosniff");
        return new ResponseEntity<byte[]>(content.bytes, headers, HttpStatus.OK);
    }
}
