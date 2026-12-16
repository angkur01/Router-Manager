package com.example.routermanager

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.math.BigInteger
import java.net.InetSocketAddress
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

data class RouterClient(
    val mac: String,
    val ip: String?,
    val hostname: String?,
    val wireless: Boolean,
    val wifiAssociated: Boolean,
    val packetsSent: Long?,
    val packetsReceived: Long?
)

data class RouterSnapshot(
    val model: String?,
    val firmware: String?,
    val hardware: String?,
    val uptimeSeconds: Long?,
    val wanStatus: String?,
    val wifiEnabled: Boolean?,
    val ssid: String?,
    val channel: String?,
    val clients: List<RouterClient>,
    val warnings: List<String>
)

/**
 * Local TP-Link legacy CGI client for firmware exposing /cgi_gdpr.
 * The login handshake uses one persistent TCP connection, like the router UI.
 */
class TpLinkLegacyClient(
    private val host: String,
    private val username: String,
    private val password: String,
    private val timeoutMs: Int = 10_000
) {
    private data class Session(
        var cookie: String,
        val aesKey: String,
        val aesIv: String,
        val hash: String,
        val sequence: Long,
        val modulus: String,
        val exponent: String
    )

    private data class Action(
        val type: Int,
        val oid: String,
        val names: List<String>? = null,
        val values: Map<String, String>? = null,
        val stack: String = DEFAULT_STACK,
        val parentStack: String = DEFAULT_STACK
    )

    private data class Parsed(
        val ret: Int,
        val results: List<List<Map<String, String>>>
    )

    fun getSnapshot(): RouterSnapshot {
        val session = login()
        try {
            val actions = listOf(
                Action(1, "IGD_DEV_INFO", names = listOf("modelName", "softwareVersion", "hardwareVersion", "upTime")),
                Action(5, "LAN_HOST_ENTRY"),
                Action(5, "LAN_WLAN_ASSOC_DEV"),
                Action(5, "LAN_WLAN"),
                Action(5, "WAN_IP_CONN", names = listOf("enable", "connectionStatus", "externalIPAddress"))
            )

            val warnings = mutableListOf<String>()
            val rows = try {
                execute(session, actions).results
            } catch (_: Exception) {
                warnings += "Combined status read was unavailable; individual reads were attempted."
                actions.map { action ->
                    try {
                        execute(session, listOf(action)).results.firstOrNull().orEmpty()
                    } catch (error: Exception) {
                        warnings += action.oid + ": " + (error.message ?: "unavailable")
                        emptyList()
                    }
                }
            }

            val info = rows.getOrNull(0)?.firstOrNull().orEmpty()
            val leases = rows.getOrNull(1).orEmpty()
            val associated = rows.getOrNull(2).orEmpty()
            val radios = rows.getOrNull(3).orEmpty()
            val wan = rows.getOrNull(4)?.firstOrNull().orEmpty()

            val clients = linkedMapOf<String, MutableClient>()
            leases.forEach { row ->
                val mac = normalizeMac(row["MACAddress"]) ?: return@forEach
                clients[mac] = MutableClient(
                    mac,
                    row["IPAddress"]?.takeIf { it.isNotBlank() },
                    row["hostName"]?.takeIf { it.isNotBlank() && !it.equals("Unknown", true) },
                    row["X_TP_ConnType"] == "1",
                    false,
                    null,
                    null
                )
            }
            associated.forEach { row ->
                val mac = normalizeMac(row["associatedDeviceMACAddress"]) ?: return@forEach
                val current = clients[mac]
                if (current != null) {
                    current.wireless = true
                    current.wifiAssociated = true
                    current.packetsSent = row["X_TP_TotalPacketsSent"]?.toLongOrNull()
                    current.packetsReceived = row["X_TP_TotalPacketsReceived"]?.toLongOrNull()
                    if (current.hostname.isNullOrBlank()) {
                        current.hostname = row["X_TP_HostName"]?.takeIf { it.isNotBlank() }
                    }
                } else {
                    clients[mac] = MutableClient(
                        mac, null, row["X_TP_HostName"]?.takeIf { it.isNotBlank() },
                        true, true,
                        row["X_TP_TotalPacketsSent"]?.toLongOrNull(),
                        row["X_TP_TotalPacketsReceived"]?.toLongOrNull()
                    )
                }
            }

            val radio = radios.firstOrNull().orEmpty()
            if (info.isEmpty() && clients.isEmpty() && radio.isEmpty()) {
                warnings += "No router data was returned. Confirm the firmware and login details."
            }

            return RouterSnapshot(
                model = info["modelName"]?.takeIf { it.isNotBlank() },
                firmware = info["softwareVersion"]?.takeIf { it.isNotBlank() },
                hardware = info["hardwareVersion"]?.takeIf { it.isNotBlank() },
                uptimeSeconds = info["upTime"]?.toLongOrNull(),
                wanStatus = wan["connectionStatus"]?.takeIf { it.isNotBlank() },
                wifiEnabled = radio["enable"]?.let { asBoolean(it) },
                ssid = radio["SSID"]?.takeIf { it.isNotBlank() },
                channel = radio["channel"]?.takeIf { it.isNotBlank() },
                clients = clients.values.sortedBy { it.ip ?: "999.999.999.999" }.map {
                    RouterClient(it.mac, it.ip, it.hostname, it.wireless, it.wifiAssociated, it.packetsSent, it.packetsReceived)
                },
                warnings = warnings
            )
        } finally {
            logout(session)
        }
    }

    fun setWirelessEnabled(enabled: Boolean) {
        val session = login()
        try {
            val radios = execute(
                session,
                listOf(Action(5, "LAN_WLAN", names = listOf("enable", "SSID", "X_TP_Band", "name")))
            ).results.firstOrNull().orEmpty()
            val radio = radios.firstOrNull() ?: throw IOException("The router did not report a Wi-Fi radio.")
            execute(
                session,
                listOf(Action(
                    type = 2,
                    oid = "LAN_WLAN",
                    values = mapOf("enable" to if (enabled) "1" else "0"),
                    stack = radio["__stack"] ?: DEFAULT_STACK
                ))
            )
        } finally {
            logout(session)
        }
    }

    fun reboot() {
        val session = login()
        try {
            try {
                execute(session, listOf(Action(7, "ACT_REBOOT")))
            } catch (error: Exception) {
                val message = error.message.orEmpty().lowercase()
                if (!message.contains("socket") && !message.contains("reset") &&
                    !message.contains("timeout") && !message.contains("unreachable")) throw error
            }
        } finally {
            // Router reboot can invalidate the session before logout is possible.
        }
    }

    private data class MutableClient(
        val mac: String,
        var ip: String?,
        var hostname: String?,
        var wireless: Boolean,
        var wifiAssociated: Boolean,
        var packetsSent: Long?,
        var packetsReceived: Long?
    )

    private fun login(): Session {
        require(host.isNotBlank()) { "Router address is missing." }
        require(username.isNotBlank()) { "Router username is missing." }
        require(password.isNotEmpty()) { "Router password is missing." }

        val connection = PersistentHttp(host, timeoutMs)
        connection.open()
        try {
            connection.request("GET", "/")
            LOGIN_SCRIPTS.forEach { connection.request("GET", "/js/" + it) }

            val params = connection.request(
                "POST", "/cgi?8",
                "[/cgi/getParm#" + DEFAULT_STACK + "#" + DEFAULT_STACK + "]0,0\r\n",
                "text/plain"
            )
            if (params.status !in 200..299) {
                throw IOException("Router key exchange failed (HTTP " + params.status + ").")
            }

            val modulus = Regex("""var\s+nn\s*=\s*["']([^"']+)["']""")
                .find(params.body)?.groupValues?.get(1)
                ?: throw IOException("Router did not return a supported RSA key.")
            val exponent = Regex("""var\s+ee\s*=\s*["']([^"']+)["']""")
                .find(params.body)?.groupValues?.get(1)
                ?: throw IOException("Router did not return a supported RSA exponent.")
            val sequence = Regex("""var\s+seq\s*=\s*["']?(\d+)""")
                .find(params.body)?.groupValues?.get(1)?.toLongOrNull()
                ?: throw IOException("Router did not return a session sequence.")

            val session = Session(
                cookie = connection.cookie.orEmpty(),
                aesKey = randomDigits(16),
                aesIv = randomDigits(16),
                hash = md5(username + password),
                sequence = sequence,
                modulus = modulus,
                exponent = exponent
            )

            val loginAction = Action(
                8, "/cgi/login",
                values = mapOf("username" to username, "password" to password)
            )
            val body = encryptBody(buildPayload(listOf(loginAction)), session)
            val answer = connection.request("POST", "/cgi_gdpr", body, "text/plain")
            session.cookie = connection.cookie.orEmpty()
            if (answer.status !in 200..299 || session.cookie.isBlank()) {
                throw IOException("Router login was rejected (HTTP " + answer.status + "). Check the username and password.")
            }

            val result = parseResponse(decryptBody(answer.body, session), 1)
            if (result.ret != 0) {
                throw IOException("Router login failed (router code " + result.ret + ").")
            }
            connection.request("GET", "/mainFrame.htm")
            return session
        } finally {
            connection.close()
        }
    }

    private fun logout(session: Session) {
        try {
            execute(session, listOf(Action(8, "/cgi/logout")))
        } catch (_: Exception) {
            // Best-effort logout.
        }
    }

    private fun execute(session: Session, actions: List<Action>): Parsed {
        val body = encryptBody(buildPayload(actions), session)
        val response = requestOnce(host, "/cgi_gdpr", body, session.cookie, timeoutMs)
        response.cookie?.let { session.cookie = it }
        if (response.status !in 200..299) {
            throw IOException("Router request failed (HTTP " + response.status + ").")
        }
        val parsed = parseResponse(decryptBody(response.body, session), actions.size)
        if (parsed.ret != 0) {
            throw IOException("Router rejected the request (code " + parsed.ret + ").")
        }
        return parsed
    }

    private fun buildPayload(actions: List<Action>): String {
        val types = actions.joinToString("&") { it.type.toString() }
        val body = StringBuilder()
        actions.forEachIndexed { index, action ->
            val names = action.names ?: action.values?.keys?.toList().orEmpty()
            body.append("[")
                .append(action.oid).append("#")
                .append(action.stack).append("#")
                .append(action.parentStack).append("]")
                .append(index).append(",").append(names.size).append("\r\n")
            action.names?.forEach { body.append(it).append("\r\n") }
            action.values?.forEach { entry ->
                body.append(entry.key).append("=").append(entry.value).append("\r\n")
            }
        }
        return types + "\r\n" + body
    }

    private fun encryptBody(plainText: String, session: Session): String {
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(session.aesKey.toByteArray(Charsets.UTF_8), "AES"),
            IvParameterSpec(session.aesIv.toByteArray(Charsets.UTF_8))
        )
        val data = android.util.Base64.encodeToString(
            cipher.doFinal(plainText.toByteArray(Charsets.UTF_8)),
            android.util.Base64.NO_WRAP
        )
        val signatureText = "key=" + session.aesKey + "&iv=" + session.aesIv +
            "&h=" + session.hash + "&s=" + (session.sequence + data.length)
        val signature = rsaEncryptNoPadding(signatureText, session.modulus, session.exponent)
        return "sign=" + signature + "\r\ndata=" + data + "\r\n"
    }

    private fun decryptBody(encoded: String, session: Session): String {
        val compact = encoded.trim().replace("\r", "").replace("\n", "")
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            SecretKeySpec(session.aesKey.toByteArray(Charsets.UTF_8), "AES"),
            IvParameterSpec(session.aesIv.toByteArray(Charsets.UTF_8))
        )
        val decoded = android.util.Base64.decode(compact, android.util.Base64.DEFAULT)
        return cipher.doFinal(decoded).toString(Charsets.UTF_8)
    }

    private fun rsaEncryptNoPadding(text: String, modulusHex: String, exponentHex: String): String {
        val modulus = BigInteger(modulusHex, 16)
        val exponent = BigInteger(exponentHex, 16)
        val bytes = text.toByteArray(Charsets.UTF_8)
        val result = StringBuilder()
        var offset = 0
        while (offset < bytes.size) {
            val block = ByteArray(64)
            val count = minOf(64, bytes.size - offset)
            System.arraycopy(bytes, offset, block, 0, count)
            val encrypted = BigInteger(1, block).modPow(exponent, modulus).toString(16)
            result.append(encrypted.padStart(128, '0'))
            offset += 64
        }
        return result.toString()
    }

    private fun parseResponse(body: String, actionCount: Int): Parsed {
        val results = MutableList(actionCount) { mutableListOf<Map<String, String>>() }
        var current: MutableMap<String, String>? = null
        var currentStack = ""
        var returnCode = 0

        body.split('\n').forEach { raw ->
            val line = raw.removeSuffix("\r")
            if (line.isEmpty()) return@forEach
            if (line.startsWith("[")) {
                val close = line.indexOf(']')
                if (close < 0) return@forEach
                val stack = line.substring(1, close)
                val indexText = line.substring(close + 1)
                when (stack) {
                    "error" -> {
                        returnCode = indexText.toIntOrNull() ?: returnCode
                        current = null
                        currentStack = "error"
                    }
                    "cgi" -> {
                        current = null
                        currentStack = "cgi"
                    }
                    else -> {
                        currentStack = stack
                        val index = indexText.toIntOrNull()
                        if (index != null && index in results.indices) {
                            val entry = linkedMapOf("__stack" to stack)
                            results[index].add(entry)
                            current = entry
                        } else current = null
                    }
                }
            } else if (currentStack != "cgi" && currentStack != "error") {
                val target = current ?: return@forEach
                val separator = line.indexOf('=')
                if (separator > 0) {
                    target[line.substring(0, separator)] = line.substring(separator + 1)
                }
            }
        }
        return Parsed(returnCode, results)
    }

    private fun requestOnce(
        host: String,
        path: String,
        body: String,
        cookie: String,
        timeoutMs: Int
    ): HttpResponse {
        val connection = PersistentHttp(host, timeoutMs)
        connection.open()
        try {
            return connection.request(
                "POST", path, body, "text/plain",
                keepAlive = false,
                suppliedCookie = cookie
            )
        } finally {
            connection.close()
        }
    }

    private fun md5(value: String): String =
        MessageDigest.getInstance("MD5")
            .digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { byte -> "%02x".format(byte) }

    private fun randomDigits(length: Int): String {
        val random = SecureRandom()
        val output = StringBuilder()
        while (output.length < length) {
            output.append(random.nextInt(1_000_000_000).toString().padStart(9, '0'))
        }
        return output.substring(0, length)
    }

    private fun normalizeMac(value: String?): String? =
        value?.trim()?.replace('-', ':')?.uppercase()
            ?.takeIf { it.matches(Regex("""[0-9A-F]{2}(:[0-9A-F]{2}){5}""")) }

    private fun asBoolean(value: String): Boolean =
        value == "1" || value.equals("true", true) || value.equals("enabled", true)

    private data class HttpResponse(
        val status: Int,
        val headers: Map<String, String>,
        val body: String,
        val cookie: String?
    )

    private class PersistentHttp(private val host: String, private val timeoutMs: Int) {
        private var socket: Socket? = null
        private var input: BufferedInputStream? = null
        private var output: BufferedOutputStream? = null
        var cookie: String? = null
            private set

        fun open() {
            val opened = Socket()
            opened.connect(InetSocketAddress(host, 80), timeoutMs)
            opened.soTimeout = timeoutMs
            socket = opened
            input = BufferedInputStream(opened.getInputStream())
            output = BufferedOutputStream(opened.getOutputStream())
        }

        fun close() {
            try { socket?.close() } catch (_: Exception) {}
            socket = null
            input = null
            output = null
        }

        fun request(
            method: String,
            path: String,
            body: String? = null,
            contentType: String? = null,
            keepAlive: Boolean = true,
            suppliedCookie: String? = null
        ): HttpResponse {
            val source = input ?: throw IOException("Router connection is closed.")
            val sink = output ?: throw IOException("Router connection is closed.")
            val payload = body?.toByteArray(Charsets.UTF_8) ?: ByteArray(0)
            val headers = StringBuilder()
                .append(method).append(" ").append(path).append(" HTTP/1.1\r\n")
                .append("Host: ").append(host).append("\r\n")
                .append("User-Agent: ").append(USER_AGENT).append("\r\n")
                .append("Referer: http://").append(host).append("/\r\n")
                .append("Origin: http://").append(host).append("\r\n")
                .append("Connection: ").append(if (keepAlive) "keep-alive" else "close").append("\r\n")
            if (contentType != null) headers.append("Content-Type: ").append(contentType).append("\r\n")
            val activeCookie = suppliedCookie ?: cookie
            if (!activeCookie.isNullOrBlank()) headers.append("Cookie: ").append(activeCookie).append("\r\n")
            headers.append("Content-Length: ").append(payload.size).append("\r\n\r\n")
            sink.write(headers.toString().toByteArray(Charsets.ISO_8859_1))
            if (payload.isNotEmpty()) sink.write(payload)
            sink.flush()

            val statusLine = readLine(source)
            if (statusLine.isBlank()) throw IOException("Router closed the connection without a response.")
            val status = statusLine.split(' ').getOrNull(1)?.toIntOrNull()
                ?: throw IOException("Router returned an invalid HTTP response.")
            val responseHeaders = linkedMapOf<String, String>()
            while (true) {
                val line = readLine(source)
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon > 0) {
                    responseHeaders[line.substring(0, colon).trim().lowercase()] =
                        line.substring(colon + 1).trim()
                }
            }

            responseHeaders["set-cookie"]?.let { raw ->
                val match = Regex("""(?:^|[,;]\s*)JSESSIONID=([^;,\s]+)""", RegexOption.IGNORE_CASE).find(raw)
                if (match != null) {
                    val value = match.groupValues[1]
                    cookie = if (value == "deleted") null else "JSESSIONID=" + value
                }
            }

            val bytes = when {
                responseHeaders["transfer-encoding"]?.contains("chunked", true) == true ->
                    readChunked(source, status)
                responseHeaders["content-length"]?.toIntOrNull() != null ->
                    readExact(source, responseHeaders["content-length"]!!.toInt())
                !keepAlive -> readToEnd(source)
                else -> ByteArray(0)
            }
            return HttpResponse(status, responseHeaders, bytes.toString(Charsets.UTF_8), cookie)
        }

        private fun readLine(stream: BufferedInputStream): String {
            val bytes = ByteArrayOutputStream()
            while (true) {
                val next = stream.read()
                if (next == -1) {
                    if (bytes.size() == 0) return ""
                    break
                }
                if (next == 10) break
                bytes.write(next)
            }
            val data = bytes.toByteArray()
            val length = if (data.isNotEmpty() && data.last() == 13.toByte()) data.size - 1 else data.size
            return data.copyOf(length).toString(Charsets.ISO_8859_1)
        }

        private fun readExact(stream: BufferedInputStream, length: Int): ByteArray {
            val bytes = ByteArray(length)
            var offset = 0
            while (offset < length) {
                val count = stream.read(bytes, offset, length - offset)
                if (count < 0) throw IOException("Router response ended unexpectedly.")
                offset += count
            }
            return bytes
        }

        private fun readChunked(stream: BufferedInputStream, status: Int): ByteArray {
            val output = ByteArrayOutputStream()
            while (true) {
                // Some router firmwares insert empty lines or chunk extensions.
                var sizeLine = readLine(stream).trim()
                while (sizeLine.isEmpty()) sizeLine = readLine(stream).trim()
                val token = sizeLine.substringBefore(';').trim().removePrefix("0x").removePrefix("0X")
                val hex = Regex("^[0-9A-Fa-f]+").find(token)?.value
                    ?: run {
                        // WR841N V14 firmware sometimes advertises chunked transfer
                        // encoding on HTTP error pages but sends the body unchunked.
                        // Preserve the consumed first line and return the raw error
                        // body so the caller can report the real HTTP status.
                        if (status in 400..599) {
                            output.write(sizeLine.toByteArray(Charsets.ISO_8859_1))
                            output.write("\\r\\n".toByteArray(Charsets.ISO_8859_1))
                            output.write(readToEnd(stream))
                            return output.toByteArray()
                        }
                        throw IOException("Router sent an unreadable chunk header: " +
                            sizeLine.take(40).ifBlank { "<empty>" })
                    }
                val size = hex.toLongOrNull(16)
                    ?: throw IOException("Router sent an invalid chunk length.")
                if (size == 0L) {
                    // Consume optional trailer headers through the terminating blank line.
                    while (readLine(stream).isNotEmpty()) { /* trailer headers */ }
                    break
                }
                if (size > Int.MAX_VALUE) throw IOException("Router response chunk is too large.")
                output.write(readExact(stream, size.toInt()))
                // Consume the chunk delimiter, accepting CRLF and LF-only firmware responses.
                val first = stream.read()
                if (first == 13) {
                    val second = stream.read()
                    if (second != 10) throw IOException("Router sent a malformed chunk delimiter.")
                } else if (first != 10) {
                    throw IOException("Router sent a malformed chunk delimiter.")
                }
            }
            return output.toByteArray()
        }

        private fun readToEnd(stream: BufferedInputStream): ByteArray {
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(4096)
            while (true) {
                val count = try { stream.read(buffer) } catch (_: Exception) { -1 }
                if (count <= 0) break
                output.write(buffer, 0, count)
            }
            return output.toByteArray()
        }
    }

    companion object {
        private const val DEFAULT_STACK = "0,0,0,0,0,0"
        private const val USER_AGENT =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/133.0.0.0 Safari/537.36"
        private val LOGIN_SCRIPTS = listOf(
            "oid_str.js", "str.js", "err.js", "language.js", "root.js",
            "cryptoJS.min.js", "encrypt.js", "tpEncrypt.js", "lib.js"
        )
    }
}
