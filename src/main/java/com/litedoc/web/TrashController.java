package com.litedoc.web;

import com.litedoc.common.ApiResponse;
import com.litedoc.common.PageResult;
import com.litedoc.security.SecurityUtils;
import com.litedoc.service.FileTreeService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/sd/api/trash")
public class TrashController {
    private final FileTreeService files;

    public TrashController(FileTreeService files) {
        this.files = files;
    }

    @GetMapping
    public ApiResponse<PageResult<Map<String, Object>>> list(@RequestParam(defaultValue = "1") int page,
                                                             @RequestParam(defaultValue = "30") int size) {
        return ApiResponse.ok(files.trash(SecurityUtils.current(), page, size));
    }

    @PostMapping("/documents/{id}/restore")
    public ApiResponse<Map<String, Object>> restoreDocument(@PathVariable String id) {
        return ApiResponse.ok("文档已恢复", files.restoreDocument(id, SecurityUtils.current()));
    }

    @PostMapping("/folders/{id}/restore")
    public ApiResponse<Void> restoreFolder(@PathVariable String id) {
        files.restoreFolder(id, SecurityUtils.current());
        return ApiResponse.ok("目录及其中文档已恢复", null);
    }

    @DeleteMapping("/documents/{id}")
    public ApiResponse<Void> purgeDocument(@PathVariable String id) {
        files.purgeDocument(id, SecurityUtils.current());
        return ApiResponse.ok("文档元数据已彻底清理", null);
    }

    @DeleteMapping("/folders/{id}")
    public ApiResponse<Void> purgeFolder(@PathVariable String id) {
        files.purgeFolder(id, SecurityUtils.current());
        return ApiResponse.ok("目录元数据已彻底清理", null);
    }
}

