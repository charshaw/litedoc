package com.litedoc.web;

import com.litedoc.common.ApiResponse;
import com.litedoc.security.SecurityUtils;
import com.litedoc.service.ProjectFolderService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/sd/api")
public class ProjectFolderController {
    private final ProjectFolderService folders;

    public ProjectFolderController(ProjectFolderService folders) {
        this.folders = folders;
    }

    @GetMapping("/project-folders")
    public ApiResponse<List<Map<String, Object>>> tree() {
        return ApiResponse.ok(folders.tree(SecurityUtils.current()));
    }

    @PostMapping("/admin/project-folders")
    public ApiResponse<Map<String, Object>> create(@RequestBody Map<String, Object> body) {
        return ApiResponse.ok("项目目录已创建", folders.create(SecurityUtils.current(),
                WebUtils.required(body, "name", "请输入目录名称"), WebUtils.str(body, "parentId")));
    }

    @PutMapping("/admin/project-folders/{id}")
    public ApiResponse<Map<String, Object>> update(@PathVariable String id,
                                                   @RequestBody Map<String, Object> body) {
        return ApiResponse.ok("项目目录已更新", folders.update(SecurityUtils.current(), id,
                WebUtils.str(body, "name"), WebUtils.str(body, "parentId")));
    }

    @DeleteMapping("/admin/project-folders/{id}")
    public ApiResponse<Void> delete(@PathVariable String id) {
        folders.delete(SecurityUtils.current(), id);
        return ApiResponse.ok("项目目录已删除", null);
    }
}
