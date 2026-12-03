package com.example.engine

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class HttpResponsePayload(
    val statusCode: Int = 200,
    val statusText: String = "OK",
    val contentType: String = "text/html; charset=utf-8",
    val bodyBytes: ByteArray
)

/**
 * Real multi-threaded HTTP/1.1 local server supporting 127.0.0.1 & 0.0.0.0 (LAN share),
 * static HTML/CSS/JS workspaces, Flask/FastAPI/Express routes, GET/POST requests,
 * and SO_REUSEADDR set BEFORE bind() so restarts never hit BindException.
 */
class LocalHttpServer(
    val port: Int,
    private val rootDir: File,
    private val bindAllInterfaces: Boolean = true,
    private val customRoutes: Map<String, HttpResponsePayload> = emptyMap(),
    private val onRequestLog: (String) -> Unit
) {
    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null
    private val logDateFormat = SimpleDateFormat("dd/MMM/yyyy HH:mm:ss", Locale.US)

    val isRunning: Boolean
        get() = serverSocket?.isClosed == false

    fun start(scope: CoroutineScope) {
        val bindAddress = if (bindAllInterfaces) {
            InetAddress.getByName("0.0.0.0")
        } else {
            InetAddress.getByName("127.0.0.1")
        }
        val socket = ServerSocket().apply {
            reuseAddress = true
            bind(InetSocketAddress(bindAddress, port), 50)
        }
        serverSocket = socket

        acceptJob = scope.launch(Dispatchers.IO) {
            while (isActive && !socket.isClosed) {
                try {
                    val client = socket.accept()
                    launch(Dispatchers.IO) { handleClient(client) }
                } catch (_: Exception) {
                    if (socket.isClosed) break
                }
            }
        }
    }

    fun stop() {
        acceptJob?.cancel()
        acceptJob = null
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
        serverSocket = null
    }

    private fun handleClient(client: Socket) {
        client.use { socket ->
            try {
                socket.soTimeout = 5000
                val remoteIp = socket.inetAddress?.hostAddress ?: "127.0.0.1"
                val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
                val requestLine = reader.readLine() ?: return
                val parts = requestLine.split(" ")
                if (parts.size < 2) return
                val method = parts[0]
                val rawTarget = parts[1]
                val rawPath = rawTarget.substringBefore("?")
                val decodedPath = try {
                    URLDecoder.decode(rawPath, "UTF-8")
                } catch (_: Exception) {
                    rawPath
                }

                var contentLength = 0
                var headerLine = reader.readLine()
                while (!headerLine.isNullOrEmpty()) {
                    if (headerLine.startsWith("Content-Length:", ignoreCase = true)) {
                        contentLength = headerLine.substringAfter(":").trim().toIntOrNull() ?: 0
                    }
                    headerLine = reader.readLine()
                }

                if (contentLength > 0 && contentLength <= 256 * 1024) {
                    val buf = CharArray(contentLength)
                    var totalRead = 0
                    while (totalRead < contentLength) {
                        val n = reader.read(buf, totalRead, contentLength - totalRead)
                        if (n <= 0) break
                        totalRead += n
                    }
                }

                val payload = resolveResponse(decodedPath)
                writeResponse(socket.getOutputStream(), payload)

                val stamp = synchronized(logDateFormat) { logDateFormat.format(Date()) }
                onRequestLog("$remoteIp - - [$stamp] \"$method $rawTarget HTTP/1.1\" ${payload.statusCode} -")
            } catch (_: Exception) {
            }
        }
    }

    private fun resolveResponse(path: String): HttpResponsePayload {
        val normalizedPath = if (path.length > 1 && path.endsWith("/")) path.dropLast(1) else path
        customRoutes[path]?.let { return it }
        customRoutes[normalizedPath]?.let { return it }
        if (path == "/" && customRoutes.containsKey("/index")) {
            customRoutes["/index"]?.let { return it }
        }

        val cleanRelative = path.trimStart('/').replace("..", "")

        // Check static/ subfolder (Flask convention)
        if (cleanRelative.startsWith("static/")) {
            val staticFile = File(rootDir, cleanRelative)
            if (staticFile.isFile && staticFile.canRead()) {
                return HttpResponsePayload(
                    statusCode = 200,
                    statusText = "OK",
                    contentType = guessMimeType(staticFile.name),
                    bodyBytes = staticFile.readBytes()
                )
            }
        }

        val target = if (cleanRelative.isEmpty()) {
            val indexHtml = File(rootDir, "index.html")
            if (indexHtml.exists()) indexHtml else rootDir
        } else {
            File(rootDir, cleanRelative)
        }

        val canonicalRoot = rootDir.canonicalPath
        val canonicalTarget = try {
            target.canonicalPath
        } catch (_: Exception) {
            return notFoundPayload(path)
        }
        if (!canonicalTarget.startsWith(canonicalRoot)) {
            return HttpResponsePayload(
                statusCode = 403,
                statusText = "Forbidden",
                bodyBytes = "<h1>403 Forbidden</h1>".toByteArray()
            )
        }

        if (target.isFile && target.canRead()) {
            return HttpResponsePayload(
                statusCode = 200,
                statusText = "OK",
                contentType = guessMimeType(target.name),
                bodyBytes = target.readBytes()
            )
        }

        if (target.isDirectory) {
            val indexFile = File(target, "index.html")
            if (indexFile.isFile) {
                return HttpResponsePayload(
                    statusCode = 200,
                    statusText = "OK",
                    contentType = "text/html; charset=utf-8",
                    bodyBytes = indexFile.readBytes()
                )
            }
            return HttpResponsePayload(
                statusCode = 200,
                statusText = "OK",
                contentType = "text/html; charset=utf-8",
                bodyBytes = buildDirectoryListingHtml(path, target).toByteArray()
            )
        }

        return notFoundPayload(path)
    }

    private fun writeResponse(out: OutputStream, payload: HttpResponsePayload) {
        val header = buildString {
            append("HTTP/1.1 ${payload.statusCode} ${payload.statusText}\r\n")
            append("Content-Type: ${payload.contentType}\r\n")
            append("Content-Length: ${payload.bodyBytes.size}\r\n")
            append("Server: SCX-Termux-HTTP/1.1\r\n")
            append("Access-Control-Allow-Origin: *\r\n")
            append("Access-Control-Allow-Methods: GET, POST, PUT, DELETE, OPTIONS\r\n")
            append("Cache-Control: no-cache\r\n")
            append("Connection: close\r\n\r\n")
        }
        out.write(header.toByteArray(Charsets.UTF_8))
        out.write(payload.bodyBytes)
        out.flush()
    }

    private fun notFoundPayload(path: String): HttpResponsePayload {
        val html = """
            <!DOCTYPE html>
            <html><head><meta charset="utf-8"><title>404 Not Found</title>
            <style>body{background:#070A10;color:#E2E8F0;font-family:monospace;padding:32px;}
            h1{color:#FF4D6D;}code{color:#00E5FF;}</style></head>
            <body><h1>404 Not Found</h1><p>Path <code>$path</code> was not found on port $port.</p></body></html>
        """.trimIndent()
        return HttpResponsePayload(404, "Not Found", "text/html; charset=utf-8", html.toByteArray())
    }

    private fun buildDirectoryListingHtml(requestPath: String, dir: File): String {
        val entries = dir.listFiles()
            ?.filterNot { it.name.startsWith(".") }
            ?.sortedWith(compareByDescending<File> { it.isDirectory }.thenBy { it.name.lowercase(Locale.US) })
            .orEmpty()
        val itemsHtml = if (entries.isEmpty()) {
            """<li style="color:#64748B;">Directory is empty. Create index.html with nano index.html</li>"""
        } else {
            entries.joinToString("\n") { file ->
                val slash = if (file.isDirectory) "/" else ""
                val hrefPrefix = if (requestPath.endsWith("/")) requestPath else "$requestPath/"
                val sizeLabel = if (file.isDirectory) "DIR" else "${file.length()} B"
                """<li><a href="$hrefPrefix${file.name}$slash">${file.name}$slash</a><span class="sz">$sizeLabel</span></li>"""
            }
        }
        return """
            <!DOCTYPE html>
            <html>
            <head>
              <meta charset="utf-8">
              <meta name="viewport" content="width=device-width,initial-scale=1">
              <title>Index of $requestPath</title>
              <style>
                body{background:#070A10;color:#E2E8F0;font-family:monospace;padding:20px;margin:0;}
                h2{color:#00E5FF;border-bottom:1px solid #1E2B42;padding-bottom:10px;}
                ul{list-style:none;padding:0;}
                li{display:flex;justify-content:space-between;padding:10px 12px;border-bottom:1px solid #111827;}
                a{color:#00E676;text-decoration:none;font-weight:bold;}
                .sz{color:#64748B;font-size:12px;}
              </style>
            </head>
            <body>
              <h2>Index of $requestPath (:$port)</h2>
              <ul>$itemsHtml</ul>
            </body>
            </html>
        """.trimIndent()
    }

    private fun guessMimeType(name: String): String {
        return when (name.substringAfterLast('.', "").lowercase(Locale.US)) {
            "html", "htm" -> "text/html; charset=utf-8"
            "css" -> "text/css; charset=utf-8"
            "js", "mjs" -> "application/javascript; charset=utf-8"
            "json" -> "application/json; charset=utf-8"
            "svg" -> "image/svg+xml"
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "gif" -> "image/gif"
            "webp" -> "image/webp"
            "ico" -> "image/x-icon"
            "txt", "py", "sh", "md", "log" -> "text/plain; charset=utf-8"
            else -> "application/octet-stream"
        }
    }

    companion object {
        fun detectDeviceLanIp(): String? {
            return try {
                val interfaces = NetworkInterface.getNetworkInterfaces() ?: return null
                while (interfaces.hasMoreElements()) {
                    val iface = interfaces.nextElement()
                    if (!iface.isUp || iface.isLoopback) continue
                    val addrs = iface.inetAddresses
                    while (addrs.hasMoreElements()) {
                        val addr = addrs.nextElement()
                        if (addr is Inet4Address && !addr.isLoopbackAddress) {
                            return addr.hostAddress
                        }
                    }
                }
                null
            } catch (_: Exception) {
                null
            }
        }
    }
}
