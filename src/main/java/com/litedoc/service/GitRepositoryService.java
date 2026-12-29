package com.litedoc.service;

import com.litedoc.common.ApiException;
import com.litedoc.config.AppProperties;
import com.litedoc.security.AuthUser;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.lib.Constants;
import org.eclipse.jgit.lib.CommitBuilder;
import org.eclipse.jgit.lib.FileMode;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.ObjectInserter;
import org.eclipse.jgit.lib.ObjectLoader;
import org.eclipse.jgit.lib.PersonIdent;
import org.eclipse.jgit.lib.Ref;
import org.eclipse.jgit.lib.RefUpdate;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.revwalk.RevCommit;
import org.eclipse.jgit.revwalk.RevWalk;
import org.eclipse.jgit.storage.file.FileRepositoryBuilder;
import org.eclipse.jgit.treewalk.TreeWalk;
import org.eclipse.jgit.lib.TreeFormatter;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.stream.Stream;

@Service
public class GitRepositoryService {
    private final AppProperties properties;

    public GitRepositoryService(AppProperties properties) {
        this.properties = properties;
    }

    public Path rootDir() {
        return Paths.get(properties.getStorageRoot()).toAbsolutePath().normalize().resolve("git-repos");
    }

    public Path repoDir(String repoKey) {
        if (repoKey == null || !repoKey.matches("[a-f0-9]{32}")) {
            throw ApiException.badRequest("非法仓库标识");
        }
        Path root = rootDir();
        Path dir = root.resolve(repoKey + ".git").normalize();
        if (!dir.startsWith(root)) {
            throw ApiException.badRequest("非法仓库路径");
        }
        return dir;
    }

    public String initRepository(String repoKey, String defaultBranch, AuthUser actor) {
        Path dir = repoDir(repoKey);
        try {
            Files.createDirectories(rootDir());
            if (Files.exists(dir)) {
                throw ApiException.conflict("项目仓库目录已存在");
            }
            Git git = Git.init().setBare(true).setDirectory(dir.toFile()).call();
            try {
                Repository repo = git.getRepository();
                ObjectInserter inserter = repo.newObjectInserter();
                TreeFormatter emptyTree = new TreeFormatter();
                ObjectId treeId = inserter.insert(emptyTree);
                CommitBuilder cb = new CommitBuilder();
                cb.setTreeId(treeId);
                cb.setAuthor(person(actor));
                cb.setCommitter(person(actor));
                cb.setMessage("chore: 初始化项目仓库\n");
                ObjectId commitId = inserter.insert(cb);
                inserter.flush();
                inserter.close();
                RefUpdate ref = repo.updateRef("refs/heads/" + defaultBranch);
                ref.setNewObjectId(commitId);
                RefUpdate.Result result = ref.update();
                if (result != RefUpdate.Result.NEW && result != RefUpdate.Result.FAST_FORWARD) {
                    throw new IOException("无法初始化默认分支: " + result);
                }
                RefUpdate head = repo.getRefDatabase().newUpdate(Constants.HEAD, true);
                head.link("refs/heads/" + defaultBranch);
                return commitId.name();
            } finally {
                git.close();
            }
        } catch (ApiException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IllegalStateException("初始化 Git 仓库失败: " + ex.getMessage(), ex);
        }
    }

    public synchronized String commitChanges(String repoKey, String branch, Map<String, byte[]> upserts,
                                             Set<String> exactDeletes, Set<String> directoryDeletes,
                                             AuthUser actor, String message) {
        Map<String, byte[]> safeUpserts = upserts == null ? Collections.<String, byte[]>emptyMap() : upserts;
        Set<String> safeExact = exactDeletes == null ? Collections.<String>emptySet() : exactDeletes;
        Set<String> safeDirs = directoryDeletes == null ? Collections.<String>emptySet() : directoryDeletes;
        if (safeUpserts.isEmpty() && safeExact.isEmpty() && safeDirs.isEmpty()) {
            return resolveBranch(repoKey, branch);
        }
        try (Repository repo = open(repoKey)) {
            ObjectId oldHead = repo.resolve("refs/heads/" + branch);
            Map<String, TreeEntry> entries = new LinkedHashMap<String, TreeEntry>();
            if (oldHead != null) {
                collectEntries(repo, oldHead, entries);
            }
            for (String delete : safeExact) {
                entries.remove(delete);
            }
            for (String dir : safeDirs) {
                String prefix = dir.endsWith("/") ? dir : dir + "/";
                List<String> keys = new ArrayList<String>(entries.keySet());
                for (String key : keys) {
                    if (key.startsWith(prefix)) {
                        entries.remove(key);
                    }
                }
            }
            ObjectInserter inserter = repo.newObjectInserter();
            try {
                for (Map.Entry<String, byte[]> change : safeUpserts.entrySet()) {
                    validateRepoPath(change.getKey());
                    ObjectId blobId = inserter.insert(Constants.OBJ_BLOB, change.getValue());
                    entries.put(change.getKey(), new TreeEntry(FileMode.REGULAR_FILE, blobId));
                }
                ObjectId treeId = buildTree(inserter, "", entries);
                CommitBuilder cb = new CommitBuilder();
                cb.setTreeId(treeId);
                if (oldHead != null) {
                    cb.setParentId(oldHead);
                }
                cb.setAuthor(person(actor));
                cb.setCommitter(person(actor));
                cb.setMessage(normalizeMessage(message));
                cb.setEncoding(StandardCharsets.UTF_8);
                ObjectId newCommit = inserter.insert(cb);
                inserter.flush();

                RefUpdate ref = repo.updateRef("refs/heads/" + branch);
                ref.setNewObjectId(newCommit);
                ref.setExpectedOldObjectId(oldHead == null ? ObjectId.zeroId() : oldHead);
                ref.setRefLogMessage(normalizeMessage(message), true);
                RefUpdate.Result result = ref.update();
                if (result != RefUpdate.Result.NEW && result != RefUpdate.Result.FAST_FORWARD
                        && result != RefUpdate.Result.NO_CHANGE && result != RefUpdate.Result.FORCED) {
                    throw ApiException.conflict("仓库同时被其他操作更新，请刷新后重试");
                }
                return newCommit.name();
            } finally {
                inserter.close();
            }
        } catch (ApiException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IllegalStateException("Git 提交失败: " + ex.getMessage(), ex);
        }
    }

    public boolean rollbackBranch(String repoKey, String branch, String newCommit, String oldCommit) {
        try (Repository repo = open(repoKey)) {
            RefUpdate ref = repo.updateRef("refs/heads/" + branch);
            if (oldCommit == null) {
                ref.setForceUpdate(true);
                RefUpdate.Result result = ref.delete();
                return result == RefUpdate.Result.FORCED;
            }
            ref.setNewObjectId(ObjectId.fromString(oldCommit));
            ref.setExpectedOldObjectId(ObjectId.fromString(newCommit));
            RefUpdate.Result result = ref.forceUpdate();
            return result == RefUpdate.Result.FORCED || result == RefUpdate.Result.FAST_FORWARD
                    || result == RefUpdate.Result.NO_CHANGE;
        } catch (Exception ex) {
            return false;
        }
    }

    public GitBlob readFile(String repoKey, String commitRef, String path) {
        validateRepoPath(path);
        try (Repository repo = open(repoKey)) {
            ObjectId commitId = resolveCommit(repo, commitRef);
            if (commitId == null) {
                throw ApiException.notFound("提交不存在");
            }
            try (RevWalk walk = new RevWalk(repo)) {
                RevCommit commit = walk.parseCommit(commitId);
                TreeWalk treeWalk = TreeWalk.forPath(repo, path, commit.getTree());
                if (treeWalk == null) {
                    throw ApiException.notFound("仓库中不存在该文件");
                }
                ObjectId blobId = treeWalk.getObjectId(0);
                treeWalk.close();
                ObjectLoader loader = repo.open(blobId);
                return new GitBlob(commitId.name(), blobId.name(), path, loader.getBytes());
            }
        } catch (ApiException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IllegalStateException("读取 Git 文件失败: " + ex.getMessage(), ex);
        }
    }

    public String resolveBranch(String repoKey, String branch) {
        try (Repository repo = open(repoKey)) {
            ObjectId id = repo.resolve("refs/heads/" + branch);
            return id == null ? null : id.name();
        } catch (IOException ex) {
            throw new IllegalStateException("读取仓库失败", ex);
        }
    }

    public CommitInfo headInfo(String repoKey, String branch) {
        try (Repository repo = open(repoKey)) {
            ObjectId id = repo.resolve("refs/heads/" + branch);
            if (id == null) {
                return null;
            }
            try (RevWalk walk = new RevWalk(repo)) {
                RevCommit commit = walk.parseCommit(id);
                return new CommitInfo(commit.name(), commit.getFullMessage(), commit.getAuthorIdent().getName(),
                        commit.getAuthorIdent().getEmailAddress(), commit.getCommitTime() * 1000L);
            }
        } catch (IOException ex) {
            throw new IllegalStateException("读取仓库提交失败", ex);
        }
    }

    public List<Map<String, Object>> commits(String repoKey, String branch, int limit, int skip) {
        List<Map<String, Object>> result = new ArrayList<Map<String, Object>>();
        try (Repository repo = open(repoKey)) {
            ObjectId start = repo.resolve("refs/heads/" + branch);
            if (start == null) {
                return result;
            }
            try (RevWalk walk = new RevWalk(repo)) {
                walk.markStart(walk.parseCommit(start));
                int index = 0;
                for (RevCommit commit : walk) {
                    if (index++ < skip) {
                        continue;
                    }
                    if (result.size() >= limit) {
                        break;
                    }
                    Map<String, Object> item = new LinkedHashMap<String, Object>();
                    item.put("sha", commit.name());
                    item.put("shortSha", commit.name().substring(0, 8));
                    item.put("message", commit.getShortMessage());
                    item.put("fullMessage", commit.getFullMessage());
                    item.put("authorName", commit.getAuthorIdent().getName());
                    item.put("authorEmail", commit.getAuthorIdent().getEmailAddress());
                    item.put("date", new Date(commit.getCommitTime() * 1000L));
                    item.put("parentCount", commit.getParentCount());
                    result.add(item);
                }
            }
        } catch (IOException ex) {
            throw new IllegalStateException("读取提交历史失败", ex);
        }
        return result;
    }

    public Map<String, Object> commitDetail(String repoKey, String sha) {
        try (Repository repo = open(repoKey)) {
            ObjectId id = resolveCommit(repo, sha);
            if (id == null) {
                throw ApiException.notFound("提交不存在");
            }
            try (RevWalk walk = new RevWalk(repo); TreeWalk treeWalk = new TreeWalk(repo)) {
                RevCommit commit = walk.parseCommit(id);
                Map<String, Object> result = new LinkedHashMap<String, Object>();
                result.put("sha", commit.name());
                result.put("message", commit.getFullMessage());
                result.put("authorName", commit.getAuthorIdent().getName());
                result.put("authorEmail", commit.getAuthorIdent().getEmailAddress());
                result.put("date", new Date(commit.getCommitTime() * 1000L));
                List<Map<String, Object>> files = new ArrayList<Map<String, Object>>();
                treeWalk.addTree(commit.getTree());
                treeWalk.setRecursive(true);
                while (treeWalk.next()) {
                    Map<String, Object> file = new LinkedHashMap<String, Object>();
                    file.put("path", treeWalk.getPathString());
                    file.put("blobId", treeWalk.getObjectId(0).name());
                    file.put("size", repo.open(treeWalk.getObjectId(0)).getSize());
                    files.add(file);
                }
                result.put("files", files);
                return result;
            }
        } catch (ApiException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IllegalStateException("读取提交详情失败", ex);
        }
    }

    public long repoSize(String repoKey) {
        Path dir = repoDir(repoKey);
        if (!Files.exists(dir)) {
            return 0;
        }
        final long[] total = {0L};
        try (Stream<Path> stream = Files.walk(dir)) {
            stream.filter(Files::isRegularFile).forEach(path -> {
                try {
                    total[0] += Files.size(path);
                } catch (IOException ignored) {
                }
            });
        } catch (IOException ignored) {
        }
        return total[0];
    }

    public Map<String, byte[]> headFiles(String repoKey, String branch) {
        Map<String, byte[]> result = new LinkedHashMap<String, byte[]>();
        try (Repository repo = open(repoKey)) {
            ObjectId head = repo.resolve("refs/heads/" + branch);
            if (head == null) {
                return result;
            }
            Map<String, TreeEntry> entries = new LinkedHashMap<String, TreeEntry>();
            collectEntries(repo, head, entries);
            for (Map.Entry<String, TreeEntry> item : entries.entrySet()) {
                if (item.getValue().mode == FileMode.TREE) {
                    continue;
                }
                result.put(item.getKey(), repo.open(item.getValue().objectId).getBytes());
            }
            return result;
        } catch (IOException ex) {
            throw new IllegalStateException("读取仓库最新文件失败: " + ex.getMessage(), ex);
        }
    }

    public void deleteRepository(String repoKey) {
        Path root = rootDir();
        Path dir = repoDir(repoKey);
        if (!dir.startsWith(root) || !Files.exists(dir)) {
            return;
        }
        try (Stream<Path> stream = Files.walk(dir)) {
            Path[] paths = stream.sorted(Collections.reverseOrder()).toArray(Path[]::new);
            for (Path path : paths) {
                java.io.File file = path.toFile();
                if (!file.canWrite()) {
                    file.setWritable(true);
                }
                Files.deleteIfExists(path);
            }
        } catch (IOException ex) {
            throw new IllegalStateException("删除 Git 仓库失败: " + ex.getMessage(), ex);
        }
    }

    private Repository open(String repoKey) throws IOException {
        Path dir = repoDir(repoKey);
        if (!Files.isDirectory(dir)) {
            throw ApiException.notFound("项目 Git 仓库不存在");
        }
        return new FileRepositoryBuilder().setGitDir(dir.toFile()).setBare().build();
    }

    private ObjectId resolveCommit(Repository repo, String ref) throws IOException {
        if (ref == null || ref.trim().isEmpty() || "HEAD".equalsIgnoreCase(ref.trim())) {
            return repo.resolve(Constants.HEAD);
        }
        String clean = ref.trim();
        ObjectId oid = repo.resolve(clean + "^{commit}");
        if (oid != null) {
            return oid;
        }
        return ObjectId.isId(clean) ? ObjectId.fromString(clean) : null;
    }

    private void collectEntries(Repository repo, ObjectId commitId, Map<String, TreeEntry> entries) throws IOException {
        try (RevWalk walk = new RevWalk(repo)) {
            RevCommit commit = walk.parseCommit(commitId);
            try (TreeWalk treeWalk = new TreeWalk(repo)) {
                treeWalk.addTree(commit.getTree());
                treeWalk.setRecursive(true);
                while (treeWalk.next()) {
                    entries.put(treeWalk.getPathString(),
                            new TreeEntry(treeWalk.getFileMode(0), treeWalk.getObjectId(0)));
                }
            }
        }
    }

    private ObjectId buildTree(ObjectInserter inserter, String prefix, Map<String, TreeEntry> entries)
            throws IOException {
        TreeNode root = new TreeNode();
        for (Map.Entry<String, TreeEntry> item : entries.entrySet()) {
            String path = item.getKey();
            if (!prefix.isEmpty()) {
                if (!path.startsWith(prefix + "/")) {
                    continue;
                }
                path = path.substring(prefix.length() + 1);
            }
            int slash = path.indexOf('/');
            if (slash < 0) {
                root.files.put(path, item.getValue());
            } else {
                String dir = path.substring(0, slash);
                TreeNode child = root.dirs.get(dir);
                if (child == null) {
                    child = new TreeNode();
                    root.dirs.put(dir, child);
                }
                String rest = path.substring(slash + 1);
                int nextSlash = rest.indexOf('/');
                if (nextSlash < 0) {
                    child.files.put(rest, item.getValue());
                } else {
                    addNested(child, rest.split("/"), 0, item.getValue());
                }
            }
        }
        return writeNode(inserter, root);
    }

    private void addNested(TreeNode node, String[] parts, int index, TreeEntry entry) {
        if (index == parts.length - 1) {
            node.files.put(parts[index], entry);
            return;
        }
        TreeNode child = node.dirs.get(parts[index]);
        if (child == null) {
            child = new TreeNode();
            node.dirs.put(parts[index], child);
        }
        addNested(child, parts, index + 1, entry);
    }

    private ObjectId writeNode(ObjectInserter inserter, TreeNode node) throws IOException {
        List<Map.Entry<String, Object>> ordered = new ArrayList<Map.Entry<String, Object>>();
        for (Map.Entry<String, TreeEntry> file : node.files.entrySet()) {
            ordered.add(new java.util.AbstractMap.SimpleImmutableEntry<String, Object>(file.getKey(), file.getValue()));
        }
        for (Map.Entry<String, TreeNode> dir : node.dirs.entrySet()) {
            ordered.add(new java.util.AbstractMap.SimpleImmutableEntry<String, Object>(dir.getKey(), dir.getValue()));
        }
        Collections.sort(ordered, (a, b) -> a.getKey().compareTo(b.getKey()));
        TreeFormatter formatter = new TreeFormatter();
        for (Map.Entry<String, Object> item : ordered) {
            if (item.getValue() instanceof TreeEntry) {
                TreeEntry entry = (TreeEntry) item.getValue();
                formatter.append(item.getKey(), entry.mode, entry.objectId);
            } else {
                ObjectId subtree = writeNode(inserter, (TreeNode) item.getValue());
                formatter.append(item.getKey(), FileMode.TREE, subtree);
            }
        }
        return inserter.insert(formatter);
    }

    private PersonIdent person(AuthUser actor) {
        String name = actor == null ? "LiteDoc" : actor.getName();
        String emailPart = actor == null ? "system" : actor.getLoginName();
        return new PersonIdent(name, emailPart + "@litedoc.local", new Date(), TimeZone.getDefault());
    }

    private String normalizeMessage(String message) {
        String value = message == null ? "" : message.trim();
        if (value.isEmpty()) {
            value = "docs: 更新仓库内容";
        }
        return value + "\n";
    }

    private void validateRepoPath(String path) {
        if (path == null || path.trim().isEmpty() || path.startsWith("/") || path.endsWith("/")
                || path.contains("\\") || path.contains("..") || path.contains("\0")) {
            throw ApiException.badRequest("非法仓库文件路径");
        }
    }

    private static final class TreeEntry {
        private final FileMode mode;
        private final ObjectId objectId;

        private TreeEntry(FileMode mode, ObjectId objectId) {
            this.mode = mode;
            this.objectId = objectId;
        }
    }

    private static final class TreeNode {
        private final Map<String, TreeEntry> files = new LinkedHashMap<String, TreeEntry>();
        private final Map<String, TreeNode> dirs = new LinkedHashMap<String, TreeNode>();
    }

    public static final class GitBlob {
        public final String commitId;
        public final String blobId;
        public final String path;
        public final byte[] bytes;

        public GitBlob(String commitId, String blobId, String path, byte[] bytes) {
            this.commitId = commitId;
            this.blobId = blobId;
            this.path = path;
            this.bytes = bytes;
        }
    }

    public static final class CommitInfo {
        public final String sha;
        public final String message;
        public final String authorName;
        public final String authorEmail;
        public final long timeMillis;

        public CommitInfo(String sha, String message, String authorName, String authorEmail, long timeMillis) {
            this.sha = sha;
            this.message = message;
            this.authorName = authorName;
            this.authorEmail = authorEmail;
            this.timeMillis = timeMillis;
        }
    }
}
