package com.litedoc.web;

import com.litedoc.common.ApiResponse;
import com.litedoc.common.PageResult;
import com.litedoc.config.AppProperties;
import com.litedoc.security.AuthUser;
import com.litedoc.security.SecurityUtils;
import com.litedoc.service.DocumentTextService;
import com.litedoc.service.AuditService;
import com.litedoc.service.FileTreeService;
import com.litedoc.service.GitRepositoryService;
import com.litedoc.service.ProjectService;
import com.litedoc.service.RoleService;
import com.litedoc.service.UserService;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;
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

import javax.servlet.http.HttpServletRequest;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

@RestController
@RequestMapping("/sd/api")
public class ProjectController {
    private final ProjectService projects;
    private final FileTreeService files;
    private final GitRepositoryService git;
    private final DocumentTextService textService;
    private final RoleService roles;
    private final UserService users;
    private final AppProperties properties;
    private final AuditService audit;

    public ProjectController(ProjectService projects, FileTreeService files, GitRepositoryService git,
                             DocumentTextService textService, RoleService roles, UserService users,
                             AppProperties properties, AuditService audit) {
        this.projects = projects;
        this.files = files;
        this.git = git;
        this.textService = textService;
        this.roles = roles;
        this.users = users;
        this.properties = properties;
        this.audit = audit;
    }

    @GetMapping("/roles/assignable")
    public ApiResponse<List<Map<String, Object>>> assignableRoles() {
        List<Map<String, Object>> available = new ArrayList<Map<String, Object>>();
        for (Map<String, Object> role : roles.listRoles()) {
            if (Boolean.TRUE.equals(role.get("useable"))) available.add(role);
        }
        return ApiResponse.ok(available);
    }

    @GetMapping("/users/lookup")
    public ApiResponse<List<Map<String, Object>>> userLookup(@RequestParam(required = false) String keyword) {
        List<Map<String, Object>> available = new ArrayList<Map<String, Object>>();
        for (Map<String, Object> user : users.list(keyword)) {
            if ("0".equals(user.get("loginFlag"))) available.add(user);
        }
        return ApiResponse.ok(available);
    }

    @GetMapping("/projects")
    public ApiResponse<List<Map<String, Object>>> list(@RequestParam(required = false) String keyword) {
        return ApiResponse.ok(projects.listAccessible(SecurityUtils.current(), keyword));
    }

    @PostMapping("/projects")
    public ApiResponse<Map<String, Object>> create(@RequestBody Map<String, Object> body) {
        Map<String, Object> project = projects.create(SecurityUtils.current(),
                WebUtils.str(body, "code"), WebUtils.str(body, "name"),
                WebUtils.str(body, "description"), WebUtils.str(body, "defaultBranch"),
                WebUtils.str(body, "folderId"));
        return ApiResponse.ok("项目与 Git 仓库已创建", project);
    }

    @GetMapping("/projects/{id}")
    public ApiResponse<Map<String, Object>> get(@PathVariable String id) {
        return ApiResponse.ok(projects.get(id, SecurityUtils.current()));
    }

    @PutMapping("/projects/{id}")
    public ApiResponse<Map<String, Object>> update(@PathVariable String id, @RequestBody Map<String, Object> body) {
        return ApiResponse.ok("项目已更新", projects.update(id, SecurityUtils.current(),
                WebUtils.str(body, "name"), WebUtils.str(body, "description"),
                WebUtils.str(body, "defaultBranch"), WebUtils.str(body, "folderId"),
                body.containsKey("folderId")));
    }

    @DeleteMapping("/projects/{id}")
    public ApiResponse<Void> delete(@PathVariable String id) {
        projects.delete(id, SecurityUtils.current());
        return ApiResponse.ok("项目及 Git 仓库已删除", null);
    }

    @GetMapping("/projects/{id}/members")
    public ApiResponse<List<Map<String, Object>>> members(@PathVariable String id) {
        return ApiResponse.ok(projects.members(id, SecurityUtils.current()));
    }

    @PostMapping("/projects/{id}/members")
    public ApiResponse<Map<String, Object>> addMember(@PathVariable String id, @RequestBody Map<String, Object> body) {
        return ApiResponse.ok("项目成员已保存", projects.addOrUpdateMember(id, SecurityUtils.current(),
                WebUtils.str(body, "userId"), WebUtils.str(body, "loginName"),
                WebUtils.str(body, "roleId"), WebUtils.str(body, "roleCode")));
    }

    @PutMapping("/projects/{id}/members/{userId}")
    public ApiResponse<Map<String, Object>> updateMember(@PathVariable String id, @PathVariable String userId,
                                                         @RequestBody Map<String, Object> body) {
        return ApiResponse.ok("成员角色已更新", projects.updateMember(id, userId,
                SecurityUtils.current(), WebUtils.str(body, "roleId")));
    }

    @DeleteMapping("/projects/{id}/members/{userId}")
    public ApiResponse<Void> removeMember(@PathVariable String id, @PathVariable String userId) {
        projects.removeMember(id, userId, SecurityUtils.current());
        return ApiResponse.ok("项目成员已移除", null);
    }

    @GetMapping("/projects/{id}/clone-info")
    public ApiResponse<Map<String, Object>> cloneInfo(@PathVariable String id, HttpServletRequest request) {
        AuthUser actor = SecurityUtils.current();
        Map<String, Object> project = projects.get(id, actor);
        String base = WebUtils.baseUrl(request, properties.getPublicBaseUrl());
        Map<String, Object> result = new LinkedHashMap<String, Object>();
        result.put("repoKey", project.get("repoKey"));
        result.put("defaultBranch", project.get("defaultBranch"));
        result.put("url", base + "/sd/git/" + project.get("repoKey") + ".git");
        result.put("loginName", actor.getLoginName());
        result.put("authHint", "使用 LiteDoc 登录名和个人访问令牌作为 HTTP Basic 凭据");
        result.put("readOnly", true);
        return ApiResponse.ok(result);
    }

    @GetMapping("/projects/{id}/folders/tree")
    public ApiResponse<Map<String, Object>> folderTree(@PathVariable String id) {
        return ApiResponse.ok(files.tree(id, SecurityUtils.current()));
    }

    @PostMapping("/projects/{id}/folders")
    public ApiResponse<Map<String, Object>> createFolder(@PathVariable String id,
                                                         @RequestBody Map<String, Object> body) {
        return ApiResponse.ok("目录已创建", files.createFolder(id, SecurityUtils.current(),
                WebUtils.required(body, "name", "请输入目录名称"), WebUtils.str(body, "parentId")));
    }

    @PutMapping("/projects/{id}/folders/{folderId}")
    public ApiResponse<Map<String, Object>> updateFolder(@PathVariable String id, @PathVariable String folderId,
                                                         @RequestBody Map<String, Object> body) {
        return ApiResponse.ok("目录已更新", files.updateFolder(id, folderId, SecurityUtils.current(),
                WebUtils.str(body, "name"), WebUtils.str(body, "parentId")));
    }

    @DeleteMapping("/projects/{id}/folders/{folderId}")
    public ApiResponse<Void> deleteFolder(@PathVariable String id, @PathVariable String folderId) {
        files.deleteFolder(id, folderId, SecurityUtils.current());
        return ApiResponse.ok("目录已移入回收站", null);
    }

    @PostMapping("/projects/{id}/links")
    public ApiResponse<Map<String, Object>> createLink(@PathVariable String id,
                                                       @RequestBody Map<String, Object> body) {
        return ApiResponse.ok("链接已创建", files.createLink(id, SecurityUtils.current(),
                WebUtils.str(body, "folderId"), WebUtils.required(body, "name", "请输入链接名称"),
                WebUtils.required(body, "url", "请输入跳转链接")));
    }

    @GetMapping("/projects/{id}/documents")
    public ApiResponse<PageResult<Map<String, Object>>> documents(
            @PathVariable String id,
            @RequestParam(required = false) String folderId,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String extension,
            @RequestParam(required = false) String sort,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "50") int size) {
        return ApiResponse.ok(files.listDocuments(id, SecurityUtils.current(), folderId, keyword,
                extension, sort, page, size));
    }

    @PostMapping("/projects/{id}/export")
    public ResponseEntity<StreamingResponseBody> exportSelection(@PathVariable String id,
                                                                 @RequestBody Map<String, Object> body,
                                                                 HttpServletRequest request) {
        AuthUser actor = SecurityUtils.current();
        Map<String, Object> project = projects.get(id, actor);
        FileTreeService.ExportSnapshot snapshot = files.exportSelection(id, actor,
                stringList(body.get("documentIds")), stringList(body.get("folderIds")));
        String code = String.valueOf(project.get("code")).replaceAll("[^A-Za-z0-9._-]", "_");
        String fileName = code + "-selected.zip";
        String encoded;
        try {
            encoded = URLEncoder.encode(fileName, StandardCharsets.UTF_8.name()).replace("+", "%20");
        } catch (Exception ex) {
            encoded = "project-files.zip";
        }
        audit.log(actor, "PROJECT_EXPORT", id, "PROJECT", id,
                "导出所选内容，共 " + snapshot.files.size() + " 个文件",
                WebUtils.ip(request), request.getRequestURI());
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType("application/zip"));
        headers.set("Content-Disposition", "attachment; filename*=UTF-8''" + encoded);
        headers.set("X-Content-Type-Options", "nosniff");
        headers.setCacheControl("no-store");
        StreamingResponseBody streamBody = output -> {
            ZipOutputStream zip = new ZipOutputStream(output);
            for (String directory : snapshot.directories) {
                zip.putNextEntry(new ZipEntry(directory));
                zip.closeEntry();
            }
            for (Map.Entry<String, byte[]> item : snapshot.files.entrySet()) {
                zip.putNextEntry(new ZipEntry(item.getKey()));
                zip.write(item.getValue());
                zip.closeEntry();
            }
            zip.finish();
            zip.flush();
        };
        return new ResponseEntity<StreamingResponseBody>(streamBody, headers, HttpStatus.OK);
    }

    @PostMapping("/projects/{id}/documents/upload")
    public ApiResponse<List<Map<String, Object>>> upload(
            @PathVariable String id,
            @RequestParam("files") MultipartFile[] uploadFiles,
            @RequestParam(required = false) String folderId,
            @RequestParam(required = false) String description,
            @RequestParam(required = false) String tags,
            @RequestParam(required = false) String note) {
        return ApiResponse.ok("文件已提交到项目 Git 仓库", files.upload(id, SecurityUtils.current(),
                folderId, uploadFiles, description, tags, note));
    }

    @PostMapping("/projects/{id}/documents/new")
    public ApiResponse<Map<String, Object>> createTextDocument(@PathVariable String id,
                                                               @RequestBody Map<String, Object> body) {
        return ApiResponse.ok("文档已创建并提交到 Git 仓库",
                files.createTextDocument(id, SecurityUtils.current(), WebUtils.str(body, "folderId"),
                        WebUtils.required(body, "name", "请输入文件名"),
                        WebUtils.str(body, "extension"), WebUtils.str(body, "content")));
    }

    @PostMapping("/projects/{id}/import-zip")
    public ApiResponse<Map<String, Object>> importZip(@PathVariable String id,
                                                      @RequestParam("file") MultipartFile file,
                                                      @RequestParam(required = false) String folderId) {
        return ApiResponse.ok("ZIP 已导入当前目录", files.importZip(id, SecurityUtils.current(), folderId, file));
    }

    @PostMapping("/projects/{id}/documents/batch-delete")
    public ApiResponse<Void> batchDelete(@PathVariable String id, @RequestBody Map<String, Object> body) {
        // 以实际文档所属项目校验权限，id 仅作为路由上下文。
        files.batchDelete(stringList(body.get("ids")), SecurityUtils.current());
        return ApiResponse.ok("所选文档已移入回收站", null);
    }

    @PostMapping("/projects/{id}/documents/batch-move")
    public ApiResponse<Void> batchMove(@PathVariable String id, @RequestBody Map<String, Object> body) {
        files.batchMove(stringList(body.get("ids")), WebUtils.str(body, "folderId"), SecurityUtils.current());
        return ApiResponse.ok("所选文档已移动", null);
    }

    @GetMapping("/projects/{id}/repo/tree")
    public ApiResponse<Map<String, Object>> repotree(@PathVariable String id,
                                                     @RequestParam(required = false) String ref,
                                                     @RequestParam(required = false) String path) {
        return ApiResponse.ok(files.repoTree(id, ref, path, SecurityUtils.current()));
    }

    @GetMapping("/projects/{id}/repo/blob")
    public ApiResponse<Map<String, Object>> repoBlob(@PathVariable String id,
                                                     @RequestParam(required = false) String ref,
                                                     @RequestParam String path) {
        AuthUser actor = SecurityUtils.current();
        ProjectService.ProjectAccess access = projects.requirePermission(id, actor, "project:view");
        String commitRef = ref == null || ref.trim().isEmpty() ? access.defaultBranch : ref;
        GitRepositoryService.GitBlob blob = git.readFile(access.repoKey, commitRef, path);
        String ext = com.litedoc.util.FileNames.extension(path);
        String mime = textService.mimeType(path, ext);
        Map<String, Object> result = new LinkedHashMap<String, Object>();
        result.put("path", path);
        result.put("commit", blob.commitId);
        result.put("blobId", blob.blobId);
        result.put("sizeBytes", blob.bytes.length);
        result.put("binary", !textService.isText(ext));
        if (textService.isText(ext)) {
            result.put("preview", textService.preview(ext, blob.bytes));
        } else {
            result.put("binary", true);
        }
        result.put("mimeType", mime);
        return ApiResponse.ok(result);
    }

    @GetMapping("/projects/{id}/repo/raw")
    public ResponseEntity<byte[]> repoRaw(@PathVariable String id,
                                          @RequestParam(required = false) String ref,
                                          @RequestParam String path,
                                          @RequestParam(defaultValue = "false") boolean download) {
        AuthUser actor = SecurityUtils.current();
        ProjectService.ProjectAccess access = projects.requirePermission(id, actor, "project:view");
        String commitRef = ref == null || ref.trim().isEmpty() ? access.defaultBranch : ref;
        GitRepositoryService.GitBlob blob = git.readFile(access.repoKey, commitRef, path);
        String fileName = com.litedoc.util.FileNames.baseName(path);
        String encoded;
        try {
            encoded = URLEncoder.encode(fileName, StandardCharsets.UTF_8.name()).replace("+", "%20");
        } catch (Exception ex) {
            encoded = "document";
        }
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType(textService.mimeType(fileName,
                com.litedoc.util.FileNames.extension(fileName))));
        headers.set("Content-Disposition", (download ? "attachment" : "inline") + "; filename*=UTF-8''" + encoded);
        headers.set("X-Content-Type-Options", "nosniff");
        return new ResponseEntity<byte[]>(blob.bytes, headers, HttpStatus.OK);
    }

    @GetMapping("/projects/{id}/repo/commits")
    public ApiResponse<List<Map<String, Object>>> repoCommits(@PathVariable String id,
                                                              @RequestParam(required = false) String branch,
                                                              @RequestParam(defaultValue = "0") int skip,
                                                              @RequestParam(defaultValue = "50") int limit) {
        AuthUser actor = SecurityUtils.current();
        ProjectService.ProjectAccess access = projects.requirePermission(id, actor, "project:view");
        String targetBranch = branch == null || branch.trim().isEmpty() ? access.defaultBranch : branch;
        return ApiResponse.ok(git.commits(access.repoKey, targetBranch, Math.min(100, Math.max(1, limit)),
                Math.max(0, skip)));
    }

    @GetMapping("/projects/{id}/repo/commits/{sha}")
    public ApiResponse<Map<String, Object>> repoCommit(@PathVariable String id, @PathVariable String sha) {
        ProjectService.ProjectAccess access = projects.requirePermission(id, SecurityUtils.current(), "project:view");
        return ApiResponse.ok(git.commitDetail(access.repoKey, sha));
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
