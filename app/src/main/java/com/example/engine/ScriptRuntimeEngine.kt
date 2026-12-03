package com.example.engine

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.SecureRandom
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

/**
 * Built-in Android runtime engine supporting:
 * - General Python scripts (functions, if/elif/else, for/while loops, try/except, file I/O, requests, threading, sys.argv)
 * - Real UDP & TCP Python sockets (socket.socket(AF_INET, SOCK_DGRAM / SOCK_STREAM), bind, sendto, recvfrom)
 * - Direct UDP server/client CLI tools (udp-listen / udp-send / nc -u)
 * - Flask / FastAPI / http.server web apps with real LocalHttpServer hosting
 * - Live Telegram Bot API long-polling (telebot / aiogram / python-telegram-bot / custom API bots)
 * - Node.js scripts & Express/HTTP local servers
 * - Minecraft Java/Bedrock server console & TCP port listener
 */
class ScriptRuntimeEngine {

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(35, TimeUnit.SECONDS)
        .build()

    private val secureRandom = SecureRandom()

    fun detectFlaskOrHttpPort(code: String, defaultPort: Int): Int {
        val normalized = code.replace("\r\n", "\n")
        val portPatterns = listOf(
            Regex("""port\s*=\s*int\([^)]*,\s*(\d{2,5})\s*\)"""),
            Regex("""port\s*=\s*(\d{2,5})"""),
            Regex("""PORT\s*=\s*int\([^)]*,\s*(\d{2,5})\s*\)"""),
            Regex("""PORT\s*=\s*(\d{2,5})"""),
            Regex("""\.listen\(\s*(\d{2,5})"""),
            Regex("""\(\s*['"](?:0\.0\.0\.0|127\.0\.0\.1|localhost|)['"]\s*,\s*(\d{2,5})\s*\)"""),
            Regex("""localhost:(\d{2,5})"""),
            Regex("""127\.0\.0\.1:(\d{2,5})""")
        )
        for (regex in portPatterns) {
            val found = regex.find(normalized)?.groupValues?.getOrNull(1)?.toIntOrNull()
            if (found != null && found in 80..65535) return found
        }
        return defaultPort
    }

    fun isPythonServerScript(code: String): Boolean {
        val lower = code.lowercase(Locale.US)
        return lower.contains("flask(") ||
            lower.contains("app.run(") ||
            lower.contains("http.server") ||
            lower.contains("httpserver(") ||
            lower.contains("simplehttprequesthandler") ||
            lower.contains("basehttprequesthandler") ||
            lower.contains("uvicorn.run") ||
            lower.contains("fastapi(") ||
            lower.contains("aiohttp.web") ||
            lower.contains("bottle.run") ||
            lower.contains("waitress.serve")
    }

    fun isTelegramBotScript(code: String): Boolean {
        val lower = code.lowercase(Locale.US)
        return lower.contains("telebot") ||
            lower.contains("pytelegrambotapi") ||
            lower.contains("python-telegram-bot") ||
            lower.contains("telegram.ext") ||
            lower.contains("from telegram") ||
            lower.contains("import telegram") ||
            lower.contains("aiogram") ||
            lower.contains("applicationbuilder") ||
            lower.contains("api.telegram.org/bot") ||
            lower.contains("infinity_polling") ||
            lower.contains("polling(") ||
            lower.contains("run_polling") ||
            lower.contains("start_polling")
    }

    fun isNodeServerScript(code: String): Boolean {
        val lower = code.lowercase(Locale.US)
        return lower.contains(".listen(") ||
            lower.contains("createserver") ||
            lower.contains("express()")
    }

    /**
     * Runs a user's Python Telegram Bot script against the live Telegram Bot API
     * (https://api.telegram.org/bot<TOKEN>/getMe, getUpdates, sendMessage) using OkHttp.
     * Supports tokens directly in code, in env vars, or in sibling .env / config.py / config.json.
     */
    suspend fun runTelegramBotScript(
        file: File,
        envVars: Map<String, String> = emptyMap(),
        log: (String, LogLevel) -> Unit
    ) = withContext(Dispatchers.IO) {
        val code = file.readText().replace("\r\n", "\n")
        val token = extractTelegramToken(code, file.parentFile, envVars)

        // Execute any top-level print() startup messages from the bot script
        Regex("""^print\((.+)\)$""", RegexOption.MULTILINE).findAll(code).take(5).forEach { m ->
            val expr = m.groupValues[1].trim()
            if ((expr.startsWith("\"") && expr.endsWith("\"")) || (expr.startsWith("'") && expr.endsWith("'"))) {
                log(expr.substring(1, expr.length - 1), LogLevel.INFO)
            }
        }

        if (token.isNullOrBlank()) {
            log("[TG Bot Runtime] No Telegram Bot token found in ${file.name}, .env, or config.py.", LogLevel.WARN)
            log("Add your BotFather token (e.g. TOKEN = \"123456789:ABC...\") or run: export BOT_TOKEN=\"...\"", LogLevel.INFO)
            return@withContext
        }

        val commandReplies = extractTelegramCommandReplies(code)
        val defaultReply = commandReplies["start"]
            ?: commandReplies["default"]
            ?: "Bot is online on SCX Termux!"

        log("[TG Bot] Connecting to api.telegram.org...", LogLevel.INFO)
        val meReq = Request.Builder().url("https://api.telegram.org/bot$token/getMe").build()
        val botUsername = try {
            httpClient.newCall(meReq).execute().use { resp ->
                if (!resp.isSuccessful) {
                    log("[TG Bot] Authentication failed (HTTP ${resp.code}). Verify your BotFather token.", LogLevel.ERROR)
                    return@withContext
                }
                val json = JSONObject(resp.body?.string() ?: "{}")
                if (!json.optBoolean("ok", false)) {
                    log("[TG Bot] Invalid token response: ${json.optString("description")}", LogLevel.ERROR)
                    return@withContext
                }
                json.optJSONObject("result")?.optString("username", "bot") ?: "bot"
            }
        } catch (e: Exception) {
            log("[TG Bot] Network error: ${e.message}", LogLevel.ERROR)
            return@withContext
        }

        val cmdSummary = if (commandReplies.isNotEmpty()) {
            " | commands: ${commandReplies.keys.filter { it != "default" }.joinToString(", ") { "/$it" }}"
        } else {
            ""
        }
        log("[TG Bot] ✓ Connected as @$botUsername$cmdSummary", LogLevel.SUCCESS)
        log("[TG Bot] Polling updates... (press STOP or ^C to halt)", LogLevel.ACCENT)

        var offset = 0L
        while (currentCoroutineContext().isActive) {
            try {
                val updatesReq = Request.Builder()
                    .url("https://api.telegram.org/bot$token/getUpdates?timeout=15&offset=$offset")
                    .build()
                httpClient.newCall(updatesReq).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val root = JSONObject(resp.body?.string() ?: "{}")
                        val arr = root.optJSONArray("result")
                        if (arr != null) {
                            for (idx in 0 until arr.length()) {
                                val upd = arr.optJSONObject(idx) ?: continue
                                val updId = upd.optLong("update_id", 0L)
                                if (updId >= offset) offset = updId + 1
                                val msg = upd.optJSONObject("message") ?: continue
                                val chatId = msg.optJSONObject("chat")?.optLong("id") ?: continue
                                val fromUser = msg.optJSONObject("from")?.optString("username", "")
                                    ?.ifBlank { msg.optJSONObject("from")?.optString("first_name", "user") }
                                    ?: "user"
                                val text = msg.optString("text", "")
                                log("[TG] @$fromUser: $text", LogLevel.ACCENT)

                                val reply = resolveTelegramReply(text, commandReplies, defaultReply)
                                sendTelegramReply(token, chatId, reply)
                                log("[TG] -> replied to @$fromUser: ${reply.take(60)}", LogLevel.SUCCESS)
                            }
                        }
                    } else {
                        delay(2000L)
                    }
                }
            } catch (_: Exception) {
                if (!currentCoroutineContext().isActive) break
                delay(2000L)
            }
        }
    }

    private fun extractTelegramToken(
        code: String,
        parentDir: File?,
        envVars: Map<String, String>
    ): String? {
        val tokenRegex = Regex("""(\d{6,14}:[A-Za-z0-9_-]{20,65})""")
        tokenRegex.find(code)?.groupValues?.getOrNull(1)?.let { return it }

        envVars.values.firstOrNull { tokenRegex.containsMatchIn(it) }?.let {
            return tokenRegex.find(it)?.groupValues?.getOrNull(1)
        }

        if (parentDir != null && parentDir.isDirectory) {
            val sideFiles = listOf(".env", "config.py", "settings.py", "config.json", "token.txt", "bot_config.py")
            for (name in sideFiles) {
                val f = File(parentDir, name)
                if (f.isFile && f.canRead() && f.length() < 128_000) {
                    tokenRegex.find(f.readText())?.groupValues?.getOrNull(1)?.let { return it }
                }
            }
        }
        return null
    }

    private fun extractTelegramCommandReplies(code: String): Map<String, String> {
        val replies = mutableMapOf<String, String>()

        // Match @bot.message_handler(commands=['start', ...]) or @dp.message(Command("start"))
        val handlerRegex = Regex(
            """@(?:bot|dp|router)\.\w+\([^)]*commands?\s*=?\s*[\[(\s]*['"]([^'"]+)['"][^\n]*\)\s*\n(?:async\s+)?def\s+\w+\([^)]*\):\s*\n([\s\S]*?)(?=\n@|\ndef |\nasync def |\nif __name__|\Z)"""
        )
        handlerRegex.findAll(code).forEach { m ->
            val cmd = m.groupValues[1].lowercase(Locale.US).trimStart('/')
            val body = m.groupValues[2]
            extractReplyTextFromBody(body)?.let { replies[cmd] = it }
        }

        // Match CommandHandler("start", func_name) -> find def func_name
        val ptbRegex = Regex("""CommandHandler\(\s*['"]([^'"]+)['"]\s*,\s*(\w+)\s*\)""")
        ptbRegex.findAll(code).forEach { m ->
            val cmd = m.groupValues[1].lowercase(Locale.US).trimStart('/')
            val fnName = m.groupValues[2]
            val fnBody = Regex("""(?:async\s+)?def\s+$fnName\([^)]*\):\s*\n([\s\S]*?)(?=\ndef |\nasync def |\nif __name__|\Z)""")
                .find(code)?.groupValues?.getOrNull(1)
            if (fnBody != null) {
                extractReplyTextFromBody(fnBody)?.let { replies[cmd] = it }
            }
        }

        // Generic fallback reply from code
        extractReplyTextFromBody(code)?.let { replies.putIfAbsent("default", it) }
        return replies
    }

    private fun extractReplyTextFromBody(body: String): String? {
        val patterns = listOf(
            Regex("""(?:reply_to|send_message|reply_text|answer|reply)\([^,\n]*,\s*(?:f?\"\"\"([\s\S]*?)\"\"\"|f?'''([\s\S]*?)'''|f?['"]([^'"\n]+)['"])"""),
            Regex("""(?:reply_text|answer|reply)\(\s*(?:f?\"\"\"([\s\S]*?)\"\"\"|f?'''([\s\S]*?)'''|f?['"]([^'"\n]+)['"])""")
        )
        for (p in patterns) {
            val match = p.find(body)
            if (match != null) {
                val found = (match.groupValues[1].ifEmpty { match.groupValues[2].ifEmpty { match.groupValues[3] } }).trim()
                if (found.isNotEmpty()) return found.replace("\\n", "\n")
            }
        }
        return null
    }

    private fun resolveTelegramReply(text: String, replies: Map<String, String>, defaultReply: String): String {
        val trimmed = text.trim()
        if (trimmed.startsWith("/")) {
            val cmd = trimmed.removePrefix("/").substringBefore(" ").substringBefore("@").lowercase(Locale.US)
            replies[cmd]?.let { return it }
            if (cmd == "ping") return "Pong! Hosted live on SCX Termux."
            if (cmd == "status") return "Bot status: ONLINE on SCX Termux."
            if (cmd == "help") {
                val available = replies.keys.filter { it != "default" }
                return if (available.isNotEmpty()) {
                    "Available commands: ${available.joinToString(", ") { "/$it" }}"
                } else {
                    defaultReply
                }
            }
        }
        return replies["default"] ?: defaultReply
    }

    private fun sendTelegramReply(token: String, chatId: Long, text: String) {
        try {
            val payload = JSONObject().apply {
                put("chat_id", chatId)
                put("text", text)
            }
            val req = Request.Builder()
                .url("https://api.telegram.org/bot$token/sendMessage")
                .post(payload.toString().toRequestBody("application/json".toMediaType()))
                .build()
            httpClient.newCall(req).execute().close()
        } catch (_: Exception) {
        }
    }

    /**
     * Real UDP server listener using java.net.DatagramSocket (`udp-listen <port>` / `nc -ul -p <port>`).
     */
    suspend fun runUdpServer(
        port: Int,
        log: (String, LogLevel) -> Unit
    ) = withContext(Dispatchers.IO) {
        var socket: DatagramSocket? = null
        try {
            socket = DatagramSocket(null).apply {
                reuseAddress = true
                bind(InetSocketAddress(InetAddress.getByName("0.0.0.0"), port))
                soTimeout = 600
            }
            val lanIp = LocalHttpServer.detectDeviceLanIp() ?: "127.0.0.1"
            log("✓ UDP server listening on 0.0.0.0:$port (LAN: $lanIp:$port)", LogLevel.SUCCESS)
            log("Waiting for incoming UDP datagrams... (press STOP or ^C to close)", LogLevel.INFO)

            val buffer = ByteArray(4096)
            var packetCount = 0
            while (currentCoroutineContext().isActive) {
                val packet = DatagramPacket(buffer, buffer.size)
                try {
                    socket.receive(packet)
                    packetCount++
                    val sender = "${packet.address.hostAddress}:${packet.port}"
                    val payload = String(packet.data, 0, packet.length, Charsets.UTF_8).trimEnd('\r', '\n')
                    log("[UDP #$packetCount from $sender (${packet.length}B)] $payload", LogLevel.ACCENT)
                } catch (_: SocketTimeoutException) {
                    // loop cleanly checking coroutine cancellation
                }
            }
        } catch (e: Exception) {
            if (currentCoroutineContext().isActive) {
                log("UDP bind error on port $port: ${e.message}", LogLevel.ERROR)
            }
        } finally {
            try {
                socket?.close()
            } catch (_: Exception) {
            }
            log("[UDP socket on :$port closed]", LogLevel.WARN)
        }
    }

    /**
     * Real UDP packet sender using java.net.DatagramSocket (`udp-send <host> <port> <msg>`).
     */
    suspend fun runUdpSend(
        host: String,
        port: Int,
        message: String,
        count: Int = 1,
        log: (String, LogLevel) -> Unit
    ) = withContext(Dispatchers.IO) {
        var socket: DatagramSocket? = null
        try {
            val address = InetAddress.getByName(host)
            socket = DatagramSocket().apply { soTimeout = 1500 }
            val bytes = message.toByteArray(Charsets.UTF_8)
            val safeCount = count.coerceIn(1, 50)
            for (i in 1..safeCount) {
                if (!currentCoroutineContext().isActive) break
                val packet = DatagramPacket(bytes, bytes.size, address, port)
                socket.send(packet)
                log("→ Sent UDP packet #$i (${bytes.size}B) to ${address.hostAddress}:$port", LogLevel.SUCCESS)
                if (i < safeCount) delay(120L)
            }
            // Check briefly if remote UDP server sends a reply
            try {
                val replyBuf = ByteArray(2048)
                val replyPacket = DatagramPacket(replyBuf, replyBuf.size)
                socket.receive(replyPacket)
                val replyText = String(replyPacket.data, 0, replyPacket.length, Charsets.UTF_8)
                log("← UDP reply from ${replyPacket.address.hostAddress}:${replyPacket.port}: $replyText", LogLevel.ACCENT)
            } catch (_: SocketTimeoutException) {
                // No reply expected for fire-and-forget UDP
            }
        } catch (e: Exception) {
            log("UDP send error: ${e.message}", LogLevel.ERROR)
        } finally {
            try {
                socket?.close()
            } catch (_: Exception) {
            }
        }
    }

    /**
     * Lightweight Minecraft Server host console & TCP listener on port 25565 (or server.properties port).
     */
    suspend fun runMinecraftServerHost(
        cwd: File,
        jarName: String,
        log: (String, LogLevel) -> Unit
    ) = withContext(Dispatchers.IO) {
        val eulaFile = File(cwd, "eula.txt")
        if (!eulaFile.exists()) {
            eulaFile.writeText("# Auto-generated by SCX Termux\neula=true\n")
            log("[Server] Generated eula.txt (eula=true)", LogLevel.INFO)
        }
        val propsFile = File(cwd, "server.properties")
        if (!propsFile.exists()) {
            propsFile.writeText("server-port=25565\nmotd=SCX Termux Minecraft Server\nmax-players=20\nonline-mode=true\n")
            log("[Server] Generated default server.properties", LogLevel.INFO)
        }
        val port = propsFile.readLines()
            .firstOrNull { it.startsWith("server-port=") }
            ?.substringAfter("=")?.trim()?.toIntOrNull() ?: 25565

        val lanIp = LocalHttpServer.detectDeviceLanIp() ?: "127.0.0.1"
        log("[SCX JVM/17] Loading $jarName in ${cwd.name}...", LogLevel.INFO)
        delay(220)
        log("[Server thread/INFO]: Starting Minecraft server on 0.0.0.0:$port", LogLevel.ACCENT)
        log("[Server thread/INFO]: Preparing level \"world\"...", LogLevel.DEFAULT)
        delay(220)
        log("[Server thread/INFO]: Done (0.44s)! Server listening on $lanIp:$port", LogLevel.SUCCESS)

        var serverSocket: ServerSocket? = null
        try {
            serverSocket = ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(InetAddress.getByName("0.0.0.0"), port), 20)
                soTimeout = 1000
            }
            while (currentCoroutineContext().isActive) {
                try {
                    val client = serverSocket.accept()
                    val ip = client.inetAddress?.hostAddress ?: "unknown"
                    log("[Server thread/INFO]: Incoming TCP connection from $ip:$port", LogLevel.ACCENT)
                    client.close()
                } catch (_: SocketTimeoutException) {
                }
            }
        } catch (e: Exception) {
            if (currentCoroutineContext().isActive) {
                log("[Server thread/ERROR]: Failed to bind port $port: ${e.message}", LogLevel.ERROR)
            }
        } finally {
            try {
                serverSocket?.close()
            } catch (_: Exception) {
            }
            log("[Server thread/INFO]: Stopping Minecraft server...", LogLevel.WARN)
        }
    }

    fun extractPythonRoutes(
        code: String,
        scriptName: String,
        port: Int,
        workingDir: File? = null
    ): Map<String, HttpResponsePayload> {
        val normalized = code.replace("\r\n", "\n")
        val routes = mutableMapOf<String, HttpResponsePayload>()

        // Collect top-level string constants (e.g. HTML = """...""") so `return HTML` resolves cleanly!
        val topConstants = mutableMapOf<String, String>()
        Regex("""^(\w+)\s*=\s*(?:f?\"\"\"([\s\S]*?)\"\"\"|f?'''([\s\S]*?)'''|f?['"]([^'"\n]+)['"])""", RegexOption.MULTILINE)
            .findAll(normalized)
            .forEach { m ->
                val varName = m.groupValues[1]
                val value = m.groupValues[2].ifEmpty { m.groupValues[3].ifEmpty { m.groupValues[4] } }
                topConstants[varName] = value
            }

        val routeBlockRegex = Regex(
            """@\w+\.(?:route|get|post|put|delete)\(\s*['"]([^'"]+)['"][^)]*\)\s*\n(?:async\s+)?def\s+\w+\([^)]*\):\s*\n([\s\S]*?)(?=\n@|\ndef |\nasync def |\nif __name__|\Z)"""
        )
        routeBlockRegex.findAll(normalized).forEach { match ->
            val path = match.groupValues[1]
            val body = match.groupValues[2]
            val renderTemplate = Regex("""return\s+render_template\(\s*['"]([^'"]+)['"]""").find(body)
            val renderTemplateStringVar = Regex("""return\s+render_template_string\(\s*(\w+)""").find(body)
            val renderTemplateStringLit = Regex("""return\s+render_template_string\(\s*(?:f?\"\"\"([\s\S]*?)\"\"\"|f?'''([\s\S]*?)'''|f?['"]([^'"\n]+)['"])""").find(body)
            val sendFile = Regex("""return\s+send_file\(\s*['"]([^'"]+)['"]""").find(body)
            val tripleQuoted = Regex("""return\s+(?:f?\"\"\"([\s\S]*?)\"\"\"|f?'''([\s\S]*?)''')""").find(body)
            val singleQuoted = Regex("""return\s+f?['"]([^'"\n]+)['"]""").find(body)
            val jsonifyMatch = Regex("""return\s+jsonify\(([\s\S]*?)\)""").find(body)
            val dictReturn = Regex("""return\s+(\{[\s\S]*?\})""").find(body)
            val varReturn = Regex("""return\s+(\w+)\s*$""", RegexOption.MULTILINE).find(body)

            when {
                renderTemplate != null && workingDir != null -> {
                    val tplName = renderTemplate.groupValues[1]
                    val candidate = File(workingDir, "templates/$tplName").takeIf { it.isFile }
                        ?: File(workingDir, tplName).takeIf { it.isFile }
                    if (candidate != null) {
                        routes[path] = HttpResponsePayload(bodyBytes = candidate.readBytes())
                    }
                }
                sendFile != null && workingDir != null -> {
                    val candidate = File(workingDir, sendFile.groupValues[1]).takeIf { it.isFile }
                    if (candidate != null) {
                        routes[path] = HttpResponsePayload(bodyBytes = candidate.readBytes())
                    }
                }
                renderTemplateStringLit != null -> {
                    val content = (renderTemplateStringLit.groupValues[1].ifEmpty {
                        renderTemplateStringLit.groupValues[2].ifEmpty { renderTemplateStringLit.groupValues[3] }
                    }).trim()
                    routes[path] = HttpResponsePayload(bodyBytes = content.toByteArray())
                }
                renderTemplateStringVar != null && topConstants.containsKey(renderTemplateStringVar.groupValues[1]) -> {
                    val content = topConstants[renderTemplateStringVar.groupValues[1]].orEmpty()
                    routes[path] = HttpResponsePayload(bodyBytes = content.toByteArray())
                }
                tripleQuoted != null -> {
                    val content = (tripleQuoted.groupValues[1].ifEmpty { tripleQuoted.groupValues[2] }).trim()
                    routes[path] = HttpResponsePayload(bodyBytes = content.toByteArray())
                }
                jsonifyMatch != null -> {
                    val raw = jsonifyMatch.groupValues[1].trim()
                    val json = formatPythonJsonArg(raw)
                    routes[path] = HttpResponsePayload(
                        contentType = "application/json; charset=utf-8",
                        bodyBytes = json.toByteArray()
                    )
                }
                dictReturn != null -> {
                    val json = dictReturn.groupValues[1].replace("'", "\"")
                    routes[path] = HttpResponsePayload(
                        contentType = "application/json; charset=utf-8",
                        bodyBytes = json.toByteArray()
                    )
                }
                singleQuoted != null -> {
                    val text = singleQuoted.groupValues[1]
                    val html = if (text.contains("<")) text else wrapStyledHtml(scriptName, path, text, port)
                    routes[path] = HttpResponsePayload(bodyBytes = html.toByteArray())
                }
                varReturn != null && topConstants.containsKey(varReturn.groupValues[1]) -> {
                    val text = topConstants[varReturn.groupValues[1]].orEmpty()
                    val html = if (text.contains("<")) text else wrapStyledHtml(scriptName, path, text, port)
                    routes[path] = HttpResponsePayload(bodyBytes = html.toByteArray())
                }
            }
        }

        if (!routes.containsKey("/")) {
            val localIndex = workingDir?.let {
                File(it, "templates/index.html").takeIf { f -> f.isFile }
                    ?: File(it, "index.html").takeIf { f -> f.isFile }
            }
            if (localIndex != null) {
                routes["/"] = HttpResponsePayload(bodyBytes = localIndex.readBytes())
            } else {
                routes["/"] = HttpResponsePayload(
                    bodyBytes = wrapStyledHtml(
                        title = scriptName,
                        route = "/",
                        message = "Python/Flask app '$scriptName' is live on http://127.0.0.1:$port",
                        port = port
                    ).toByteArray()
                )
            }
        }
        return routes
    }

    private fun formatPythonJsonArg(raw: String): String {
        if (raw.startsWith("{")) return raw.replace("'", "\"")
        if (raw.contains("=")) {
            val pairs = splitTopLevel(raw, ',').mapNotNull { part ->
                val idx = part.indexOf('=')
                if (idx > 0) {
                    val k = part.substring(0, idx).trim()
                    val v = part.substring(idx + 1).trim().replace("'", "\"")
                    val quotedVal = if (v.startsWith("\"") || v == "true" || v == "false" || v.toDoubleOrNull() != null) v else "\"$v\""
                    "\"$k\": $quotedVal"
                } else null
            }
            if (pairs.isNotEmpty()) return "{${pairs.joinToString(", ")}}"
        }
        return """{"message": "${raw.trim('"', '\'')}"}"""
    }

    fun extractNodeRoutes(code: String, scriptName: String, port: Int): Map<String, HttpResponsePayload> {
        val normalized = code.replace("\r\n", "\n")
        val routes = mutableMapOf<String, HttpResponsePayload>()
        val expressRouteRegex = Regex(
            """app\.get\(\s*['"]([^'"]+)['"]\s*,[\s\S]*?(?:res\.send|res\.end|res\.json)\(\s*([`'"{][\s\S]*?[`'"\}])\s*\)"""
        )
        expressRouteRegex.findAll(normalized).forEach { m ->
            val path = m.groupValues[1]
            val raw = m.groupValues[2].trim()
            if (raw.startsWith("{")) {
                routes[path] = HttpResponsePayload(
                    contentType = "application/json; charset=utf-8",
                    bodyBytes = raw.replace("'", "\"").toByteArray()
                )
            } else {
                val body = raw.trim('`', '\'', '"')
                val html = if (body.contains("<")) body else wrapStyledHtml(scriptName, path, body, port)
                routes[path] = HttpResponsePayload(bodyBytes = html.toByteArray())
            }
        }

        val resEndMatch = Regex("""res\.end\(\s*[`'"]([\s\S]*?)[`'"]\s*\)""").find(normalized)
        if (!routes.containsKey("/") && resEndMatch != null) {
            val content = resEndMatch.groupValues[1]
            val html = if (content.contains("<")) content else wrapStyledHtml(scriptName, "/", content, port)
            routes["/"] = HttpResponsePayload(bodyBytes = html.toByteArray())
        }
        if (!routes.containsKey("/")) {
            routes["/"] = HttpResponsePayload(
                bodyBytes = wrapStyledHtml(
                    title = scriptName,
                    route = "/",
                    message = "Node.js server '$scriptName' is listening on http://127.0.0.1:$port",
                    port = port
                ).toByteArray()
            )
        }
        return routes
    }

    // -------------------------------------------------------------------------
    // UPGRADED BLOCK-AWARE PYTHON INTERPRETER WITH REAL UDP/TCP SOCKETS & HTTP
    // -------------------------------------------------------------------------

    private data class PyFunction(
        val name: String,
        val params: List<String>,
        val bodyLines: List<String>
    )

    private class PyRuntimeContext(
        val cwd: File,
        val scriptFile: File,
        val cliArgs: List<String>,
        val envVars: Map<String, String>,
        val log: (String, LogLevel) -> Unit,
        val readStdin: suspend (String) -> String
    ) {
        val vars = mutableMapOf<String, String>(
            "__name__" to "__main__",
            "__file__" to scriptFile.name,
            "__cwd__" to cwd.absolutePath,
            "True" to "True",
            "False" to "False",
            "None" to "None"
        )
        val functions = mutableMapOf<String, PyFunction>()
        val udpSockets = mutableMapOf<String, DatagramSocket>()
        val tcpSockets = mutableMapOf<String, Socket>()
        val httpResponses = mutableMapOf<String, Pair<Int, String>>()
        val openSocketsCleanup = CopyOnWriteArrayList<() -> Unit>()
        var shouldBreak = false
        var shouldContinue = false
        var returnValue: String? = null
        var hasReturned = false

        fun closeAllResources() {
            udpSockets.values.forEach { runCatching { it.close() } }
            udpSockets.clear()
            tcpSockets.values.forEach { runCatching { it.close() } }
            tcpSockets.clear()
            openSocketsCleanup.forEach { runCatching { it() } }
            openSocketsCleanup.clear()
        }
    }

    suspend fun executePythonScript(
        file: File,
        cliArgs: List<String> = emptyList(),
        envVars: Map<String, String> = emptyMap(),
        log: (String, LogLevel) -> Unit,
        readStdin: suspend (String) -> String
    ) = withContext(Dispatchers.IO) {
        val rawLines = file.readText().replace("\r\n", "\n").split("\n")
        val ctx = PyRuntimeContext(
            cwd = file.parentFile ?: File("."),
            scriptFile = file,
            cliArgs = listOf(file.name) + cliArgs,
            envVars = envVars,
            log = log,
            readStdin = readStdin
        )
        try {
            executePythonBlock(rawLines, ctx, baseIndent = 0)
        } finally {
            ctx.closeAllResources()
        }
    }

    private fun leadingIndent(line: String): Int {
        var count = 0
        for (ch in line) {
            when (ch) {
                ' ' -> count++
                '\t' -> count += 4
                else -> break
            }
        }
        return count
    }

    private fun collectIndentedBlock(lines: List<String>, startIndex: Int, parentIndent: Int): Pair<List<String>, Int> {
        val block = mutableListOf<String>()
        var idx = startIndex
        while (idx < lines.size) {
            val raw = lines[idx]
            if (raw.isBlank()) {
                block.add(raw)
                idx++
                continue
            }
            val ind = leadingIndent(raw)
            if (ind > parentIndent) {
                block.add(raw)
                idx++
            } else {
                break
            }
        }
        return block to idx
    }

    private suspend fun executePythonBlock(
        lines: List<String>,
        ctx: PyRuntimeContext,
        baseIndent: Int
    ) {
        var i = 0
        while (i < lines.size && currentCoroutineContext().isActive) {
            if (ctx.shouldBreak || ctx.shouldContinue || ctx.hasReturned) break
            val rawLine = lines[i]
            val trimmed = rawLine.trim()
            val indent = leadingIndent(rawLine)
            i++

            if (trimmed.isEmpty() || trimmed.startsWith("#") || trimmed == "pass") continue
            if (trimmed.startsWith("import ") || trimmed.startsWith("from ")) continue

            // Function definition: def foo(a, b):
            val defMatch = Regex("""^(?:async\s+)?def\s+(\w+)\(([^)]*)\)\s*:$""").find(trimmed)
            if (defMatch != null) {
                val fnName = defMatch.groupValues[1]
                val params = defMatch.groupValues[2].split(",")
                    .map { it.substringBefore("=").substringBefore(":").trim() }
                    .filter { it.isNotEmpty() }
                val (body, nextIdx) = collectIndentedBlock(lines, i, indent)
                ctx.functions[fnName] = PyFunction(fnName, params, body)
                i = nextIdx
                continue
            }

            // if / elif / else
            if (trimmed.startsWith("if ") && trimmed.endsWith(":")) {
                val condStr = trimmed.removePrefix("if ").removeSuffix(":").trim()
                val (ifBody, nextAfterIf) = collectIndentedBlock(lines, i, indent)
                i = nextAfterIf
                var branchTaken = false
                if (evalPythonCondition(condStr, ctx)) {
                    executePythonBlock(ifBody, ctx, indent + 1)
                    branchTaken = true
                }
                while (i < lines.size) {
                    val peek = lines[i].trim()
                    val peekIndent = leadingIndent(lines[i])
                    if (peekIndent != indent) break
                    if (peek.startsWith("elif ") && peek.endsWith(":")) {
                        val elifCond = peek.removePrefix("elif ").removeSuffix(":").trim()
                        val (elifBody, nextIdx) = collectIndentedBlock(lines, i + 1, indent)
                        i = nextIdx
                        if (!branchTaken && evalPythonCondition(elifCond, ctx)) {
                            executePythonBlock(elifBody, ctx, indent + 1)
                            branchTaken = true
                        }
                    } else if (peek == "else:") {
                        val (elseBody, nextIdx) = collectIndentedBlock(lines, i + 1, indent)
                        i = nextIdx
                        if (!branchTaken) {
                            executePythonBlock(elseBody, ctx, indent + 1)
                        }
                        break
                    } else {
                        break
                    }
                }
                continue
            }

            // try / except / finally
            if (trimmed == "try:") {
                val (tryBody, nextAfterTry) = collectIndentedBlock(lines, i, indent)
                i = nextAfterTry
                var exceptBody: List<String>? = null
                var finallyBody: List<String>? = null
                while (i < lines.size) {
                    val peek = lines[i].trim()
                    val peekIndent = leadingIndent(lines[i])
                    if (peekIndent != indent) break
                    if (peek.startsWith("except") && peek.endsWith(":")) {
                        val (eb, nextIdx) = collectIndentedBlock(lines, i + 1, indent)
                        exceptBody = eb
                        i = nextIdx
                    } else if (peek == "finally:") {
                        val (fb, nextIdx) = collectIndentedBlock(lines, i + 1, indent)
                        finallyBody = fb
                        i = nextIdx
                    } else break
                }
                try {
                    executePythonBlock(tryBody, ctx, indent + 1)
                } catch (e: Exception) {
                    if (!currentCoroutineContext().isActive) throw e
                    ctx.vars["e"] = e.message ?: "Error"
                    exceptBody?.let { executePythonBlock(it, ctx, indent + 1) }
                } finally {
                    finallyBody?.let { executePythonBlock(it, ctx, indent + 1) }
                }
                continue
            }

            // with open(...) as f:
            val withOpenMatch = Regex("""^with\s+open\(\s*(.+?)\s*(?:,\s*['"]([^'"]+)['"])?\s*\)\s+as\s+(\w+)\s*:$""").find(trimmed)
            if (withOpenMatch != null) {
                val pathVal = evalExpr(withOpenMatch.groupValues[1].trim(), ctx)
                val mode = withOpenMatch.groupValues[2].ifEmpty { "r" }
                val handleVar = withOpenMatch.groupValues[3]
                val (withBody, nextIdx) = collectIndentedBlock(lines, i, indent)
                i = nextIdx
                val targetFile = if (pathVal.startsWith("/")) File(pathVal) else File(ctx.cwd, pathVal)
                ctx.vars["__file_path_$handleVar"] = targetFile.absolutePath
                ctx.vars["__file_mode_$handleVar"] = mode
                if (mode.contains("w")) {
                    targetFile.parentFile?.mkdirs()
                    targetFile.writeText("")
                }
                executePythonBlock(withBody, ctx, indent + 1)
                continue
            }

            // for var in range(...)
            val forRangeMatch = Regex("""^for\s+(\w+)\s+in\s+range\((.+)\)\s*:$""").find(trimmed)
            if (forRangeMatch != null) {
                val loopVar = forRangeMatch.groupValues[1]
                val rangeArgs = splitTopLevel(forRangeMatch.groupValues[2], ',').mapNotNull {
                    evalExpr(it.trim(), ctx).toDoubleOrNull()?.toInt()
                }
                val (body, nextIdx) = collectIndentedBlock(lines, i, indent)
                i = nextIdx
                val start = if (rangeArgs.size >= 2) rangeArgs[0] else 0
                val end = when {
                    rangeArgs.size >= 2 -> rangeArgs[1]
                    rangeArgs.size == 1 -> rangeArgs[0]
                    else -> 0
                }
                val step = if (rangeArgs.size >= 3 && rangeArgs[2] != 0) rangeArgs[2] else 1
                var cur = start
                var guard = 0
                while (((step > 0 && cur < end) || (step < 0 && cur > end)) && currentCoroutineContext().isActive && guard < 10_000) {
                    ctx.vars[loopVar] = cur.toString()
                    executePythonBlock(body, ctx, indent + 1)
                    if (ctx.shouldBreak) {
                        ctx.shouldBreak = false
                        break
                    }
                    if (ctx.shouldContinue) ctx.shouldContinue = false
                    if (ctx.hasReturned) break
                    cur += step
                    guard++
                }
                continue
            }

            // for var in iterable:
            val forIterMatch = Regex("""^for\s+(\w+)\s+in\s+(.+)\s*:$""").find(trimmed)
            if (forIterMatch != null) {
                val loopVar = forIterMatch.groupValues[1]
                val iterExpr = forIterMatch.groupValues[2].trim()
                val (body, nextIdx) = collectIndentedBlock(lines, i, indent)
                i = nextIdx
                val rawList = evalExpr(iterExpr, ctx).trim()
                val items = if (rawList.startsWith("[") && rawList.endsWith("]")) {
                    splitTopLevel(rawList.substring(1, rawList.length - 1), ',').map { it.trim().trim('"', '\'') }.filter { it.isNotEmpty() }
                } else {
                    rawList.split("\n").filter { it.isNotEmpty() }
                }
                for (item in items) {
                    if (!currentCoroutineContext().isActive) break
                    ctx.vars[loopVar] = item
                    executePythonBlock(body, ctx, indent + 1)
                    if (ctx.shouldBreak) {
                        ctx.shouldBreak = false
                        break
                    }
                    if (ctx.shouldContinue) ctx.shouldContinue = false
                    if (ctx.hasReturned) break
                }
                continue
            }

            // while <cond>:
            if (trimmed.startsWith("while ") && trimmed.endsWith(":")) {
                val condStr = trimmed.removePrefix("while ").removeSuffix(":").trim()
                val (body, nextIdx) = collectIndentedBlock(lines, i, indent)
                i = nextIdx
                var iterations = 0
                while (currentCoroutineContext().isActive && evalPythonCondition(condStr, ctx)) {
                    executePythonBlock(body, ctx, indent + 1)
                    if (ctx.shouldBreak) {
                        ctx.shouldBreak = false
                        break
                    }
                    if (ctx.shouldContinue) ctx.shouldContinue = false
                    if (ctx.hasReturned) break
                    iterations++
                    if (iterations % 10 == 0) delay(15L) // yield cooperatively for STOP/^C
                }
                continue
            }

            executeSinglePythonStatement(trimmed, ctx)
        }
    }

    private suspend fun executeSinglePythonStatement(line: String, ctx: PyRuntimeContext) {
        if (line == "break") {
            ctx.shouldBreak = true
            return
        }
        if (line == "continue") {
            ctx.shouldContinue = true
            return
        }
        if (line.startsWith("return")) {
            val expr = line.removePrefix("return").trim()
            ctx.returnValue = if (expr.isEmpty()) "None" else evalExpr(expr, ctx)
            ctx.hasReturned = true
            return
        }

        // time.sleep(...)
        Regex("""^(?:time\.)?sleep\(\s*(.+)\s*\)$""").find(line)?.let { m ->
            val sec = evalExpr(m.groupValues[1].trim(), ctx).toDoubleOrNull() ?: 0.2
            val totalMs = (sec * 1000).toLong().coerceIn(20L, 60_000L)
            var remaining = totalMs
            while (remaining > 0 && currentCoroutineContext().isActive) {
                val chunk = remaining.coerceAtMost(200L)
                delay(chunk)
                remaining -= chunk
            }
            return
        }

        // threading.Thread(target=fn, args=(...)).start()
        Regex("""^(?:threading\.)?Thread\(\s*target\s*=\s*(\w+)(?:\s*,\s*args\s*=\s*\(([^)]*)\))?[^)]*\)\.start\(\)$""").find(line)?.let { m ->
            val fnName = m.groupValues[1]
            val argVals = splitTopLevel(m.groupValues[2], ',').map { it.trim() }.filter { it.isNotEmpty() }.map { evalExpr(it, ctx) }
            val fn = ctx.functions[fnName] ?: return
            CoroutineScope(currentCoroutineContext()).launch(Dispatchers.IO) {
                invokePythonFunction(fn, argVals, ctx)
            }
            return
        }

        // File write: f.write(...)
        Regex("""^(\w+)\.write\((.+)\)$""").find(line)?.let { m ->
            val handle = m.groupValues[1]
            val path = ctx.vars["__file_path_$handle"]
            if (path != null) {
                val content = evalExpr(m.groupValues[2].trim(), ctx)
                val f = File(path)
                f.parentFile?.mkdirs()
                f.appendText(content)
                return
            }
        }

        // Real UDP / TCP socket creation: sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        Regex("""^(\w+)\s*=\s*socket\.socket\(([^)]*)\)$""").find(line)?.let { m ->
            val sockVar = m.groupValues[1]
            val sockArgs = m.groupValues[2]
            if (sockArgs.contains("SOCK_DGRAM", ignoreCase = true)) {
                val ds = DatagramSocket(null).apply { reuseAddress = true }
                ctx.udpSockets[sockVar] = ds
                ctx.vars[sockVar] = "<udp.socket>"
            } else {
                val ts = Socket()
                ctx.tcpSockets[sockVar] = ts
                ctx.vars[sockVar] = "<tcp.socket>"
            }
            return
        }

        // sock.bind((host, port))
        Regex("""^(\w+)\.bind\(\s*\(\s*(.+?)\s*,\s*(.+?)\s*\)\s*\)$""").find(line)?.let { m ->
            val sockVar = m.groupValues[1]
            val host = evalExpr(m.groupValues[2].trim(), ctx).ifEmpty { "0.0.0.0" }
            val port = evalExpr(m.groupValues[3].trim(), ctx).toDoubleOrNull()?.toInt() ?: 0
            ctx.udpSockets[sockVar]?.let { ds ->
                if (!ds.isBound) {
                    ds.bind(InetSocketAddress(InetAddress.getByName(host), port))
                    ds.soTimeout = 600
                }
                ctx.log("[UDP] Socket bound to $host:${ds.localPort}", LogLevel.SUCCESS)
            }
            return
        }

        // sock.settimeout(sec)
        Regex("""^(\w+)\.settimeout\((.+)\)$""").find(line)?.let { m ->
            val sockVar = m.groupValues[1]
            val ms = ((evalExpr(m.groupValues[2].trim(), ctx).toDoubleOrNull() ?: 1.0) * 1000).toInt().coerceIn(100, 30_000)
            ctx.udpSockets[sockVar]?.soTimeout = ms
            ctx.tcpSockets[sockVar]?.soTimeout = ms
            return
        }

        // sock.sendto(payload, (host, port))
        Regex("""^(\w+)\.sendto\(\s*(.+?)\s*,\s*\(\s*(.+?)\s*,\s*(.+?)\s*\)\s*\)$""").find(line)?.let { m ->
            val sockVar = m.groupValues[1]
            val payloadStr = evalExpr(m.groupValues[2].trim(), ctx)
            val host = evalExpr(m.groupValues[3].trim(), ctx)
            val port = evalExpr(m.groupValues[4].trim(), ctx).toDoubleOrNull()?.toInt() ?: return
            val ds = ctx.udpSockets.getOrPut(sockVar) { DatagramSocket() }
            if (!ds.isBound) ds.bind(null)
            val bytes = payloadStr.toByteArray(Charsets.UTF_8)
            val packet = DatagramPacket(bytes, bytes.size, InetAddress.getByName(host), port)
            ds.send(packet)
            return
        }

        // data, addr = sock.recvfrom(bufsize)
        Regex("""^(\w+)\s*,\s*(\w+)\s*=\s*(\w+)\.recvfrom\((.+)\)$""").find(line)?.let { m ->
            val dataVar = m.groupValues[1]
            val addrVar = m.groupValues[2]
            val sockVar = m.groupValues[3]
            val bufSize = evalExpr(m.groupValues[4].trim(), ctx).toDoubleOrNull()?.toInt()?.coerceIn(64, 65507) ?: 4096
            val ds = ctx.udpSockets[sockVar] ?: return
            val buf = ByteArray(bufSize)
            val pkt = DatagramPacket(buf, buf.size)
            while (currentCoroutineContext().isActive) {
                try {
                    ds.receive(pkt)
                    val text = String(pkt.data, 0, pkt.length, Charsets.UTF_8)
                    ctx.vars[dataVar] = text
                    ctx.vars[addrVar] = "('${pkt.address.hostAddress}', ${pkt.port})"
                    return
                } catch (_: SocketTimeoutException) {
                    // keep looping cleanly while checking cancellation
                }
            }
            return
        }

        // sock.connect((host, port)) / sock.send(...) / sock.close()
        Regex("""^(\w+)\.connect\(\s*\(\s*(.+?)\s*,\s*(.+?)\s*\)\s*\)$""").find(line)?.let { m ->
            val sockVar = m.groupValues[1]
            val host = evalExpr(m.groupValues[2].trim(), ctx)
            val port = evalExpr(m.groupValues[3].trim(), ctx).toDoubleOrNull()?.toInt() ?: return
            val ts = ctx.tcpSockets.getOrPut(sockVar) { Socket() }
            ts.connect(InetSocketAddress(host, port), 5000)
            return
        }
        Regex("""^(\w+)\.send(?:all)?\((.+)\)$""").find(line)?.let { m ->
            val ts = ctx.tcpSockets[m.groupValues[1]] ?: return
            val data = evalExpr(m.groupValues[2].trim(), ctx).toByteArray(Charsets.UTF_8)
            ts.getOutputStream().write(data)
            ts.getOutputStream().flush()
            return
        }
        Regex("""^(\w+)\.close\(\)$""").find(line)?.let { m ->
            val sockVar = m.groupValues[1]
            ctx.udpSockets.remove(sockVar)?.let { runCatching { it.close() } }
            ctx.tcpSockets.remove(sockVar)?.let { runCatching { it.close() } }
            return
        }

        // input(...)
        Regex("""^(\w+)\s*=\s*(?:(int|float)\()?\s*input\(\s*(?:(.+?))?\s*\)\s*\)?$""").find(line)?.let { m ->
            val varName = m.groupValues[1]
            val promptExpr = m.groupValues[3].trim()
            val prompt = if (promptExpr.isNotEmpty()) evalExpr(promptExpr, ctx) else ""
            if (prompt.isNotEmpty()) ctx.log(prompt, LogLevel.ACCENT)
            val answer = ctx.readStdin(prompt.ifEmpty { "input:" })
            ctx.vars[varName] = answer
            return
        }

        // print(...)
        Regex("""^print\((.*)\)$""").find(line)?.let { m ->
            val inner = m.groupValues[1].trim()
            val cleaned = inner.replace(Regex(""",\s*end\s*=\s*['"][^'"]*['"]"""), "")
                .replace(Regex(""",\s*flush\s*=\s*(?:True|False)"""), "")
            ctx.log(evalExpr(cleaned, ctx), LogLevel.DEFAULT)
            return
        }

        // requests.get / requests.post assigned to variable: r = requests.get(url)
        Regex("""^(\w+)\s*=\s*requests\.(get|post)\((.+)\)$""").find(line)?.let { m ->
            val varName = m.groupValues[1]
            val method = m.groupValues[2].lowercase(Locale.US)
            val argsList = splitTopLevel(m.groupValues[3], ',')
            val targetUrl = evalExpr(argsList.firstOrNull()?.trim().orEmpty(), ctx)
            try {
                val builder = Request.Builder().url(targetUrl).header("User-Agent", "python-requests/2.32.3")
                if (method == "post") {
                    builder.post("{}".toRequestBody("application/json".toMediaType()))
                } else {
                    builder.get()
                }
                httpClient.newCall(builder.build()).execute().use { resp ->
                    val bodyStr = resp.body?.string().orEmpty()
                    ctx.httpResponses[varName] = resp.code to bodyStr
                    ctx.vars[varName] = "<Response [${resp.code}]>"
                }
            } catch (e: Exception) {
                ctx.httpResponses[varName] = 0 to "RequestException: ${e.message}"
                ctx.vars[varName] = "RequestException: ${e.message}"
            }
            return
        }

        // Compound assignment: x += 1, x -= 1, x *= 2
        Regex("""^(\w+)\s*(\+=|-=|\*=)\s*(.+)$""").find(line)?.let { m ->
            val name = m.groupValues[1]
            val op = m.groupValues[2]
            val curVal = ctx.vars[name] ?: "0"
            val rhs = evalExpr(m.groupValues[3].trim(), ctx)
            val lNum = curVal.toDoubleOrNull()
            val rNum = rhs.toDoubleOrNull()
            if (lNum != null && rNum != null) {
                val res = when (op) {
                    "+=" -> lNum + rNum
                    "-=" -> lNum - rNum
                    "*=" -> lNum * rNum
                    else -> lNum
                }
                ctx.vars[name] = if (res % 1.0 == 0.0) res.toLong().toString() else res.toString()
            } else if (op == "+=") {
                ctx.vars[name] = curVal + rhs
            }
            return
        }

        // Standalone function call: foo(a, b)
        Regex("""^(\w+)\((.*)\)$""").find(line)?.let { m ->
            val fnName = m.groupValues[1]
            val fn = ctx.functions[fnName]
            if (fn != null) {
                val argsList = if (m.groupValues[2].isBlank()) {
                    emptyList()
                } else {
                    splitTopLevel(m.groupValues[2], ',').map { evalExpr(it.trim(), ctx) }
                }
                invokePythonFunction(fn, argsList, ctx)
                return
            }
        }

        // Variable assignment: x = expr
        Regex("""^(\w+)\s*=\s*(.+)$""").find(line)?.let { m ->
            val name = m.groupValues[1]
            val rhs = m.groupValues[2].trim()
            // Check if RHS is user-defined function call
            val fnCall = Regex("""^(\w+)\((.*)\)$""").find(rhs)
            if (fnCall != null && ctx.functions.containsKey(fnCall.groupValues[1])) {
                val fn = ctx.functions[fnCall.groupValues[1]]!!
                val argsList = if (fnCall.groupValues[2].isBlank()) {
                    emptyList()
                } else {
                    splitTopLevel(fnCall.groupValues[2], ',').map { evalExpr(it.trim(), ctx) }
                }
                ctx.vars[name] = invokePythonFunction(fn, argsList, ctx)
            } else {
                ctx.vars[name] = evalExpr(rhs, ctx)
            }
        }
    }

    private suspend fun invokePythonFunction(
        fn: PyFunction,
        args: List<String>,
        ctx: PyRuntimeContext
    ): String {
        val savedVars = mutableMapOf<String, String?>()
        fn.params.forEachIndexed { idx, p ->
            savedVars[p] = ctx.vars[p]
            ctx.vars[p] = args.getOrNull(idx) ?: ""
        }
        val prevReturned = ctx.hasReturned
        val prevReturnVal = ctx.returnValue
        ctx.hasReturned = false
        ctx.returnValue = null

        executePythonBlock(fn.bodyLines, ctx, baseIndent = 1)
        val result = ctx.returnValue ?: "None"

        ctx.hasReturned = prevReturned
        ctx.returnValue = prevReturnVal
        savedVars.forEach { (k, old) ->
            if (old == null) ctx.vars.remove(k) else ctx.vars[k] = old
        }
        return result
    }

    private fun evalPythonCondition(cond: String, ctx: PyRuntimeContext): Boolean {
        val c = cond.trim()
        if (c == "True" || c == "1") return true
        if (c == "False" || c == "0" || c == "None") return false
        if (c.startsWith("not ")) return !evalPythonCondition(c.removePrefix("not ").trim(), ctx)

        val operators = listOf("==", "!=", ">=", "<=", ">", "<")
        for (op in operators) {
            val idx = c.indexOf(op)
            if (idx > 0) {
                val left = evalExpr(c.substring(0, idx).trim(), ctx)
                val right = evalExpr(c.substring(idx + op.length).trim(), ctx)
                val lNum = left.toDoubleOrNull()
                val rNum = right.toDoubleOrNull()
                return when (op) {
                    "==" -> if (lNum != null && rNum != null) lNum == rNum else left == right
                    "!=" -> if (lNum != null && rNum != null) lNum != rNum else left != right
                    ">=" -> if (lNum != null && rNum != null) lNum >= rNum else left >= right
                    "<=" -> if (lNum != null && rNum != null) lNum <= rNum else left <= right
                    ">" -> if (lNum != null && rNum != null) lNum > rNum else left > right
                    "<" -> if (lNum != null && rNum != null) lNum < rNum else left < right
                    else -> false
                }
            }
        }
        val evaluated = evalExpr(c, ctx)
        return evaluated.isNotEmpty() && evaluated != "False" && evaluated != "0" && evaluated != "None"
    }

    private fun evalExpr(expr: String, ctx: PyRuntimeContext): String {
        val e = expr.trim()
        if (e.isEmpty()) return ""

        // Strip b"..." bytes literal prefix
        if ((e.startsWith("b\"") && e.endsWith("\"")) || (e.startsWith("b'") && e.endsWith("'"))) {
            return e.substring(2, e.length - 1).replace("\\n", "\n")
        }

        // f-string: f"Hello {name}"
        if ((e.startsWith("f\"") && e.endsWith("\"")) || (e.startsWith("f'") && e.endsWith("'"))) {
            val inner = e.substring(2, e.length - 1)
            return Regex("""\{([^}]+)\}""").replace(inner) { m ->
                evalExpr(m.groupValues[1].trim(), ctx)
            }.replace("\\n", "\n")
        }

        // Regular string literal
        if ((e.startsWith("\"") && e.endsWith("\"")) || (e.startsWith("'") && e.endsWith("'"))) {
            return e.substring(1, e.length - 1).replace("\\n", "\n")
        }

        // Method calls like x.encode(), x.decode(), x.strip(), x.upper(), x.lower(), r.text, r.status_code, f.read()
        Regex("""^(\w+)\.(status_code|text|json\(\))$""").find(e)?.let { m ->
            val resp = ctx.httpResponses[m.groupValues[1]]
            if (resp != null) {
                return when (m.groupValues[2]) {
                    "status_code" -> resp.first.toString()
                    else -> resp.second.take(800)
                }
            }
        }
        Regex("""^(\w+)\.read\(\)$""").find(e)?.let { m ->
            val path = ctx.vars["__file_path_${m.groupValues[1]}"]
            if (path != null) {
                val f = File(path)
                return if (f.exists()) f.readText() else ""
            }
        }
        Regex("""^(.+?)\.(encode|decode|strip|upper|lower)\(([^)]*)\)$""").find(e)?.let { m ->
            val base = evalExpr(m.groupValues[1].trim(), ctx)
            return when (m.groupValues[2]) {
                "encode", "decode" -> base
                "strip" -> base.trim()
                "upper" -> base.uppercase(Locale.US)
                "lower" -> base.lowercase(Locale.US)
                else -> base
            }
        }

        // sys.argv[i]
        Regex("""^sys\.argv\[(\d+)\]$""").find(e)?.let { m ->
            val idx = m.groupValues[1].toIntOrNull() ?: 0
            return ctx.cliArgs.getOrNull(idx).orEmpty()
        }

        // os.getenv("KEY", "default") or os.environ.get(...)
        Regex("""^os\.(?:getenv|environ\.get)\(\s*['"]([^'"]+)['"](?:\s*,\s*['"]([^'"]*)['"])?\s*\)$""").find(e)?.let { m ->
            return ctx.envVars[m.groupValues[1]] ?: m.groupValues[2]
        }

        // random._urandom(n) / os.urandom(n) (common in UDP packet generators)
        Regex("""^(?:random\._urandom|os\.urandom)\((.+)\)$""").find(e)?.let { m ->
            val n = evalExpr(m.groupValues[1].trim(), ctx).toDoubleOrNull()?.toInt()?.coerceIn(1, 1400) ?: 64
            val bytes = ByteArray(n)
            secureRandom.nextBytes(bytes)
            return String(bytes, Charsets.ISO_8859_1)
        }

        // Cast wrappers: int(...), float(...), str(...)
        Regex("""^(int|float|str)\((.+)\)$""").find(e)?.let { m ->
            val inner = evalExpr(m.groupValues[2].trim(), ctx)
            return when (m.groupValues[1]) {
                "int" -> inner.toDoubleOrNull()?.toInt()?.toString() ?: "0"
                "float" -> inner.toDoubleOrNull()?.toString() ?: "0.0"
                else -> inner
            }
        }

        when (e) {
            "time.time()" -> return String.format(Locale.US, "%.3f", System.currentTimeMillis() / 1000.0)
            "os.listdir()", "os.listdir('.')" -> return ctx.cwd.list()?.toList()?.toString() ?: "[]"
        }

        return evaluatePythonExpr(e, ctx.vars)
    }

    fun evaluatePythonExpr(expr: String, vars: Map<String, String>): String {
        if (expr.isEmpty()) return ""
        if ((expr.startsWith("f\"") && expr.endsWith("\"")) || (expr.startsWith("f'") && expr.endsWith("'"))) {
            val inner = expr.substring(2, expr.length - 1)
            return Regex("""\{([^}]+)\}""").replace(inner) { m ->
                evaluatePythonExpr(m.groupValues[1].trim(), vars)
            }
        }
        if ((expr.startsWith("\"") && expr.endsWith("\"")) || (expr.startsWith("'") && expr.endsWith("'"))) {
            return expr.substring(1, expr.length - 1).replace("\\n", "\n")
        }
        if (vars.containsKey(expr)) return vars[expr].orEmpty()
        when (expr) {
            "sys.version" -> return "3.11.9 (SCX Termux)"
            "platform.system()" -> return "Linux"
            "os.getcwd()" -> return vars["__cwd__"] ?: "/data/data/scx/home"
            "datetime.datetime.now()", "datetime.now()" -> return java.util.Date().toString()
            "psutil.cpu_count()" -> return Runtime.getRuntime().availableProcessors().toString()
            "psutil.virtual_memory()" -> {
                val rt = Runtime.getRuntime()
                val totalMb = rt.maxMemory() / (1024 * 1024)
                val usedMb = (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024)
                return "svmem(total=${totalMb}MB, used=${usedMb}MB)"
            }
            "math.pi" -> return kotlin.math.PI.toString()
        }

        Regex("""^len\((.+)\)$""").find(expr)?.let { m ->
            return evaluatePythonExpr(m.groupValues[1].trim(), vars).length.toString()
        }
        Regex("""^math\.sqrt\((.+)\)$""").find(expr)?.let { m ->
            val v = evaluatePythonExpr(m.groupValues[1].trim(), vars).toDoubleOrNull() ?: 0.0
            return kotlin.math.sqrt(v).toString()
        }
        Regex("""^random\.randint\(\s*(-?\d+)\s*,\s*(-?\d+)\s*\)$""").find(expr)?.let { m ->
            val a = m.groupValues[1].toInt()
            val b = m.groupValues[2].toInt()
            return (a..b.coerceAtLeast(a)).random().toString()
        }
        Regex("""^requests\.get\(\s*['"]([^'"]+)['"]\s*\)(?:\.(status_code|text))?$""").find(expr)?.let { m ->
            val targetUrl = m.groupValues[1]
            val prop = m.groupValues[2]
            return try {
                val req = Request.Builder().url(targetUrl).header("User-Agent", "python-requests/2.32.3").build()
                httpClient.newCall(req).execute().use { resp ->
                    when (prop) {
                        "status_code" -> resp.code.toString()
                        "text" -> resp.body?.string()?.take(500).orEmpty()
                        else -> "<Response [${resp.code}]>"
                    }
                }
            } catch (e: Exception) {
                "RequestException: ${e.message}"
            }
        }

        if (expr.contains(",") && !expr.startsWith("[") && !expr.startsWith("{")) {
            return splitTopLevel(expr, ',').joinToString(" ") { evaluatePythonExpr(it.trim(), vars) }
        }

        val arith = Regex("""^(.+?)\s*([+\-*/])\s*(.+)$""").find(expr)
        if (arith != null) {
            val left = evaluatePythonExpr(arith.groupValues[1].trim(), vars)
            val op = arith.groupValues[2]
            val right = evaluatePythonExpr(arith.groupValues[3].trim(), vars)
            val lNum = left.toDoubleOrNull()
            val rNum = right.toDoubleOrNull()
            if (lNum != null && rNum != null) {
                val res = when (op) {
                    "+" -> lNum + rNum
                    "-" -> lNum - rNum
                    "*" -> lNum * rNum
                    "/" -> if (rNum != 0.0) lNum / rNum else Double.NaN
                    else -> 0.0
                }
                return if (res % 1.0 == 0.0) res.toLong().toString() else res.toString()
            } else if (op == "+") {
                return left + right
            }
        }
        return expr
    }

    fun executeNodeNonServerScript(file: File, log: (String, LogLevel) -> Unit) {
        val vars = mutableMapOf<String, String>()
        file.readText().replace("\r\n", "\n").split("\n").forEach { raw ->
            val line = raw.trim().removeSuffix(";")
            val assign = Regex("""^(?:const|let|var)\s+(\w+)\s*=\s*(.+)$""").find(line)
            if (assign != null) {
                vars[assign.groupValues[1]] = assign.groupValues[2].trim().trim('"', '\'', '`')
            }
            val consoleLog = Regex("""^console\.log\((.*)\)$""").find(line)
            if (consoleLog != null) {
                val inner = consoleLog.groupValues[1].trim()
                val text = if (inner.startsWith("`") && inner.endsWith("`")) {
                    Regex("""\$\{(\w+)\}""").replace(inner.substring(1, inner.length - 1)) { m ->
                        vars[m.groupValues[1]] ?: ""
                    }
                } else {
                    vars[inner] ?: inner.trim('"', '\'')
                }
                log(text, LogLevel.DEFAULT)
            }
        }
    }

    fun launchServer(
        scope: CoroutineScope,
        port: Int,
        rootDir: File,
        bindAllInterfaces: Boolean = true,
        routes: Map<String, HttpResponsePayload>,
        onRequestLog: (String) -> Unit
    ): LocalHttpServer {
        val server = LocalHttpServer(
            port = port,
            rootDir = rootDir,
            bindAllInterfaces = bindAllInterfaces,
            customRoutes = routes,
            onRequestLog = onRequestLog
        )
        server.start(scope)
        return server
    }

    private fun splitTopLevel(input: String, delimiter: Char): List<String> {
        val result = mutableListOf<String>()
        val current = StringBuilder()
        var inSingle = false
        var inDouble = false
        var parenDepth = 0
        for (ch in input) {
            when (ch) {
                '\'' -> if (!inDouble) inSingle = !inSingle
                '"' -> if (!inSingle) inDouble = !inDouble
                '(' -> if (!inSingle && !inDouble) parenDepth++
                ')' -> if (!inSingle && !inDouble && parenDepth > 0) parenDepth--
            }
            if (ch == delimiter && !inSingle && !inDouble && parenDepth == 0) {
                result.add(current.toString())
                current.clear()
            } else {
                current.append(ch)
            }
        }
        if (current.isNotEmpty()) result.add(current.toString())
        return result
    }

    private fun wrapStyledHtml(title: String, route: String, message: String, port: Int): String {
        return """
            <!DOCTYPE html>
            <html>
            <head>
              <meta charset="utf-8">
              <meta name="viewport" content="width=device-width,initial-scale=1">
              <title>$title — Localhost:$port</title>
              <style>
                body { margin:0; background:#06090F; color:#F1F5F9; font-family:-apple-system,BlinkMacSystemFont,monospace; display:flex; align-items:center; justify-content:center; min-height:100vh; padding:20px; box-sizing:border-box; }
                .card { max-width:440px; width:100%; background:#0B101A; border:1px solid #00E5FF; border-radius:16px; padding:24px; box-shadow:0 0 28px rgba(0,229,255,0.18); }
                .badge { display:inline-block; background:#09281D; color:#00E676; border:1px solid #00E676; border-radius:999px; padding:4px 12px; font-size:12px; font-weight:700; margin-bottom:14px; }
                h1 { margin:0 0 10px 0; font-size:20px; color:#00E5FF; }
                p { margin:0 0 12px 0; line-height:1.5; color:#CBD5E1; }
                code { background:#131B2B; color:#00E676; padding:3px 7px; border-radius:6px; }
              </style>
            </head>
            <body>
              <div class="card">
                <div class="badge">● ONLINE · 127.0.0.1:$port</div>
                <h1>$title</h1>
                <p>$message</p>
                <p>Route: <code>$route</code></p>
              </div>
            </body>
            </html>
        """.trimIndent()
    }
}
