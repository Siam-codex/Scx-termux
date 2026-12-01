package com.example.engine

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

/**
 * Real OkHttp networking for curl, wget, and authentic Termux-compatible git workflow:
 *   git init / config / remote add origin / branch -M main / add . / commit -m "..." /
 *   status / log / clone / pull / push -u origin main
 */
class GitAndNetClient {

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    suspend fun handleCurl(
        args: List<String>,
        cwd: File,
        log: (String, LogLevel) -> Unit
    ) = withContext(Dispatchers.IO) {
        if (args.isEmpty()) {
            log("curl: try 'curl https://httpbin.org/get' or 'curl -I <url>'", LogLevel.WARN)
            return@withContext
        }
        val headOnly = args.contains("-I") || args.contains("--head")
        val includeHeaders = args.contains("-i") || headOnly
        val outIdx = args.indexOf("-o")
        val outputFileName = if (outIdx >= 0) args.getOrNull(outIdx + 1) else null
        val urlArg = args.lastOrNull { it.startsWith("http://") || it.startsWith("https://") }
            ?: args.lastOrNull { !it.startsWith("-") && it != outputFileName }?.let {
                if (it.startsWith("http")) it else "https://$it"
            }

        if (urlArg == null) {
            log("curl: no URL specified", LogLevel.ERROR)
            return@withContext
        }

        try {
            val reqBuilder = Request.Builder()
                .url(urlArg)
                .header("User-Agent", "curl/8.9.1 SCX-Termux")
            if (headOnly) reqBuilder.head() else reqBuilder.get()

            client.newCall(reqBuilder.build()).execute().use { resp ->
                if (includeHeaders) {
                    log("HTTP/1.1 ${resp.code} ${resp.message}", LogLevel.ACCENT)
                    resp.headers.forEach { (k, v) -> log("$k: $v", LogLevel.SYSTEM) }
                    log("", LogLevel.DEFAULT)
                }
                if (!headOnly) {
                    val bytes = resp.body?.bytes() ?: ByteArray(0)
                    if (outputFileName != null) {
                        val dest = File(cwd, outputFileName)
                        dest.parentFile?.mkdirs()
                        dest.writeBytes(bytes)
                        log("Saved ${bytes.size} bytes to ${dest.name}", LogLevel.SUCCESS)
                    } else {
                        val text = bytes.toString(Charsets.UTF_8)
                        text.lines().take(60).forEach { line -> log(line, LogLevel.DEFAULT) }
                        if (text.lines().size > 60) {
                            log("... (${bytes.size} bytes total)", LogLevel.SYSTEM)
                        }
                    }
                }
            }
        } catch (e: Exception) {
            log("curl: (6) ${e.message ?: "Request failed"}", LogLevel.ERROR)
        }
    }

    suspend fun handleWget(
        args: List<String>,
        cwd: File,
        log: (String, LogLevel) -> Unit
    ) = withContext(Dispatchers.IO) {
        val outIdx = args.indexOf("-O")
        val customOut = if (outIdx >= 0) args.getOrNull(outIdx + 1) else null
        val urlArg = args.lastOrNull { it.startsWith("http://") || it.startsWith("https://") }
            ?: args.lastOrNull { !it.startsWith("-") && it != customOut }?.let {
                if (it.startsWith("http")) it else "https://$it"
            }

        if (urlArg == null) {
            log("wget: missing URL. Usage: wget <url> [-O filename]", LogLevel.ERROR)
            return@withContext
        }

        try {
            log("--${Date()}--  $urlArg", LogLevel.INFO)
            val request = Request.Builder()
                .url(urlArg)
                .header("User-Agent", "Wget/1.24.5 SCX-Termux")
                .build()
            client.newCall(request).execute().use { resp ->
                log("HTTP request sent, awaiting response... ${resp.code} ${resp.message}", LogLevel.ACCENT)
                if (!resp.isSuccessful) {
                    log("ERROR ${resp.code}: ${resp.message}", LogLevel.ERROR)
                    return@withContext
                }
                val bytes = resp.body?.bytes() ?: ByteArray(0)
                val defaultName = urlArg.substringBefore("?").substringAfterLast('/').ifBlank { "index.html" }
                val dest = File(cwd, customOut ?: defaultName)
                dest.parentFile?.mkdirs()
                dest.writeBytes(bytes)
                log("‘${dest.name}’ saved [${bytes.size}/${bytes.size}]", LogLevel.SUCCESS)
            }
        } catch (e: Exception) {
            log("wget: failed: ${e.message}", LogLevel.ERROR)
        }
    }

    fun extractTokenFromRemoteUrl(url: String?): String? {
        if (url.isNullOrBlank()) return null
        val match = Regex("""https?://(?:[^:@/]+:)?([^@/]+)@github\.com""").find(url)
        return match?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }
    }

    fun readRemoteUrl(cwd: File): String? {
        val f = File(cwd, ".git/origin_url")
        return if (f.exists()) f.readText().trim().ifBlank { null } else null
    }

    suspend fun handleGitCommand(
        args: List<String>,
        cwd: File,
        globalMetaDir: File,
        token: String?,
        log: (String, LogLevel) -> Unit
    ) = withContext(Dispatchers.IO) {
        if (args.isEmpty()) {
            log("usage: git <command> [<args>]", LogLevel.INFO)
            log("Commands: init, config, remote, branch, add, commit, status, log, clone, pull, push", LogLevel.DEFAULT)
            return@withContext
        }

        val gitDir = File(cwd, ".git")
        val sub = args[0].lowercase(Locale.US)

        when (sub) {
            "--version", "-v" -> log("git version 2.46.0", LogLevel.INFO)

            "init" -> {
                gitDir.mkdirs()
                File(gitDir, "HEAD").writeText("ref: refs/heads/main\n")
                File(gitDir, "branch").writeText("main")
                log("Initialized empty Git repository in ${gitDir.absolutePath}/", LogLevel.SUCCESS)
            }

            "config" -> {
                val isGlobal = args.contains("--global")
                val cleaned = args.drop(1).filterNot { it == "--global" || it == "--local" }
                val configFile = if (isGlobal) File(globalMetaDir, "gitconfig") else File(gitDir, "scx_config")
                if (cleaned.contains("--list") || cleaned.contains("-l")) {
                    if (configFile.exists()) {
                        configFile.readLines().forEach { log(it, LogLevel.DEFAULT) }
                    } else {
                        log("user.name=scx-user", LogLevel.DEFAULT)
                    }
                } else if (cleaned.size >= 2) {
                    val key = cleaned[0]
                    val value = cleaned.drop(1).joinToString(" ")
                    val map = loadKeyValues(configFile).toMutableMap()
                    map[key] = value
                    saveKeyValues(configFile, map)
                } else if (cleaned.size == 1) {
                    val value = loadKeyValues(configFile)[cleaned[0]]
                    if (value != null) log(value, LogLevel.DEFAULT)
                }
            }

            "remote" -> {
                if (!gitDir.exists()) {
                    log("fatal: not a git repository (or any of the parent directories): .git", LogLevel.ERROR)
                    return@withContext
                }
                when (args.getOrNull(1)?.lowercase(Locale.US)) {
                    "add" -> {
                        val name = args.getOrNull(2) ?: "origin"
                        val url = args.getOrNull(3)
                        if (url.isNullOrBlank()) {
                            log("usage: git remote add <name> <url>", LogLevel.ERROR)
                            return@withContext
                        }
                        File(gitDir, "${name}_url").writeText(url)
                        if (name == "origin") File(gitDir, "origin_url").writeText(url)
                    }
                    "set-url" -> {
                        val name = args.getOrNull(2) ?: "origin"
                        val url = args.getOrNull(3) ?: return@withContext
                        File(gitDir, "${name}_url").writeText(url)
                        if (name == "origin") File(gitDir, "origin_url").writeText(url)
                    }
                    "remove", "rm" -> {
                        val name = args.getOrNull(2) ?: "origin"
                        File(gitDir, "${name}_url").delete()
                    }
                    "-v", null -> {
                        val url = readRemoteUrl(cwd)
                        if (url != null) {
                            val masked = maskTokenInUrl(url)
                            log("origin\t$masked (fetch)", LogLevel.DEFAULT)
                            log("origin\t$masked (push)", LogLevel.DEFAULT)
                        }
                    }
                }
            }

            "branch" -> {
                if (!gitDir.exists()) {
                    log("fatal: not a git repository (or any of the parent directories): .git", LogLevel.ERROR)
                    return@withContext
                }
                val mIdx = args.indexOfFirst { it == "-M" || it == "-m" }
                if (mIdx >= 0 && args.getOrNull(mIdx + 1) != null) {
                    val newBranch = args[mIdx + 1]
                    File(gitDir, "branch").writeText(newBranch)
                    File(gitDir, "HEAD").writeText("ref: refs/heads/$newBranch\n")
                } else {
                    val current = readCurrentBranch(gitDir)
                    log("* $current", LogLevel.SUCCESS)
                }
            }

            "add" -> {
                if (!gitDir.exists()) {
                    log("fatal: not a git repository (or any of the parent directories): .git", LogLevel.ERROR)
                    return@withContext
                }
                val targets = args.drop(1)
                if (targets.isEmpty()) {
                    log("Nothing specified, nothing added. Hint: git add .", LogLevel.WARN)
                    return@withContext
                }
                val stagedFile = File(gitDir, "staged_files")
                val staged = if (stagedFile.exists()) stagedFile.readLines().filter { it.isNotBlank() }.toMutableSet() else mutableSetOf()
                if (targets.contains(".") || targets.contains("-A") || targets.contains("--all")) {
                    collectWorkspaceRelativeFiles(cwd).forEach { staged.add(it) }
                } else {
                    for (t in targets) {
                        val f = File(cwd, t)
                        if (!f.exists()) {
                            log("fatal: pathspec '$t' did not match any files", LogLevel.ERROR)
                            return@withContext
                        }
                        if (f.isDirectory) {
                            collectWorkspaceRelativeFiles(f, prefix = t.trimEnd('/') + "/").forEach { staged.add(it) }
                        } else {
                            staged.add(t)
                        }
                    }
                }
                stagedFile.writeText(staged.joinToString("\n"))
            }

            "commit" -> {
                if (!gitDir.exists()) {
                    log("fatal: not a git repository (or any of the parent directories): .git", LogLevel.ERROR)
                    return@withContext
                }
                val msgIdx = args.indexOfFirst { it == "-m" || it == "-am" }
                val message = if (msgIdx >= 0) args.drop(msgIdx + 1).joinToString(" ").trim('"', '\'') else "Update via SCX Termux"
                val stagedFile = File(gitDir, "staged_files")
                val staged = if (stagedFile.exists()) {
                    stagedFile.readLines().filter { it.isNotBlank() }
                } else if (args.contains("-am")) {
                    collectWorkspaceRelativeFiles(cwd)
                } else {
                    emptyList()
                }

                if (staged.isEmpty()) {
                    log("nothing to commit (use \"git add .\" first)", LogLevel.WARN)
                    return@withContext
                }

                val branch = readCurrentBranch(gitDir)
                val hash = shortSha1("$message-${System.currentTimeMillis()}")
                val commitRecord = "$hash|$branch|$message|${Date()}|${staged.joinToString(",")}"
                File(gitDir, "commits_log").appendText("$commitRecord\n")
                File(gitDir, "pending_push_files").writeText(staged.joinToString("\n"))
                File(gitDir, "last_commit_message").writeText(message)
                stagedFile.delete()

                log("[$branch $hash] $message", LogLevel.SUCCESS)
                log(" ${staged.size} file(s) changed", LogLevel.INFO)
            }

            "status" -> {
                if (!gitDir.exists()) {
                    log("fatal: not a git repository (or any of the parent directories): .git", LogLevel.ERROR)
                    return@withContext
                }
                val branch = readCurrentBranch(gitDir)
                log("On branch $branch", LogLevel.ACCENT)
                readRemoteUrl(cwd)?.let { log("Remote origin: ${maskTokenInUrl(it)}", LogLevel.SYSTEM) }

                val stagedFile = File(gitDir, "staged_files")
                val staged = if (stagedFile.exists()) stagedFile.readLines().filter { it.isNotBlank() }.toSet() else emptySet()
                if (staged.isNotEmpty()) {
                    log("Changes to be committed:", LogLevel.SUCCESS)
                    staged.forEach { log("\tmodified:   $it", LogLevel.SUCCESS) }
                }
                val allFiles = collectWorkspaceRelativeFiles(cwd)
                val unstaged = allFiles.filterNot { staged.contains(it) }
                if (unstaged.isNotEmpty()) {
                    log("Untracked / workspace files:", LogLevel.WARN)
                    unstaged.take(25).forEach { log("\t$it", LogLevel.DEFAULT) }
                } else if (staged.isEmpty()) {
                    log("nothing to commit, working tree clean", LogLevel.INFO)
                }
            }

            "log" -> {
                val commitsFile = File(gitDir, "commits_log")
                if (commitsFile.exists()) {
                    commitsFile.readLines().filter { it.isNotBlank() }.reversed().take(15).forEach { row ->
                        val parts = row.split("|")
                        if (parts.size >= 4) {
                            log("commit ${parts[0]} (${parts[1]})", LogLevel.ACCENT)
                            log("Date:   ${parts[3]}", LogLevel.SYSTEM)
                            log("    ${parts[2]}", LogLevel.DEFAULT)
                        }
                    }
                } else {
                    log("fatal: your current branch '${readCurrentBranch(gitDir)}' does not have any commits yet", LogLevel.WARN)
                }
            }

            "clone" -> {
                val repoUrl = args.drop(1).firstOrNull { !it.startsWith("-") }
                if (repoUrl.isNullOrBlank()) {
                    log("usage: git clone https://github.com/<owner>/<repo>", LogLevel.ERROR)
                    return@withContext
                }
                val effectiveToken = token ?: extractTokenFromRemoteUrl(repoUrl)
                cloneGitHubRepo(repoUrl, cwd, effectiveToken, log)
            }

            "pull" -> {
                val remote = readRemoteUrl(cwd)
                if (remote == null) {
                    log("fatal: No remote repository specified. Run 'git remote add origin <url>' or 'git clone <url>'.", LogLevel.ERROR)
                    return@withContext
                }
                val effectiveToken = token ?: extractTokenFromRemoteUrl(remote)
                log("Fetching origin (${maskTokenInUrl(remote)})...", LogLevel.INFO)
                cloneGitHubRepo(remote, cwd.parentFile ?: cwd, effectiveToken, log, targetOverride = cwd)
            }

            "push" -> {
                if (!gitDir.exists()) {
                    log("fatal: not a git repository (or any of the parent directories): .git", LogLevel.ERROR)
                    return@withContext
                }
                val nonFlags = args.drop(1).filterNot { it.startsWith("-") }
                val remoteNameOrUrl = nonFlags.getOrNull(0)
                val branchArg = nonFlags.getOrNull(1) ?: readCurrentBranch(gitDir)

                val remoteUrl = when {
                    remoteNameOrUrl != null && remoteNameOrUrl.startsWith("http") -> remoteNameOrUrl
                    remoteNameOrUrl != null && File(gitDir, "${remoteNameOrUrl}_url").exists() ->
                        File(gitDir, "${remoteNameOrUrl}_url").readText().trim()
                    else -> readRemoteUrl(cwd)
                }
                if (remoteUrl.isNullOrBlank()) {
                    log("fatal: No configured push destination. Run: git remote add origin https://github.com/user/repo.git", LogLevel.ERROR)
                    return@withContext
                }

                val effectiveToken = token ?: extractTokenFromRemoteUrl(remoteUrl)
                if (effectiveToken.isNullOrBlank()) {
                    log("fatal: Authentication failed for '${maskTokenInUrl(remoteUrl)}'. GitHub Personal Access Token required.", LogLevel.ERROR)
                    return@withContext
                }
                pushToGitHub(remoteUrl, branchArg, cwd, effectiveToken, log)
            }

            else -> {
                log("git: '$sub' is not a git command. See 'git --help'.", LogLevel.WARN)
            }
        }
    }

    private fun parseGitHubOwnerRepo(rawUrl: String): Pair<String, String>? {
        val cleaned = rawUrl.trim().removeSuffix("/").removeSuffix(".git")
        val regex = Regex("""github\.com[:/]([^/]+)/([^/]+)""")
        val match = regex.find(cleaned) ?: return null
        return match.groupValues[1] to match.groupValues[2]
    }

    private fun maskTokenInUrl(url: String): String {
        return url.replace(Regex("""(https?://)([^@/]+)@"""), "$1***@")
    }

    private fun cloneGitHubRepo(
        repoUrl: String,
        parentDir: File,
        token: String?,
        log: (String, LogLevel) -> Unit,
        targetOverride: File? = null
    ) {
        val parsed = parseGitHubOwnerRepo(repoUrl)
        if (parsed == null) {
            log("fatal: provide a valid GitHub URL (e.g. https://github.com/owner/repo.git)", LogLevel.ERROR)
            return
        }
        val (owner, repo) = parsed
        val destDir = targetOverride ?: File(parentDir, repo)
        log("Cloning into '${destDir.name}'...", LogLevel.INFO)

        val zipUrl = "https://api.github.com/repos/$owner/$repo/zipball"
        try {
            val reqBuilder = Request.Builder()
                .url(zipUrl)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "git/2.46.0 SCX-Termux")
            if (!token.isNullOrBlank()) {
                reqBuilder.header("Authorization", "Bearer $token")
            }

            client.newCall(reqBuilder.build()).execute().use { resp ->
                if (resp.code == 401 || resp.code == 403) {
                    log("fatal: Authentication failed for '${maskTokenInUrl(repoUrl)}' (HTTP ${resp.code})", LogLevel.ERROR)
                    return
                }
                if (!resp.isSuccessful) {
                    log("fatal: repository '${maskTokenInUrl(repoUrl)}' not found (HTTP ${resp.code})", LogLevel.ERROR)
                    return
                }
                val bodyStream = resp.body?.byteStream() ?: return
                destDir.mkdirs()
                var fileCount = 0
                val destCanonical = destDir.canonicalPath
                ZipInputStream(bodyStream).use { zis ->
                    var entry = zis.nextEntry
                    while (entry != null) {
                        val strippedPath = entry.name.substringAfter('/', "")
                        if (strippedPath.isNotEmpty() && !strippedPath.contains("..")) {
                            val outFile = File(destDir, strippedPath)
                            if (outFile.canonicalPath.startsWith(destCanonical)) {
                                if (entry.isDirectory) {
                                    outFile.mkdirs()
                                } else {
                                    outFile.parentFile?.mkdirs()
                                    FileOutputStream(outFile).use { fos -> zis.copyTo(fos) }
                                    fileCount++
                                }
                            }
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                }
                val gitDir = File(destDir, ".git").apply { mkdirs() }
                File(gitDir, "origin_url").writeText(repoUrl)
                File(gitDir, "branch").writeText("main")
                File(gitDir, "commits_log").appendText("${shortSha1("$owner/$repo")}|main|Cloned $owner/$repo|${Date()}|$fileCount files\n")
                log("remote: Enumerating objects: $fileCount, done.", LogLevel.DEFAULT)
                log("Receiving objects: 100% ($fileCount/$fileCount), done.", LogLevel.SUCCESS)
            }
        } catch (e: Exception) {
            log("fatal: clone failed: ${e.message}", LogLevel.ERROR)
        }
    }

    private fun pushToGitHub(
        repoUrl: String,
        branch: String,
        cwd: File,
        token: String,
        log: (String, LogLevel) -> Unit
    ) {
        val parsed = parseGitHubOwnerRepo(repoUrl)
        if (parsed == null) {
            log("fatal: remote '${maskTokenInUrl(repoUrl)}' is not a GitHub repository.", LogLevel.ERROR)
            return
        }
        val (owner, repo) = parsed
        val gitDir = File(cwd, ".git")

        val pendingFile = File(gitDir, "pending_push_files")
        val commitMsg = File(gitDir, "last_commit_message").let {
            if (it.exists()) it.readText().trim().ifBlank { "Update via SCX Termux" } else "Update via SCX Termux"
        }

        val relativePaths = if (pendingFile.exists()) {
            pendingFile.readLines().filter { it.isNotBlank() }
        } else {
            collectWorkspaceRelativeFiles(cwd)
        }

        if (relativePaths.isEmpty()) {
            log("Everything up-to-date", LogLevel.SUCCESS)
            return
        }

        try {
            val checkReq = Request.Builder()
                .url("https://api.github.com/repos/$owner/$repo")
                .header("Authorization", "Bearer $token")
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "git/2.46.0 SCX-Termux")
                .build()
            client.newCall(checkReq).execute().use { resp ->
                if (!resp.isSuccessful) {
                    log("fatal: Authentication or repository access failed (HTTP ${resp.code}). Verify token has 'repo' permission.", LogLevel.ERROR)
                    return
                }
            }

            log("Enumerating objects: ${relativePaths.size}, done.", LogLevel.DEFAULT)
            log("Counting objects: 100% (${relativePaths.size}/${relativePaths.size}), done.", LogLevel.DEFAULT)

            // Check if target branch exists (empty repos have no branches until first file PUT omits branch)
            var branchExists = false
            val branchReq = Request.Builder()
                .url("https://api.github.com/repos/$owner/$repo/branches/$branch")
                .header("Authorization", "Bearer $token")
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "git/2.46.0 SCX-Termux")
                .build()
            client.newCall(branchReq).execute().use { r ->
                branchExists = r.isSuccessful
            }

            var pushed = 0
            for (rel in relativePaths.take(30)) {
                val file = File(cwd, rel)
                if (!file.exists() || !file.isFile || file.length() > 1_000_000) continue
                val apiPath = rel.replace("\\", "/").trimStart('/')
                val contentUrl = "https://api.github.com/repos/$owner/$repo/contents/$apiPath"

                var existingSha: String? = null
                if (branchExists) {
                    val getReq = Request.Builder()
                        .url("$contentUrl?ref=$branch")
                        .header("Authorization", "Bearer $token")
                        .header("User-Agent", "git/2.46.0 SCX-Termux")
                        .build()
                    client.newCall(getReq).execute().use { r ->
                        if (r.isSuccessful) {
                            val json = JSONObject(r.body?.string() ?: "{}")
                            existingSha = json.optString("sha", "").ifBlank { null }
                        }
                    }
                }

                val b64 = Base64.encodeToString(file.readBytes(), Base64.NO_WRAP)
                val payload = JSONObject().apply {
                    put("message", commitMsg)
                    put("content", b64)
                    if (branchExists) put("branch", branch)
                    if (existingSha != null) put("sha", existingSha)
                }
                val putReq = Request.Builder()
                    .url(contentUrl)
                    .header("Authorization", "Bearer $token")
                    .header("Accept", "application/vnd.github+json")
                    .header("User-Agent", "git/2.46.0 SCX-Termux")
                    .put(payload.toString().toRequestBody("application/json".toMediaType()))
                    .build()
                client.newCall(putReq).execute().use { r ->
                    if (r.isSuccessful) {
                        pushed++
                        branchExists = true
                    } else {
                        val err = r.body?.string()?.take(120).orEmpty()
                        log("  ! failed $apiPath (HTTP ${r.code}): $err", LogLevel.WARN)
                    }
                }
            }

            pendingFile.delete()
            log("Writing objects: 100% ($pushed/${relativePaths.size}), done.", LogLevel.SUCCESS)
            log("To ${maskTokenInUrl(repoUrl)}", LogLevel.ACCENT)
            log(" * [branch]          $branch -> $branch ($pushed file(s) pushed)", LogLevel.SUCCESS)
        } catch (e: Exception) {
            log("fatal: git push failed: ${e.message}", LogLevel.ERROR)
        }
    }

    private fun collectWorkspaceRelativeFiles(dir: File, prefix: String = ""): List<String> {
        val result = mutableListOf<String>()
        dir.listFiles()?.forEach { f ->
            if (f.name == ".git" || f.name.startsWith(".scx")) return@forEach
            if (f.isDirectory) {
                result.addAll(collectWorkspaceRelativeFiles(f, "$prefix${f.name}/"))
            } else {
                result.add("$prefix${f.name}")
            }
        }
        return result
    }

    private fun readCurrentBranch(gitDir: File): String {
        val f = File(gitDir, "branch")
        return if (f.exists()) f.readText().trim().ifBlank { "main" } else "main"
    }

    private fun shortSha1(input: String): String {
        val digest = MessageDigest.getInstance("SHA-1").digest(input.toByteArray())
        return digest.take(4).joinToString("") { String.format(Locale.US, "%02x", it) }.take(7)
    }

    private fun loadKeyValues(file: File): Map<String, String> {
        if (!file.exists()) return emptyMap()
        return file.readLines().mapNotNull { line ->
            val idx = line.indexOf('=')
            if (idx > 0) line.substring(0, idx).trim() to line.substring(idx + 1).trim() else null
        }.toMap()
    }

    private fun saveKeyValues(file: File, map: Map<String, String>) {
        file.parentFile?.mkdirs()
        file.writeText(map.entries.joinToString("\n") { "${it.key}=${it.value}" })
    }
}
