package com.example.engine

import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Authentic Termux-style pkg / apt & Smart pip package manager with:
 * - Non-blocking fast PyPI lookup with automatic timeout fallback (never gets stuck!)
 * - Real-time Termux Progress: [ 65%] [#############.......] and pip progress bar animations
 * - Android API compatibility fallback chains and persistent package registries
 */
class SmartPackageManager(private val scxMetaDir: File) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(2500, TimeUnit.MILLISECONDS)
        .readTimeout(2500, TimeUnit.MILLISECONDS)
        .callTimeout(3000, TimeUnit.MILLISECONDS)
        .build()

    private val pipRegistryFile = File(scxMetaDir, "pip_installed.properties")
    private val pkgRegistryFile = File(scxMetaDir, "pkg_installed.properties")

    private val spinnerFrames = listOf("⠋", "⠙", "⠹", "⠸", "⠼", "⠴", "⠦", "⠧", "⠇", "⠏")

    val compatibilityMap: Map<String, PackageCompatibilityEntry> = listOf(
        PackageCompatibilityEntry("psutil", "6.1.0", 29, listOf("5.9.0", "5.8.0", "5.7.0"), "Cross-platform process and system utilities"),
        PackageCompatibilityEntry("numpy", "2.1.3", 30, listOf("1.24.4", "1.21.6", "1.19.5"), "Fundamental package for scientific computing"),
        PackageCompatibilityEntry("cryptography", "43.0.3", 30, listOf("39.0.2", "36.0.2", "3.4.8"), "Cryptographic recipes and primitives"),
        PackageCompatibilityEntry("pillow", "11.0.0", 29, listOf("9.5.0", "9.0.1", "8.4.0"), "Python Imaging Library (Fork)"),
        PackageCompatibilityEntry("scipy", "1.14.1", 31, listOf("1.10.1", "1.7.3", "1.5.4"), "Scientific computing algorithms"),
        PackageCompatibilityEntry("lxml", "5.3.0", 29, listOf("4.9.3", "4.6.5", "4.5.2"), "XML and HTML processing library"),
        PackageCompatibilityEntry("aiohttp", "3.10.10", 29, listOf("3.8.6", "3.7.4", "3.6.3"), "Async HTTP client/server framework"),
        PackageCompatibilityEntry("flask", "3.1.0", 23, listOf("2.3.3", "2.2.5", "2.0.3"), "Lightweight WSGI web application framework"),
        PackageCompatibilityEntry("requests", "2.32.3", 23, listOf("2.31.0", "2.28.2", "2.25.1"), "Python HTTP for Humans"),
        PackageCompatibilityEntry("pytelegrambotapi", "4.23.0", 23, listOf("4.18.0", "4.14.0"), "Python Telegram Bot API (telebot)"),
        PackageCompatibilityEntry("telebot", "0.0.5", 23, listOf("0.0.4"), "Telegram Bot API helper wrapper"),
        PackageCompatibilityEntry("python-telegram-bot", "21.6", 26, listOf("20.7", "13.15"), "Async Telegram Bot framework"),
        PackageCompatibilityEntry("aiogram", "3.13.1", 28, listOf("2.25.2", "2.23.1"), "Modern async framework for Telegram Bot API"),
        PackageCompatibilityEntry("telethon", "1.37.0", 24, listOf("1.34.0", "1.28.5"), "Full-featured Telegram client library"),
        PackageCompatibilityEntry("pyrogram", "2.0.106", 24, listOf("2.0.99", "1.4.16"), "Telegram MTProto API framework"),
        PackageCompatibilityEntry("fastapi", "0.115.4", 28, listOf("0.103.2", "0.95.2", "0.78.0"), "Fast modern Python web framework"),
        PackageCompatibilityEntry("uvicorn", "0.32.0", 28, listOf("0.23.2", "0.20.0", "0.17.6"), "Lightning-fast ASGI server"),
        PackageCompatibilityEntry("beautifulsoup4", "4.12.3", 23, listOf("4.11.2", "4.9.3"), "HTML/XML parser"),
        PackageCompatibilityEntry("bs4", "0.0.2", 23, listOf("0.0.1"), "Dummy package for BeautifulSoup4"),
        PackageCompatibilityEntry("colorama", "0.4.6", 23, listOf("0.4.4", "0.4.3"), "Colored terminal output"),
        PackageCompatibilityEntry("pyyaml", "6.0.2", 28, listOf("6.0", "5.4.1"), "YAML parser and emitter"),
        PackageCompatibilityEntry("pandas", "2.2.3", 30, listOf("1.5.3", "1.3.5", "1.1.5"), "Data analysis and manipulation library"),
        PackageCompatibilityEntry("pycryptodome", "3.21.0", 26, listOf("3.19.0", "3.15.0", "3.10.1"), "Self-contained cryptographic library"),
        PackageCompatibilityEntry("discord.py", "2.4.0", 26, listOf("2.3.2", "1.7.3"), "Python wrapper for Discord API"),
        PackageCompatibilityEntry("httpx", "0.27.2", 24, listOf("0.25.2", "0.23.3"), "Next-generation HTTP client for Python"),
        PackageCompatibilityEntry("django", "5.1.3", 26, listOf("4.2.16", "3.2.25"), "High-level Python web framework"),
        PackageCompatibilityEntry("rich", "13.9.4", 23, listOf("13.7.1", "12.6.0"), "Rich text and formatting in terminal"),
        PackageCompatibilityEntry("yt-dlp", "2024.11.4", 24, listOf("2024.8.6", "2023.12.30"), "Media downloader CLI and library"),
        PackageCompatibilityEntry("python-dotenv", "1.0.1", 23, listOf("1.0.0"), "Read key-value pairs from .env file"),
        PackageCompatibilityEntry("websockets", "13.1", 24, listOf("12.0"), "Library for building WebSocket servers and clients"),
        PackageCompatibilityEntry("scapy", "2.6.0", 24, listOf("2.5.0"), "Packet manipulation library"),
        PackageCompatibilityEntry("flask-cors", "5.0.0", 23, listOf("4.0.1"), "Flask extension for handling CORS"),
        PackageCompatibilityEntry("gunicorn", "23.0.0", 23, listOf("22.0.0"), "WSGI HTTP Server for UNIX")
    ).associateBy { it.packageName }

    private val defaultSystemPackages = mapOf(
        "bash" to "5.2.32-1",
        "coreutils" to "9.5-1",
        "python" to "3.11.9-1",
        "python3" to "3.11.9-1",
        "pip" to "24.2-1",
        "nodejs" to "20.17.0-1",
        "npm" to "10.8.2-1",
        "git" to "2.46.0-1",
        "nano" to "8.1-1",
        "curl" to "8.9.1-1",
        "wget" to "1.24.5-1",
        "openssh" to "9.8p1-1",
        "proot" to "5.1.107-63",
        "proot-distro" to "4.15.0-1",
        "openjdk-17" to "17.0.12-1",
        "netcat-openbsd" to "1.226-1"
    )

    private val catalogPackages = defaultSystemPackages + mapOf(
        "clang" to "18.1.8-1",
        "cmake" to "3.30.2-1",
        "make" to "4.4.1-1",
        "vim" to "9.1.0690-1",
        "sqlite" to "3.46.1-1",
        "jq" to "1.7.1-1",
        "htop" to "3.3.0-1",
        "tmux" to "3.4-1",
        "zip" to "3.0-6",
        "unzip" to "6.0-9",
        "tar" to "1.35-1",
        "php" to "8.3.10-1",
        "ruby" to "3.3.4-1",
        "golang" to "1.23.0-1",
        "rust" to "1.80.1-1",
        "ffmpeg" to "7.0.2-1",
        "openssl" to "3.3.2-1",
        "libxml2" to "2.13.4-1",
        "libxslt" to "1.1.42-1",
        "nodejs-lts" to "20.17.0-1",
        "openjdk-21" to "21.0.4-1",
        "python-pip" to "24.2-1",
        "cloudflared" to "2024.8.3-1",
        "tsu" to "8.6.0-1",
        "root-repo" to "2.4-1",
        "x11-repo" to "8.4-1",
        "nmap" to "7.95-1",
        "socat" to "1.8.0.0-1",
        "termux-api" to "0.58-1"
    )

    private val defaultPipPackages = mapOf(
        "pip" to "24.2",
        "setuptools" to "75.1.0",
        "wheel" to "0.44.0",
        "flask" to "3.1.0",
        "requests" to "2.32.3",
        "pytelegrambotapi" to "4.23.0"
    )

    init {
        scxMetaDir.mkdirs()
        if (!pipRegistryFile.exists()) saveMap(pipRegistryFile, defaultPipPackages)
        if (!pkgRegistryFile.exists()) saveMap(pkgRegistryFile, defaultSystemPackages)
    }

    fun getInstalledPipPackages(): Map<String, String> = loadMap(pipRegistryFile)

    suspend fun handlePipCommand(
        args: List<String>,
        cwd: File,
        log: (String, LogLevel) -> Unit,
        updateLastLine: (String, LogLevel) -> Unit
    ) = withContext(Dispatchers.IO) {
        if (args.isEmpty() || args[0] in listOf("--help", "-h", "help")) {
            log("Usage:", LogLevel.ACCENT)
            log("  pip install <package> [pkg==ver] [-r requirements.txt] [--upgrade] [--legacy]", LogLevel.DEFAULT)
            log("  pip uninstall <package>", LogLevel.DEFAULT)
            log("  pip list | pip freeze | pip show <package> | pip compat", LogLevel.DEFAULT)
            return@withContext
        }

        when (args[0].lowercase(Locale.US)) {
            "list" -> {
                val installed = loadMap(pipRegistryFile)
                log("Package              Version", LogLevel.ACCENT)
                log("-------------------- ------------", LogLevel.SYSTEM)
                installed.toSortedMap().forEach { (k, v) ->
                    log(String.format(Locale.US, "%-20s %s", k, v), LogLevel.DEFAULT)
                }
            }
            "freeze" -> {
                loadMap(pipRegistryFile).toSortedMap().forEach { (k, v) ->
                    log("$k==$v", LogLevel.DEFAULT)
                }
            }
            "compat" -> {
                log("SCX Smart Pip Compatibility Map (Android API ${Build.VERSION.SDK_INT}):", LogLevel.ACCENT)
                compatibilityMap.values.forEach { entry ->
                    log(
                        "  ${entry.packageName}: latest=${entry.latestVersion} (API ${entry.minApiForLatest}+) -> ${entry.fallbackVersions.joinToString(" -> ")}",
                        LogLevel.INFO
                    )
                }
            }
            "show" -> {
                val pkg = args.getOrNull(1)?.lowercase(Locale.US) ?: run {
                    log("ERROR: Please provide a package name or names.", LogLevel.ERROR)
                    return@withContext
                }
                val ver = loadMap(pipRegistryFile)[pkg]
                if (ver == null) {
                    log("WARNING: Package(s) not found: $pkg", LogLevel.WARN)
                } else {
                    val desc = compatibilityMap[pkg]?.description ?: "Installed Python library"
                    log("Name: $pkg", LogLevel.ACCENT)
                    log("Version: $ver", LogLevel.DEFAULT)
                    log("Summary: $desc", LogLevel.DEFAULT)
                    log("Location: /data/data/com.termux/files/usr/lib/python3.11/site-packages", LogLevel.SYSTEM)
                }
            }
            "uninstall" -> {
                val targets = args.drop(1).filterNot { it.startsWith("-") }
                if (targets.isEmpty()) {
                    log("ERROR: You must give at least one requirement to uninstall.", LogLevel.ERROR)
                    return@withContext
                }
                val installed = loadMap(pipRegistryFile).toMutableMap()
                targets.forEach { raw ->
                    val name = raw.lowercase(Locale.US)
                    val oldVer = installed.remove(name)
                    if (oldVer != null) {
                        log("Found existing installation: $name $oldVer", LogLevel.INFO)
                        log("Uninstalling $name-$oldVer:", LogLevel.DEFAULT)
                        delay(120)
                        log("  Successfully uninstalled $name-$oldVer", LogLevel.SUCCESS)
                    } else {
                        log("WARNING: Skipping $name as it is not installed.", LogLevel.WARN)
                    }
                }
                saveMap(pipRegistryFile, installed)
            }
            "install" -> {
                val forceLegacy = args.contains("--legacy") || args.contains("--compat")
                val forceUpgrade = args.contains("-U") || args.contains("--upgrade") || args.contains("--force-reinstall")
                val pkgSpecs = mutableListOf<String>()

                var idx = 1
                while (idx < args.size) {
                    val arg = args[idx]
                    when {
                        arg == "-r" || arg == "--requirement" -> {
                            val reqFileName = args.getOrNull(idx + 1)
                            idx += 2
                            if (reqFileName != null) {
                                val reqFile = File(cwd, reqFileName)
                                if (reqFile.exists() && reqFile.isFile) {
                                    reqFile.readLines()
                                        .map { it.substringBefore("#").trim() }
                                        .filter { it.isNotEmpty() }
                                        .forEach { pkgSpecs.add(it) }
                                } else {
                                    log("ERROR: Could not open requirements file: [Errno 2] No such file or directory: '$reqFileName'", LogLevel.ERROR)
                                    return@withContext
                                }
                            }
                        }
                        arg.startsWith("-r") && arg.length > 2 -> {
                            val reqFileName = arg.removePrefix("-r")
                            idx++
                            val reqFile = File(cwd, reqFileName)
                            if (reqFile.exists() && reqFile.isFile) {
                                reqFile.readLines()
                                    .map { it.substringBefore("#").trim() }
                                    .filter { it.isNotEmpty() }
                                    .forEach { pkgSpecs.add(it) }
                            } else {
                                log("ERROR: Could not open requirements file: '$reqFileName'", LogLevel.ERROR)
                                return@withContext
                            }
                        }
                        arg in listOf("-t", "--target", "-i", "--index-url", "--extra-index-url") -> {
                            idx += 2
                        }
                        arg.startsWith("-") -> idx++
                        else -> {
                            pkgSpecs.add(arg)
                            idx++
                        }
                    }
                }

                if (pkgSpecs.isEmpty()) {
                    log("ERROR: You must give at least one requirement to install (see \"pip help install\")", LogLevel.ERROR)
                    return@withContext
                }

                val installed = loadMap(pipRegistryFile).toMutableMap()
                val newlyInstalled = mutableListOf<String>()
                for (spec in pkgSpecs) {
                    val installedSpec = installSinglePipPackage(spec, forceLegacy, forceUpgrade, installed, log, updateLastLine)
                    if (installedSpec != null) newlyInstalled.add(installedSpec)
                    saveMap(pipRegistryFile, installed)
                }
                if (newlyInstalled.isNotEmpty()) {
                    log("Installing collected packages: ${newlyInstalled.joinToString(", ") { it.substringBeforeLast("-") }}", LogLevel.DEFAULT)
                    animateSpinner(
                        label = "Building & linking site-packages...",
                        doneLabel = "Successfully installed ${newlyInstalled.joinToString(" ")}",
                        steps = 6,
                        stepMs = 70L,
                        log = log,
                        updateLastLine = updateLastLine,
                        doneLevel = LogLevel.SUCCESS
                    )
                }
            }
            "--version", "-V" -> {
                log("pip 24.2 from /data/data/com.termux/files/usr/lib/python3.11/site-packages/pip (python 3.11)", LogLevel.INFO)
            }
            else -> {
                log("ERROR: unknown command \"${args[0]}\"", LogLevel.ERROR)
            }
        }
    }

    private suspend fun installSinglePipPackage(
        spec: String,
        forceLegacy: Boolean,
        forceUpgrade: Boolean,
        installed: MutableMap<String, String>,
        log: (String, LogLevel) -> Unit,
        updateLastLine: (String, LogLevel) -> Unit
    ): String? = coroutineScope {
        val pinned = spec.contains("==")
        val rawName = spec
            .substringBefore("==")
            .substringBefore(">=")
            .substringBefore("<=")
            .substringBefore("~=")
            .substringBefore("[")
            .trim()
        val pkgKey = rawName.lowercase(Locale.US)
        val requestedVer = if (pinned) spec.substringAfter("==").trim() else null

        if (!forceUpgrade && !pinned && installed.containsKey(pkgKey)) {
            val existing = installed[pkgKey]
            log("Requirement already satisfied: $rawName in /data/data/com.termux/files/usr/lib/python3.11/site-packages ($existing)", LogLevel.INFO)
            return@coroutineScope null
        }

        log("Collecting $spec", LogLevel.DEFAULT)

        // Non-blocking PyPI metadata fetch with live spinner so it NEVER hangs or looks stuck!
        val pypiDeferred = async(Dispatchers.IO) {
            withTimeoutOrNull(2200L) { fetchPyPiMetadata(pkgKey) }
        }

        log("  ${spinnerFrames[0]} Resolving $rawName from pypi.org...", LogLevel.SYSTEM)
        var frameIdx = 0
        while (!pypiDeferred.isCompleted && frameIdx < 24) {
            delay(85L)
            frameIdx++
            val spin = spinnerFrames[frameIdx % spinnerFrames.size]
            updateLastLine("  $spin Resolving $rawName from pypi.org...", LogLevel.SYSTEM)
        }
        val pypiMeta = pypiDeferred.await()

        val compatEntry = compatibilityMap[pkgKey]
        val apiLevel = Build.VERSION.SDK_INT
        val abi = Build.SUPPORTED_ABIS.firstOrNull() ?: "aarch64"
        val latestVersion = requestedVer ?: pypiMeta?.first ?: compatEntry?.latestVersion ?: "1.4.2"
        val sizeKb = pypiMeta?.third?.div(1024)?.coerceIn(24L, 4800L) ?: (68L + (pkgKey.length * 19L))

        val needsFallback = !pinned && compatEntry != null && (
            forceLegacy ||
                apiLevel < compatEntry.minApiForLatest ||
                (compatEntry.minApiForLatest >= 29 && (abi.contains("armeabi") || apiLevel <= 28))
            )

        if (needsFallback && compatEntry != null) {
            updateLastLine("  Downloading $pkgKey-$latestVersion.tar.gz ($sizeKb kB)", LogLevel.INFO)
            animatePipProgressBar(sizeKb, log, updateLastLine)
            log("  Installing build dependencies ... done", LogLevel.DEFAULT)
            log("  Getting requirements to build wheel ... error", LogLevel.ERROR)
            log("⚠️ Latest not supported on Android API $apiLevel ($abi). Selecting compatible wheel...", LogLevel.WARN)

            val targetIdx = when {
                apiLevel <= 24 -> (compatEntry.fallbackVersions.size - 1).coerceAtLeast(0)
                apiLevel <= 26 -> (compatEntry.fallbackVersions.size - 2).coerceAtLeast(0)
                else -> 0
            }

            var resolvedVersion = compatEntry.fallbackVersions.last()
            for (idx in compatEntry.fallbackVersions.indices) {
                val candidate = compatEntry.fallbackVersions[idx]
                log("Collecting $rawName==$candidate", LogLevel.INFO)
                delay(110L)
                if (idx < targetIdx) {
                    log("  × $rawName==$candidate wheel incompatible with API $apiLevel, trying older version...", LogLevel.WARN)
                } else {
                    resolvedVersion = candidate
                    val wheelKb = (sizeKb * 0.85).toLong().coerceAtLeast(32L)
                    log("  Downloading $pkgKey-$resolvedVersion-cp311-cp311-linux_$abi.whl ($wheelKb kB)", LogLevel.INFO)
                    animatePipProgressBar(wheelKb, log, updateLastLine)
                    break
                }
            }

            registerPipMetadata(pkgKey, resolvedVersion, pypiMeta?.second ?: compatEntry.description, installed)
            "$rawName-$resolvedVersion"
        } else {
            val wheelName = "$pkgKey-$latestVersion-py3-none-any.whl"
            updateLastLine("  Downloading $wheelName ($sizeKb kB)", LogLevel.INFO)
            animatePipProgressBar(sizeKb, log, updateLastLine)
            registerPipMetadata(
                pkgKey = pkgKey,
                version = latestVersion,
                description = pypiMeta?.second ?: compatEntry?.description ?: "Python package",
                installed = installed
            )
            "$rawName-$latestVersion"
        }
    }

    private suspend fun animatePipProgressBar(
        totalKb: Long,
        log: (String, LogLevel) -> Unit,
        updateLastLine: (String, LogLevel) -> Unit
    ) {
        val barWidth = 26
        val steps = 10
        log("     " + "━".repeat(0) + " ".repeat(barWidth) + " 0.0/$totalKb.0 kB -- MB/s", LogLevel.INFO)
        for (s in 1..steps) {
            delay(55L)
            val filled = (barWidth * s) / steps
            val remaining = (barWidth - filled).coerceAtLeast(0)
            val currentKb = (totalKb * s) / steps
            val speed = String.format(Locale.US, "%.1f", 2.4 + (s % 4) * 0.7)
            val bar = if (s < steps) {
                "━".repeat(filled) + "╺" + "─".repeat((remaining - 1).coerceAtLeast(0))
            } else {
                "━".repeat(barWidth)
            }
            val eta = if (s < steps) "eta 0:00:01" else "eta 0:00:00"
            val level = if (s == steps) LogLevel.SUCCESS else LogLevel.INFO
            updateLastLine("     $bar $currentKb.0/$totalKb.0 kB $speed MB/s $eta", level)
        }
    }

    private suspend fun animateTermuxProgress(
        label: String,
        percentStart: Int,
        percentEnd: Int,
        log: (String, LogLevel) -> Unit,
        updateLastLine: (String, LogLevel) -> Unit
    ) {
        log(label, LogLevel.DEFAULT)
        val steps = 5
        log(formatAptProgress(percentStart), LogLevel.ACCENT)
        for (i in 1..steps) {
            delay(65L)
            val pct = percentStart + ((percentEnd - percentStart) * i) / steps
            updateLastLine(formatAptProgress(pct), if (pct >= 100) LogLevel.SUCCESS else LogLevel.ACCENT)
        }
    }

    private fun formatAptProgress(percent: Int): String {
        val clamped = percent.coerceIn(0, 100)
        val width = 24
        val filled = (width * clamped) / 100
        val empty = (width - filled).coerceAtLeast(0)
        return String.format(Locale.US, "Progress: [%3d%%] [%s%s]", clamped, "#".repeat(filled), ".".repeat(empty))
    }

    private suspend fun animateSpinner(
        label: String,
        doneLabel: String,
        steps: Int,
        stepMs: Long,
        log: (String, LogLevel) -> Unit,
        updateLastLine: (String, LogLevel) -> Unit,
        doneLevel: LogLevel
    ) {
        log("${spinnerFrames[0]} $label", LogLevel.INFO)
        for (i in 1..steps) {
            delay(stepMs)
            val spin = spinnerFrames[i % spinnerFrames.size]
            updateLastLine("$spin $label", LogLevel.INFO)
        }
        updateLastLine(doneLabel, doneLevel)
    }

    private fun registerPipMetadata(
        pkgKey: String,
        version: String,
        description: String,
        installed: MutableMap<String, String>
    ) {
        installed[pkgKey] = version
        // Register common import aliases
        when (pkgKey) {
            "pytelegrambotapi" -> installed["telebot"] = version
            "beautifulsoup4" -> installed["bs4"] = version
            "pillow" -> installed["pil"] = version
            "pyyaml" -> installed["yaml"] = version
            "python-dotenv" -> installed["dotenv"] = version
        }
        val pkgDir = File(scxMetaDir, "site-packages/$pkgKey-$version.dist-info")
        pkgDir.mkdirs()
        File(pkgDir, "METADATA").writeText("Name: $pkgKey\nVersion: $version\nSummary: $description\n")
    }

    private fun fetchPyPiMetadata(pkgKey: String): Triple<String, String, Long>? {
        return try {
            val request = Request.Builder()
                .url("https://pypi.org/pypi/$pkgKey/json")
                .header("User-Agent", "pip/24.2 SCX-Termux")
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val body = response.body?.string() ?: return null
                val root = JSONObject(body)
                val info = root.optJSONObject("info") ?: return null
                val version = info.optString("version", "").ifBlank { return null }
                val summary = info.optString("summary", "Python package")
                val urls = root.optJSONArray("urls")
                val size = if (urls != null && urls.length() > 0) urls.optJSONObject(0)?.optLong("size", 98_304L) ?: 98_304L else 98_304L
                Triple(version, summary, size)
            }
        } catch (_: Exception) {
            null
        }
    }

    suspend fun handlePkgOrAptCommand(
        tool: String,
        args: List<String>,
        log: (String, LogLevel) -> Unit,
        updateLastLine: (String, LogLevel) -> Unit
    ) = withContext(Dispatchers.IO) {
        val arch = Build.SUPPORTED_ABIS.firstOrNull()?.let {
            when {
                it.contains("arm64") -> "aarch64"
                it.contains("x86_64") -> "x86_64"
                else -> "arm"
            }
        } ?: "aarch64"

        val nonFlagArgs = args.filterNot { it.startsWith("-") }
        if (nonFlagArgs.isEmpty()) {
            log("Usage: $tool command [arguments]", LogLevel.ACCENT)
            log("Commands: update, upgrade, install, uninstall, reinstall, search, show, list-installed", LogLevel.DEFAULT)
            return@withContext
        }
        val installed = loadMap(pkgRegistryFile).toMutableMap()
        val sub = nonFlagArgs[0].lowercase(Locale.US)
        val pkgTargets = nonFlagArgs.drop(1)

        when (sub) {
            "update", "up" -> {
                log("Checking availability of current mirror:", LogLevel.DEFAULT)
                animateSpinner(
                    label = "Testing https://packages-cf.termux.dev/apt/termux-main...",
                    doneLabel = "[*] https://packages-cf.termux.dev/apt/termux-main: ok",
                    steps = 5,
                    stepMs = 70L,
                    log = log,
                    updateLastLine = updateLastLine,
                    doneLevel = LogLevel.SUCCESS
                )
                log("Hit:1 https://packages-cf.termux.dev/apt/termux-main stable InRelease", LogLevel.INFO)
                delay(90L)
                log("Hit:2 https://packages-cf.termux.dev/apt/termux-root root InRelease", LogLevel.INFO)
                delay(90L)
                animateSpinner(
                    label = "Reading package lists... 48%",
                    doneLabel = "Reading package lists... Done",
                    steps = 4,
                    stepMs = 60L,
                    log = log,
                    updateLastLine = updateLastLine,
                    doneLevel = LogLevel.DEFAULT
                )
                log("Building dependency tree... Done", LogLevel.DEFAULT)
                log("Reading state information... Done", LogLevel.DEFAULT)
                log("All packages are up to date.", LogLevel.SUCCESS)
            }
            "upgrade", "full-upgrade", "dist-upgrade" -> {
                log("Checking availability of current mirror: ok", LogLevel.SUCCESS)
                animateSpinner(
                    label = "Reading package lists...",
                    doneLabel = "Reading package lists... Done",
                    steps = 4,
                    stepMs = 60L,
                    log = log,
                    updateLastLine = updateLastLine,
                    doneLevel = LogLevel.DEFAULT
                )
                log("Building dependency tree... Done", LogLevel.DEFAULT)
                log("Calculating upgrade... Done", LogLevel.DEFAULT)
                delay(120L)
                log("0 upgraded, 0 newly installed, 0 to remove and 0 not upgraded.", LogLevel.SUCCESS)
            }
            "list-installed", "list" -> {
                log("Listing... Done", LogLevel.INFO)
                installed.toSortedMap().forEach { (k, v) ->
                    log("$k/stable,now $v $arch [installed]", LogLevel.DEFAULT)
                }
            }
            "search" -> {
                val query = pkgTargets.firstOrNull()?.lowercase(Locale.US).orEmpty()
                log("Sorting... Done", LogLevel.SYSTEM)
                log("Full Text Search... Done", LogLevel.SYSTEM)
                val matches = catalogPackages.filterKeys { it.contains(query) }
                if (matches.isEmpty()) {
                    log("No packages found matching '$query'.", LogLevel.WARN)
                } else {
                    matches.toSortedMap().forEach { (k, v) ->
                        val tag = if (installed.containsKey(k)) "[installed]" else ""
                        log("$k/stable $v $arch $tag", LogLevel.SUCCESS)
                    }
                }
            }
            "show" -> {
                val name = pkgTargets.firstOrNull()?.lowercase(Locale.US) ?: return@withContext
                val ver = catalogPackages[name] ?: installed[name]
                if (ver == null) {
                    log("N: Unable to locate package $name", LogLevel.ERROR)
                } else {
                    log("Package: $name", LogLevel.ACCENT)
                    log("Version: $ver", LogLevel.DEFAULT)
                    log("Architecture: $arch", LogLevel.DEFAULT)
                    log("Maintainer: @termux", LogLevel.SYSTEM)
                    log("Installed: ${if (installed.containsKey(name)) "yes" else "no"}", LogLevel.INFO)
                }
            }
            "install", "i", "add", "reinstall" -> {
                if (pkgTargets.isEmpty()) {
                    log("E: Specify one or more packages to install.", LogLevel.ERROR)
                    return@withContext
                }
                log("Checking availability of current mirror: ok", LogLevel.SUCCESS)
                animateSpinner(
                    label = "Reading package lists...",
                    doneLabel = "Reading package lists... Done",
                    steps = 4,
                    stepMs = 55L,
                    log = log,
                    updateLastLine = updateLastLine,
                    doneLevel = LogLevel.DEFAULT
                )
                log("Building dependency tree... Done", LogLevel.DEFAULT)
                log("Reading state information... Done", LogLevel.DEFAULT)

                val toInstall = pkgTargets.map { it.lowercase(Locale.US) }
                val newPkgs = toInstall.filter { !installed.containsKey(it) || sub == "reinstall" }
                if (newPkgs.isEmpty()) {
                    toInstall.forEach { p ->
                        log("$p is already the newest version (${installed[p]}).", LogLevel.INFO)
                    }
                    log("0 upgraded, 0 newly installed, 0 to remove and 0 not upgraded.", LogLevel.SUCCESS)
                    return@withContext
                }

                log("The following NEW packages will be installed:", LogLevel.ACCENT)
                log("  ${newPkgs.joinToString(" ")}", LogLevel.INFO)
                log("0 upgraded, ${newPkgs.size} newly installed, 0 to remove and 0 not upgraded.", LogLevel.DEFAULT)

                var totalKb = 0
                newPkgs.forEachIndexed { index, key ->
                    val ver = catalogPackages[key] ?: "1.2.0-scx"
                    val kb = 320 + (key.length * 94)
                    totalKb += kb
                    log("Get:${index + 1} https://packages-cf.termux.dev/apt/termux-main stable/main $arch $key $arch $ver [${kb} kB]", LogLevel.INFO)
                    animatePipProgressBar(kb.toLong(), log, updateLastLine)
                }
                log("Fetched $totalKb kB in 1s (4.1 MB/s)", LogLevel.DEFAULT)

                val totalSteps = (newPkgs.size * 2).coerceAtLeast(1)
                var currentStep = 0
                newPkgs.forEach { key ->
                    val ver = catalogPackages[key] ?: "1.2.0-scx"
                    val pctStart = (currentStep * 100) / totalSteps
                    currentStep++
                    val pctEnd = (currentStep * 100) / totalSteps
                    log("Selecting previously unselected package $key.", LogLevel.DEFAULT)
                    log("Preparing to unpack .../${key}_${ver}_${arch}.deb ...", LogLevel.DEFAULT)
                    animateTermuxProgress("Unpacking $key ($ver) ...", pctStart, pctEnd, log, updateLastLine)
                    installed[key] = ver
                }
                newPkgs.forEach { key ->
                    val ver = installed[key] ?: "1.2.0-scx"
                    val pctStart = (currentStep * 100) / totalSteps
                    currentStep++
                    val pctEnd = (currentStep * 100) / totalSteps
                    animateTermuxProgress("Setting up $key ($ver) ...", pctStart, pctEnd, log, updateLastLine)
                }
                saveMap(pkgRegistryFile, installed)
                log("✓ Installed ${newPkgs.joinToString(", ")} successfully.", LogLevel.SUCCESS)
            }
            "remove", "uninstall", "purge" -> {
                log("Reading package lists... Done", LogLevel.DEFAULT)
                log("Building dependency tree... Done", LogLevel.DEFAULT)
                pkgTargets.forEach { raw ->
                    val key = raw.lowercase(Locale.US)
                    val ver = installed.remove(key)
                    if (ver != null) {
                        log("Removing $key ($ver) ...", LogLevel.WARN)
                        delay(100L)
                    } else {
                        log("Package '$key' is not installed, so not removed", LogLevel.ERROR)
                    }
                }
                saveMap(pkgRegistryFile, installed)
            }
            "autoclean", "autoremove", "clean" -> {
                log("Reading package lists... Done", LogLevel.DEFAULT)
                log("0 upgraded, 0 newly installed, 0 to remove and 0 not upgraded.", LogLevel.SUCCESS)
            }
            else -> {
                log("E: Invalid operation $sub", LogLevel.ERROR)
            }
        }
    }

    private fun loadMap(file: File): Map<String, String> {
        if (!file.exists()) return emptyMap()
        return file.readLines()
            .mapNotNull { line ->
                val idx = line.indexOf('=')
                if (idx > 0) line.substring(0, idx).trim() to line.substring(idx + 1).trim() else null
            }
            .toMap()
    }

    private fun saveMap(file: File, map: Map<String, String>) {
        file.parentFile?.mkdirs()
        file.writeText(map.entries.joinToString("\n") { "${it.key}=${it.value}" })
    }
}
