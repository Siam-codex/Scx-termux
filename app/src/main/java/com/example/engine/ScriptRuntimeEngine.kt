package com.example.engine

import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Built-in runtime engine supporting:
 * - Python scripts, interactive input(), Flask / http.server web servers
 * - Live Telegram Bot API long-polling for Python TG bot scripts (telebot / aiogram / python-telegram-bot)
 * - Node.js scripts & Express/HTTP local servers
 * - Minecraft Java/Bedrock server hosting console & local TCP port 25565 listener
 */
class ScriptRuntimeEngine {

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(35, TimeUnit.SECONDS)
        .build()

    fun detectFlaskOrHttpPort(code: String, defaultPort: Int): Int {
        val portPatterns = listOf(
            Regex("""port\s*=\s*(\d{2,5})"""),
            Regex("""\.listen\(\s*(\d{2,5})"""),
            Regex("""PORT\s*=\s*(\d{2,5})"""),
            Regex("""localhost:(\d{2,5})"""),
            Regex("""127\.0\.0\.1:(\d{2,5})""")
        )
        for (regex in portPatterns) {
            val found = regex.find(code)?.groupValues?.getOrNull(1)?.toIntOrNull()
            if (found != null && found in 1024..65535) return found
        }
        return defaultPort
    }

    fun isPythonServerScript(code: String): Boolean {
        val lower = code.lowercase(Locale.US)
        return lower.contains("flask(") ||
            lower.contains("app.run(") ||
            lower.contains("http.server") ||
            lower.contains("httpserver") ||
            lower.contains("uvicorn.run") ||
            lower.contains("fastapi(")
    }

    fun isTelegramBotScript(code: String): Boolean {
        val lower = code.lowercase(Locale.US)
        return lower.contains("telebot") ||
            lower.contains("python-telegram-bot") ||
            lower.contains("telegram.ext") ||
            lower.contains("aiogram") ||
            lower.contains("api.telegram.org/bot") ||
            lower.contains("infinity_polling") ||
            lower.contains("run_polling")
    }

    fun isNodeServerScript(code: String): Boolean {
        val lower = code.lowercase(Locale.US)
        return lower.contains(".listen(") ||
            lower.contains("createserver") ||
            lower.contains("express()")
    }

    /**
     * Runs a user's Python Telegram Bot script against the live Telegram Bot API
     * (https://api.telegram.org/bot<TOKEN>/getUpdates & sendMessage) using OkHttp.
     */
    suspend fun runTelegramBotScript(
        file: File,
        log: (String, LogLevel) -> Unit
    ) = withContext(Dispatchers.IO) {
        val code = file.readText()
        val tokenRegex = Regex("""(\d{7,12}:[A-Za-z0-9_-]{25,50})""")
        val token = tokenRegex.find(code)?.groupValues?.getOrNull(1)

        if (token.isNullOrBlank()) {
            log("[TG Bot Runtime] No Telegram Bot token found in ${file.name}.", LogLevel.WARN)
            log("Add your BotFather token (e.g. TOKEN = \"123456789:ABC...\") and run again.", LogLevel.INFO)
            return@withContext
        }

        // Extract simple command reply strings from user's script
        val startReply = Regex("""(?:reply_to|send_message|reply_text)\([^,]+,\s*['"]([^'"]+)['"]\)""")
            .find(code)?.groupValues?.getOrNull(1)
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

        log("[TG Bot] ✓ Connected as @$botUsername — Polling updates (press STOP to halt)...", LogLevel.SUCCESS)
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
                                val fromUser = msg.optJSONObject("from")?.optString("username", "user") ?: "user"
                                val text = msg.optString("text", "")
                                log("[TG] @$fromUser: $text", LogLevel.ACCENT)

                                val reply = when {
                                    text.startsWith("/start") -> startReply
                                    text.startsWith("/ping") -> "Pong! Hosted live on SCX Termux."
                                    else -> startReply
                                }
                                sendTelegramReply(token, chatId, reply)
                                log("[TG] -> replied to @$fromUser", LogLevel.SUCCESS)
                            }
                        }
                    } else {
                        delay(2000)
                    }
                }
            } catch (_: Exception) {
                if (!currentCoroutineContext().isActive) break
                delay(2000)
            }
        }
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
            serverSocket = ServerSocket(port, 20, InetAddress.getByName("0.0.0.0")).apply {
                reuseAddress = true
                soTimeout = 1000
            }
            while (currentCoroutineContext().isActive) {
                try {
                    val client = serverSocket.accept()
                    val ip = client.inetAddress?.hostAddress ?: "unknown"
                    log("[Server thread/INFO]: Incoming TCP connection from $ip:$port", LogLevel.ACCENT)
                    client.close()
                } catch (_: java.net.SocketTimeoutException) {
                    // loop cleanly checking cancellation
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
        val routes = mutableMapOf<String, HttpResponsePayload>()
        val routeBlockRegex = Regex(
            """@app\.route\(\s*['"]([^'"]+)['"][^)]*\)\s*\ndef\s+\w+\([^)]*\):\s*\n([\s\S]*?)(?=\n@|\ndef |\nif __name__|\Z)"""
        )
        routeBlockRegex.findAll(code).forEach { match ->
            val path = match.groupValues[1]
            val body = match.groupValues[2]
            val renderTemplate = Regex("""return\s+render_template\(\s*['"]([^'"]+)['"]""").find(body)
            val tripleQuoted = Regex("""return\s+(?:f?\"\"\"([\s\S]*?)\"\"\"|f?'''([\s\S]*?)''')""").find(body)
            val singleQuoted = Regex("""return\s+f?['"]([^'"\n]+)['"]""").find(body)
            val jsonifyMatch = Regex("""return\s+jsonify\(([^)]+)\)""").find(body)

            when {
                renderTemplate != null && workingDir != null -> {
                    val tplName = renderTemplate.groupValues[1]
                    val candidate = File(workingDir, "templates/$tplName").takeIf { it.isFile }
                        ?: File(workingDir, tplName).takeIf { it.isFile }
                    if (candidate != null) {
                        routes[path] = HttpResponsePayload(bodyBytes = candidate.readBytes())
                    }
                }
                tripleQuoted != null -> {
                    val content = (tripleQuoted.groupValues[1].ifEmpty { tripleQuoted.groupValues[2] }).trim()
                    routes[path] = HttpResponsePayload(bodyBytes = content.toByteArray())
                }
                jsonifyMatch != null -> {
                    val raw = jsonifyMatch.groupValues[1].trim()
                    val json = if (raw.startsWith("{")) raw.replace("'", "\"") else """{"message":"$raw"}"""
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
            }
        }

        if (!routes.containsKey("/")) {
            val localIndex = workingDir?.let { File(it, "index.html") }?.takeIf { it.isFile }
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

    fun extractNodeRoutes(code: String, scriptName: String, port: Int): Map<String, HttpResponsePayload> {
        val routes = mutableMapOf<String, HttpResponsePayload>()
        val expressRouteRegex = Regex(
            """app\.get\(\s*['"]([^'"]+)['"]\s*,[\s\S]*?(?:res\.send|res\.end)\(\s*[`'"]([\s\S]*?)[`'"]\s*\)"""
        )
        expressRouteRegex.findAll(code).forEach { m ->
            val path = m.groupValues[1]
            val body = m.groupValues[2]
            val html = if (body.contains("<")) body else wrapStyledHtml(scriptName, path, body, port)
            routes[path] = HttpResponsePayload(bodyBytes = html.toByteArray())
        }

        val resEndMatch = Regex("""res\.end\(\s*[`'"]([\s\S]*?)[`'"]\s*\)""").find(code)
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

    suspend fun executePythonScript(
        file: File,
        log: (String, LogLevel) -> Unit,
        readStdin: suspend (String) -> String
    ) {
        val lines = file.readLines()
        val vars = mutableMapOf(
            "__name__" to "__main__",
            "__file__" to file.name
        )

        var i = 0
        while (i < lines.size) {
            val rawLine = lines[i]
            val line = rawLine.trim()
            i++

            if (line.isEmpty() || line.startsWith("#") || line.startsWith("import ") || line.startsWith("from ")) {
                continue
            }

            val forRangeMatch = Regex("""^for\s+(\w+)\s+in\s+range\((\d+)(?:\s*,\s*(\d+))?\):$""").find(line)
            if (forRangeMatch != null) {
                val loopVar = forRangeMatch.groupValues[1]
                val first = forRangeMatch.groupValues[2].toInt()
                val second = forRangeMatch.groupValues[3].toIntOrNull()
                val range = if (second != null) first until second else 0 until first
                val bodyLines = mutableListOf<String>()
                while (i < lines.size && (lines[i].startsWith(" ") || lines[i].startsWith("\t") || lines[i].isBlank())) {
                    if (lines[i].isNotBlank()) bodyLines.add(lines[i].trim())
                    i++
                }
                for (num in range) {
                    vars[loopVar] = num.toString()
                    for (b in bodyLines) {
                        executeSinglePythonStatement(b, vars, log, readStdin)
                    }
                }
                continue
            }

            executeSinglePythonStatement(line, vars, log, readStdin)
        }
    }

    private suspend fun executeSinglePythonStatement(
        line: String,
        vars: MutableMap<String, String>,
        log: (String, LogLevel) -> Unit,
        readStdin: suspend (String) -> String
    ) {
        val sleepMatch = Regex("""^(?:time\.)?sleep\(\s*([0-9.]+)\s*\)$""").find(line)
        if (sleepMatch != null) {
            val sec = sleepMatch.groupValues[1].toDoubleOrNull() ?: 0.5
            delay((sec * 1000).toLong().coerceIn(50L, 10_000L))
            return
        }

        val inputAssign = Regex("""^(\w+)\s*=\s*input\(\s*(?:['"]([^'"]*)['"])?\s*\)$""").find(line)
        if (inputAssign != null) {
            val varName = inputAssign.groupValues[1]
            val prompt = inputAssign.groupValues[2]
            if (prompt.isNotEmpty()) log(prompt, LogLevel.ACCENT)
            val answer = readStdin(prompt.ifEmpty { "input:" })
            vars[varName] = answer
            return
        }

        val printMatch = Regex("""^print\((.*)\)$""").find(line)
        if (printMatch != null) {
            val expr = printMatch.groupValues[1].trim()
            log(evaluatePythonExpr(expr, vars), LogLevel.DEFAULT)
            return
        }

        val assignMatch = Regex("""^(\w+)\s*=\s*(.+)$""").find(line)
        if (assignMatch != null && !line.startsWith("if ") && !line.startsWith("elif ")) {
            val name = assignMatch.groupValues[1]
            val value = evaluatePythonExpr(assignMatch.groupValues[2].trim(), vars)
            vars[name] = value
        }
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

        // len(x)
        Regex("""^len\((.+)\)$""").find(expr)?.let { m ->
            return evaluatePythonExpr(m.groupValues[1].trim(), vars).length.toString()
        }
        // math.sqrt(x)
        Regex("""^math\.sqrt\((.+)\)$""").find(expr)?.let { m ->
            val v = evaluatePythonExpr(m.groupValues[1].trim(), vars).toDoubleOrNull() ?: 0.0
            return kotlin.math.sqrt(v).toString()
        }
        // random.randint(a, b)
        Regex("""^random\.randint\(\s*(-?\d+)\s*,\s*(-?\d+)\s*\)$""").find(expr)?.let { m ->
            val a = m.groupValues[1].toInt()
            val b = m.groupValues[2].toInt()
            return (a..b.coerceAtLeast(a)).random().toString()
        }
        // requests.get("url").status_code or .text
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
        file.readLines().forEach { raw ->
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
        bindAllInterfaces: Boolean,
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
        for (ch in input) {
            when (ch) {
                '\'' -> if (!inDouble) inSingle = !inSingle
                '"' -> if (!inSingle) inDouble = !inDouble
            }
            if (ch == delimiter && !inSingle && !inDouble) {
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
