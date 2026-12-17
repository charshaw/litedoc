package com.litedoc.web;

import com.litedoc.common.ApiResponse;
import com.litedoc.security.AuthUser;
import com.litedoc.security.SecurityUtils;
import com.litedoc.service.FileTreeService;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/sd/api/documents")
public class DocumentController {
    private final FileTreeService files;

    public DocumentController(FileTreeService files) {
        this.files = files;
    }

    @GetMapping("/{id}")
    public ApiResponse<Map<String, Object>> detail(@PathVariable String id) {
        return ApiResponse.ok(files.documentDetail(id, SecurityUtils.current()));
    }

    @PutMapping("/{id}")
    public ApiResponse<Map<String, Object>> update(@PathVariable String id, @RequestBody Map<String, Object> body) {
        return ApiResponse.ok("文档信息已更新", files.updateMetadata(id, SecurityUtils.current(),
                WebUtils.str(body, "name"), WebUtils.str(body, "description"), WebUtils.str(body, "tags")));
    }

    @PostMapping("/{id}/move")
    public ApiResponse<Map<String, Object>> move(@PathVariable String id, @RequestBody Map<String, Object> body) {
        return ApiResponse.ok("文档已移动", files.moveDocument(id, SecurityUtils.current(),
                WebUtils.str(body, "folderId"), WebUtils.str(body, "fileName")));
    }

    @PutMapping("/{id}/link")
    public ApiResponse<Map<String, Object>> updateLink(@PathVariable String id,
                                                       @RequestBody Map<String, Object> body) {
        return ApiResponse.ok("链接已更新", files.updateLink(id, SecurityUtils.current(),
                WebUtils.required(body, "url", "请输入跳转链接")));
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Void> delete(@PathVariable String id) {
        files.deleteDocument(id, SecurityUtils.current());
        return ApiResponse.ok("文档已移入回收站", null);
    }

    @PostMapping("/batch-delete")
    public ApiResponse<Void> batchDelete(@RequestBody Map<String, Object> body) {
        files.batchDelete(stringList(body.get("ids")), SecurityUtils.current());
        return ApiResponse.ok("所选文档已移入回收站", null);
    }

    @PostMapping("/batch-move")
    public ApiResponse<Void> batchMove(@RequestBody Map<String, Object> body) {
        files.batchMove(stringList(body.get("ids")), WebUtils.str(body, "folderId"), SecurityUtils.current());
        return ApiResponse.ok("所选文档已移动", null);
    }

    @GetMapping("/{id}/versions")
    public ApiResponse<List<Map<String, Object>>> versions(@PathVariable String id) {
        return ApiResponse.ok(files.versions(id, SecurityUtils.current()));
    }

    @PostMapping("/{id}/versions")
    public ApiResponse<Map<String, Object>> newVersion(@PathVariable String id,
                                                       @RequestParam("file") MultipartFile file,
                                                       @RequestParam(required = false) String note) {
        return ApiResponse.ok("新版本已提交到 Git 仓库", files.newVersion(id, SecurityUtils.current(), file, note));
    }

    @PostMapping("/{id}/versions/{versionId}/restore")
    public ApiResponse<Map<String, Object>> restoreVersion(@PathVariable String id, @PathVariable String versionId) {
        return ApiResponse.ok("已恢复历史版本并生成新提交", files.restoreVersion(id, versionId, SecurityUtils.current()));
    }

    @GetMapping("/{id}/preview")
    public ApiResponse<Map<String, Object>> preview(@PathVariable String id,
                                                    @RequestParam(required = false) String versionId) {
        return ApiResponse.ok(files.preview(id, versionId, SecurityUtils.current()));
    }

    @GetMapping("/{id}/download")
    public ResponseEntity<byte[]> download(@PathVariable String id,
                                           @RequestParam(required = false) String versionId) {
        return binary(files.content(id, versionId, SecurityUtils.current(), true), true);
    }

    @GetMapping("/{id}/content")
    public ResponseEntity<byte[]> content(@PathVariable String id,
                                          @RequestParam(required = false) String versionId) {
        return binary(files.content(id, versionId, SecurityUtils.current(), false), false);
    }

    private ResponseEntity<byte[]> binary(FileTreeService.DocumentContent content, boolean download) {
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
        headers.setCacheControl("no-store");
        return new ResponseEntity<byte[]>(content.bytes, headers, HttpStatus.OK);
    }

    @SuppressWarnings("unchecked")
    private List<String> stringList(Object value) {
        List<String> result = new ArrayList<String>();
        if (value instanceof List) {
            for (Object item : (List<Object>) value) {
                if (item != null) result.add(String.valueOf(item));
            }
        }
        return result;
    }
}

