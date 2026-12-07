# 方案库（Scheme Library）同步设计 · P1 基线

> 状态：P1 实现基线，已由用户逐轮确认。
> 适用范围：BambooIME 4.x（`upstream/utf16` 分支）。本文件只描述 P1 的确定性行为，不描述 P2 的 Gitee/镜像/断点续传/定时检查。
> 实现目录：`app/src/main/java/com/osfans/trime/data/scheme/`、`app/src/main/java/com/osfans/trime/ui/main/settings/SchemeLibraryFragment.kt`。

## 1. 目标与非目标

### 1.1 目标

让用户在设置里从「方案库」一键安装/更新一套 Rime 方案（含词库），并且：

- 只下载缺失或变化的文件，不重复下载几百 MB；
- 不覆盖用户自己的 `default.custom.yaml`、用户词库、`build/` 等本地状态；
- 覆盖安装前自动备份，可手工回滚；
- 安装后能立刻看到「缺词库」这类明显问题（轻量自检），而不是等部署失败；
- 内置清单可远程刷新，不依赖发版。

### 1.2 非目标（P1 明确不做）

- 不做完整 git 客户端：不处理 commit 历史、分支合并、三向合并、冲突。
- 不删除远端已删除的本地文件。
- 不做断点续跑/journal：失败文件收集后整轮重试即可。
- 不做完整引用图解析（schema → 词库 → 反查 → 主题的闭包校验），只做一层词库存在性自检。
- 不改 native / CMake / 子模块 / minSdk，不碰发版流程。

## 2. 核心模型：两个数据源 × 两种应用模式

```
SchemeCatalogEntry ──> SchemeSource ──> SchemeSnapshot（path -> size + sha）
                                              │
本地目录快照 SchemeSnapshot ──────────────────┤
                                              ▼
                                    SchemeSyncPlanner ──> SyncPlan
                                              ▼
      GitRepo 源：raw 逐文件下载 ──> SchemeSyncApplier（临时文件 + 原子改名 + 备份）
      ReleaseAsset 源：zip 解压到暂存目录 ──> SchemeSyncApplier（同上，从暂存复制）
                                              ▼
                                    .bamboo-scheme.json（清单）
```

- **数据源 `SchemeSource`**：只负责「产出一个远端快照」。
  - `GitRepo(host, repo, branch, root)`：GitHub REST tree + raw 下载。
  - `ReleaseAsset(host, repo, tag, assetName, downloadUrl)`：Release zip 解压后产出快照。
- **应用模式 `SyncMode`**：
  - `INCREMENTAL` 增量添加：只写本地缺失或内容变化的文件，不动其它文件，不备份。
  - `OVERWRITE` 覆盖安装：先把现有包目录整体复制到 `<包目录>/.backup-<时间戳>/`，再按远端快照全量重写（未变化的文件也重写），保证得到一份干净的上游副本。
  - 没有第三种模式；不做合并。

## 3. 数据源 A：GitRepo（默认）

### 3.1 远端快照

`GET https://api.github.com/repos/{owner}/{repo}/git/trees/{branch}?recursive=1`

- 响应里的 `tree[]` 每项含 `path`、`type`（`blob`/`tree`/`commit`）、`size`、`sha`。
- 只取 `type == "blob"` 的条目；`sha` 就是 git blob sha1。
- 顶层 `sha`（tree sha）记入清单的 `lastCommit` 字段，用于「本次同步到哪一版」的展示与快速判断，不参与文件比对。
- 响应 `truncated == true` 表示 GitHub 截断了列表（超大仓库）。P1 直接报错「仓库文件列表被截断，暂不支持」，不猜测缺失文件。
- 分页：GitHub tree API 不分页，一次返回全部。

### 3.2 本地比对

用与 git 相同的算法在本地算 sha1：

```
sha1("blob " + 十进制size + "\0" + 文件原始字节)
```

逐文件比对（先比 size，再比 sha，省一次哈希的情况：size 不同直接判定变化）。`ShaKind.GIT_BLOB_SHA1` 快照只需存 `size` 与 `sha`。

已安装的包目录里可能存在：

- `default.custom.yaml`（本应用的 scheme_list 选择）：过滤器排除，不参与比对，不写入；
- `.bamboo-scheme.json`（清单）：排除；
- `build/`、`*.userdb`、用户词库：排除（见 §5）；
- 用户手动放进来的其它文件：本地快照里存在、远端没有 → `removed`，P1 **不删除**，仅计数。

### 3.3 下载

`https://raw.githubusercontent.com/{owner}/{repo}/{branch}/{path}`

- 不占 API 限额；`path` 按 URL 段转义（空格、`#`、`?`、中文）。
- 超时：连接 15s、读取 30s；单文件失败不中断整轮，记入失败列表。
- 需要 `Authorization: Bearer <token>` 时（私有仓库/限流），由 `SchemeHostClient` 统一附加；P1 UI 不暴露 token 输入（沿用 4.0.x 已有的 GitHub token 设置，如果存在）。

## 4. 数据源 B：ReleaseAsset（可选入口「查看最新 Release」）

1. `GET https://api.github.com/repos/{owner}/{repo}/releases?per_page=30` 列出 tag、名称、发布时间、资产（`name`、`size`、`browser_download_url`）。
2. 用户选 tag → 选资产（只列 `.zip`）。
3. 下载 zip 到 `context.cacheDir/scheme-<id>-<时间戳>.zip`。
4. `SchemeZip.extract` 安全解压到 `cacheDir/scheme-<id>-<时间戳>/`：防 zip slip、跳过符号链接与目录项、剥掉「只有一个顶层目录」的包装层。
5. 找方案根：目录内**同时存在 `default.yaml` 与至少一个 `*.schema.yaml`** 才算方案根；从解压根向下最多搜索 3 层，取最浅的命中。
6. 找不到方案根 → 明确提示「该 Release 不是方案包，请用仓库同步」，不写任何本地文件。
7. 对方案根做 `SHA256` 目录快照（先 size 后 sha256，比对本地目录），进入与 GitRepo 相同的计划/应用流程（从暂存目录复制，不重新下载）。

判断「有没有可用的 Release」不靠「仓库有没有 Release」：

- catalog 的 `release` 字段：`always` 明确有方案包；`never` 明确没有；`auto` 才去探测。
- `auto` 的语义：列表里保留入口，点开后才拉 releases；有 zip 资产且解压后能找到方案根才算方案包，否则标灰并提示改用仓库同步。

## 5. L1 噪音过滤

所有远端条目在进入快照前过滤；本地快照也使用同一过滤器（保证两边可比）。被过滤的文件永远不下载、不写入、不计入差异。

### 5.1 全局黑名单目录

路径中任一段命中即整支排除：

```
.github/ .git/ build/ sync/ docs/ doc/ md/ readmeimg/ images/ img/
screenshots/ program/ scripts/ tools/ test/ tests/ recipes/
```

### 5.2 全局黑名单文件（按 basename 匹配）

```
*.md *.png *.jpg *.jpeg *.gif *.webp *.svg *.ico *.exe *.msi *.dmg *.pkg
*.zip *.7z *.tar.* *.ps1 *.py *.js *.ts *.cs
LICENSE .gitignore AGENTS.md CHANGELOG* weasel*.yaml squirrel*.yaml
fcitx5.yaml user.yaml installation.yaml *.userdb
```

### 5.3 特殊规则

- `others/` 下只保留 `*.yaml`（其余是语料/图片，体积最大）。
- 隐藏路径（任一段以 `.` 开头）一律排除，包括 `.github/`；例外无。
- 应用自己的文件：`default.custom.yaml`、`.bamboo-scheme.json`、`.staging/`、`.backup-*/` 永远排除。
- 每方案 `exclude` 在全局规则之后生效，语法：`*` 单层、`**` 跨层、无 `/` 的模式按 basename 匹配。用于整目录排除（如白霜的 `others/**`、墨奇的 `program/**`）。

## 6. 清单 `.bamboo-scheme.json`

放在每个方案包目录根部，只记「同步事实」，不记 UI 状态：

```json
{
  "version": 1,
  "source": {
    "type": "git",
    "host": "github.com",
    "repo": "gaboolic/rime-frost",
    "branch": "master",
    "root": "",
    "tag": "",
    "asset": ""
  },
  "shaKind": "git-sha1",
  "lastCommit": "3f6c1a9…",
  "updatedAt": "2026-12-06T12:00:00Z",
  "files": {
    "default.yaml": { "size": 1873, "sha": "1a2b…" }
  }
}
```

- `shaKind`：`git-sha1` / `sha256`，决定下一次比对算法。
- `files`：最近一次成功同步后，远端快照里的全部条目（失败文件会从 map 中剔除）。
- 文件损坏/缺失/版本未知 → 当作未安装过处理（计划按「增量」走一遍，不报错）。
- 写入用「临时文件 + rename」，避免断电留下半个 JSON。

## 7. 内置清单 `scheme-catalog.json`

位置：`app/src/main/assets/scheme-catalog.json`（APK 兜底）。
远程刷新：`docs/scheme-catalog.json`（同字段，下载成功后缓存到 `userDataBaseDir/.cache/scheme-catalog.json`，启动/打开方案库时按需刷新）。P1 先读 assets + 本地缓存，远程刷新入口放在「方案库」页顶部（`刷新清单`）。

字段（每项）：

| 字段 | 类型 | 说明 |
| --- | --- | --- |
| `id` | string | 包 id，同时是安装目录名，ASCII，全局唯一 |
| `name` | string | 显示名 |
| `repo` | string | `owner/repo` |
| `branch` | string | 默认分支（release 型可留空） |
| `type` | `git` / `release` | 默认数据源 |
| `root` | string | git 型方案根（相对仓库根，`""` = 仓库根） |
| `exclude` | string[] | 追加过滤，语法见 §5.3 |
| `synthesizeDefault` | bool | 仓库没有 `default.yaml` 时，安装后生成一个 |
| `schemaList` | string[] | `synthesizeDefault` 时写入的 schema id；也可作为预选列表 |
| `release` | `auto` / `always` / `never` | 见 §4 |
| `estSize` | number | 预计体积（MB，过滤后）；0 = 未知，UI 显示「体积未知」 |
| `note` | string | 一句话简介，列表副标题 |

### 7.1 六个内置方案（2026-12-06 实测数据）

| id | 名称 | 仓库 / 分支 | 实测 | 过滤后 |
| --- | --- | --- | --- | --- |
| `rime-frost` | 白霜拼音 | `gaboolic/rime-frost` / `master` | 298 文件 / 200.4 MB，根有 default.yaml | `exclude: ["others/**","scripts/**","*.md","*.png","*.webp"]` → 约 105 MB |
| `rime-ice` | 雾凇拼音 | `iDvel/rime-ice` / `main` | 168 文件 / 49.2 MB，根有 default.yaml | `cn_dicts/` 44.2 MB 必留，`others/` 仅余 yaml → 约 48 MB |
| `rime-shuangpin-fuzhuma` | 墨奇音形 | `gaboolic/rime-shuangpin-fuzhuma` / `main` | 309 文件 / 361.4 MB，根有 default.yaml | 去 `program/` 22.3 MB、`md/`、`readmeimg/`、`recipes/`、`bingji/`、图片；`cn_dicts_cell/` 194 MB 必留 → 约 335 MB（列表需显著标体积） |
| `rime-crane` | 凇鹤拼音 | `kchen0x/rime-crane` / `main` | 151 文件 / 52.9 MB，根有 default.yaml | 约 50 MB |
| `rime-wubi86-jidian` | 极点五笔86 | `KyleBing/rime-wubi86-jidian` / `master` | 21 文件 / 3.4 MB，**根无 default.yaml**（只有 default.custom.yaml + 6 个 schema） | `exclude: ["plum/**","*.ico","weasel.custom.yaml","squirrel.custom.yaml"]`；`synthesizeDefault: true`；`schemaList: ["wubi86_jidian","wubi86_jidian_pinyin","wubi86_jidian_trad","wubi86_jidian_trad_pinyin","numbers"]` |
| `rime-wanxiang` | 万象拼音 | `amzxyz/rime-wanxiang` / `wanxiang`（`type: release`） | 最新 v18.2.2 有 12 个 zip：`rime-wanxiang-{base,lite,pure}.zip` + 9 个 `rime-wanxiang-{flypy,hanxin,moqi,shouyou,shyplus,tiger,wubi,wx,zrm}-fuzhu.zip`；滚动标签 `dict-nightly` 有只含 `dicts/` 的 12 个词库 zip | 体积取决于变体；`estSize: 0`，`release: "always"` |

万象的变体选择（9 种辅码）与 `dict-nightly` 词库包属于 P2 细化；P1 只支持「任意资产 zip + 两种模式」，选到非方案包的资产时给出 §4.6 的提示。

## 8. 轻量词库自检（约 50 行）

时机：安装/更新成功后，跳转方案包管理之前。

规则：

1. 扫描包目录根部与一级子目录里的 `*.schema.yaml`；
2. 解析其 `translator.dictionary`（字符串，可含 `/` 子目录）与 `import_tables`（字符串数组，每项 `- luna_pinyin` 形式）；
3. 对每个词库名 `name`（去掉可能的 `dicts/` 前缀与 `.dict` 后缀），检查以下任一存在即视为通过：
   - `<包目录>/<name>.dict.yaml`
   - `<包目录>/<name>.txt`
   - `<包目录>/<原引用路径>`（`translator.dictionary` 原样路径）
4. 缺失项汇总为「方案 X 引用的词库 Y 不存在」，红字提示（`ForegroundColorSpan`），不阻塞安装流程，不自动修复。

不做：反查表、主题、lua、`preset`、`dictionary` 之外的引用。

## 9. 模块划分与接口

全部位于 `app/src/main/java/com/osfans/trime/data/scheme/`，每个类只做一件事，纯逻辑类不依赖 Android Context（测试可在 JVM 跑）。

### 9.1 `SchemeDigest.kt`

```kotlin
enum class ShaKind { GIT_BLOB_SHA1, SHA256 }

object SchemeDigest {
    fun gitBlobSha1(file: File): String            // 流式，8 KB buffer
    fun sha256(file: File): String
    fun of(file: File, kind: ShaKind): String
    fun gitBlobSha1(bytes: ByteArray): String      // 供单测
}
```

### 9.2 `SchemeSnapshot.kt`

```kotlin
data class SchemeEntry(val path: String, val size: Long, val sha: String)

data class SchemeSnapshot(val shaKind: ShaKind, val entries: Map<String, SchemeEntry>) {
    val totalBytes: Long
    companion object {
        fun fromDirectory(root: File, shaKind: ShaKind,
                          filter: SchemeFilter = SchemeFilter(emptyList()),
                          onProgress: ((done: Long, total: Long) -> Unit)? = null): SchemeSnapshot
        fun of(vararg entries: SchemeEntry, shaKind: ShaKind): SchemeSnapshot
    }
}
```

### 9.3 `SchemeFilter.kt`

```kotlin
class SchemeFilter(val extraExcludes: List<String> = emptyList()) {
    fun keep(path: String): Boolean        // path 用 '/'，相对包根
}
```

### 9.4 `SchemeZip.kt`

```kotlin
object SchemeZip {
    class UnsafeEntryException(path: String) : Exception("不安全的 zip 条目: $path")
    data class ExtractResult(val contentRoot: File, val strippedPrefix: String,
                             val fileCount: Int, val totalBytes: Long)
    fun extract(zip: File, destDir: File): ExtractResult   // destDir 必须为空/不存在
    fun isSchemeRoot(dir: File): Boolean
    fun findSchemeRoot(dir: File, maxDepth: Int = 3): File?
}
```

### 9.5 `SchemeSyncPlanner.kt`

```kotlin
enum class SyncMode { INCREMENTAL, OVERWRITE }

data class SyncPlan(
    val added: List<SchemeEntry>,
    val modified: List<SchemeEntry>,
    val unchanged: List<SchemeEntry>,
    val removed: List<String>,
) {
    val changed: List<SchemeEntry>          // added + modified
    val changedBytes: Long
    fun writesFor(mode: SyncMode): List<SchemeEntry>   // INCREMENTAL=changed；OVERWRITE=added+modified+unchanged
    fun writesBytesFor(mode: SyncMode): Long
}

object SchemeSyncPlanner {
    fun plan(remote: SchemeSnapshot, local: SchemeSnapshot?, mode: SyncMode = SyncMode.INCREMENTAL): SyncPlan
}
```

`local == null` 视为全新安装。`removed` 只统计、不执行。

### 9.6 `SchemeSyncApplier.kt`

```kotlin
class SchemeSyncApplier(private val packageDir: File) {
    data class Failure(val path: String, val message: String)
    data class Result(val written: List<String>, val kept: Int, val failures: List<Failure>, val backupDir: File?)

    fun backup(): File
    fun prepareStaging(): File
    fun commit(stagedFile: File, relativePath: String)   // 原子 rename，跨文件系统回退 copy+delete
    fun stageFromFile(source: File, relativePath: String): File
    fun finish()

    companion object {
        fun copyTree(src: File, dst: File, filter: SchemeFilter,
                     onProgress: ((done: Int, total: Int) -> Unit)? = null)
    }
}
```

- 备份目录 `<packageDir>/.backup-yyyyMMdd-HHmmss`，复制时排除 `.backup-*`、`.staging`、`build/`；
- 单文件写入：下载/复制到 `<packageDir>/.staging/<随机>` → 校验 size/sha → `commit` 到目标路径；
- 失败收集在 `Result.failures`，UI 最多展示前 10 条；
- `finish()` 删除 `.staging`（失败文件也删，避免半成品混入下一轮）。

### 9.7 `SchemeManifest.kt`

```kotlin
@Serializable data class SchemeManifestSource(...)
@Serializable data class SchemeManifestFile(val size: Long, val sha: String)
@Serializable data class SchemeManifest(...)

object SchemeManifest {
    const val FILE_NAME = ".bamboo-scheme.json"
    fun read(packageDir: File): SchemeManifest?
    fun write(packageDir: File, manifest: SchemeManifest): Boolean
    fun build(...): SchemeManifest
}
```

### 9.8 `SchemeCatalog.kt`

```kotlin
@Serializable data class SchemeCatalogEntry(...)

object SchemeCatalog {
    const val ASSET_NAME = "scheme-catalog.json"
    fun bundled(context: Context): List<SchemeCatalogEntry>
    fun cached(context: Context): List<SchemeCatalogEntry>?
    fun load(context: Context): List<SchemeCatalogEntry>        // 缓存优先，回退 assets
    fun saveCache(context: Context, json: String): Boolean
    fun parse(json: String): List<SchemeCatalogEntry>
}
```

### 9.9 `net/SchemeHostClient.kt`

```kotlin
class SchemeHostClient(private val userAgent: String = "BambooIME-scheme-sync") {
    data class TreeResult(val treeSha: String, val snapshot: SchemeSnapshot, val truncated: Boolean)
    data class ReleaseInfo(val tag: String, val name: String, val publishedAt: String, val assets: List<AssetInfo>)
    data class AssetInfo(val name: String, val size: Long, val url: String)
    data class RepoProbe(val repo: String, val defaultBranch: String, val candidates: List<Candidate>)
    data class Candidate(val root: String, val hasDefault: Boolean, val schemaIds: List<String>)

    suspend fun fetchTree(ownerRepo: String, branch: String, root: String,
                          filter: SchemeFilter): TreeResult
    suspend fun listReleases(ownerRepo: String, perPage: Int = 30): List<ReleaseInfo>
    suspend fun downloadRaw(ownerRepo: String, branch: String, path: String, dest: File,
                            expectedSize: Long = -1, onProgress: ((Long) -> Unit)? = null)
    suspend fun download(url: String, dest: File, onProgress: ((Long) -> Unit)? = null)
    suspend fun probeRepo(ownerRepo: String): RepoProbe
}
```

- 用 OkHttp 同步调用包在 `withContext(Dispatchers.IO)`；JSON 用 `kotlinx.serialization.json.JsonElement` 导航，避免为每个响应建 DTO；
- 统一错误：`SchemeHostException(message)`，UI 直接显示 message；
- `probeRepo` 用于「自定义仓库」：拉默认分支 + 完整 tree（先不过滤），找出含 `*.schema.yaml` 的目录作为候选，附带是否含 `default.yaml` 与 schema id 列表。

### 9.10 UI：`SchemeLibraryFragment.kt`

`PaddingPreferenceFragment` + 动态 `PreferenceScreen`（参照 `IdsReverseFragment`）。

页面结构：

```
方案库（分类标题 + 说明：只同步方案与词库，不覆盖你的配置与用户词库）
[刷新清单]  [自定义仓库]
── 白霜拼音 ──  副标题：简介 · 约 105 MB · 未安装
  [安装]
  [查看最新 Release]
── 雾凇拼音 ── …
```

每行操作按状态显示：`安装` / `检查更新`（已安装）/ `更新`（确认有差异）/ `查看最新 Release` / `打开目录` / `卸载`。状态在页面上异步探测（IO 线程读本地目录 + 清单，不联网；「有更新」只在用户点「检查更新」后联网计算，避免每次进页面打 API）。

安装/更新流程：

1. 拉远端快照（进度对话框：`获取文件列表…`）；
2. 算本地快照（`计算本地文件校验…`，带进度）；
3. 差异清单对话框：`新增 a 个 · 修改 b 个 · 共 c MB`，`ListView` 多选（默认全选，可取消勾选）+ 两个按钮：`增量添加`、`覆盖安装`（覆盖额外提示会重写全部文件并先备份）；
4. 执行：进度对话框（`x/y 文件 · 已下载 z MB`）；
5. 结果：成功写 n 个、失败 m 个（失败列表 + `重试`），有备份则提示路径；
6. 轻量自检 + 预选 schema：
   - 读包目录 `default.yaml` 的 `schema_list`（仅保留实际存在的 schema 文件），否则用 catalog 的 `schemaList`，否则列出全部 `*.schema.yaml`；
   - `PackageSchemaList.write(packageId, ids)` 写入预选；
   - 提示「已预选 N 个方案，去方案包管理确认并切换」，按钮跳 `NavigationRoute.PackageList`；
7. 卸载：复用 `SchemaPackageManager.deletePackage`，活动包拒绝删除时提示先切换。

自定义仓库：粘贴 `https://github.com/owner/repo`（也接受 `owner/repo`）→ 探测默认分支与候选方案根 → 选根 → 走同一安装流程；`synthesizeDefault` 由候选是否含 `default.yaml` 决定，`schemaList` 用候选目录里发现的 schema id。

入口：`MainFragment` 设置页新增一行「方案库」（新增 `NavigationRoute.SchemeLibrary` 与 `navigation/main.xml` 的 fragment 声明，label 用新字符串 `scheme_library_title`）。

## 10. 错误处理约定

| 情况 | 行为 |
| --- | --- |
| 网络失败 / 限流（403） | 提示 HTTP 状态与「稍后重试」；不写本地 |
| tree 截断 | 中止，提示仓库文件列表过长 |
| 单文件下载失败 | 计入失败列表，其余继续；结果页可重试 |
| 单个 sha 校验失败 | 删除临时文件，计入失败 |
| zip slip / 非法条目 | 整包中止并删除暂存目录 |
| Release 不含方案根 | 中止，提示改用仓库同步 |
| 磁盘空间不足 | 应用前估算 `writesBytesFor(mode) + 备份体积`，不足则提示需要多少 MB |
| 包目录被占用（正在部署） | 提示「该方案正在使用，稍后再试」；P1 不强制停止 rime 服务 |

## 11. 测试策略

`app/src/test/java/com/osfans/trime/data/scheme/`，kotest `StringSpec`，只用 `java.io.File.createTempFile` / `Files.createTempDirectory`，不联网：

- `SchemeDigestSpec`：空文件、1 字节、跨 buffer 边界、UTF-8 中文内容的 git sha1 与 `git hash-object` 结果一致；sha256 同理。
- `SchemeSnapshotSpec`：临时目录树 → 快照路径/大小/哈希正确；过滤器排除生效。
- `SchemeFilterSpec`：全局黑名单、`others/` 只留 yaml、`**` 与 basename 模式。
- `SchemeZipSpec`：正常 zip（含单层根）、zip slip（`../x`、绝对路径）拒绝、多根不剥、`findSchemeRoot` 深度与优先级。
- `SchemeSyncPlannerSpec`：全新安装、同内容、size 变、sha 变、本地多文件（removed）、两种模式 `writesFor`。
- `SchemeSyncApplierSpec`：备份生成、暂存复制、commit 覆盖、失败收集、`.staging` 清理。
- `SchemeManifestSpec`：读写往返、坏 JSON 返回 null、原子写。
- `SchemeCatalogSpec`：解析六项内置清单、未知字段容忍、`exclude` 生效。
- `SchemeSelfCheckSpec`（若抽出纯函数）：schema yaml 的 `translator.dictionary` / `import_tables` 解析与缺失判断。YAML 解析通过注入 `parseYaml: (File, String) -> String` 桩，不依赖 JNI。

## 12. 后续（P3+，不在本轮）

断点续跑（进程被杀后从断点继续）、定时检查更新与通知、完整引用图校验（v3 的 schema→字典→反查表全图）、万象 `dict-nightly` 词库包与多变体组合安装、方案市场（社区投稿清单）。

## 13. P2 实现记录（2026-12-07）

P1 落地后按用户要求做了 P2，范围与原 §12 的待办一致：

1. **Gitee 支持**：新增 `SchemeHost`（`github.com` / `gitee.com`，各自 apiBase 与 raw 地址规则）；`SchemeHostClient` 的所有请求接受 `host` 参数；Gitee 的 tree API 只认 commit sha，先 `GET /repos/{o}/{r}/branches/{branch}` 解析一次并按实例缓存（`refCache`），避免逐文件重复请求；Gitee token 走 query `access_token`，GitHub 仍用 `Authorization: Bearer`。`SchemeCatalogEntry` 增加 `host` 字段（默认 github.com），自定义仓库 UI 用 `SchemeHost.detect(input)` 识别。
2. **镜像加速**：`SchemeMirror` 维护 `https://ghfast.top/`、`https://gh-proxy.com/` 两个前缀，只对 GitHub 生效；`fetchText` / `download` 先试镜像再回退原始地址（404 不重试，直接报错）。设置页「方案库 → 其它」有开关，偏好键 `scheme_library/mirror_enabled`，默认开启。
3. **自定义仓库持久化**：`CustomSourceStore` 写 `<userDataBaseDir>/.bamboo-sources.json`（`CustomSchemeSource` 按 repo+host+root 去重），方案库页多出「自定义仓库」分类，菜单可「移出自定义仓库」。
4. **失败文件重试**：`SchemeSyncApplier.Result` 收集 `failures`；完成对话框在失败时提供「重试失败文件」，只对失败路径重建 `SchemeEntry` 再走一次增量写入。
5. **备份恢复**：`SchemeBackups.list/restore/delete`；恢复前先用 `SchemeSyncApplier.backup()` 把当前状态另存一份，再整树复制回来；只允许操作包目录下 `.backup-` 前缀目录。
6. **删除远端已删文件**：差异对话框之后增加一步「保留本地文件 / 删除本地文件」，只有用户明确选删除才把 `SyncPlan.removed` 传给 applier；`deleteRelative` 做越界与 `.backup-`/`.staging` 保护。
7. **进页面检查更新**：每行状态后追加「有更新 N 个」；只对本实例化后检查一次（`checkedOnce`），只对 git 源且清单 `shaKind == git-sha1` 的已装方案联网，Release 安装（sha256）跳过，失败静默。
8. **Gitee size 缺失**：tree 里 size 为空的条目记 `-1`，`checkFile` 跳过大小比对、只校验 sha。

仍未做：万象 release 多变体组合选择（需要先定 base+辅码的落盘目录结构，属产品决策）、断点续跑、定时检查。
