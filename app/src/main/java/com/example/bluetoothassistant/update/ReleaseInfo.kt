package com.example.bluetoothassistant.update

import org.json.JSONObject

/**
 * 最新 GitHub Release 的关键信息：版本标签、APK 下载地址与 GitHub 提供的 SHA-256 摘要。
 * 纯 Kotlin（只依赖 org.json，JVM 与 Android 都有），便于单元测试。
 */
data class ReleaseInfo(
    val tag: String,
    val apkName: String,
    val apkUrl: String,
    val apkSize: Long,
    /** GitHub 返回的 "sha256:<hex>"，去掉前缀后为十六进制摘要；缺失时为 null */
    val sha256Hex: String?
) {
    companion object {
        /** 解析 /releases/latest 的 JSON；找不到 APK 资产时返回 null */
        fun parse(json: String): ReleaseInfo? {
            val root = JSONObject(json)
            val tag = root.optString("tag_name").takeIf { it.isNotBlank() } ?: return null
            val assets = root.optJSONArray("assets") ?: return null
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                val name = a.optString("name")
                if (!name.endsWith(".apk")) continue
                val digest = a.optString("digest", "")
                val hex = digest.removePrefix("sha256:").takeIf { digest.startsWith("sha256:") && it.length == 64 }
                return ReleaseInfo(
                    tag = tag,
                    apkName = name,
                    apkUrl = a.optString("browser_download_url"),
                    apkSize = a.optLong("size"),
                    sha256Hex = hex
                )
            }
            return null
        }
    }
}

/** 版本号比较："v1.10" > "1.9"；忽略前缀 v；逐段数字比较，缺失段按 0 */
object VersionCompare {
    fun parts(version: String): List<Int> =
        version.trim().removePrefix("v").removePrefix("V")
            .split('.', '-', '+')
            .map { it.takeWhile { c -> c.isDigit() }.toIntOrNull() ?: 0 }

    /** 正数：a 比 b 新；负数：a 比 b 旧；0：相同 */
    fun compare(a: String, b: String): Int {
        val pa = parts(a)
        val pb = parts(b)
        for (i in 0 until maxOf(pa.size, pb.size)) {
            val x = pa.getOrElse(i) { 0 }
            val y = pb.getOrElse(i) { 0 }
            if (x != y) return x.compareTo(y)
        }
        return 0
    }
}
