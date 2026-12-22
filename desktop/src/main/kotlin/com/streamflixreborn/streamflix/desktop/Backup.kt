package com.streamflixreborn.streamflix.desktop

import com.sun.net.httpserver.HttpExchange
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Serializable
data class BackupSaveRequest(val content: String)

@Serializable
data class BackupFileDto(val name: String, val path: String, val size: Long, val modified: Long)

@Serializable
data class BackupSaveResponse(val success: Boolean, val file: BackupFileDto? = null, val dir: String? = null, val error: String? = null)

// documents when it exists (onedrive can leave an empty stub there), else straight under the home folder
private fun backupsDir(): File {
    val configured = System.getenv("STREAMFLIX_BACKUPS_DIR")
    val dir = if (!configured.isNullOrBlank()) File(configured) else {
        val home = File(System.getProperty("user.home"))
        File(File(home, "Documents").takeIf { it.isDirectory } ?: home, "StreamFlix Backups")
    }
    dir.mkdirs()
    return dir
}

private fun File.toDto() = BackupFileDto(name, absolutePath, length(), lastModified())

private fun backupByName(name: String?): File? {
    if (name.isNullOrBlank() || name.contains('/') || name.contains('\\')) return null
    return File(backupsDir(), name).takeIf { it.isFile && it.extension.equals("json", ignoreCase = true) }
}

fun handleBackupSave(exchange: HttpExchange) {
    if (exchange.requestMethod != "POST") return sendJson(exchange, 405, """{"error":"POST required"}""")
    val body = exchange.requestBody.use { it.readBytes().decodeToString() }
    val request = runCatching { json.decodeFromString<BackupSaveRequest>(body) }.getOrNull()
        ?: return sendJson(exchange, 400, json.encodeToString(BackupSaveResponse(false, error = "invalid body")))
    val dir = backupsDir()
    val stamp = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.ROOT).format(Date())
    val file = File(dir, "streamflix-backup-$stamp.json")
    val written = runCatching { file.writeText(request.content) }
    if (written.isFailure) {
        DebugLog.error("backup", "couldn't write ${file.name}: ${written.exceptionOrNull()?.describe()}")
        return sendJson(exchange, 200, json.encodeToString(BackupSaveResponse(false, error = "write failed")))
    }
    DebugLog.success("backup", "saved ${file.name}")
    sendJson(exchange, 200, json.encodeToString(BackupSaveResponse(true, file.toDto(), dir.absolutePath)))
}

fun handleBackupList(exchange: HttpExchange) {
    val files = backupsDir().listFiles { f -> f.isFile && f.extension.equals("json", ignoreCase = true) }
        .orEmpty().sortedByDescending { it.lastModified() }.map { it.toDto() }
    sendJson(exchange, 200, json.encodeToString(files))
}

fun handleBackupRead(exchange: HttpExchange) {
    val file = backupByName(queryParams(exchange)["name"])
        ?: return sendJson(exchange, 404, """{"error":"not found"}""")
    val bytes = file.readBytes()
    exchange.responseHeaders.add("Content-Type", "application/json; charset=utf-8")
    exchange.sendResponseHeaders(200, bytes.size.toLong())
    exchange.responseBody.use { it.write(bytes) }
}

fun handleBackupOpenFolder(exchange: HttpExchange) {
    if (exchange.requestMethod != "POST") return sendJson(exchange, 405, """{"error":"POST required"}""")
    val dir = backupsDir()
    val os = System.getProperty("os.name").lowercase()
    val command = when {
        "win" in os -> listOf("explorer.exe", dir.absolutePath)
        else -> listOf("xdg-open", dir.absolutePath)
    }
    val started = runCatching { ProcessBuilder(command).start() }.isSuccess
    sendJson(exchange, 200, """{"success":$started}""")
}
