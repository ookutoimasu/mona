package com.example.cast

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.media.MediaMetadataRetriever
import android.net.ConnectivityManager
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.core.content.ContextCompat
import com.example.R
import com.example.data.db.TrackEntity
import com.example.data.drive.GoogleDriveAuthManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Lightweight embedded HTTP/1.1 media & artwork server for Google Cast and UPnP/DLNA TVs.
 *
 * - Runs ONLY while a TV/Cast session is active; stops immediately on disconnect.
 * - Protected by a random per-session URL token.
 * - Full HTTP Range (206 Partial Content / Accept-Ranges: bytes) + HEAD + CORS + DLNA headers.
 * - Streams local SAF / offline files directly from disk and proxies cloud-only Google Drive
 *   tracks transparently with a live Authorization: Bearer token.
 * - Automatically serves high-res JPEG album art (/art/<trackId>) with monochrome Mona vinyl fallback.
 */
class LocalCastHttpServer(
    private val context: Context,
    private val trackLookup: (String) -> TrackEntity?,
) {
    private val authManager = GoogleDriveAuthManager.getInstance(context)
    private val okHttp = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val extraTracks = ConcurrentHashMap<String, TrackEntity>()

    @Volatile
    var connectStateProvider: (() -> String)? = null

    @Volatile
    var connectCommandHandler: ((String) -> Boolean)? = null

    private val activeOwners = ConcurrentHashMap.newKeySet<String>()

    @Volatile
    private var serverSocket: ServerSocket? = null

    @Volatile
    private var serverScope: CoroutineScope? = null

    @Volatile
    private var acceptJob: Job? = null

    @Volatile
    var sessionToken: String = ""
        private set

    @Volatile
    var boundPort: Int = 0
        private set

    @Volatile
    var hostIp: String = ""
        private set

    @Volatile
    private var fallbackArtworkBytes: ByteArray? = null

    val isRunning: Boolean
        get() = serverSocket?.isClosed == false && boundPort > 0 && hostIp.isNotBlank()

    @Synchronized
    fun start(): Boolean {
        val ip = resolveLocalWifiIpAddress(context) ?: return false
        if (isRunning && hostIp == ip) return true

        stop()

        return runCatching {
            val socket = ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(InetAddress.getByName("0.0.0.0"), 0), 32)
            }
            serverSocket = socket
            boundPort = socket.localPort
            hostIp = ip
            sessionToken = UUID.randomUUID().toString().replace("-", "").take(16)

            val exceptionHandler = CoroutineExceptionHandler { _, _ -> }
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + exceptionHandler)
            serverScope = scope
            acceptJob = scope.launch {
                while (isActive && !socket.isClosed) {
                    val client = try {
                        socket.accept()
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: Throwable) {
                        if (socket.isClosed || !isActive) break else continue
                    }
                    scope.launch {
                        try {
                            handleClient(client)
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (_: Throwable) {
                            // TV/DLNA clients frequently close HTTP probe connections early (Broken pipe / ECONNRESET)
                        } finally {
                            runCatching { client.close() }
                        }
                    }
                }
            }
            true
        }.getOrElse {
            stop()
            false
        }
    }

    @Synchronized
    fun acquire(owner: String): Boolean {
        val started = start()
        if (started) {
            activeOwners.add(owner)
        }
        return started
    }

    @Synchronized
    fun release(owner: String) {
        activeOwners.remove(owner)
        if (activeOwners.isEmpty()) {
            stop()
        }
    }

    @Synchronized
    fun forceStop() {
        activeOwners.clear()
        stop()
    }

    @Synchronized
    fun stop() {
        acceptJob?.cancel()
        acceptJob = null
        runCatching { serverSocket?.close() }
        serverSocket = null
        serverScope?.cancel()
        serverScope = null
        boundPort = 0
        sessionToken = ""
        extraTracks.clear()
        activeOwners.clear()
    }

    fun registerTrack(track: TrackEntity) {
        extraTracks[track.id] = track
    }

    fun audioUrl(track: TrackEntity): String? {
        if (!isRunning) return null
        registerTrack(track)
        val encoded = URLEncoder.encode(track.id, "UTF-8")
        return "http://$hostIp:$boundPort/$sessionToken/audio/$encoded"
    }

    fun artworkUrl(track: TrackEntity): String? {
        if (!isRunning) return null
        registerTrack(track)
        val encoded = URLEncoder.encode(track.id, "UTF-8")
        return "http://$hostIp:$boundPort/$sessionToken/art/$encoded"
    }

    private suspend fun handleClient(socket: Socket) {
        socket.use { client ->
            client.soTimeout = 20_000
            val input = BufferedInputStream(client.getInputStream())
            val output = BufferedOutputStream(client.getOutputStream())

            val requestLine = readAsciiLine(input) ?: return
            val parts = requestLine.trim().split(" ")
            if (parts.size < 2) return
            val method = parts[0].uppercase(Locale.US)
            val rawPath = parts[1].substringBefore("?")

            val headers = mutableMapOf<String, String>()
            while (true) {
                val line = readAsciiLine(input) ?: break
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon > 0) {
                    val key = line.substring(0, colon).trim().lowercase(Locale.US)
                    val value = line.substring(colon + 1).trim()
                    headers[key] = value
                }
            }

            if (method == "OPTIONS") {
                writeSimpleResponse(output, 204, "No Content", extraHeaders = corsHeaders())
                return
            }

            if (method != "GET" && method != "HEAD" && method != "POST") {
                writeSimpleResponse(output, 405, "Method Not Allowed")
                return
            }

            val segments = rawPath.trimStart('/').split('/')
            if (segments.size < 3 || segments[0] != sessionToken) {
                writeSimpleResponse(output, 403, "Forbidden")
                return
            }

            val route = segments[1]

            // Mona Connect LAN peer endpoints: /<token>/connect/state & /<token>/connect/command
            if (route == "connect") {
                val action = segments[2]
                when {
                    action == "state" && method == "GET" -> {
                        val json = connectStateProvider?.invoke()
                        if (json == null) {
                            writeSimpleResponse(output, 503, "Service Unavailable")
                        } else {
                            writeJsonResponse(output, 200, "OK", json)
                        }
                        return
                    }
                    action == "command" && method == "POST" -> {
                        val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
                        if (contentLength <= 0 || contentLength > 262_144) {
                            writeSimpleResponse(output, 400, "Bad Request")
                            return
                        }
                        val bodyBytes = readExactBytes(input, contentLength)
                        val bodyText = bodyBytes.toString(Charsets.UTF_8)
                        val accepted = connectCommandHandler?.invoke(bodyText) == true
                        if (accepted) {
                            writeJsonResponse(output, 200, "OK", """{"ok":true}""")
                        } else {
                            writeJsonResponse(output, 400, "Bad Request", """{"ok":false}""")
                        }
                        return
                    }
                    else -> {
                        writeSimpleResponse(output, 404, "Not Found")
                        return
                    }
                }
            }

            if (method != "GET" && method != "HEAD") {
                writeSimpleResponse(output, 405, "Method Not Allowed")
                return
            }

            val trackId = runCatching { URLDecoder.decode(segments[2], "UTF-8") }.getOrElse { segments[2] }
            val track = extraTracks[trackId] ?: trackLookup(trackId)
            if (track == null) {
                writeSimpleResponse(output, 404, "Not Found")
                return
            }

            val isHead = method == "HEAD"
            val rangeHeader = headers["range"]

            when (route) {
                "audio" -> serveAudio(track, rangeHeader, isHead, output)
                "art" -> serveArtwork(track, isHead, output)
                else -> writeSimpleResponse(output, 404, "Not Found")
            }
        }
    }

    private fun readExactBytes(input: InputStream, length: Int): ByteArray {
        val buf = ByteArray(length)
        var offset = 0
        while (offset < length) {
            val read = input.read(buf, offset, length - offset)
            if (read <= 0) break
            offset += read
        }
        return if (offset == length) buf else buf.copyOf(offset)
    }

    private fun writeJsonResponse(
        output: OutputStream,
        statusCode: Int,
        reason: String,
        jsonBody: String,
    ) {
        val bytes = jsonBody.toByteArray(Charsets.UTF_8)
        val sb = StringBuilder()
        sb.append("HTTP/1.1 ").append(statusCode).append(' ').append(reason).append("\r\n")
        sb.append("Content-Type: application/json; charset=utf-8\r\n")
        sb.append("Content-Length: ").append(bytes.size).append("\r\n")
        sb.append("Cache-Control: no-store\r\n")
        sb.append("Connection: close\r\n")
        corsHeaders().forEach { (k, v) ->
            sb.append(k).append(": ").append(v).append("\r\n")
        }
        sb.append("\r\n")
        output.write(sb.toString().toByteArray(Charsets.ISO_8859_1))
        output.write(bytes)
        output.flush()
    }

    private suspend fun serveAudio(
        track: TrackEntity,
        rangeHeader: String?,
        isHead: Boolean,
        output: OutputStream,
    ) {
        val mimeType = resolveMimeType(track)

        // 1. Offline cache or local file:// path
        val cachedFile = track.localCachePath?.takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.exists() && it.canRead() }
        if (cachedFile != null) {
            serveLocalFile(cachedFile, mimeType, rangeHeader, isHead, output)
            return
        }

        if (track.sourceUri.startsWith("file://")) {
            val file = Uri.parse(track.sourceUri).path?.let(::File)
            if (file != null && file.exists() && file.canRead()) {
                serveLocalFile(file, mimeType, rangeHeader, isHead, output)
                return
            }
        }

        // 2. Cloud-only Google Drive track -> transparent HTTP Range proxy with Bearer token
        if (track.isCloudOnly && !track.driveFileId.isNullOrBlank()) {
            serveGoogleDriveProxy(track.driveFileId, mimeType, rangeHeader, isHead, output)
            return
        }

        // 3. Local Android SAF content:// URI
        if (track.sourceUri.startsWith("content://")) {
            serveContentUri(Uri.parse(track.sourceUri), track.fileSizeBytes, mimeType, rangeHeader, isHead, output)
            return
        }

        writeSimpleResponse(output, 404, "Not Found")
    }

    private fun serveLocalFile(
        file: File,
        mimeType: String,
        rangeHeader: String?,
        isHead: Boolean,
        output: OutputStream,
    ) {
        val totalLength = file.length()
        if (totalLength <= 0L) {
            writeSimpleResponse(output, 404, "Not Found")
            return
        }
        val range = parseByteRange(rangeHeader, totalLength)
        if (rangeHeader != null && range == null) {
            writeSimpleResponse(
                output,
                416,
                "Range Not Satisfiable",
                extraHeaders = mapOf("Content-Range" to "bytes */$totalLength"),
            )
            return
        }

        val start = range?.first ?: 0L
        val end = range?.second ?: (totalLength - 1L)
        val contentLength = (end - start + 1L).coerceAtLeast(0L)

        writeAudioHeaders(
            output = output,
            statusCode = if (range != null) 206 else 200,
            statusText = if (range != null) "Partial Content" else "OK",
            mimeType = mimeType,
            contentLength = contentLength,
            contentRange = if (range != null) "bytes $start-$end/$totalLength" else null,
        )
        if (isHead) {
            output.flush()
            return
        }

        FileInputStream(file).use { fis ->
            if (start > 0L) {
                fis.channel.position(start)
            }
            copyExactBytes(fis, output, contentLength)
        }
        output.flush()
    }

    private fun serveContentUri(
        uri: Uri,
        knownSizeBytes: Long,
        mimeType: String,
        rangeHeader: String?,
        isHead: Boolean,
        output: OutputStream,
    ) {
        val pfd: ParcelFileDescriptor? = runCatching {
            context.contentResolver.openFileDescriptor(uri, "r")
        }.getOrNull()

        if (pfd != null) {
            pfd.use { descriptor ->
                val totalLength = descriptor.statSize.takeIf { it > 0L } ?: knownSizeBytes
                if (totalLength > 0L) {
                    val range = parseByteRange(rangeHeader, totalLength)
                    if (rangeHeader != null && range == null) {
                        writeSimpleResponse(
                            output,
                            416,
                            "Range Not Satisfiable",
                            extraHeaders = mapOf("Content-Range" to "bytes */$totalLength"),
                        )
                        return
                    }
                    val start = range?.first ?: 0L
                    val end = range?.second ?: (totalLength - 1L)
                    val contentLength = (end - start + 1L).coerceAtLeast(0L)

                    writeAudioHeaders(
                        output = output,
                        statusCode = if (range != null) 206 else 200,
                        statusText = if (range != null) "Partial Content" else "OK",
                        mimeType = mimeType,
                        contentLength = contentLength,
                        contentRange = if (range != null) "bytes $start-$end/$totalLength" else null,
                    )
                    if (isHead) {
                        output.flush()
                        return
                    }

                    FileInputStream(descriptor.fileDescriptor).use { fis ->
                        if (start > 0L) {
                            runCatching { fis.channel.position(start) }.onFailure {
                                skipBytesFully(fis, start)
                            }
                        }
                        copyExactBytes(fis, output, contentLength)
                    }
                    output.flush()
                    return
                }
            }
        }

        // Fallback for streams whose size is unknown
        val stream = runCatching { context.contentResolver.openInputStream(uri) }.getOrNull()
        if (stream == null) {
            writeSimpleResponse(output, 404, "Not Found")
            return
        }
        stream.use { input ->
            writeAudioHeaders(
                output = output,
                statusCode = 200,
                statusText = "OK",
                mimeType = mimeType,
                contentLength = null,
                contentRange = null,
            )
            if (!isHead) {
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    output.write(buffer, 0, read)
                }
            }
            output.flush()
        }
    }

    private suspend fun serveGoogleDriveProxy(
        driveFileId: String,
        mimeType: String,
        rangeHeader: String?,
        isHead: Boolean,
        output: OutputStream,
    ) {
        val token = authManager.getValidAccessToken()
        if (token.isNullOrBlank()) {
            writeSimpleResponse(output, 401, "Unauthorized")
            return
        }

        val driveUrl = "https://www.googleapis.com/drive/v3/files/$driveFileId?alt=media"
        val reqBuilder = Request.Builder()
            .url(driveUrl)
            .header("Authorization", "Bearer $token")

        if (isHead) {
            // Google Drive ?alt=media handles bytes=0-0 cleanly to discover total size without downloading the file
            reqBuilder.header("Range", "bytes=0-0")
        } else if (!rangeHeader.isNullOrBlank()) {
            reqBuilder.header("Range", rangeHeader)
        }

        val response = runCatching { okHttp.newCall(reqBuilder.build()).execute() }.getOrNull()
        if (response == null) {
            writeSimpleResponse(output, 502, "Bad Gateway")
            return
        }

        response.use { upstream ->
            if (!upstream.isSuccessful && upstream.code != 206) {
                writeSimpleResponse(output, upstream.code, upstream.message.ifBlank { "Upstream Error" })
                return
            }

            if (isHead) {
                val upstreamRange = upstream.header("Content-Range")
                val totalSize = upstreamRange?.substringAfterLast('/')?.toLongOrNull()
                    ?: upstream.header("Content-Length")?.toLongOrNull()
                writeAudioHeaders(
                    output = output,
                    statusCode = 200,
                    statusText = "OK",
                    mimeType = mimeType,
                    contentLength = totalSize,
                    contentRange = null,
                )
                output.flush()
                return
            }

            val upstreamLength = upstream.header("Content-Length")?.toLongOrNull()
            val upstreamRange = upstream.header("Content-Range")
            val statusCode = if (upstream.code == 206) 206 else 200
            val statusText = if (statusCode == 206) "Partial Content" else "OK"

            writeAudioHeaders(
                output = output,
                statusCode = statusCode,
                statusText = statusText,
                mimeType = mimeType,
                contentLength = upstreamLength,
                contentRange = upstreamRange,
            )

            val bodyStream = upstream.body?.byteStream() ?: run {
                output.flush()
                return
            }
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = bodyStream.read(buffer)
                if (read <= 0) break
                output.write(buffer, 0, read)
            }
            output.flush()
        }
    }

    private fun serveArtwork(
        track: TrackEntity,
        isHead: Boolean,
        output: OutputStream,
    ) {
        val artBytes = loadTrackArtworkBytes(track) ?: getOrCreateFallbackMonaArtwork()
        val mime = if (artBytes.size >= 4 &&
            artBytes[0] == 0x89.toByte() &&
            artBytes[1] == 0x50.toByte() &&
            artBytes[2] == 0x4E.toByte() &&
            artBytes[3] == 0x47.toByte()
        ) {
            "image/png"
        } else {
            "image/jpeg"
        }

        val headerText = buildString {
            append("HTTP/1.1 200 OK\r\n")
            append("Content-Type: $mime\r\n")
            append("Content-Length: ${artBytes.size}\r\n")
            append("Cache-Control: public, max-age=3600\r\n")
            append("Accept-Ranges: bytes\r\n")
            append("Access-Control-Allow-Origin: *\r\n")
            append("Connection: close\r\n\r\n")
        }
        output.write(headerText.toByteArray(Charsets.US_ASCII))
        if (!isHead) {
            output.write(artBytes)
        }
        output.flush()
    }

    private fun loadTrackArtworkBytes(track: TrackEntity): ByteArray? {
        val coverFile = track.coverPath?.takeIf { it.isNotBlank() }?.let(::File)
        if (coverFile != null && coverFile.exists() && coverFile.length() > 0L) {
            return runCatching { coverFile.readBytes() }.getOrNull()
        }

        // Try embedded art for local tracks if coverPath isn't cached yet
        if (!track.isCloudOnly && track.sourceUri.isNotBlank()) {
            val retriever = MediaMetadataRetriever()
            return runCatching {
                if (track.sourceUri.startsWith("content://")) {
                    retriever.setDataSource(context, Uri.parse(track.sourceUri))
                } else if (track.sourceUri.startsWith("file://")) {
                    retriever.setDataSource(Uri.parse(track.sourceUri).path)
                }
                retriever.embeddedPicture
            }.getOrNull().also {
                runCatching { retriever.release() }
            }
        }
        return null
    }

    private fun getOrCreateFallbackMonaArtwork(): ByteArray {
        fallbackArtworkBytes?.let { return it }
        val size = 512
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(AndroidColor.parseColor("#09090B"))

        val drawable = ContextCompat.getDrawable(context, R.drawable.ic_launcher_foreground)
        if (drawable != null) {
            drawable.setBounds(0, 0, size, size)
            drawable.draw(canvas)
        }

        val baos = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 92, baos)
        bitmap.recycle()
        return baos.toByteArray().also { fallbackArtworkBytes = it }
    }

    private fun writeAudioHeaders(
        output: OutputStream,
        statusCode: Int,
        statusText: String,
        mimeType: String,
        contentLength: Long?,
        contentRange: String?,
    ) {
        val sb = StringBuilder()
        sb.append("HTTP/1.1 $statusCode $statusText\r\n")
        sb.append("Content-Type: $mimeType\r\n")
        if (contentLength != null && contentLength >= 0L) {
            sb.append("Content-Length: $contentLength\r\n")
        }
        if (!contentRange.isNullOrBlank()) {
            sb.append("Content-Range: $contentRange\r\n")
        }
        sb.append("Accept-Ranges: bytes\r\n")
        sb.append("transferMode.dlna.org: Streaming\r\n")
        sb.append("contentFeatures.dlna.org: DLNA.ORG_OP=01;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000\r\n")
        sb.append("Access-Control-Allow-Origin: *\r\n")
        sb.append("Access-Control-Allow-Headers: Range, Content-Type\r\n")
        sb.append("Access-Control-Expose-Headers: Content-Range, Content-Length, Accept-Ranges\r\n")
        sb.append("Connection: close\r\n\r\n")
        output.write(sb.toString().toByteArray(Charsets.US_ASCII))
    }

    private fun writeSimpleResponse(
        output: OutputStream,
        code: Int,
        reason: String,
        extraHeaders: Map<String, String> = emptyMap(),
    ) {
        val sb = StringBuilder()
        sb.append("HTTP/1.1 $code $reason\r\n")
        sb.append("Content-Length: 0\r\n")
        extraHeaders.forEach { (k, v) -> sb.append("$k: $v\r\n") }
        sb.append("Connection: close\r\n\r\n")
        output.write(sb.toString().toByteArray(Charsets.US_ASCII))
        output.flush()
    }

    private fun corsHeaders(): Map<String, String> = mapOf(
        "Access-Control-Allow-Origin" to "*",
        "Access-Control-Allow-Methods" to "GET, HEAD, OPTIONS",
        "Access-Control-Allow-Headers" to "Range, Content-Type",
        "Access-Control-Expose-Headers" to "Content-Range, Content-Length, Accept-Ranges",
    )

    private fun readAsciiLine(input: InputStream): String? {
        val baos = ByteArrayOutputStream()
        var b = input.read()
        if (b == -1) return null
        while (b != -1 && b != '\n'.code) {
            if (b != '\r'.code) baos.write(b)
            if (baos.size() > 8192) break
            b = input.read()
        }
        return baos.toString("US-ASCII")
    }

    private fun parseByteRange(rangeHeader: String?, totalLength: Long): Pair<Long, Long>? {
        if (rangeHeader.isNullOrBlank()) return null
        val trimmed = rangeHeader.trim()
        if (!trimmed.startsWith("bytes=", ignoreCase = true)) return null
        val spec = trimmed.substring(6).substringBefore(',').trim()
        val dash = spec.indexOf('-')
        if (dash < 0) return null
        val startPart = spec.substring(0, dash).trim()
        val endPart = spec.substring(dash + 1).trim()

        val start: Long
        val end: Long
        if (startPart.isEmpty()) {
            val suffix = endPart.toLongOrNull() ?: return null
            if (suffix <= 0L) return null
            start = (totalLength - suffix).coerceAtLeast(0L)
            end = totalLength - 1L
        } else {
            start = startPart.toLongOrNull() ?: return null
            end = if (endPart.isEmpty()) {
                totalLength - 1L
            } else {
                (endPart.toLongOrNull() ?: return null).coerceAtMost(totalLength - 1L)
            }
        }
        if (start < 0L || start >= totalLength || end < start) return null
        return start to end
    }

    private fun copyExactBytes(input: InputStream, output: OutputStream, bytesToCopy: Long) {
        val buffer = ByteArray(64 * 1024)
        var remaining = bytesToCopy
        while (remaining > 0L) {
            val toRead = minOf(buffer.size.toLong(), remaining).toInt()
            val read = input.read(buffer, 0, toRead)
            if (read <= 0) break
            output.write(buffer, 0, read)
            remaining -= read
        }
    }

    private fun skipBytesFully(input: InputStream, bytesToSkip: Long) {
        var remaining = bytesToSkip
        while (remaining > 0L) {
            val skipped = input.skip(remaining)
            if (skipped <= 0L) {
                if (input.read() == -1) break
                remaining -= 1L
            } else {
                remaining -= skipped
            }
        }
    }

    companion object {
        fun resolveMimeType(track: TrackEntity): String {
            val fmt = track.format.uppercase(Locale.US)
            val ext = track.fileName.substringAfterLast('.', "").lowercase(Locale.US)
            return when {
                ext == "opus" || fmt == "OPUS" -> "audio/opus"
                ext == "ogg" || ext == "oga" || fmt == "OGG" -> "audio/ogg"
                ext == "aac" || fmt == "AAC" -> "audio/aac"
                ext == "m4a" || ext == "mp4" || fmt.contains("M4A") || fmt.contains("MP4") -> "audio/mp4"
                ext == "flac" || fmt.contains("FLAC") -> "audio/flac"
                ext == "wav" || fmt.contains("WAV") -> "audio/wav"
                ext == "webm" || fmt == "WEBM" -> "audio/webm"
                ext == "mka" || fmt == "MKA" -> "audio/x-matroska"
                else -> "audio/mpeg"
            }
        }

        fun resolveLocalWifiIpAddress(context: Context): String? {
            // 1. Prefer active network LinkProperties IPv4 (modern Android 10–16+)
            runCatching {
                val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                val activeNetwork = cm?.activeNetwork
                val linkProps = if (activeNetwork != null) cm.getLinkProperties(activeNetwork) else null
                val ipv4 = linkProps?.linkAddresses
                    ?.map { it.address }
                    ?.firstOrNull { addr -> addr is Inet4Address && !addr.isLoopbackAddress && addr.isSiteLocalAddress }
                if (ipv4 != null) return ipv4.hostAddress
            }

            // 2. Fallback: enumerate NetworkInterfaces preferring wlan*
            return runCatching {
                val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                val candidates = mutableListOf<Pair<Int, String>>()
                for (ni in interfaces) {
                    if (!ni.isUp || ni.isLoopback || ni.isVirtual) continue
                    val name = ni.name.lowercase(Locale.US)
                    val priority = when {
                        name.startsWith("wlan") || name.startsWith("wifi") -> 0
                        name.startsWith("eth") || name.startsWith("en") -> 1
                        else -> 2
                    }
                    for (addr in ni.inetAddresses.toList()) {
                        if (addr is Inet4Address && !addr.isLoopbackAddress && addr.isSiteLocalAddress) {
                            addr.hostAddress?.let { candidates.add(priority to it) }
                        }
                    }
                }
                candidates.minByOrNull { it.first }?.second
            }.getOrNull()
        }
    }
}
