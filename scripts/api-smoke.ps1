param(
    [string]$BaseUrl = "http://127.0.0.1:8080",
    [string]$FilesRoot = "./data/files",
    [string]$AdminPassword = ""
)

$ErrorActionPreference = "Stop"
$Api = "$BaseUrl/sd/api"
$script:Passed = 0

function Assert-True($Condition, [string]$Message) {
    if (-not $Condition) { throw "ASSERT FAILED: $Message" }
    $script:Passed++
    Write-Host "[PASS] $Message" -ForegroundColor Green
}

function New-Session([string]$LoginName, [string]$Password) {
    $session = New-Object Microsoft.PowerShell.Commands.WebRequestSession
    $body = @{ loginName = $LoginName; password = $Password } | ConvertTo-Json
    Invoke-RestMethod -Uri "$Api/auth/login" -Method Post -ContentType "application/json" -Body $body -WebSession $session | Out-Null
    return $session
}

function Invoke-Api($Session, [string]$Method, [string]$Path, $Body = $null) {
    $params = @{
        Uri = "$Api$Path"
        Method = $Method
        WebSession = $Session
    }
    if ($null -ne $Body) {
        $params.ContentType = "application/json"
        $params.Body = ($Body | ConvertTo-Json -Depth 10)
    }
    return Invoke-RestMethod @params
}

function Expect-HttpStatus([scriptblock]$Block, [int]$Expected, [string]$Message) {
    try {
        & $Block | Out-Null
        throw "Expected HTTP $Expected but request succeeded: $Message"
    } catch {
        $status = $null
        if ($_.Exception.Response -and $_.Exception.Response.StatusCode) {
            $status = [int]$_.Exception.Response.StatusCode
        }
        if ($status -ne $Expected) {
            throw "Expected HTTP $Expected, got $status for: $Message. $($_.Exception.Message)"
        }
        $script:Passed++
        Write-Host "[PASS] $Message" -ForegroundColor Green
    }
}

$stamp = Get-Date -Format "HHmmss"
$projectId = $null
$roleId = $null
$filePath = Join-Path $env:TEMP "litedoc-smoke-$stamp-v1.md"
$filePath2 = Join-Path $env:TEMP "litedoc-smoke-$stamp-v2.md"
$cloneDir = Join-Path $env:TEMP "litedoc-smoke-clone-$stamp"
$unauthorizedCloneDir = Join-Path $env:TEMP "litedoc-smoke-denied-$stamp"
$exportZip = Join-Path $env:TEMP "litedoc-smoke-export-$stamp.zip"
$exportDir = Join-Path $env:TEMP "litedoc-smoke-export-dir-$stamp"
$importSrc = Join-Path $env:TEMP "litedoc-import-src-$stamp"
$importSrc2 = Join-Path $env:TEMP "litedoc-import-src2-$stamp"
$importZip = Join-Path $env:TEMP "litedoc-import-$stamp.zip"
$importZip2 = Join-Path $env:TEMP "litedoc-import2-$stamp.zip"
$evilZip = Join-Path $env:TEMP "litedoc-import-evil-$stamp.zip"
$originalGitGlobal = $env:GIT_CONFIG_GLOBAL
$originalGitSystem = $env:GIT_CONFIG_NOSYSTEM

if (-not $AdminPassword) { $AdminPassword = $env:ADMIN_PASSWORD }
if (-not $AdminPassword) {
    $passwordFile = Join-Path (Get-Location) "data\.admin_password"
    if (Test-Path -LiteralPath $passwordFile) { $AdminPassword = (Get-Content -LiteralPath $passwordFile -Raw).Trim() }
}
if (-not $AdminPassword) { throw "请通过 -AdminPassword 参数、ADMIN_PASSWORD 环境变量或 data/.admin_password 提供管理员密码" }

try {
    $admin = New-Session "admin" $AdminPassword
    Assert-True ($null -ne $admin) "管理员登录成功"

    $demoPassword = "Dm#" + ([guid]::NewGuid().ToString("N")).Substring(0, 16)
    $allUsers = (Invoke-Api $admin "GET" "/users/lookup").data
    $demoAccount = $allUsers | Where-Object { $_.loginName -eq "demo" } | Select-Object -First 1
    if (-not $demoAccount) {
        $demoAccount = (Invoke-Api $admin "POST" "/admin/users" @{
            loginName = "demo"; password = $demoPassword; name = "测试成员"; email = "demo@litedoc.local"; systemRole = "USER"
        }).data
    } else {
        Invoke-Api $admin "PUT" "/admin/users/$($demoAccount.id)/password" @{ password = $demoPassword } | Out-Null
    }
    $demo = New-Session "demo" $demoPassword

    $memberProject = (Invoke-Api $demo "POST" "/projects" @{
        code = "MB$stamp"; name = "成员创建项目 $stamp"; description = "admin visibility check"; defaultBranch = "master"
    }).data
    $adminVisibleProjects = (Invoke-Api $admin "GET" "/projects").data
    Assert-True (($adminVisibleProjects | Where-Object { $_.id -eq $memberProject.id }).Count -eq 1) "管理员默认能看到非本人创建的普通项目"
    $adminMemberProject = (Invoke-Api $admin "GET" "/projects/$($memberProject.id)").data
    Assert-True ($adminMemberProject.canManage -eq $true -and $adminMemberProject.permissions.Count -gt 0) "管理员无需加入成员即可管理所有项目"

    Expect-HttpStatus { Invoke-Api $demo "POST" "/admin/project-folders" @{ name = "forbidden-folder-$stamp"; parentId = "0" } } 403 "普通用户不能维护项目目录"
    $projectFolderRoot = (Invoke-Api $admin "POST" "/admin/project-folders" @{ name = "项目目录-$stamp"; parentId = "0" }).data
    $projectFolderChild = (Invoke-Api $admin "POST" "/admin/project-folders" @{ name = "子目录-$stamp"; parentId = $projectFolderRoot.id }).data
    Invoke-Api $admin "PUT" "/projects/$($memberProject.id)" @{
        name = $memberProject.name; description = $memberProject.description; defaultBranch = "master"; folderId = $projectFolderRoot.id
    } | Out-Null
    $movedProject = (Invoke-Api $admin "GET" "/projects/$($memberProject.id)").data
    $adminFolderTree = (Invoke-Api $admin "GET" "/project-folders").data
    $rootFolderView = $adminFolderTree | Where-Object { $_.id -eq $projectFolderRoot.id } | Select-Object -First 1
    Assert-True ($movedProject.folderId -eq $projectFolderRoot.id -and $movedProject.folderName -eq $projectFolderRoot.name) "管理员可以将项目移动到指定项目目录"
    Assert-True ($rootFolderView.directProjectCount -eq 1 -and $rootFolderView.projectCount -eq 1 -and $rootFolderView.hasChildren -eq $true) "项目目录区分直接项目数与递归项目数并识别层级关系"
    $demoFolderTree = (Invoke-Api $demo "GET" "/project-folders").data
    Assert-True (($demoFolderTree | Where-Object { $_.id -eq $projectFolderRoot.id }).Count -eq 1 -and ($demoFolderTree | Where-Object { $_.id -eq $projectFolderChild.id }).Count -eq 0) "普通用户仅看到包含可访问项目的项目目录"
    Invoke-Api $admin "DELETE" "/projects/$($memberProject.id)" | Out-Null
    Expect-HttpStatus { Invoke-Api $admin "DELETE" "/admin/project-folders/$($projectFolderRoot.id)" } 400 "存在子目录时禁止删除项目目录"
    Invoke-Api $admin "DELETE" "/admin/project-folders/$($projectFolderChild.id)" | Out-Null
    Invoke-Api $admin "DELETE" "/admin/project-folders/$($projectFolderRoot.id)" | Out-Null

    $project = (Invoke-Api $admin "POST" "/projects" @{
        code = "QA$stamp"; name = "自动化验收项目 $stamp"; description = "LiteDoc API smoke test"; defaultBranch = "master"
    }).data
    $projectId = $project.id
    Assert-True ($project.repoKey.Length -eq 32) "创建项目时自动初始化标准 Git 仓库"

    $demoProjectAccess = $false
    try { Invoke-Api $demo "GET" "/projects/$projectId" | Out-Null } catch { $demoProjectAccess = ($_.Exception.Response.StatusCode -eq 403) }
    Assert-True $demoProjectAccess "项目隔离：非成员无法读取新项目"

    $role = (Invoke-Api $admin "POST" "/admin/roles" @{
        name = "验收角色 $stamp"; code = "QA_$stamp"; useable = $true
        permissionCodes = @("project:view", "file:view", "file:download")
    }).data
    $roleId = $role.id
    Assert-True ($role.permissionCodes.Count -eq 3) "管理员可新增自定义角色并授予内置权限点"

    $users = (Invoke-Api $admin "GET" "/users/lookup").data
    $demoUser = $users | Where-Object { $_.loginName -eq "demo" } | Select-Object -First 1
    Invoke-Api $admin "POST" "/projects/$projectId/members" @{ userId = $demoUser.id; roleId = $roleId } | Out-Null
    $demoProject = (Invoke-Api $demo "GET" "/projects/$projectId").data
    Assert-True ($demoProject.currentRole -eq "QA_$stamp" -and $demoProject.canEdit -eq $false) "成员加入项目后按自定义角色获得只读权限"

    Set-Content -LiteralPath $filePath -Value "# Smoke v1`n`nLITEDOC_SMOKE_CONTENT_V1_$stamp" -Encoding UTF8
    $upload = Invoke-RestMethod -Uri "$Api/projects/$projectId/documents/upload" -Method Post -WebSession $admin -Form @{
        files = Get-Item $filePath
        folderId = "0"
        description = "smoke upload"
        tags = "smoke,git"
        note = "initial smoke upload"
    }
    $doc = $upload.data[0]
    Assert-True ($doc.currentVersionNo -eq 1 -and $doc.path -eq "litedoc-smoke-$stamp-v1.md") "上传文件写入项目仓库并生成首个文件版本"
    $latestDir = Join-Path $FilesRoot $project.repoKey
    $latestFile = Join-Path $latestDir "litedoc-smoke-$stamp-v1.md"
    Assert-True ((Test-Path -LiteralPath $latestFile) -and (Get-Content -LiteralPath $latestFile -Raw).Contains("LITEDOC_SMOKE_CONTENT_V1_$stamp")) "服务器保留一份最新原始文件副本"
    Assert-True ((Get-ChildItem -LiteralPath $latestDir -Recurse -File).Count -eq 1) "原始文件目录不保存历史版本副本"

    $preview = (Invoke-Api $admin "GET" "/documents/$($doc.id)/preview").data
    Assert-True ($preview.kind -eq "markdown" -and $preview.text.Contains("LITEDOC_SMOKE_CONTENT_V1_$stamp")) "Markdown 可从 Git blob 预览"

    Expect-HttpStatus { Invoke-RestMethod -Uri "$Api/projects/$projectId/documents/upload" -Method Post -WebSession $demo -Form @{ files = Get-Item $filePath; folderId = "0" } } 403 "只读自定义角色无法上传文件"

    Set-Content -LiteralPath $filePath2 -Value "# Smoke v2`n`nLITEDOC_SMOKE_CONTENT_V2_$stamp" -Encoding UTF8
    $updated = (Invoke-RestMethod -Uri "$Api/documents/$($doc.id)/versions" -Method Post -WebSession $admin -Form @{
        file = Get-Item $filePath2; note = "smoke v2"
    }).data
    Assert-True ($updated.currentVersionNo -eq 2) "上传新版本生成递增版本和新的 Git 提交"
    Assert-True ((Get-Content -LiteralPath $latestFile -Raw).Contains("LITEDOC_SMOKE_CONTENT_V2_$stamp") -and (Get-ChildItem -LiteralPath $latestDir -Recurse -File).Count -eq 1) "上传新版本时覆盖同一份原始文件副本"
    $versions = (Invoke-Api $admin "GET" "/documents/$($doc.id)/versions").data
    Assert-True ($versions.Count -eq 2 -and $versions[0].versionNo -eq 2) "版本历史按版本号倒序返回"

    $v1 = $versions | Where-Object { $_.versionNo -eq 1 } | Select-Object -First 1
    $restored = (Invoke-Api $admin "POST" "/documents/$($doc.id)/versions/$($v1.id)/restore").data
    Assert-True ($restored.currentVersionNo -eq 3) "恢复 v1 会追加 v3 恢复提交而非重写历史"
    $restoredPreview = (Invoke-Api $admin "GET" "/documents/$($doc.id)/preview").data
    Assert-True ($restoredPreview.text.Contains("LITEDOC_SMOKE_CONTENT_V1_$stamp")) "恢复后的内容与 v1 完全一致"
    Assert-True ((Get-Content -LiteralPath $latestFile -Raw).Contains("LITEDOC_SMOKE_CONTENT_V1_$stamp") -and (Get-ChildItem -LiteralPath $latestDir -Recurse -File).Count -eq 1) "恢复历史版本后同步覆盖最新原始文件副本"

    $duplicateUpload = (Invoke-RestMethod -Uri "$Api/projects/$projectId/documents/upload" -Method Post -WebSession $admin -Form @{
        files = Get-Item $filePath; folderId = "0"; note = "duplicate upload creates v4"
    }).data[0]
    $duplicatePreview = (Invoke-Api $admin "GET" "/documents/$($duplicateUpload.id)/preview").data
    $duplicateVersions = (Invoke-Api $admin "GET" "/documents/$($duplicateUpload.id)/versions").data
    $rootDocsAfterDuplicate = (Invoke-Api $admin "GET" "/projects/$projectId/documents?folderId=0").data
    Assert-True ($duplicateUpload.id -eq $doc.id -and $duplicateUpload.currentVersionNo -eq 4) "上传同名文件不会新建重复文档而是追加新版本"
    Assert-True ($duplicatePreview.text.Contains("LITEDOC_SMOKE_CONTENT_V1_$stamp") -and $duplicateVersions.Count -eq 4) "同名文件上传后可查看新版本历史与最新内容"
    Assert-True ($rootDocsAfterDuplicate.total -eq 1 -and (Get-Content -LiteralPath $latestFile -Raw).Contains("LITEDOC_SMOKE_CONTENT_V1_$stamp")) "同名文件覆盖上传保持单个文档并同步最新原始文件"

    $moved = (Invoke-Api $admin "POST" "/documents/$($doc.id)/move" @{ folderId = "0"; fileName = "renamed-$stamp.md" }).data
    Assert-True ($moved.path -eq "renamed-$stamp.md") "重命名文件会更新当前仓库路径并形成提交"
    $renamedLatestFile = Join-Path $latestDir "renamed-$stamp.md"
    Assert-True ((Test-Path -LiteralPath $renamedLatestFile) -and -not (Test-Path -LiteralPath $latestFile) -and (Get-ChildItem -LiteralPath $latestDir -Recurse -File).Count -eq 1) "移动或重命名时同步移动最新原始文件副本"

    Invoke-Api $admin "DELETE" "/documents/$($doc.id)" | Out-Null
    Expect-HttpStatus { Invoke-Api $admin "GET" "/documents/$($doc.id)/preview" } 404 "文档移入回收站后不再可访问"
    Assert-True (-not (Test-Path -LiteralPath $renamedLatestFile)) "删除文档时同步移除最新原始文件副本"
    $trash = (Invoke-Api $admin "GET" "/trash").data
    Assert-True (($trash.items | Where-Object { $_.id -eq $doc.id }).Count -eq 1) "回收站展示已删除文档"
    Invoke-Api $admin "POST" "/trash/documents/$($doc.id)/restore" | Out-Null
    $afterRestore = (Invoke-Api $admin "GET" "/documents/$($doc.id)/preview").data
    Assert-True ($afterRestore.text.Contains("LITEDOC_SMOKE_CONTENT_V1_$stamp")) "从回收站恢复文档并重新写入当前分支"
    Assert-True ((Test-Path -LiteralPath $renamedLatestFile) -and (Get-ChildItem -LiteralPath $latestDir -Recurse -File).Count -eq 1) "从回收站恢复时重新生成最新原始文件副本"

    $download = Invoke-WebRequest -Uri "$Api/documents/$($doc.id)/download" -WebSession $admin
    Assert-True ($download.Content.Contains("LITEDOC_SMOKE_CONTENT_V1_$stamp")) "下载接口返回当前版本的原始内容"

    $linkV1 = "https://example.com/link-$stamp"
    $linkV2 = "https://example.com/updated-$stamp?from=lnk"
    $linkDoc = (Invoke-Api $admin "POST" "/projects/$projectId/links" @{
        folderId = "0"; name = "link-$stamp"; url = $linkV1
    }).data
    Assert-True ($linkDoc.extension -eq "lnk" -and $linkDoc.linkUrl -eq $linkV1 -and $linkDoc.mimeType -eq "text/plain") "lnk 作为文本文件创建并保存跳转链接"
    $updatedLink = (Invoke-Api $admin "PUT" "/documents/$($linkDoc.id)/link" @{ url = $linkV2 }).data
    $updatedLinkPreview = (Invoke-Api $admin "GET" "/documents/$($linkDoc.id)/preview").data
    $updatedLinkDetail = (Invoke-Api $admin "GET" "/documents/$($linkDoc.id)").data
    $listedLink = (Invoke-Api $admin "GET" "/projects/$projectId/documents?folderId=0&size=100").data.items |
        Where-Object { $_.id -eq $linkDoc.id } | Select-Object -First 1
    $latestLinkFile = Join-Path $latestDir "link-$stamp.lnk"
    Assert-True ($updatedLink.linkUrl -eq $linkV2 -and $updatedLinkDetail.linkUrl -eq $linkV2 -and $listedLink.linkUrl -eq $linkV2 -and $updatedLink.currentVersionNo -eq 2 -and $updatedLinkPreview.text.Trim() -eq $linkV2) "编辑 lnk 会更新文本链接、列表 linkUrl 并形成新提交"
    Assert-True ((Get-Content -LiteralPath $latestLinkFile -Raw).Trim() -eq $linkV2) "lnk 的最新原始文件副本与 Git 内容一致"
    Invoke-Api $admin "DELETE" "/documents/$($linkDoc.id)" | Out-Null

    $importTarget = (Invoke-Api $admin "POST" "/projects/$projectId/folders" @{
        name = "import-$stamp"; parentId = "0"
    }).data
    New-Item -ItemType Directory -Force -Path (Join-Path $importSrc "docs\sub") | Out-Null
    Set-Content -LiteralPath (Join-Path $importSrc "docs\readme-$stamp.md") -Value "# Imported $stamp`n`nZIP_IMPORT_V1_$stamp" -Encoding UTF8
    Set-Content -LiteralPath (Join-Path $importSrc "docs\sub\data-$stamp.txt") -Value "NESTED_IMPORT_V1_$stamp" -Encoding UTF8
    Compress-Archive -Path (Join-Path $importSrc "*") -DestinationPath $importZip -Force
    $importResult = (Invoke-RestMethod -Uri "$Api/projects/$projectId/import-zip" -Method Post -WebSession $admin -Form @{
        file = Get-Item $importZip; folderId = $importTarget.id
    }).data
    Assert-True ($importResult.importedFiles -eq 2 -and $importResult.updatedFiles -eq 0 -and $importResult.createdFolders -eq 2) "导入 ZIP 会解压文件并递归创建缺失目录"
    $treeAfterImport = (Invoke-Api $admin "GET" "/projects/$projectId/folders/tree").data
    $importedFolderPaths = @($treeAfterImport.folders | Where-Object { $_.path -like "import-$stamp/*" } | ForEach-Object { $_.path })
    Assert-True (($importedFolderPaths -contains "import-$stamp/docs") -and ($importedFolderPaths -contains "import-$stamp/docs/sub")) "ZIP 导入会补齐多级目录树"
    $importedDocs = @((Invoke-Api $admin "GET" "/projects/$projectId/documents?folderId=all&size=100").data.items |
        Where-Object { $_.path -like "import-$stamp/*" -and $_.extension -ne "zip" })
    $importedReadme = $importedDocs | Where-Object { $_.path -eq "import-$stamp/docs/readme-$stamp.md" } | Select-Object -First 1
    $importedNested = $importedDocs | Where-Object { $_.path -eq "import-$stamp/docs/sub/data-$stamp.txt" } | Select-Object -First 1
    $importedReadmePreview = (Invoke-Api $admin "GET" "/documents/$($importedReadme.id)/preview").data
    $importedMirror = Join-Path $latestDir "import-$stamp\docs\sub\data-$stamp.txt"
    Assert-True ($importedDocs.Count -eq 2 -and $importedReadmePreview.text.Contains("ZIP_IMPORT_V1_$stamp") -and (Get-Content -LiteralPath $importedMirror -Raw).Contains("NESTED_IMPORT_V1_$stamp")) "ZIP 导入文件内容进入 Git、预览和最新原始文件副本"

    $zipAsFile = (Invoke-RestMethod -Uri "$Api/projects/$projectId/documents/upload" -Method Post -WebSession $admin -Form @{
        files = Get-Item $importZip; folderId = $importTarget.id; note = "upload zip as normal file"
    }).data[0]
    $zipFolderDocs = (Invoke-Api $admin "GET" "/projects/$projectId/documents?folderId=$($importTarget.id)&size=100").data
    Assert-True ($zipAsFile.extension -eq "zip" -and $zipAsFile.path -eq "import-$stamp/litedoc-import-$stamp.zip" -and $zipFolderDocs.total -eq 1) "普通上传选择 ZIP 仍作为单个 ZIP 文件保存且不会解压"

    New-Item -ItemType Directory -Force -Path (Join-Path $importSrc2 "docs\sub") | Out-Null
    Set-Content -LiteralPath (Join-Path $importSrc2 "docs\readme-$stamp.md") -Value "# Imported $stamp`n`nZIP_IMPORT_V2_$stamp" -Encoding UTF8
    Set-Content -LiteralPath (Join-Path $importSrc2 "docs\sub\data-$stamp.txt") -Value "NESTED_IMPORT_V2_$stamp" -Encoding UTF8
    Compress-Archive -Path (Join-Path $importSrc2 "*") -DestinationPath $importZip2 -Force
    $importAgain = (Invoke-RestMethod -Uri "$Api/projects/$projectId/import-zip" -Method Post -WebSession $admin -Form @{
        file = Get-Item $importZip2; folderId = $importTarget.id
    }).data
    $importedAfterAgain = @((Invoke-Api $admin "GET" "/projects/$projectId/documents?folderId=all&size=100").data.items |
        Where-Object { $_.path -like "import-$stamp/*" -and $_.extension -ne "zip" })
    Assert-True ($importAgain.importedFiles -eq 0 -and $importAgain.updatedFiles -eq 2 -and $importedAfterAgain.Count -eq 2 -and (Get-Content -LiteralPath $importedMirror -Raw).Contains("NESTED_IMPORT_V2_$stamp")) "重复导入 ZIP 会更新同名文件为新版本且不产生重复文档"

    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $evilArchive = [System.IO.Compression.ZipFile]::Open($evilZip, [System.IO.Compression.ZipArchiveMode]::Create)
    try {
        $evilEntry = $evilArchive.CreateEntry("../evil-$stamp.txt")
        $writer = New-Object System.IO.StreamWriter($evilEntry.Open())
        try { $writer.Write("should not escape") } finally { $writer.Dispose() }
    } finally { $evilArchive.Dispose() }
    Expect-HttpStatus { Invoke-WebRequest -Uri "$Api/projects/$projectId/import-zip" -Method Post -WebSession $admin -Form @{ file = Get-Item $evilZip; folderId = $importTarget.id } } 400 "ZIP 导入拒绝包含上级目录路径穿越的压缩包"
    Invoke-Api $admin "POST" "/documents/batch-delete" @{ ids = @($zipAsFile.id) + @($importedAfterAgain | ForEach-Object { $_.id }) } | Out-Null

    Expect-HttpStatus { Invoke-WebRequest -Uri "$Api/projects/$projectId/export" -Method Post -ContentType "application/json" -Body '{"documentIds":[],"folderIds":[]}' -WebSession $admin } 400 "未勾选任何文件或目录时拒绝导出"

    $exportParent = (Invoke-Api $admin "POST" "/projects/$projectId/folders" @{ name = "export-$stamp"; parentId = "0" }).data
    $exportChild = (Invoke-Api $admin "POST" "/projects/$projectId/folders" @{ name = "child-$stamp"; parentId = $exportParent.id }).data
    $nestedUpload = (Invoke-RestMethod -Uri "$Api/projects/$projectId/documents/upload" -Method Post -WebSession $admin -Form @{
        files = Get-Item $filePath2; folderId = $exportChild.id; note = "nested export file"
    }).data[0]
    $exportBody = @{ documentIds = @($doc.id); folderIds = @($exportParent.id) } | ConvertTo-Json -Depth 5
    Invoke-WebRequest -Uri "$Api/projects/$projectId/export" -Method Post -ContentType "application/json" -Body $exportBody -WebSession $admin -OutFile $exportZip
    Expand-Archive -LiteralPath $exportZip -DestinationPath $exportDir -Force
    $exportedFile = Join-Path $exportDir "renamed-$stamp.md"
    $exportedNestedFile = Join-Path (Join-Path (Join-Path $exportDir "export-$stamp") "child-$stamp") "litedoc-smoke-$stamp-v2.md"
    Assert-True ((Test-Path -LiteralPath $exportedFile) -and (Get-Content -LiteralPath $exportedFile -Raw).Contains("LITEDOC_SMOKE_CONTENT_V1_$stamp")) "勾选的文档会加入导出 ZIP"
    Assert-True ((Test-Path -LiteralPath $exportedNestedFile) -and (Get-Content -LiteralPath $exportedNestedFile -Raw).Contains("LITEDOC_SMOKE_CONTENT_V2_$stamp")) "勾选的目录会递归导出子目录下的资源"
    Assert-True ((Get-ChildItem -LiteralPath $exportDir -Recurse -File).Count -eq 2) "选择性导出只包含勾选内容且不含历史版本"
    Invoke-Api $admin "DELETE" "/documents/$($nestedUpload.id)" | Out-Null

    $share = (Invoke-Api $admin "POST" "/shares" @{
        fileId = $doc.id; password = "SharePass#1"; expireDate = "2099-12-31"; allowDownload = $false
    }).data
    $publicInfo = (Invoke-Api $admin "GET" "/public/shares/$($share.token)").data
    Assert-True ($publicInfo.needPassword -eq $true -and $publicInfo.allowDownload -eq $false) "分享链接支持访问密码和下载开关"
    Expect-HttpStatus { Invoke-RestMethod -Uri "$Api/public/shares/$($share.token)/unlock" -Method Post -ContentType "application/json" -Body '{"password":"wrong"}' } 403 "分享密码错误被拒绝"
    $unlock = (Invoke-Api $admin "POST" "/public/shares/$($share.token)/unlock" @{ password = "SharePass#1" }).data
    Assert-True ($unlock.preview.text.Contains("LITEDOC_SMOKE_CONTENT_V1_$stamp")) "正确密码解锁后可预览分享文档"
    Expect-HttpStatus { Invoke-WebRequest -Uri "$Api/public/shares/$($share.token)/content?access=$($unlock.accessToken)&download=true" } 403 "关闭下载后服务端拒绝下载请求"
    Invoke-Api $admin "DELETE" "/shares/$($share.id)" | Out-Null
    Expect-HttpStatus { Invoke-Api $admin "GET" "/public/shares/$($share.token)" } 410 "撤销后的分享链接返回失效状态"

    $repoTree = (Invoke-Api $admin "GET" "/projects/$projectId/repo/tree").data
    Assert-True (($repoTree.items | Where-Object { $_.name -eq "renamed-$stamp.md" }).Count -eq 1) "仓库浏览 API 返回当前 HEAD 的文件树"
    $commits = (Invoke-Api $admin "GET" "/projects/$projectId/repo/commits").data
    Assert-True ($commits.Count -ge 7) "上传、更新、恢复、移动、删除和回收站恢复均形成 Git 提交"

    $adminTokenData = (Invoke-Api $admin "POST" "/tokens" @{ name = "smoke-admin-$stamp"; expireDays = 30 }).data
    $adminToken = $adminTokenData.token
    $adminUser = (Invoke-Api $admin "GET" "/auth/me").data
    $cloneInfo = (Invoke-Api $admin "GET" "/projects/$projectId/clone-info").data
    $env:GIT_CONFIG_GLOBAL = "NUL"
    $env:GIT_CONFIG_NOSYSTEM = "1"
    $cloneUrl = $cloneInfo.url -replace "^http://", "http://$($adminUser.loginName):$adminToken@"
    git -c protocol.version=0 clone $cloneUrl $cloneDir | Out-Null
    Assert-True ((Test-Path -LiteralPath (Join-Path $cloneDir "renamed-$stamp.md"))) "系统管理员可使用 PAT 通过 /sd/git 直接 clone"
    $gitLog = git -C $cloneDir log --oneline
    Assert-True ($gitLog.Count -ge 7) "克隆仓库包含完整 Git 提交历史"

    Set-Content -LiteralPath (Join-Path $cloneDir "push-test.txt") -Value "should be rejected" -Encoding UTF8
    git -C $cloneDir add push-test.txt
    git -C $cloneDir -c user.name="Smoke" -c user.email="smoke@example.local" commit -m "test push" | Out-Null
    $pushRejected = $false
    try { git -C $cloneDir push origin master 2>$null | Out-Null } catch { $pushRejected = $true }
    if ($LASTEXITCODE -ne 0) { $pushRejected = $true }
    Assert-True $pushRejected "Git Smart HTTP 默认拒绝 git push"
    Invoke-Api $admin "DELETE" "/tokens/$($adminTokenData.id)" | Out-Null

    Expect-HttpStatus { Invoke-Api $demo "POST" "/tokens" @{ name = "forbidden-demo-$stamp"; expireDays = 30 } } 403 "普通用户无权创建 Git 访问令牌"
    Expect-HttpStatus { Invoke-Api $demo "GET" "/tokens" } 403 "普通用户无权查看 Git 访问令牌列表"

    Expect-HttpStatus { Invoke-Api $admin "DELETE" "/projects/$projectId" } 400 "项目仍存在未删除文件时禁止删除项目"
    Invoke-Api $admin "DELETE" "/documents/$($doc.id)" | Out-Null
    Invoke-Api $admin "DELETE" "/projects/$projectId" | Out-Null
    $deletedProjectId = $projectId
    $projectId = $null
    $projects = (Invoke-Api $admin "GET" "/projects").data
    Assert-True (($projects | Where-Object { $_.id -eq $project.id }).Count -eq 0) "删除项目后同时移除项目记录和 Git 裸仓库"
    Assert-True (-not (Test-Path -LiteralPath $latestDir)) "删除项目后同步移除服务器原始文件副本"

    Invoke-Api $admin "DELETE" "/admin/roles/$roleId" | Out-Null
    $roleId = $null
    Write-Host "`nAll $script:Passed smoke checks passed." -ForegroundColor Cyan
}
finally {
    $env:GIT_CONFIG_GLOBAL = $originalGitGlobal
    $env:GIT_CONFIG_NOSYSTEM = $originalGitSystem
    foreach ($path in @($filePath, $filePath2, $cloneDir, $unauthorizedCloneDir, $exportZip, $exportDir, $importSrc, $importSrc2, $importZip, $importZip2, $evilZip)) {
        if ($path -and (Test-Path -LiteralPath $path)) { Remove-Item -LiteralPath $path -Recurse -Force }
    }
    if ($projectId) {
        try { Invoke-Api $admin "DELETE" "/projects/$projectId" | Out-Null } catch {}
    }
    if ($roleId) {
        try { Invoke-Api $admin "DELETE" "/admin/roles/$roleId" | Out-Null } catch {}
    }
}
