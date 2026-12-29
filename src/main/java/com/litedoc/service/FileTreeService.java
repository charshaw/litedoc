package com.litedoc.service;

import com.litedoc.common.ApiException;
import com.litedoc.common.PageResult;
import com.litedoc.config.AppProperties;
import com.litedoc.security.AuthUser;
import com.litedoc.util.FileNames;
import com.litedoc.util.Hashes;
import com.litedoc.util.Ids;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

@Service
public class FileTreeService {
    private static final int MAX_ZIP_ENTRIES = 2000;
    private static final long MAX_ZIP_ENTRY_BYTES = 50L * 1024L * 1024L;
    private static final long MAX_ZIP_TOTAL_BYTES = 200L * 1024L * 1024L;
    private final JdbcTemplate jdbc;
    private final ProjectService projects;
    private final GitRepositoryService git;
    private final LatestFileCopyService latestFiles;
    private final DocumentTextService textService;
    private final AuditService audit;
    private final AppProperties properties;

    public FileTreeService(JdbcTemplate jdbc, ProjectService projects, GitRepositoryService git,
                           LatestFileCopyService latestFiles,
                           DocumentTextService textService, AuditService audit, AppProperties properties) {
        this.jdbc = jdbc;
        this.projects = projects;
        this.git = git;
        this.latestFiles = latestFiles;
        this.textService = textService;
        this.audit = audit;
        this.properties = properties;
    }

    public Map<String, Object> tree(String projectId, AuthUser actor) {
        projects.requirePermission(projectId, actor, "project:view");
        List<Map<String, Object>> folders = jdbc.queryForList(
                "SELECT f.id,f.project_id AS projectId,f.parent_id AS parentId,f.parent_ids AS parentIds," +
                        "f.name,f.path,f.sort,f.create_date AS createDate,f.update_date AS updateDate," +
                        "(SELECT COUNT(*) FROM sd_doc_file x WHERE x.project_id=f.project_id AND x.folder_id=f.id " +
                        "AND x.del_flag=0) AS fileCount FROM sd_doc_folder f WHERE f.project_id=? AND f.del_flag=0 " +
                        "ORDER BY f.path", projectId);
        Long rootCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM sd_doc_file WHERE project_id=? AND folder_id='0' AND del_flag=0",
                Long.class, projectId);
        Map<String, Object> result = new LinkedHashMap<String, Object>();
        result.put("folders", folders);
        result.put("rootFileCount", rootCount == null ? 0 : rootCount);
        return result;
    }

    @Transactional
    public Map<String, Object> createFolder(String projectId, AuthUser actor, String rawName, String parentId) {
        projects.requirePermission(projectId, actor, "file:update");
        String name = FileNames.cleanFolderName(rawName);
        Map<String, Object> parent = requireFolder(projectId, normalizeRoot(parentId), false);
        String parentPath = parent == null ? "" : String.valueOf(parent.get("path"));
        String parentIds = parent == null ? "0," : String.valueOf(parent.get("parent_ids")) + parent.get("id") + ",";
        String path = FileNames.joinPath(parentPath, name);
        ensureFolderPathAvailable(projectId, path, null);
        String id = Ids.newId();
        Timestamp now = now();
        jdbc.update("INSERT INTO sd_doc_folder(id,project_id,parent_id,parent_ids,name,path,sort,create_by,create_date,update_by,update_date,del_flag) " +
                        "VALUES(?,?,?,?,?,?,0,?,?,?,?,0)",
                id, projectId, parent == null ? "0" : parent.get("id"), parentIds, name, path,
                actor.getId(), now, actor.getId(), now);
        audit.log(actor, "FOLDER_CREATE", projectId, "FOLDER", id, "新建目录 " + path, null, null);
        return folderView(requireFolder(projectId, id, false));
    }

    @Transactional
    public Map<String, Object> updateFolder(String projectId, String folderId, AuthUser actor,
                                            String rawName, String targetParentId) {
        ProjectService.ProjectAccess access = projects.requirePermission(projectId, actor, "file:update");
        Map<String, Object> folder = requireFolder(projectId, folderId, false);
        String oldPath = String.valueOf(folder.get("path"));
        String newName = rawName == null || rawName.trim().isEmpty()
                ? String.valueOf(folder.get("name")) : FileNames.cleanFolderName(rawName);
        String parentId = targetParentId == null ? String.valueOf(folder.get("parent_id")) : normalizeRoot(targetParentId);
        if (parentId.equals(folderId)) {
            throw ApiException.badRequest("目录不能移动到自身");
        }
        Map<String, Object> newParent = requireFolder(projectId, parentId, false);
        if (newParent != null) {
            String targetParentPath = String.valueOf(newParent.get("path"));
            if (targetParentPath.equals(oldPath) || targetParentPath.startsWith(oldPath + "/")) {
                throw ApiException.badRequest("目录不能移动到自己的子目录中");
            }
        }
        String newParentPath = newParent == null ? "" : String.valueOf(newParent.get("path"));
        String newRootPath = FileNames.joinPath(newParentPath, newName);
        if (newRootPath.equals(oldPath)) {
            return folderView(folder);
        }
        ensureFolderPathAvailable(projectId, newRootPath, folderId);
        List<Map<String, Object>> subFolders = jdbc.queryForList(
                "SELECT * FROM sd_doc_folder WHERE project_id=? AND del_flag=0 AND (path=? OR path LIKE ?) ORDER BY path",
                projectId, oldPath, oldPath + "/%");
        List<Map<String, Object>> docs = jdbc.queryForList(
                "SELECT * FROM sd_doc_file WHERE project_id=? AND del_flag=0 AND path LIKE ?",
                projectId, oldPath + "/%");
        Map<String, byte[]> upserts = new LinkedHashMap<String, byte[]>();
        Set<String> deletes = new LinkedHashSet<String>();
        for (Map<String, Object> doc : docs) {
            String oldDocPath = String.valueOf(doc.get("path"));
            String newDocPath = newRootPath + oldDocPath.substring(oldPath.length());
            ensureActivePathAvailable(projectId, newDocPath, String.valueOf(doc.get("id")));
            byte[] bytes = git.readFile(access.repoKey, String.valueOf(doc.get("git_commit")), oldDocPath).bytes;
            upserts.put(newDocPath, bytes);
            deletes.add(oldDocPath);
        }
        String oldHead = accessHead(access);
        String newCommit = oldHead;
        if (!upserts.isEmpty()) {
            newCommit = git.commitChanges(access.repoKey, access.defaultBranch, upserts, deletes,
                    Collections.<String>emptySet(), actor, "refactor: 移动目录 " + oldPath + " 到 " + newRootPath);
        }
        try {
            Timestamp now = now();
            String newParentIds = newParent == null ? "0," : String.valueOf(newParent.get("parent_ids")) + parentId + ",";
            jdbc.update("UPDATE sd_doc_folder SET name=?,path=?,parent_id=?,parent_ids=?,update_by=?,update_date=? WHERE id=?",
                    newName, newRootPath, parentId, newParentIds, actor.getId(), now, folderId);
            for (Map<String, Object> sub : subFolders) {
                String subId = String.valueOf(sub.get("id"));
                if (subId.equals(folderId)) continue;
                String subOld = String.valueOf(sub.get("path"));
                String subNew = newRootPath + subOld.substring(oldPath.length());
                String parentIds = String.valueOf(sub.get("parent_ids"));
                if (parentIds.contains(oldPath)) {
                    parentIds = parentIds.replace(oldPath, newRootPath);
                }
                jdbc.update("UPDATE sd_doc_folder SET path=?,parent_ids=?,update_by=?,update_date=? WHERE id=?",
                        subNew, parentIds, actor.getId(), now, subId);
            }
            for (Map<String, Object> doc : docs) {
                String oldDocPath = String.valueOf(doc.get("path"));
                String newDocPath = newRootPath + oldDocPath.substring(oldPath.length());
                String blobId = git.readFile(access.repoKey, newCommit, newDocPath).blobId;
                jdbc.update("UPDATE sd_doc_file SET path=?,git_commit=?,git_blob_id=?,update_by=?,update_date=? WHERE id=?",
                        newDocPath, newCommit, blobId, actor.getId(), now, doc.get("id"));
            }
        } catch (RuntimeException ex) {
            if (!oldHead.equals(newCommit)) {
                git.rollbackBranch(access.repoKey, access.defaultBranch, newCommit, oldHead);
            }
            throw ex;
        }
        refreshHead(projectId, access);
        latestFiles.apply(access.repoKey, upserts, deletes, Collections.<String>emptySet());
        audit.log(actor, "FOLDER_MOVE", projectId, "FOLDER", folderId,
                "移动/重命名目录 " + oldPath + " -> " + newRootPath, null, null);
        return folderView(requireFolder(projectId, folderId, false));
    }

    @Transactional
    public void deleteFolder(String projectId, String folderId, AuthUser actor) {
        ProjectService.ProjectAccess access = projects.requirePermission(projectId, actor, "file:delete");
        Map<String, Object> folder = requireFolder(projectId, folderId, false);
        String folderPath = String.valueOf(folder.get("path"));
        List<Map<String, Object>> subFolders = jdbc.queryForList(
                "SELECT id FROM sd_doc_folder WHERE project_id=? AND del_flag=0 AND (path=? OR path LIKE ?)",
                projectId, folderPath, folderPath + "/%");
        String oldHead = accessHead(access);
        String newCommit = git.commitChanges(access.repoKey, access.defaultBranch,
                Collections.<String, byte[]>emptyMap(), Collections.<String>emptySet(),
                Collections.singleton(folderPath), actor, "chore: 删除目录 " + folderPath + " 到回收站");
        try {
            Timestamp now = now();
            jdbc.update("UPDATE sd_doc_folder SET del_flag=1,update_by=?,update_date=? " +
                            "WHERE project_id=? AND (path=? OR path LIKE ?) AND del_flag=0",
                    actor.getId(), now, projectId, folderPath, folderPath + "/%");
            jdbc.update("UPDATE sd_doc_file SET del_flag=1,update_by=?,update_date=? " +
                            "WHERE project_id=? AND path LIKE ? AND del_flag=0",
                    actor.getId(), now, projectId, folderPath + "/%");
        } catch (RuntimeException ex) {
            git.rollbackBranch(access.repoKey, access.defaultBranch, newCommit, oldHead);
            throw ex;
        }
        refreshHead(projectId, access);
        latestFiles.apply(access.repoKey, Collections.<String, byte[]>emptyMap(),
                Collections.<String>emptySet(), Collections.singleton(folderPath));
        audit.log(actor, "FOLDER_DELETE", projectId, "FOLDER", folderId,
                "删除目录 " + folderPath + "，共 " + subFolders.size() + " 个子目录", null, null);
    }

    public PageResult<Map<String, Object>> listDocuments(String projectId, AuthUser actor, String folderId,
                                                          String keyword, String extension, String sort,
                                                          int page, int size) {
        projects.requirePermission(projectId, actor, "project:view");
        int safePage = Math.max(1, page);
        int safeSize = Math.min(100, Math.max(1, size));
        StringBuilder where = new StringBuilder(" WHERE f.project_id=? AND f.del_flag=0");
        List<Object> args = new ArrayList<Object>();
        args.add(projectId);
        if (folderId != null && !folderId.trim().isEmpty() && !"all".equalsIgnoreCase(folderId)) {
            where.append(" AND f.folder_id=?");
            args.add(normalizeRoot(folderId));
        }
        if (keyword != null && !keyword.trim().isEmpty()) {
            String like = "%" + AuditService.escapeLike(keyword.trim()) + "%";
            where.append(" AND (f.name LIKE ? ESCAPE '\\' OR f.file_name LIKE ? ESCAPE '\\' " +
                    "OR COALESCE(f.tags,'') LIKE ? ESCAPE '\\' OR COALESCE(f.description,'') LIKE ? ESCAPE '\\')");
            args.add(like); args.add(like); args.add(like); args.add(like);
        }
        if (extension != null && !extension.trim().isEmpty()) {
            where.append(" AND f.extension=?");
            args.add(extension.trim().toLowerCase());
        }
        String order;
        if ("name".equalsIgnoreCase(sort)) order = "f.name COLLATE NOCASE ASC";
        else if ("size".equalsIgnoreCase(sort)) order = "f.size_bytes DESC";
        else if ("oldest".equalsIgnoreCase(sort)) order = "f.update_date ASC";
        else order = "f.update_date DESC";
        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM sd_doc_file f" + where, Long.class, args.toArray());
        List<Object> qargs = new ArrayList<Object>(args);
        qargs.add(safeSize);
        qargs.add((safePage - 1) * safeSize);
        List<Map<String, Object>> rows = jdbc.queryForList(DOC_SELECT + where + " ORDER BY " + order +
                " LIMIT ? OFFSET ?", qargs.toArray());
        List<Map<String, Object>> items = new ArrayList<Map<String, Object>>();
        for (Map<String, Object> row : rows) {
            items.add(documentView(row));
        }
        return new PageResult<Map<String, Object>>(items, total == null ? 0 : total, safePage, safeSize);
    }

    @Transactional
    public Map<String, Object> createLink(String projectId, AuthUser actor, String folderId,
                                          String rawName, String rawUrl) {
        String url = normalizeLinkUrl(rawUrl);
        String baseName = FileNames.cleanFileName(rawName == null ? "" : rawName.trim());
        if (baseName.toLowerCase().endsWith(".lnk")) {
            baseName = baseName.substring(0, baseName.length() - 4);
        }
        if (baseName.isEmpty()) throw ApiException.badRequest("请输入链接名称");
        String fileName = baseName + ".lnk";
        byte[] content = (url + "\n").getBytes(StandardCharsets.UTF_8);
        MultipartFile linkFile = new BytesMultipartFile(fileName, content);
        return upload(projectId, actor, folderId, new MultipartFile[]{linkFile},
                "超链接", "链接", "新建超链接").get(0);
    }

    @Transactional
    public Map<String, Object> updateLink(String documentId, AuthUser actor, String rawUrl) {
        Map<String, Object> doc = requireDocument(documentId, false);
        if (!"lnk".equals(String.valueOf(doc.get("extension")).toLowerCase())) {
            throw ApiException.badRequest("该文档不是 lnk 超链接文件");
        }
        String url = normalizeLinkUrl(rawUrl);
        String fileName = String.valueOf(doc.get("file_name"));
        byte[] content = (url + "\n").getBytes(StandardCharsets.UTF_8);
        return newVersion(documentId, actor, new BytesMultipartFile(fileName, content), "更新链接");
    }

    private String normalizeLinkUrl(String rawUrl) {
        String value = rawUrl == null ? "" : rawUrl.replace("\uFEFF", "").trim().replace("\\", "");
        if (value.isEmpty()) throw ApiException.badRequest("请输入跳转链接");
        if (value.contains("\r") || value.contains("\n")) {
            throw ApiException.badRequest("链接格式不正确");
        }
        if (!value.matches("(?i)^[a-z][a-z0-9+.-]*:.*")) {
            value = "https://" + value;
        }
        try {
            URL url = new URL(value);
            String protocol = url.getProtocol().toLowerCase();
            if (!"http".equals(protocol) && !"https".equals(protocol)) {
                throw ApiException.badRequest("仅支持 http 或 https 链接");
            }
            url.toURI();
            return url.toString();
        } catch (ApiException ex) {
            throw ex;
        } catch (Exception ex) {
            throw ApiException.badRequest("链接格式不正确");
        }
    }

    @Transactional
    public Map<String, Object> importZip(String projectId, AuthUser actor, String folderId,
                                         MultipartFile archive) {
        ProjectService.ProjectAccess access = projects.requirePermission(projectId, actor, "file:upload");
        if (archive == null || archive.isEmpty()) throw ApiException.badRequest("请选择要导入的 ZIP 文件");
        if (archive.getSize() > properties.getUploadMaxBytes()) {
            throw ApiException.badRequest("ZIP 文件不能超过 50MB");
        }
        String archiveName = FileNames.cleanFileName(archive.getOriginalFilename());
        if (!archiveName.toLowerCase().endsWith(".zip")) {
            throw ApiException.badRequest("导入功能仅支持 .zip 文件");
        }

        Map<String, byte[]> relativeFiles = new LinkedHashMap<String, byte[]>();
        Set<String> relativeDirectories = new LinkedHashSet<String>();
        int entryCount = 0;
        int skippedEntries = 0;
        long totalBytes = 0L;
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(archive.getBytes()))) {
            ZipEntry entry;
            byte[] buffer = new byte[8192];
            while ((entry = zip.getNextEntry()) != null) {
                entryCount++;
                if (entryCount > MAX_ZIP_ENTRIES) {
                    throw ApiException.badRequest("ZIP 包内文件数量超过 2000 个限制");
                }
                String rawName = entry.getName();
                if (isIgnoredZipEntry(rawName)) {
                    skippedEntries++;
                    zip.closeEntry();
                    continue;
                }
                boolean directory = entry.isDirectory() || rawName.endsWith("/") || rawName.endsWith("\\");
                String relative = normalizeZipPath(rawName);
                if (relative.isEmpty()) {
                    zip.closeEntry();
                    continue;
                }
                if (directory) {
                    addZipParentDirectories(relative, relativeDirectories);
                    zip.closeEntry();
                    continue;
                }
                String fileName = FileNames.baseName(relative);
                FileNames.validateUpload(fileName);
                if (relativeFiles.containsKey(relative)) {
                    throw ApiException.conflict("ZIP 包内存在重复文件路径: " + relative);
                }
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                long entryBytes = 0L;
                int read;
                while ((read = zip.read(buffer)) != -1) {
                    entryBytes += read;
                    totalBytes += read;
                    if (entryBytes > MAX_ZIP_ENTRY_BYTES) {
                        throw ApiException.badRequest("ZIP 内单个文件解压后不能超过 50MB: " + relative);
                    }
                    if (totalBytes > MAX_ZIP_TOTAL_BYTES) {
                        throw ApiException.badRequest("ZIP 解压后的总大小不能超过 200MB");
                    }
                    out.write(buffer, 0, read);
                }
                relativeFiles.put(relative, out.toByteArray());
                String parent = FileNames.parentPath(relative);
                if (!parent.isEmpty()) addZipParentDirectories(parent, relativeDirectories);
                zip.closeEntry();
            }
        } catch (ApiException ex) {
            throw ex;
        } catch (Exception ex) {
            throw ApiException.badRequest("ZIP 解压失败: " + ex.getMessage());
        }
        if (relativeFiles.isEmpty() && relativeDirectories.isEmpty()) {
            throw ApiException.badRequest("ZIP 包内没有可导入的文件或目录");
        }

        Map<String, Object> baseFolder = requireFolder(projectId, normalizeRoot(folderId), false);
        Map<String, Map<String, Object>> folderByRelative = new LinkedHashMap<String, Map<String, Object>>();
        int createdFolders = 0;
        List<String> directoryList = new ArrayList<String>(relativeDirectories);
        directoryList.sort((a, b) -> {
            int compare = Integer.compare(a.split("/").length, b.split("/").length);
            return compare != 0 ? compare : a.compareTo(b);
        });
        for (String relativeDir : directoryList) {
            createdFolders += ensureZipFolder(projectId, actor, baseFolder, relativeDir, folderByRelative);
        }

        Map<String, byte[]> fullUploads = new LinkedHashMap<String, byte[]>();
        Map<String, String> folderKeyByFullPath = new LinkedHashMap<String, String>();
        Map<String, Map<String, Object>> existingByPath = new LinkedHashMap<String, Map<String, Object>>();
        for (Map.Entry<String, byte[]> item : relativeFiles.entrySet()) {
            String relative = item.getKey();
            String parentRelative = FileNames.parentPath(relative);
            Map<String, Object> parentFolder = parentRelative.isEmpty()
                    ? baseFolder : folderByRelative.get(parentRelative);
            if (!parentRelative.isEmpty() && parentFolder == null) {
                createdFolders += ensureZipFolder(projectId, actor, baseFolder, parentRelative, folderByRelative);
                parentFolder = folderByRelative.get(parentRelative);
            }
            String parentPath = parentFolder == null ? "" : String.valueOf(parentFolder.get("path"));
            String folderKey = parentFolder == null ? "0" : String.valueOf(parentFolder.get("id"));
            String fileName = FileNames.baseName(relative);
            String fullPath = FileNames.joinPath(parentPath, fileName);
            if (fullUploads.containsKey(fullPath)) {
                throw ApiException.conflict("ZIP 导入后存在重复文件路径: " + fullPath);
            }
            fullUploads.put(fullPath, item.getValue());
            folderKeyByFullPath.put(fullPath, folderKey);
            List<Map<String, Object>> existing = jdbc.queryForList(
                    "SELECT * FROM sd_doc_file WHERE project_id=? AND path=? AND del_flag=0 " +
                            "ORDER BY create_date LIMIT 1", projectId, fullPath);
            if (!existing.isEmpty()) existingByPath.put(fullPath, existing.get(0));
        }
        if (!existingByPath.isEmpty()) {
            projects.requirePermission(projectId, actor, "file:update");
        }

        String oldHead = accessHead(access);
        String newCommit = oldHead;
        if (!fullUploads.isEmpty()) {
            String message = "docs: 导入 ZIP 压缩包（" + fullUploads.size() + " 个文件）";
            newCommit = git.commitChanges(access.repoKey, access.defaultBranch, fullUploads,
                    Collections.<String>emptySet(), Collections.<String>emptySet(), actor, message);
        }
        List<String> affectedIds = new ArrayList<String>();
        Timestamp now = now();
        try {
            for (Map.Entry<String, byte[]> item : fullUploads.entrySet()) {
                String fullPath = item.getKey();
                byte[] bytes = item.getValue();
                String fileName = FileNames.baseName(fullPath);
                String ext = FileNames.extension(fileName);
                String mime = textService.mimeType(fileName, ext);
                GitRepositoryService.GitBlob blob = git.readFile(access.repoKey, newCommit, fullPath);
                String sha = Hashes.sha256Hex(bytes);
                String extracted = textService.extractText(ext, bytes);
                Map<String, Object> existing = existingByPath.get(fullPath);
                if (existing == null) {
                    String fileId = Ids.newId();
                    jdbc.update("INSERT INTO sd_doc_file(id,project_id,folder_id,name,file_name,path,extension,mime_type," +
                                    "size_bytes,checksum_sha256,git_commit,git_blob_id,current_version_no,description,tags," +
                                    "extracted_text,download_count,create_by,create_date,update_by,update_date,del_flag) " +
                                    "VALUES(?,?,?,?,?,?,?,?,?,?,?,?,1,NULL,'导入',?,0,?,?,?,?,0)",
                            fileId, projectId, folderKeyByFullPath.get(fullPath), displayName(fileName), fileName,
                            fullPath, ext, mime, (long) bytes.length, sha, newCommit, blob.blobId, extracted,
                            actor.getId(), now, actor.getId(), now);
                    jdbc.update("INSERT INTO sd_doc_file_version(id,project_id,file_id,path,version_no,git_commit,git_blob_id," +
                                    "file_name,size_bytes,mime_type,checksum_sha256,note,create_by,create_date,update_by,update_date,del_flag) " +
                                    "VALUES(?,?,?,?,1,?,?,?,?,?,?,?,?,?,?,?,0)",
                            Ids.newId(), projectId, fileId, fullPath, newCommit, blob.blobId, fileName,
                            (long) bytes.length, mime, sha, "ZIP 导入", actor.getId(), now, actor.getId(), now);
                    affectedIds.add(fileId);
                } else {
                    String fileId = String.valueOf(existing.get("id"));
                    int nextVersion = ((Number) existing.get("current_version_no")).intValue() + 1;
                    jdbc.update("INSERT INTO sd_doc_file_version(id,project_id,file_id,path,version_no,git_commit,git_blob_id," +
                                    "file_name,size_bytes,mime_type,checksum_sha256,note,create_by,create_date,update_by,update_date,del_flag) " +
                                    "VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,0)",
                            Ids.newId(), projectId, fileId, fullPath, nextVersion, newCommit, blob.blobId,
                            existing.get("file_name"), (long) bytes.length, mime, sha, "ZIP 导入更新",
                            actor.getId(), now, actor.getId(), now);
                    jdbc.update("UPDATE sd_doc_file SET size_bytes=?,checksum_sha256=?,git_commit=?,git_blob_id=?," +
                                    "current_version_no=?,mime_type=?,extracted_text=?,update_by=?,update_date=? WHERE id=?",
                            (long) bytes.length, sha, newCommit, blob.blobId, nextVersion, mime, extracted,
                            actor.getId(), now, fileId);
                    affectedIds.add(fileId);
                }
            }
        } catch (RuntimeException ex) {
            if (!oldHead.equals(newCommit)) {
                git.rollbackBranch(access.repoKey, access.defaultBranch, newCommit, oldHead);
            }
            throw ex;
        }

        if (!fullUploads.isEmpty()) {
            refreshHead(projectId, access);
            latestFiles.apply(access.repoKey, fullUploads, Collections.<String>emptySet(), Collections.<String>emptySet());
        }
        int importedFiles = fullUploads.size() - existingByPath.size();
        int updatedFiles = existingByPath.size();
        audit.log(actor, "ZIP_IMPORT", projectId, "PROJECT", projectId,
                "导入 ZIP: 新文件 " + importedFiles + "，新版本 " + updatedFiles +
                        "，新建目录 " + createdFolders, null, null);
        Map<String, Object> result = new LinkedHashMap<String, Object>();
        result.put("importedFiles", importedFiles);
        result.put("updatedFiles", updatedFiles);
        result.put("createdFolders", createdFolders);
        result.put("skippedEntries", skippedEntries);
        result.put("documents", affectedIds.stream().map(id -> documentRow(id, false)).map(this::documentView)
                .collect(java.util.stream.Collectors.toList()));
        return result;
    }

    private int ensureZipFolder(String projectId, AuthUser actor, Map<String, Object> baseFolder,
                                String relativeDir, Map<String, Map<String, Object>> folderByRelative) {
        if (folderByRelative.containsKey(relativeDir)) return 0;
        String parentRelative = FileNames.parentPath(relativeDir);
        int created = 0;
        Map<String, Object> parent = baseFolder;
        if (!parentRelative.isEmpty()) {
            parent = folderByRelative.get(parentRelative);
            if (parent == null) {
                created += ensureZipFolder(projectId, actor, baseFolder, parentRelative, folderByRelative);
                parent = folderByRelative.get(parentRelative);
            }
        }
        String parentPath = parent == null ? "" : String.valueOf(parent.get("path"));
        String folderName = FileNames.baseName(relativeDir);
        String fullPath = FileNames.joinPath(parentPath, folderName);
        List<Map<String, Object>> existing = jdbc.queryForList(
                "SELECT * FROM sd_doc_folder WHERE project_id=? AND path=? AND del_flag=0",
                projectId, fullPath);
        Map<String, Object> folder;
        if (!existing.isEmpty()) {
            folder = existing.get(0);
        } else {
            String id = Ids.newId();
            Timestamp now = now();
            String parentId = parent == null ? "0" : String.valueOf(parent.get("id"));
            String parentIds = parent == null ? "0," :
                    String.valueOf(parent.get("parent_ids")) + parentId + ",";
            jdbc.update("INSERT INTO sd_doc_folder(id,project_id,parent_id,parent_ids,name,path,sort," +
                            "create_by,create_date,update_by,update_date,del_flag) VALUES(?,?,?,?,?,?,0,?,?,?,?,0)",
                    id, projectId, parentId, parentIds, folderName, fullPath, actor.getId(), now, actor.getId(), now);
            folder = new LinkedHashMap<String, Object>();
            folder.put("id", id);
            folder.put("parent_id", parentId);
            folder.put("parent_ids", parentIds);
            folder.put("name", folderName);
            folder.put("path", fullPath);
            created = 1;
        }
        folderByRelative.put(relativeDir, folder);
        return created;
    }

    private void addZipParentDirectories(String relative, Set<String> directories) {
        String cursor = relative;
        while (!cursor.isEmpty()) {
            directories.add(cursor);
            cursor = FileNames.parentPath(cursor);
        }
    }

    private boolean isIgnoredZipEntry(String rawName) {
        String name = rawName == null ? "" : rawName.replace('\\', '/');
        if (name.startsWith("__MACOSX/") || name.contains("/__MACOSX/")) return true;
        String base = FileNames.baseName(name);
        return ".DS_Store".equals(base) || "Thumbs.db".equalsIgnoreCase(base) ||
                "desktop.ini".equalsIgnoreCase(base);
    }

    private String normalizeZipPath(String rawName) {
        if (rawName == null) return "";
        String name = rawName.replace('\\', '/').replace("\u0000", "");
        while (name.startsWith("./")) name = name.substring(2);
        if (name.startsWith("/") || name.matches("^[A-Za-z]:.*")) {
            throw ApiException.badRequest("ZIP 包含非法绝对路径");
        }
        List<String> parts = new ArrayList<String>();
        for (String segment : name.split("/")) {
            if (segment.isEmpty() || ".".equals(segment)) continue;
            if ("..".equals(segment)) throw ApiException.badRequest("ZIP 包含非法上级目录路径");
            String clean = FileNames.cleanFileName(segment);
            if (!clean.isEmpty()) parts.add(clean);
            if (parts.size() > 30) throw ApiException.badRequest("ZIP 目录层级超过 30 层限制");
        }
        return String.join("/", parts);
    }

    @Transactional
    public List<Map<String, Object>> upload(String projectId, AuthUser actor, String folderId,
                                             MultipartFile[] files, String description, String tags, String note) {
        return uploadFiles(projectId, actor, folderId, files, description, tags, note, false);
    }

    @Transactional
    public Map<String, Object> createTextDocument(String projectId, AuthUser actor, String folderId,
                                                  String rawName, String rawExtension, String content) {
        ProjectService.ProjectAccess access = projects.requirePermission(projectId, actor, "file:upload");
        String ext = rawExtension == null ? "" : rawExtension.trim().toLowerCase(Locale.ROOT);
        if (!"txt".equals(ext) && !"md".equals(ext) && !"json".equals(ext)) {
            throw ApiException.badRequest("新建文档仅支持 txt、md、json 类型");
        }
        String baseName = FileNames.cleanFileName(rawName);
        String suffix = "." + ext;
        if (baseName.toLowerCase(Locale.ROOT).endsWith(suffix)) {
            baseName = baseName.substring(0, baseName.length() - suffix.length()).trim();
        }
        if (baseName.isEmpty()) throw ApiException.badRequest("请输入文件名");
        String fileName = FileNames.cleanFileName(baseName + suffix);
        FileNames.validateUpload(fileName);
        String bytesText = content == null ? "" : content;
        byte[] bytes = bytesText.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > properties.getUploadMaxBytes()) {
            throw ApiException.badRequest("初始内容不能超过 50MB");
        }
        Map<String, Object> folder = requireFolder(projectId, normalizeRoot(folderId), false);
        String folderPath = folder == null ? "" : String.valueOf(folder.get("path"));
        String path = FileNames.joinPath(folderPath, fileName);
        Long existing = jdbc.queryForObject(
                "SELECT COUNT(*) FROM sd_doc_file WHERE project_id=? AND path=? AND del_flag=0",
                Long.class, projectId, path);
        if (existing != null && existing > 0) throw ApiException.conflict("同名文件已存在：" + fileName);
        List<Map<String, Object>> created = uploadFiles(projectId, actor, folderId,
                new MultipartFile[]{new BytesMultipartFile(fileName, bytes)}, null, null,
                "新建《" + fileName + "》", true);
        return created.get(0);
    }

    private List<Map<String, Object>> uploadFiles(String projectId, AuthUser actor, String folderId,
                                                  MultipartFile[] files, String description, String tags,
                                                  String note, boolean allowEmpty) {
        ProjectService.ProjectAccess access = projects.requirePermission(projectId, actor, "file:upload");
        if (files == null || files.length == 0) {
            throw ApiException.badRequest("请选择要上传的文件");
        }
        Map<String, Object> folder = requireFolder(projectId, normalizeRoot(folderId), false);
        String folderPath = folder == null ? "" : String.valueOf(folder.get("path"));
        String folderKey = folder == null ? "0" : String.valueOf(folder.get("id"));
        Map<String, byte[]> uploads = new LinkedHashMap<String, byte[]>();
        Map<String, String> originalNames = new LinkedHashMap<String, String>();
        Map<String, Map<String, Object>> existingByPath = new LinkedHashMap<String, Map<String, Object>>();
        for (MultipartFile file : files) {
            if (file == null || (!allowEmpty && file.isEmpty())) {
                throw ApiException.badRequest("不能上传空文件");
            }
            if (file.getSize() > properties.getUploadMaxBytes()) {
                throw ApiException.badRequest("单个文件不能超过 50MB");
            }
            String fileName = FileNames.cleanFileName(file.getOriginalFilename());
            FileNames.validateUpload(fileName);
            String path = FileNames.joinPath(folderPath, fileName);
            if (uploads.containsKey(path)) {
                throw ApiException.conflict("本次上传中存在同名文件: " + fileName);
            }
            List<Map<String, Object>> existing = jdbc.queryForList(
                    "SELECT * FROM sd_doc_file WHERE project_id=? AND path=? AND del_flag=0 " +
                            "ORDER BY create_date LIMIT 1", projectId, path);
            if (!existing.isEmpty()) {
                existingByPath.put(path, existing.get(0));
            }
            try {
                uploads.put(path, file.getBytes());
                originalNames.put(path, fileName);
            } catch (IOException ex) {
                throw new IllegalStateException("读取上传文件失败", ex);
            }
        }
        String first = originalNames.values().iterator().next();
        int updatedCount = existingByPath.size();
        int newCount = uploads.size() - updatedCount;
        String message = note == null || note.trim().isEmpty()
                ? "docs: " + (updatedCount > 0 ? "上传/更新 " : "上传 ")
                + (uploads.size() == 1 ? "《" + first + "》" : uploads.size() + " 个文件")
                : "docs: " + note.trim() + (uploads.size() == 1 ? "" : "（" + first + " 等 " + uploads.size() + " 个文件）");
        String oldHead = accessHead(access);
        String newCommit = git.commitChanges(access.repoKey, access.defaultBranch, uploads,
                Collections.<String>emptySet(), Collections.<String>emptySet(), actor, message);
        List<String> affectedIds = new ArrayList<String>();
        try {
            Timestamp now = now();
            for (Map.Entry<String, byte[]> item : uploads.entrySet()) {
                String path = item.getKey();
                byte[] bytes = item.getValue();
                String fileName = originalNames.get(path);
                String ext = FileNames.extension(fileName);
                String mime = textService.mimeType(fileName, ext);
                GitRepositoryService.GitBlob blob = git.readFile(access.repoKey, newCommit, path);
                String sha = Hashes.sha256Hex(bytes);
                String extracted = textService.extractText(ext, bytes);
                Map<String, Object> existing = existingByPath.get(path);
                if (existing == null) {
                    String fileId = Ids.newId();
                    jdbc.update("INSERT INTO sd_doc_file(id,project_id,folder_id,name,file_name,path,extension,mime_type," +
                                    "size_bytes,checksum_sha256,git_commit,git_blob_id,current_version_no,description,tags," +
                                    "extracted_text,download_count,create_by,create_date,update_by,update_date,del_flag) " +
                                    "VALUES(?,?,?,?,?,?,?,?,?,?,?,?,1,?,?,?,0,?,?,?,?,0)",
                            fileId, projectId, folderKey, displayName(fileName), fileName, path, ext, mime,
                            (long) bytes.length, sha, newCommit, blob.blobId, clean(description, 590), normalizeTags(tags),
                            extracted, actor.getId(), now, actor.getId(), now);
                    jdbc.update("INSERT INTO sd_doc_file_version(id,project_id,file_id,path,version_no,git_commit,git_blob_id," +
                                    "file_name,size_bytes,mime_type,checksum_sha256,note,create_by,create_date,update_by,update_date,del_flag) " +
                                    "VALUES(?,?,?,?,1,?,?,?,?,?,?,?,?,?,?,?,0)",
                            Ids.newId(), projectId, fileId, path, newCommit, blob.blobId, fileName, (long) bytes.length,
                            mime, sha, clean(note, 240), actor.getId(), now, actor.getId(), now);
                    affectedIds.add(fileId);
                } else {
                    String fileId = String.valueOf(existing.get("id"));
                    int nextVersion = ((Number) existing.get("current_version_no")).intValue() + 1;
                    String nextDescription = description != null && !description.trim().isEmpty()
                            ? clean(description, 590) : (String) existing.get("description");
                    String nextTags = tags != null && !tags.trim().isEmpty()
                            ? normalizeTags(tags) : (String) existing.get("tags");
                    jdbc.update("INSERT INTO sd_doc_file_version(id,project_id,file_id,path,version_no,git_commit,git_blob_id," +
                                    "file_name,size_bytes,mime_type,checksum_sha256,note,create_by,create_date,update_by,update_date,del_flag) " +
                                    "VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,0)",
                            Ids.newId(), projectId, fileId, path, nextVersion, newCommit, blob.blobId, fileName,
                            (long) bytes.length, mime, sha, clean(note, 240), actor.getId(), now, actor.getId(), now);
                    jdbc.update("UPDATE sd_doc_file SET size_bytes=?,checksum_sha256=?,git_commit=?,git_blob_id=?," +
                                    "current_version_no=?,mime_type=?,description=?,tags=?,extracted_text=?," +
                                    "update_by=?,update_date=? WHERE id=?",
                            (long) bytes.length, sha, newCommit, blob.blobId, nextVersion, mime, nextDescription,
                            nextTags, extracted, actor.getId(), now, fileId);
                    affectedIds.add(fileId);
                }
            }
        } catch (RuntimeException ex) {
            git.rollbackBranch(access.repoKey, access.defaultBranch, newCommit, oldHead);
            throw ex;
        }
        refreshHead(projectId, access);
        latestFiles.apply(access.repoKey, uploads, Collections.<String>emptySet(), Collections.<String>emptySet());
        audit.log(actor, "FILE_UPLOAD", projectId, "FILE", affectedIds.size() == 1 ? affectedIds.get(0) : null,
                "上传 " + uploads.size() + " 个文件（新增 " + newCount + "，新版本 " + updatedCount + "）到 " +
                        (folderPath.isEmpty() ? "根目录" : folderPath), null, null);
        return affectedIds.stream().map(id -> documentRow(id, false)).map(this::documentView)
                .collect(java.util.stream.Collectors.toList());
    }

    @Transactional
    public Map<String, Object> updateMetadata(String documentId, AuthUser actor, String name,
                                              String description, String tags) {
        Map<String, Object> doc = requireDocument(documentId, false);
        projects.requirePermission(String.valueOf(doc.get("project_id")), actor, "file:update");
        String newName = name == null || name.trim().isEmpty() ? String.valueOf(doc.get("name")) : name.trim();
        if (newName.length() > 240) newName = newName.substring(0, 240);
        jdbc.update("UPDATE sd_doc_file SET name=?,description=?,tags=?,update_by=?,update_date=? WHERE id=?",
                newName, description == null ? doc.get("description") : clean(description, 590),
                tags == null ? doc.get("tags") : normalizeTags(tags), actor.getId(), now(), documentId);
        audit.log(actor, "FILE_METADATA", String.valueOf(doc.get("project_id")), "FILE", documentId,
                "更新文档信息 " + newName, null, null);
        return documentView(documentRow(documentId, false));
    }

    @Transactional
    public Map<String, Object> moveDocument(String documentId, AuthUser actor, String folderId, String rawFileName) {
        Map<String, Object> doc = requireDocument(documentId, false);
        String projectId = String.valueOf(doc.get("project_id"));
        ProjectService.ProjectAccess access = projects.requirePermission(projectId, actor, "file:update");
        Map<String, Object> folder = requireFolder(projectId, normalizeRoot(folderId), false);
        String folderPath = folder == null ? "" : String.valueOf(folder.get("path"));
        String fileName = rawFileName == null || rawFileName.trim().isEmpty()
                ? String.valueOf(doc.get("file_name")) : FileNames.cleanFileName(rawFileName);
        FileNames.validateUpload(fileName);
        String oldPath = String.valueOf(doc.get("path"));
        String newPath = FileNames.joinPath(folderPath, fileName);
        if (oldPath.equals(newPath)) {
            String folderKey = folder == null ? "0" : String.valueOf(folder.get("id"));
            jdbc.update("UPDATE sd_doc_file SET folder_id=?,update_by=?,update_date=? WHERE id=?",
                    folderKey, actor.getId(), now(), documentId);
            return documentView(documentRow(documentId, false));
        }
        ensureActivePathAvailable(projectId, newPath, documentId);
        byte[] bytes = git.readFile(access.repoKey, String.valueOf(doc.get("git_commit")), oldPath).bytes;
        String oldHead = accessHead(access);
        String message = "refactor: 移动/重命名 " + oldPath + " -> " + newPath;
        String newCommit = git.commitChanges(access.repoKey, access.defaultBranch,
                Collections.singletonMap(newPath, bytes), Collections.singleton(oldPath),
                Collections.<String>emptySet(), actor, message);
        try {
            GitRepositoryService.GitBlob blob = git.readFile(access.repoKey, newCommit, newPath);
            String folderKey = folder == null ? "0" : String.valueOf(folder.get("id"));
            jdbc.update("UPDATE sd_doc_file SET folder_id=?,file_name=?,path=?,extension=?,mime_type=?," +
                            "git_commit=?,git_blob_id=?,update_by=?,update_date=? WHERE id=?",
                    folderKey, fileName, newPath, FileNames.extension(fileName),
                    textService.mimeType(fileName, FileNames.extension(fileName)), newCommit, blob.blobId,
                    actor.getId(), now(), documentId);
        } catch (RuntimeException ex) {
            git.rollbackBranch(access.repoKey, access.defaultBranch, newCommit, oldHead);
            throw ex;
        }
        refreshHead(projectId, access);
        latestFiles.apply(access.repoKey, Collections.singletonMap(newPath, bytes),
                Collections.singleton(oldPath), Collections.<String>emptySet());
        audit.log(actor, "FILE_MOVE", projectId, "FILE", documentId, "移动/重命名 " + oldPath + " -> " + newPath, null, null);
        return documentView(documentRow(documentId, false));
    }

    @Transactional
    public Map<String, Object> newVersion(String documentId, AuthUser actor, MultipartFile file, String note) {
        synchronized (git) {
            Map<String, Object> doc = requireDocument(documentId, false);
            String projectId = String.valueOf(doc.get("project_id"));
            ProjectService.ProjectAccess access = projects.requirePermission(projectId, actor, "file:update");
            if (file == null || file.isEmpty()) throw ApiException.badRequest("请选择新版本文件");
            if (file.getSize() > properties.getUploadMaxBytes()) throw ApiException.badRequest("单个文件不能超过 50MB");
            byte[] bytes = bytes(file);
            String path = String.valueOf(doc.get("path"));
            int nextNo = ((Number) doc.get("current_version_no")).intValue() + 1;
            String message = note == null || note.trim().isEmpty()
                    ? "docs: 更新《" + doc.get("file_name") + "》到 v" + nextNo
                    : "docs: " + note.trim() + "（v" + nextNo + "）";
            String oldHead = accessHead(access);
            String newCommit = git.commitChanges(access.repoKey, access.defaultBranch,
                    Collections.singletonMap(path, bytes), Collections.<String>emptySet(),
                    Collections.<String>emptySet(), actor, message);
            try {
                String ext = FileNames.extension(String.valueOf(doc.get("file_name")));
                String mime = textService.mimeType(String.valueOf(doc.get("file_name")), ext);
                String sha = Hashes.sha256Hex(bytes);
                GitRepositoryService.GitBlob blob = git.readFile(access.repoKey, newCommit, path);
                String extracted = textService.extractText(ext, bytes);
                Timestamp now = now();
                jdbc.update("INSERT INTO sd_doc_file_version(id,project_id,file_id,path,version_no,git_commit,git_blob_id," +
                                "file_name,size_bytes,mime_type,checksum_sha256,note,create_by,create_date,update_by,update_date,del_flag) " +
                                "VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,0)",
                        Ids.newId(), projectId, documentId, path, nextNo, newCommit, blob.blobId, doc.get("file_name"),
                        (long) bytes.length, mime, sha, clean(note, 240), actor.getId(), now, actor.getId(), now);
                jdbc.update("UPDATE sd_doc_file SET size_bytes=?,checksum_sha256=?,git_commit=?,git_blob_id=?," +
                                "current_version_no=?,mime_type=?,extracted_text=?,update_by=?,update_date=? WHERE id=?",
                        (long) bytes.length, sha, newCommit, blob.blobId, nextNo, mime, extracted,
                        actor.getId(), now, documentId);
            } catch (RuntimeException ex) {
                git.rollbackBranch(access.repoKey, access.defaultBranch, newCommit, oldHead);
                throw ex;
            }
            refreshHead(projectId, access);
            latestFiles.apply(access.repoKey, Collections.singletonMap(path, bytes),
                    Collections.<String>emptySet(), Collections.<String>emptySet());
            audit.log(actor, "VERSION_UPLOAD", projectId, "FILE", documentId, "上传新版本 v" + nextNo + "：" + path, null, null);
            return documentView(documentRow(documentId, false));
        }
    }

    public List<Map<String, Object>> versions(String documentId, AuthUser actor) {
        Map<String, Object> doc = requireDocument(documentId, false);
        projects.requirePermission(String.valueOf(doc.get("project_id")), actor, "project:view");
        return jdbc.queryForList(
                "SELECT v.id,v.file_id AS fileId,v.path,v.version_no AS versionNo,v.git_commit AS gitCommit," +
                        "v.git_blob_id AS gitBlobId,v.file_name AS fileName,v.size_bytes AS sizeBytes," +
                        "v.mime_type AS mimeType,v.checksum_sha256 AS checksumSha256,v.note," +
                        "v.create_date AS createDate,v.create_by AS createdBy,u.name AS creatorName " +
                        "FROM sd_doc_file_version v LEFT JOIN sd_doc_user u ON u.id=v.create_by " +
                        "WHERE v.file_id=? AND v.del_flag=0 ORDER BY v.version_no DESC", documentId);
    }

    @Transactional
    public Map<String, Object> restoreVersion(String documentId, String versionId, AuthUser actor) {
        synchronized (git) {
            Map<String, Object> doc = requireDocument(documentId, false);
            String projectId = String.valueOf(doc.get("project_id"));
            ProjectService.ProjectAccess access = projects.requirePermission(projectId, actor, "file:restore");
            List<Map<String, Object>> versionRows = jdbc.queryForList(
                    "SELECT * FROM sd_doc_file_version WHERE id=? AND file_id=? AND del_flag=0", versionId, documentId);
            if (versionRows.isEmpty()) throw ApiException.notFound("历史版本不存在");
            Map<String, Object> version = versionRows.get(0);
            int versionNo = ((Number) version.get("version_no")).intValue();
            byte[] bytes = git.readFile(access.repoKey, String.valueOf(version.get("git_commit")),
                    String.valueOf(version.get("path"))).bytes;
            String currentPath = String.valueOf(doc.get("path"));
            String oldHead = accessHead(access);
            String message = "restore: 恢复《" + doc.get("file_name") + "》至 v" + versionNo;
            String newCommit = git.commitChanges(access.repoKey, access.defaultBranch,
                    Collections.singletonMap(currentPath, bytes), Collections.<String>emptySet(),
                    Collections.<String>emptySet(), actor, message);
            int nextNo = ((Number) doc.get("current_version_no")).intValue() + 1;
            try {
                String sha = Hashes.sha256Hex(bytes);
                GitRepositoryService.GitBlob blob = git.readFile(access.repoKey, newCommit, currentPath);
                String ext = String.valueOf(doc.get("extension"));
                String extracted = textService.extractText(ext, bytes);
                Timestamp now = now();
                jdbc.update("INSERT INTO sd_doc_file_version(id,project_id,file_id,path,version_no,git_commit,git_blob_id," +
                                "file_name,size_bytes,mime_type,checksum_sha256,note,create_by,create_date,update_by,update_date,del_flag) " +
                                "VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,0)",
                        Ids.newId(), projectId, documentId, currentPath, nextNo, newCommit, blob.blobId, doc.get("file_name"),
                        (long) bytes.length, doc.get("mime_type"), sha, "恢复自 v" + versionNo, actor.getId(), now, actor.getId(), now);
                jdbc.update("UPDATE sd_doc_file SET size_bytes=?,checksum_sha256=?,git_commit=?,git_blob_id=?," +
                                "current_version_no=?,extracted_text=?,update_by=?,update_date=? WHERE id=?",
                        (long) bytes.length, sha, newCommit, blob.blobId, nextNo, extracted, actor.getId(), now, documentId);
            } catch (RuntimeException ex) {
                git.rollbackBranch(access.repoKey, access.defaultBranch, newCommit, oldHead);
                throw ex;
            }
            refreshHead(projectId, access);
            latestFiles.apply(access.repoKey, Collections.singletonMap(currentPath, bytes),
                    Collections.<String>emptySet(), Collections.<String>emptySet());
            audit.log(actor, "VERSION_RESTORE", projectId, "FILE", documentId,
                    "恢复文档到 v" + versionNo + "，生成 v" + nextNo, null, null);
            return documentView(documentRow(documentId, false));
        }
    }

    @Transactional
    public void deleteDocument(String documentId, AuthUser actor) {
        Map<String, Object> doc = requireDocument(documentId, false);
        String projectId = String.valueOf(doc.get("project_id"));
        ProjectService.ProjectAccess access = projects.requirePermission(projectId, actor, "file:delete");
        String oldHead = accessHead(access);
        String newCommit = git.commitChanges(access.repoKey, access.defaultBranch,
                Collections.<String, byte[]>emptyMap(), Collections.singleton(String.valueOf(doc.get("path"))),
                Collections.<String>emptySet(), actor, "chore: 删除《" + doc.get("file_name") + "》到回收站");
        try {
            jdbc.update("UPDATE sd_doc_file SET del_flag=1,update_by=?,update_date=? WHERE id=?",
                    actor.getId(), now(), documentId);
        } catch (RuntimeException ex) {
            git.rollbackBranch(access.repoKey, access.defaultBranch, newCommit, oldHead);
            throw ex;
        }
        refreshHead(projectId, access);
        latestFiles.apply(access.repoKey, Collections.<String, byte[]>emptyMap(),
                Collections.singleton(String.valueOf(doc.get("path"))), Collections.<String>emptySet());
        audit.log(actor, "FILE_DELETE", projectId, "FILE", documentId,
                "删除文档 " + doc.get("path") + " 到回收站", null, null);
    }

    @Transactional
    public void batchDelete(List<String> documentIds, AuthUser actor) {
        if (documentIds == null || documentIds.isEmpty()) return;
        Map<String, Object> first = requireDocument(documentIds.get(0), false);
        String projectId = String.valueOf(first.get("project_id"));
        ProjectService.ProjectAccess access = projects.requirePermission(projectId, actor, "file:delete");
        Set<String> paths = new LinkedHashSet<String>();
        for (String id : documentIds) {
            Map<String, Object> doc = requireDocument(id, false);
            if (!projectId.equals(doc.get("project_id"))) throw ApiException.badRequest("批量操作必须位于同一项目");
            paths.add(String.valueOf(doc.get("path")));
        }
        String oldHead = accessHead(access);
        String newCommit = git.commitChanges(access.repoKey, access.defaultBranch,
                Collections.<String, byte[]>emptyMap(), paths, Collections.<String>emptySet(),
                actor, "chore: 批量删除 " + paths.size() + " 个文档到回收站");
        try {
            Timestamp now = now();
            for (String id : documentIds) {
                jdbc.update("UPDATE sd_doc_file SET del_flag=1,update_by=?,update_date=? WHERE id=?",
                        actor.getId(), now, id);
            }
        } catch (RuntimeException ex) {
            git.rollbackBranch(access.repoKey, access.defaultBranch, newCommit, oldHead);
            throw ex;
        }
        refreshHead(projectId, access);
        latestFiles.apply(access.repoKey, Collections.<String, byte[]>emptyMap(),
                paths, Collections.<String>emptySet());
        audit.log(actor, "FILE_BATCH_DELETE", projectId, "FILE", null, "批量删除 " + paths.size() + " 个文档", null, null);
    }

    @Transactional
    public void batchMove(List<String> documentIds, String folderId, AuthUser actor) {
        if (documentIds == null || documentIds.isEmpty()) return;
        Map<String, Object> first = requireDocument(documentIds.get(0), false);
        String projectId = String.valueOf(first.get("project_id"));
        ProjectService.ProjectAccess access = projects.requirePermission(projectId, actor, "file:update");
        Map<String, Object> folder = requireFolder(projectId, normalizeRoot(folderId), false);
        String folderPath = folder == null ? "" : String.valueOf(folder.get("path"));
        String folderKey = folder == null ? "0" : String.valueOf(folder.get("id"));
        Map<String, byte[]> upserts = new LinkedHashMap<String, byte[]>();
        Set<String> deletes = new LinkedHashSet<String>();
        Map<String, String> newPaths = new LinkedHashMap<String, String>();
        Set<String> targets = new HashSet<String>();
        for (String id : documentIds) {
            Map<String, Object> doc = requireDocument(id, false);
            if (!projectId.equals(doc.get("project_id"))) throw ApiException.badRequest("批量操作必须位于同一项目");
            String oldPath = String.valueOf(doc.get("path"));
            String newPath = FileNames.joinPath(folderPath, String.valueOf(doc.get("file_name")));
            if (oldPath.equals(newPath)) continue;
            if (!targets.add(newPath)) throw ApiException.conflict("目标目录存在同名文件: " + newPath);
            ensureActivePathAvailable(projectId, newPath, id);
            byte[] bytes = git.readFile(access.repoKey, String.valueOf(doc.get("git_commit")), oldPath).bytes;
            upserts.put(newPath, bytes);
            deletes.add(oldPath);
            newPaths.put(id, newPath);
        }
        if (upserts.isEmpty()) return;
        String oldHead = accessHead(access);
        String newCommit = git.commitChanges(access.repoKey, access.defaultBranch, upserts, deletes,
                Collections.<String>emptySet(), actor, "refactor: 批量移动 " + upserts.size() + " 个文档");
        try {
            Timestamp now = now();
            for (Map.Entry<String, String> move : newPaths.entrySet()) {
                String blobId = git.readFile(access.repoKey, newCommit, move.getValue()).blobId;
                jdbc.update("UPDATE sd_doc_file SET folder_id=?,path=?,git_commit=?,git_blob_id=?,update_by=?,update_date=? WHERE id=?",
                        folderKey, move.getValue(), newCommit, blobId, actor.getId(), now, move.getKey());
            }
        } catch (RuntimeException ex) {
            git.rollbackBranch(access.repoKey, access.defaultBranch, newCommit, oldHead);
            throw ex;
        }
        refreshHead(projectId, access);
        latestFiles.apply(access.repoKey, upserts, deletes, Collections.<String>emptySet());
        audit.log(actor, "FILE_BATCH_MOVE", projectId, "FILE", null,
                "批量移动 " + newPaths.size() + " 个文档到 " + (folderPath.isEmpty() ? "根目录" : folderPath), null, null);
    }

    public Map<String, Object> preview(String documentId, String versionId, AuthUser actor) {
        Map<String, Object> doc = requireDocument(documentId, false);
        projects.requirePermission(String.valueOf(doc.get("project_id")), actor, "file:view");
        DocumentContent content = loadContent(documentId, versionId);
        Map<String, Object> result = new LinkedHashMap<String, Object>();
        result.putAll(textService.preview(content.extension, content.bytes));
        result.put("documentId", documentId);
        result.put("versionId", content.versionId);
        result.put("fileName", content.fileName);
        result.put("mimeType", content.mimeType);
        result.put("sizeBytes", content.bytes.length);
        String kind = String.valueOf(result.get("kind"));
        if ("image".equals(kind) || "pdf".equals(kind) || "audio".equals(kind) || "video".equals(kind)) {
            result.put("contentUrl", "/sd/api/documents/" + documentId + "/content" +
                    (content.versionId == null ? "" : "?versionId=" + content.versionId));
        }
        return result;
    }

    public DocumentContent content(String documentId, String versionId, AuthUser actor, boolean download) {
        Map<String, Object> doc = requireDocument(documentId, false);
        projects.requirePermission(String.valueOf(doc.get("project_id")), actor, download ? "file:download" : "file:view");
        if (download) {
            jdbc.update("UPDATE sd_doc_file SET download_count=download_count+1 WHERE id=?", documentId);
        }
        return loadContent(documentId, versionId);
    }

    public DocumentContent loadContent(String documentId, String versionId) {
        Map<String, Object> doc = requireDocument(documentId, true);
        Map<String, Object> project = jdbc.queryForMap("SELECT repo_key FROM sd_doc_project WHERE id=?",
                doc.get("project_id"));
        String repoKey = String.valueOf(project.get("repo_key"));
        if (versionId != null && !versionId.trim().isEmpty()) {
            List<Map<String, Object>> versions = jdbc.queryForList(
                    "SELECT * FROM sd_doc_file_version WHERE id=? AND file_id=? AND del_flag=0", versionId, documentId);
            if (versions.isEmpty()) throw ApiException.notFound("历史版本不存在");
            Map<String, Object> v = versions.get(0);
            GitRepositoryService.GitBlob blob = git.readFile(repoKey, String.valueOf(v.get("git_commit")),
                    String.valueOf(v.get("path")));
            return new DocumentContent(documentId, versionId, String.valueOf(v.get("file_name")),
                    String.valueOf(v.get("mime_type")), FileNames.extension(String.valueOf(v.get("file_name"))), blob.bytes);
        }
        GitRepositoryService.GitBlob blob = git.readFile(repoKey, String.valueOf(doc.get("git_commit")),
                String.valueOf(doc.get("path")));
        return new DocumentContent(documentId, null, String.valueOf(doc.get("file_name")),
                String.valueOf(doc.get("mime_type")), String.valueOf(doc.get("extension")), blob.bytes);
    }

    public ExportSnapshot exportSelection(String projectId, AuthUser actor, List<String> documentIds,
                                          List<String> folderIds) {
        ProjectService.ProjectAccess access = projects.requirePermission(projectId, actor, "file:download");
        List<String> safeDocs = documentIds == null ? Collections.<String>emptyList() : documentIds;
        List<String> safeFolders = folderIds == null ? Collections.<String>emptyList() : folderIds;
        if (safeDocs.isEmpty() && safeFolders.isEmpty()) {
            throw ApiException.badRequest("请先勾选要导出的文件或目录");
        }
        Set<String> filePaths = new LinkedHashSet<String>();
        Set<String> directories = new LinkedHashSet<String>();
        for (String folderId : safeFolders) {
            List<Map<String, Object>> rows = jdbc.queryForList(
                    "SELECT path FROM sd_doc_folder WHERE id=? AND project_id=? AND del_flag=0",
                    folderId, projectId);
            if (rows.isEmpty()) throw ApiException.badRequest("所选目录不存在或已删除");
            String folderPath = String.valueOf(rows.get(0).get("path"));
            String like = AuditService.escapeLike(folderPath) + "/%";
            List<String> subFolders = jdbc.queryForList(
                    "SELECT path FROM sd_doc_folder WHERE project_id=? AND del_flag=0 " +
                            "AND (path=? OR path LIKE ? ESCAPE '\\') ORDER BY path",
                    String.class, projectId, folderPath, like);
            for (String path : subFolders) {
                directories.add(path + "/");
            }
            filePaths.addAll(jdbc.queryForList(
                    "SELECT path FROM sd_doc_file WHERE project_id=? AND del_flag=0 " +
                            "AND path LIKE ? ESCAPE '\\' ORDER BY path",
                    String.class, projectId, like));
        }
        for (String documentId : safeDocs) {
            List<Map<String, Object>> rows = jdbc.queryForList(
                    "SELECT path FROM sd_doc_file WHERE id=? AND project_id=? AND del_flag=0",
                    documentId, projectId);
            if (rows.isEmpty()) throw ApiException.badRequest("所选文档不存在或已删除");
            filePaths.add(String.valueOf(rows.get(0).get("path")));
        }
        Map<String, byte[]> files = new LinkedHashMap<String, byte[]>();
        for (String path : filePaths) {
            files.put(path, git.readFile(access.repoKey, access.defaultBranch, path).bytes);
        }
        return new ExportSnapshot(files, directories);
    }

    public PageResult<Map<String, Object>> trash(AuthUser actor, int page, int size) {
        int safePage = Math.max(1, page);
        int safeSize = Math.min(100, Math.max(1, size));
        List<Map<String, Object>> all = new ArrayList<Map<String, Object>>();
        Map<String, Boolean> accessCache = new HashMap<String, Boolean>();
        List<Map<String, Object>> docs = jdbc.queryForList(
                "SELECT f.id,f.project_id AS projectId,p.name AS projectName,f.name,f.file_name AS fileName," +
                        "f.path,f.extension,f.size_bytes AS sizeBytes,f.current_version_no AS currentVersionNo," +
                        "f.update_date AS deletedDate,f.update_by AS deletedBy,COALESCE(u.name,'系统') AS deletedByName " +
                        "FROM sd_doc_file f JOIN sd_doc_project p ON p.id=f.project_id " +
                        "LEFT JOIN sd_doc_user u ON u.id=f.update_by WHERE f.del_flag=1 AND p.del_flag=0 ORDER BY f.update_date DESC");
        for (Map<String, Object> doc : docs) {
            String pid = String.valueOf(doc.get("projectId"));
            if (canReadCached(pid, actor, accessCache)) {
                doc.put("type", "FILE");
                all.add(doc);
            }
        }
        List<Map<String, Object>> folders = jdbc.queryForList(
                "SELECT f.id,f.project_id AS projectId,p.name AS projectName,f.name,f.path," +
                        "f.update_date AS deletedDate,f.update_by AS deletedBy,COALESCE(u.name,'系统') AS deletedByName " +
                        "FROM sd_doc_folder f JOIN sd_doc_project p ON p.id=f.project_id " +
                        "LEFT JOIN sd_doc_user u ON u.id=f.update_by WHERE f.del_flag=1 AND p.del_flag=0 ORDER BY f.update_date DESC");
        for (Map<String, Object> folder : folders) {
            String pid = String.valueOf(folder.get("projectId"));
            if (canReadCached(pid, actor, accessCache)) {
                folder.put("type", "FOLDER");
                all.add(folder);
            }
        }
        all.sort((a, b) -> String.valueOf(b.get("deletedDate")).compareTo(String.valueOf(a.get("deletedDate"))));
        int from = Math.min((safePage - 1) * safeSize, all.size());
        int to = Math.min(from + safeSize, all.size());
        return new PageResult<Map<String, Object>>(new ArrayList<Map<String, Object>>(all.subList(from, to)),
                all.size(), safePage, safeSize);
    }

    @Transactional
    public Map<String, Object> restoreDocument(String documentId, AuthUser actor) {
        Map<String, Object> doc = requireDocument(documentId, true);
        String projectId = String.valueOf(doc.get("project_id"));
        ProjectService.ProjectAccess access = projects.requirePermission(projectId, actor, "file:restore");
        if (((Number) doc.get("del_flag")).intValue() == 0) return documentView(documentRow(documentId, false));
        String path = String.valueOf(doc.get("path"));
        ensureActivePathAvailable(projectId, path, null);
        byte[] bytes = git.readFile(access.repoKey, String.valueOf(doc.get("git_commit")), path).bytes;
        String oldHead = accessHead(access);
        String newCommit = git.commitChanges(access.repoKey, access.defaultBranch,
                Collections.singletonMap(path, bytes), Collections.<String>emptySet(),
                Collections.<String>emptySet(), actor, "restore: 从回收站恢复《" + doc.get("file_name") + "》");
        int nextNo = ((Number) doc.get("current_version_no")).intValue() + 1;
        try {
            GitRepositoryService.GitBlob blob = git.readFile(access.repoKey, newCommit, path);
            String sha = Hashes.sha256Hex(bytes);
            Timestamp now = now();
            jdbc.update("INSERT INTO sd_doc_file_version(id,project_id,file_id,path,version_no,git_commit,git_blob_id," +
                            "file_name,size_bytes,mime_type,checksum_sha256,note,create_by,create_date,update_by,update_date,del_flag) " +
                            "VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,0)",
                    Ids.newId(), projectId, documentId, path, nextNo, newCommit, blob.blobId, doc.get("file_name"),
                    (long) bytes.length, doc.get("mime_type"), sha, "从回收站恢复", actor.getId(), now, actor.getId(), now);
            jdbc.update("UPDATE sd_doc_file SET del_flag=0,git_commit=?,git_blob_id=?,current_version_no=?," +
                            "size_bytes=?,checksum_sha256=?,update_by=?,update_date=? WHERE id=?",
                    newCommit, blob.blobId, nextNo, (long) bytes.length, sha, actor.getId(), now, documentId);
        } catch (RuntimeException ex) {
            git.rollbackBranch(access.repoKey, access.defaultBranch, newCommit, oldHead);
            throw ex;
        }
        refreshHead(projectId, access);
        latestFiles.apply(access.repoKey, Collections.singletonMap(path, bytes),
                Collections.<String>emptySet(), Collections.<String>emptySet());
        audit.log(actor, "FILE_RESTORE", projectId, "FILE", documentId, "从回收站恢复 " + path, null, null);
        return documentView(documentRow(documentId, false));
    }

    @Transactional
    public void restoreFolder(String folderId, AuthUser actor) {
        List<Map<String, Object>> folderRows = jdbc.queryForList("SELECT * FROM sd_doc_folder WHERE id=? AND del_flag=1", folderId);
        if (folderRows.isEmpty()) throw ApiException.notFound("回收站目录不存在");
        Map<String, Object> rootFolder = folderRows.get(0);
        String projectId = String.valueOf(rootFolder.get("project_id"));
        ProjectService.ProjectAccess access = projects.requirePermission(projectId, actor, "file:restore");
        String rootPath = String.valueOf(rootFolder.get("path"));
        List<Map<String, Object>> subFolders = jdbc.queryForList(
                "SELECT * FROM sd_doc_folder WHERE project_id=? AND del_flag=1 AND (path=? OR path LIKE ?)",
                projectId, rootPath, rootPath + "/%");
        List<Map<String, Object>> docs = jdbc.queryForList(
                "SELECT * FROM sd_doc_file WHERE project_id=? AND del_flag=1 AND path LIKE ?",
                projectId, rootPath + "/%");
        Map<String, byte[]> upserts = new LinkedHashMap<String, byte[]>();
        for (Map<String, Object> doc : docs) {
            String path = String.valueOf(doc.get("path"));
            ensureActivePathAvailable(projectId, path, null);
            upserts.put(path, git.readFile(access.repoKey, String.valueOf(doc.get("git_commit")), path).bytes);
        }
        String oldHead = accessHead(access);
        String newCommit = oldHead;
        if (!upserts.isEmpty()) {
            newCommit = git.commitChanges(access.repoKey, access.defaultBranch, upserts,
                    Collections.<String>emptySet(), Collections.<String>emptySet(),
                    actor, "restore: 从回收站恢复目录 " + rootPath);
        }
        try {
            Timestamp now = now();
            for (Map<String, Object> folder : subFolders) {
                jdbc.update("UPDATE sd_doc_folder SET del_flag=0,update_by=?,update_date=? WHERE id=?",
                        actor.getId(), now, folder.get("id"));
            }
            for (Map<String, Object> doc : docs) {
                String path = String.valueOf(doc.get("path"));
                byte[] bytes = upserts.get(path);
                GitRepositoryService.GitBlob blob = git.readFile(access.repoKey, newCommit, path);
                int nextNo = ((Number) doc.get("current_version_no")).intValue() + 1;
                String sha = Hashes.sha256Hex(bytes);
                jdbc.update("INSERT INTO sd_doc_file_version(id,project_id,file_id,path,version_no,git_commit,git_blob_id," +
                                "file_name,size_bytes,mime_type,checksum_sha256,note,create_by,create_date,update_by,update_date,del_flag) " +
                                "VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,0)",
                        Ids.newId(), projectId, doc.get("id"), path, nextNo, newCommit, blob.blobId, doc.get("file_name"),
                        (long) bytes.length, doc.get("mime_type"), sha, "随目录从回收站恢复", actor.getId(), now, actor.getId(), now);
                jdbc.update("UPDATE sd_doc_file SET del_flag=0,git_commit=?,git_blob_id=?,current_version_no=?," +
                                "update_by=?,update_date=? WHERE id=?",
                        newCommit, blob.blobId, nextNo, actor.getId(), now, doc.get("id"));
            }
        } catch (RuntimeException ex) {
            if (!oldHead.equals(newCommit)) git.rollbackBranch(access.repoKey, access.defaultBranch, newCommit, oldHead);
            throw ex;
        }
        refreshHead(projectId, access);
        latestFiles.apply(access.repoKey, upserts,
                Collections.<String>emptySet(), Collections.<String>emptySet());
        audit.log(actor, "FOLDER_RESTORE", projectId, "FOLDER", folderId, "从回收站恢复目录 " + rootPath, null, null);
    }

    @Transactional
    public void purgeDocument(String documentId, AuthUser actor) {
        Map<String, Object> doc = requireDocument(documentId, true);
        String projectId = String.valueOf(doc.get("project_id"));
        projects.requirePermission(projectId, actor, "file:delete");
        if (((Number) doc.get("del_flag")).intValue() == 0) throw ApiException.badRequest("请先将文档移入回收站");
        jdbc.update("DELETE FROM sd_doc_file_version WHERE file_id=?", documentId);
        jdbc.update("DELETE FROM sd_doc_share WHERE file_id=?", documentId);
        jdbc.update("DELETE FROM sd_doc_file WHERE id=?", documentId);
        audit.log(actor, "FILE_PURGE", projectId, "FILE", documentId,
                "彻底清理文档元数据 " + doc.get("path") + "（Git 历史仍保留）", null, null);
    }

    @Transactional
    public void purgeFolder(String folderId, AuthUser actor) {
        List<Map<String, Object>> folderRows = jdbc.queryForList("SELECT * FROM sd_doc_folder WHERE id=? AND del_flag=1", folderId);
        if (folderRows.isEmpty()) throw ApiException.notFound("回收站目录不存在");
        Map<String, Object> rootFolder = folderRows.get(0);
        String projectId = String.valueOf(rootFolder.get("project_id"));
        projects.requirePermission(projectId, actor, "file:delete");
        String rootPath = String.valueOf(rootFolder.get("path"));
        List<Map<String, Object>> docs = jdbc.queryForList(
                "SELECT id FROM sd_doc_file WHERE project_id=? AND del_flag=1 AND path LIKE ?",
                projectId, rootPath + "/%");
        for (Map<String, Object> doc : docs) {
            String id = String.valueOf(doc.get("id"));
            jdbc.update("DELETE FROM sd_doc_file_version WHERE file_id=?", id);
            jdbc.update("DELETE FROM sd_doc_share WHERE file_id=?", id);
            jdbc.update("DELETE FROM sd_doc_file WHERE id=?", id);
        }
        jdbc.update("DELETE FROM sd_doc_folder WHERE project_id=? AND del_flag=1 AND (path=? OR path LIKE ?)",
                projectId, rootPath, rootPath + "/%");
        audit.log(actor, "FOLDER_PURGE", projectId, "FOLDER", folderId, "彻底清理目录元数据 " + rootPath, null, null);
    }

    public Map<String, Object> repoTree(String projectId, String ref, String path, AuthUser actor) {
        ProjectService.ProjectAccess access = projects.requirePermission(projectId, actor, "project:view");
        String targetRef = ref == null || ref.trim().isEmpty() ? access.defaultBranch : ref.trim();
        Map<String, Object> commit = git.commitDetail(access.repoKey, targetRef);
        String prefix = path == null ? "" : path.trim();
        while (prefix.startsWith("/")) prefix = prefix.substring(1);
        while (prefix.endsWith("/")) prefix = prefix.substring(0, prefix.length() - 1);
        List<Map<String, Object>> flat = mapList(commit.get("files"));
        Map<String, Map<String, Object>> dirs = new LinkedHashMap<String, Map<String, Object>>();
        List<Map<String, Object>> files = new ArrayList<Map<String, Object>>();
        String base = prefix.isEmpty() ? "" : prefix + "/";
        for (Map<String, Object> item : flat) {
            String full = String.valueOf(item.get("path"));
            if (!base.isEmpty() && !full.startsWith(base)) continue;
            String rest = full.substring(base.length());
            int slash = rest.indexOf('/');
            if (slash >= 0) {
                String name = rest.substring(0, slash);
                if (!dirs.containsKey(name)) {
                    Map<String, Object> dir = new LinkedHashMap<String, Object>();
                    dir.put("name", name);
                    dir.put("path", base + name);
                    dir.put("type", "directory");
                    dirs.put(name, dir);
                }
            } else {
                Map<String, Object> file = new LinkedHashMap<String, Object>(item);
                file.put("name", rest);
                file.put("type", "file");
                files.add(file);
            }
        }
        List<Map<String, Object>> items = new ArrayList<Map<String, Object>>(dirs.values());
        items.addAll(files);
        Map<String, Object> result = new LinkedHashMap<String, Object>();
        result.put("ref", targetRef);
        result.put("commit", commit.get("sha"));
        result.put("path", prefix);
        result.put("items", items);
        return result;
    }

    public Map<String, Object> documentDetail(String documentId, AuthUser actor) {
        Map<String, Object> doc = requireDocument(documentId, false);
        projects.requirePermission(String.valueOf(doc.get("project_id")), actor, "project:view");
        return documentView(documentRow(documentId, false));
    }

    private static final String DOC_SELECT =
            "SELECT f.id,f.project_id AS projectId,f.folder_id AS folderId,f.name,f.file_name AS fileName,f.path," +
                    "f.extension,f.mime_type AS mimeType,f.size_bytes AS sizeBytes,f.checksum_sha256 AS checksumSha256," +
                    "f.git_commit AS gitCommit,f.git_blob_id AS gitBlobId,f.current_version_no AS currentVersionNo," +
                    "f.description,f.tags,f.extracted_text AS extractedText,f.download_count AS downloadCount,f.create_by AS createdBy," +
                    "f.create_date AS createDate,f.update_by AS updatedBy,f.update_date AS updateDate," +
                    "cu.name AS creatorName,uu.name AS updaterName,COALESCE(fo.path,'') AS folderPath,p.repo_key AS repoKey " +
                    "FROM sd_doc_file f JOIN sd_doc_project p ON p.id=f.project_id " +
                    "LEFT JOIN sd_doc_folder fo ON fo.id=f.folder_id " +
                    "LEFT JOIN sd_doc_user cu ON cu.id=f.create_by LEFT JOIN sd_doc_user uu ON uu.id=f.update_by ";

    private Map<String, Object> documentRow(String id, boolean includeDeleted) {
        List<Map<String, Object>> rows = jdbc.queryForList(DOC_SELECT + "WHERE f.id=?" +
                (includeDeleted ? "" : " AND f.del_flag=0"), id);
        if (rows.isEmpty()) throw ApiException.notFound("文档不存在");
        return rows.get(0);
    }

    private Map<String, Object> documentView(Map<String, Object> row) {
        Map<String, Object> view = new LinkedHashMap<String, Object>(row);
        Object tags = view.get("tags");
        view.put("tagList", tags == null || String.valueOf(tags).trim().isEmpty()
                ? Collections.emptyList() : Arrays.asList(String.valueOf(tags).split(",")));
        view.put("gitCommitShort", row.get("gitCommit") == null ? "" :
                String.valueOf(row.get("gitCommit")).substring(0, Math.min(8, String.valueOf(row.get("gitCommit")).length())));
        if ("lnk".equals(String.valueOf(row.get("extension")).toLowerCase())) {
            Object url = view.remove("extractedText");
            String linkUrl = url == null ? "" : String.valueOf(url).trim();
            if (linkUrl.isEmpty() && row.get("repoKey") != null && row.get("gitCommit") != null) {
                try {
                    byte[] bytes = git.readFile(String.valueOf(row.get("repoKey")),
                            String.valueOf(row.get("gitCommit")), String.valueOf(row.get("path"))).bytes;
                    linkUrl = decodeLinkUrl(bytes);
                    if (!linkUrl.isEmpty() && row.get("id") != null) {
                        jdbc.update("UPDATE sd_doc_file SET extracted_text=? WHERE id=?",
                                linkUrl, String.valueOf(row.get("id")));
                    }
                } catch (Exception ignored) {
                }
            }
            view.put("linkUrl", linkUrl);
        } else {
            view.remove("extractedText");
        }
        view.remove("repoKey");
        return view;
    }

    private String decodeLinkUrl(byte[] bytes) {
        String text = new String(bytes, StandardCharsets.UTF_8).replace("\uFEFF", "");
        for (String line : text.split("\\r?\\n")) {
            String value = line.trim();
            if (!value.isEmpty()) {
                return value.replace("\\", "");
            }
        }
        return "";
    }

    private Map<String, Object> requireDocument(String id, boolean includeDeleted) {
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT * FROM sd_doc_file WHERE id=?" +
                (includeDeleted ? "" : " AND del_flag=0"), id);
        if (rows.isEmpty()) throw ApiException.notFound("文档不存在");
        return rows.get(0);
    }

    private Map<String, Object> requireFolder(String projectId, String folderId, boolean includeDeleted) {
        if ("0".equals(folderId)) return null;
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT * FROM sd_doc_folder WHERE id=? AND project_id=?" +
                        (includeDeleted ? "" : " AND del_flag=0"), folderId, projectId);
        if (rows.isEmpty()) throw ApiException.notFound("目录不存在");
        return rows.get(0);
    }

    private Map<String, Object> folderView(Map<String, Object> folder) {
        Map<String, Object> view = new LinkedHashMap<String, Object>();
        view.put("id", folder.get("id"));
        view.put("projectId", folder.get("project_id"));
        view.put("parentId", folder.get("parent_id"));
        view.put("parentIds", folder.get("parent_ids"));
        view.put("name", folder.get("name"));
        view.put("path", folder.get("path"));
        view.put("sort", folder.get("sort"));
        view.put("createDate", folder.get("create_date"));
        view.put("updateDate", folder.get("update_date"));
        return view;
    }

    private void ensureFolderPathAvailable(String projectId, String path, String excludeId) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT id FROM sd_doc_folder WHERE project_id=? AND path=? AND del_flag=0", projectId, path);
        for (Map<String, Object> row : rows) {
            if (excludeId == null || !excludeId.equals(row.get("id"))) {
                throw ApiException.conflict("同名目录已存在: " + path);
            }
        }
    }

    private void ensureActivePathAvailable(String projectId, String path, String excludeId) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT id FROM sd_doc_file WHERE project_id=? AND path=? AND del_flag=0", projectId, path);
        for (Map<String, Object> row : rows) {
            if (excludeId == null || !excludeId.equals(row.get("id"))) {
                throw ApiException.conflict("该路径已存在文档: " + path);
            }
        }
    }

    private String accessHead(ProjectService.ProjectAccess access) {
        String head = git.resolveBranch(access.repoKey, access.defaultBranch);
        if (head == null) throw new IllegalStateException("项目默认分支不存在");
        return head;
    }

    private void refreshHead(String projectId, ProjectService.ProjectAccess access) {
        GitRepositoryService.CommitInfo info = git.headInfo(access.repoKey, access.defaultBranch);
        if (info != null) projects.updateRepoHead(projectId, info, git.repoSize(access.repoKey));
    }

    private boolean canReadCached(String projectId, AuthUser actor, Map<String, Boolean> cache) {
        Boolean existing = cache.get(projectId);
        if (existing != null) return existing;
        boolean allowed;
        try {
            projects.requireAccess(projectId, actor, "READ");
            allowed = true;
        } catch (ApiException ex) {
            allowed = false;
        }
        cache.put(projectId, allowed);
        return allowed;
    }

    private String normalizeRoot(String folderId) {
        return folderId == null || folderId.trim().isEmpty() ? "0" : folderId.trim();
    }

    private String displayName(String fileName) {
        int dot = fileName.lastIndexOf('.');
        return dot > 0 ? fileName.substring(0, dot) : fileName;
    }

    private String normalizeTags(String raw) {
        if (raw == null || raw.trim().isEmpty()) return null;
        LinkedHashSet<String> unique = new LinkedHashSet<String>();
        for (String tag : raw.replace('，', ',').split(",")) {
            String value = tag.trim();
            if (!value.isEmpty() && value.length() <= 24) unique.add(value);
            if (unique.size() >= 12) break;
        }
        String joined = String.join(",", unique);
        return joined.length() > 480 ? joined.substring(0, 480) : joined;
    }

    private String clean(String value, int max) {
        if (value == null || value.trim().isEmpty()) return null;
        String trimmed = value.trim();
        return trimmed.length() <= max ? trimmed : trimmed.substring(0, max);
    }

    private byte[] bytes(MultipartFile file) {
        try {
            return file.getBytes();
        } catch (IOException ex) {
            throw new IllegalStateException("读取上传文件失败", ex);
        }
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> mapList(Object value) {
        return value instanceof List ? (List<Map<String, Object>>) value : Collections.<Map<String, Object>>emptyList();
    }

    private Timestamp now() {
        return new Timestamp(System.currentTimeMillis());
    }

    public static final class DocumentContent {
        public final String documentId;
        public final String versionId;
        public final String fileName;
        public final String mimeType;
        public final String extension;
        public final byte[] bytes;

        public DocumentContent(String documentId, String versionId, String fileName,
                               String mimeType, String extension, byte[] bytes) {
            this.documentId = documentId;
            this.versionId = versionId;
            this.fileName = fileName;
            this.mimeType = mimeType;
            this.extension = extension;
            this.bytes = bytes;
        }
    }

    public static final class ExportSnapshot {
        public final Map<String, byte[]> files;
        public final Set<String> directories;

        public ExportSnapshot(Map<String, byte[]> files, Set<String> directories) {
            this.files = files;
            this.directories = directories;
        }
    }

    private static final class BytesMultipartFile implements MultipartFile {
        private final String fileName;
        private final byte[] content;

        private BytesMultipartFile(String fileName, byte[] content) {
            this.fileName = fileName;
            this.content = content;
        }

        @Override public String getName() { return "files"; }
        @Override public String getOriginalFilename() { return fileName; }
        @Override public String getContentType() { return "text/plain;charset=UTF-8"; }
        @Override public boolean isEmpty() { return content.length == 0; }
        @Override public long getSize() { return content.length; }
        @Override public byte[] getBytes() { return content; }
        @Override public InputStream getInputStream() { return new ByteArrayInputStream(content); }
        @Override public void transferTo(File dest) throws IOException {
            java.nio.file.Files.write(dest.toPath(), content);
        }
    }
}
