package com.example.bluetoothassistant.update

import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** 访问 GitHub 公开 API 与下载 APK（无需 token；带 User-Agent，GitHub 要求）。 */
object UpdateChecker {
    private const val REPO = "FZZZZZZZZZ19/Bluetooth-host-computer"
    private const val LATEST_API = "https://api.github.com/repos/$REPO/releases/latest"
    private const val USER_AGENT = "BluetoothSerialAssistant-updater"

    /** 查询最新 Release；网络错误或无 APK 时抛出异常由调用方处理 */
    fun fetchLatest(): ReleaseInfo {
        val conn = (URL(LATEST_API).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 15_000
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept", "application/vnd.github+json")
        }
        try {
            if (conn.responseCode != 200) error("GitHub 返回 ${conn.responseCode}")
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            return ReleaseInfo.parse(body) ?: error("最新版本没有 APK 文件")
        } finally {
            conn.disconnect()
        }
    }

    /** 下载 APK 到 [target]，并校验 SHA-256；摘要缺失时仅校验大小 */
    fun download(release: ReleaseInfo, target: File) {
        val conn = (URL(release.apkUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", USER_AGENT)
        }
        try {
            if (conn.responseCode != 200) error("下载失败：${conn.responseCode}")
            val digest = MessageDigest.getInstance("SHA-256")
            var total = 0L
            conn.inputStream.use { input ->
                target.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        digest.update(buf, 0, n)
                        total += n
                    }
                }
            }
            if (release.apkSize > 0 && total != release.apkSize) {
                target.delete()
                error("文件大小不符（应为 ${release.apkSize}，实际 $total）")
            }
            val hex = digest.digest().joinToString("") { "%02x".format(it) }
            if (release.sha256Hex != null && !hex.equals(release.sha256Hex, ignoreCase = true)) {
                target.delete()
                error("SHA-256 校验失败，已删除文件")
            }
        } finally {
            conn.disconnect()
        }
    }
}
