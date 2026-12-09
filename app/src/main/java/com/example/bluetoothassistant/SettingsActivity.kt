package com.example.bluetoothassistant

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.ArrayAdapter
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import com.example.bluetoothassistant.update.ReleaseInfo
import com.example.bluetoothassistant.update.UpdateChecker
import com.example.bluetoothassistant.update.VersionCompare
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import androidx.appcompat.app.AppCompatDelegate
import com.example.bluetoothassistant.base.BaseActivity
import com.example.bluetoothassistant.databinding.ActivitySettingsBinding
import com.example.bluetoothassistant.model.LineEnding
import com.example.bluetoothassistant.util.SettingsStore

/**
 * 设置中心：外观（主题模式 / 主题颜色）+ 蓝牙配置（默认换行 / HEX 日志 / 自动进终端）+ 关于
 */
class SettingsActivity : BaseActivity() {

    private lateinit var binding: ActivitySettingsBinding
    private val store by lazy { SettingsStore(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        initNightMode()
        initColorPicker()
        initLineEnding()
        initSwitches()
        binding.aboutVersion.text = BuildConfig.VERSION_NAME
        binding.btnCheckUpdate.setOnClickListener { checkForUpdate() }
    }

    /** 设置页显示一条短提示（无 FAB 的页面用 Snackbar） */
    private fun toast(msg: String) {
        Snackbar.make(binding.root, msg, Snackbar.LENGTH_LONG).show()
    }

    /** 检查更新：查询 GitHub 最新 Release，比版本号，弹窗询问是否下载安装 */
    private fun checkForUpdate() {
        binding.btnCheckUpdate.isEnabled = false
        lifecycleScope.launch {
            val release = runCatching { withContext(Dispatchers.IO) { UpdateChecker.fetchLatest() } }
                .onFailure { toast(getString(R.string.update_failed, it.message ?: "网络错误")) }
                .getOrNull()
            binding.btnCheckUpdate.isEnabled = true
            if (release == null) return@launch
            if (VersionCompare.compare(release.tag, BuildConfig.VERSION_NAME) <= 0) {
                toast(getString(R.string.update_latest))
                return@launch
            }
            MaterialAlertDialogBuilder(this@SettingsActivity)
                .setTitle(getString(R.string.update_found, release.tag, BuildConfig.VERSION_NAME))
                .setMessage(if (release.sha256Hex == null) release.apkName + "  " + getString(R.string.update_no_digest) else release.apkName)
                .setPositiveButton(R.string.update_download) { _, _ -> downloadAndInstall(release) }
                .setNegativeButton(R.string.update_cancel, null)
                .show()
        }
    }

    /** 下载后校验 SHA-256，再交给系统安装器 */
    private fun downloadAndInstall(release: ReleaseInfo) {
        lifecycleScope.launch {
            val dir = File(externalCacheDir ?: cacheDir, "updates").apply { mkdirs() }
            /* 每个版本一个文件名：避免任何旧文件被当成新包（1.4 曾被重复安装）。 */
            val apk = File(dir, "update-" + release.tag.replace('/', '_') + ".apk")
            apk.delete()
            try {
                withContext(Dispatchers.IO) { UpdateChecker.download(release, apk) }
            } catch (e: Exception) {
                apk.delete()
                toast(getString(R.string.update_failed, e.message ?: "下载失败"))
                return@launch
            }
            /* 装之前核对 APK 里真正的版本号，对不上就不装，并把实际版本告诉用户。 */
            val info = packageManager.getPackageArchiveInfo(apk.absolutePath, 0)
            val downloadedCode = info?.let {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) it.longVersionCode else @Suppress("DEPRECATION") it.versionCode.toLong()
            } ?: -1L
            if (downloadedCode <= BuildConfig.VERSION_CODE.toLong()) {
                apk.delete()
                toast(getString(R.string.update_wrong_file, info?.versionName ?: "?", BuildConfig.VERSION_NAME))
                return@launch
            }
            install(apk)
        }
    }

    private fun install(apk: File) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !packageManager.canRequestPackageInstalls()) {
            toast(getString(R.string.update_install_permission))
            startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName"))
            )
            return
        }
        val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", apk)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        startActivity(intent)
    }

    override fun onOptionsItemSelected(item: android.view.MenuItem): Boolean {
        if (item.itemId == android.R.id.home) {
            finish()
            return true
        }
        return super.onOptionsItemSelected(item)
    }

    private fun initNightMode() {
        val checkedId = when (store.nightMode) {
            AppCompatDelegate.MODE_NIGHT_NO -> binding.rbLight.id
            AppCompatDelegate.MODE_NIGHT_YES -> binding.rbDark.id
            else -> binding.rbSystem.id
        }
        binding.nightModeGroup.check(checkedId)
        binding.nightModeGroup.setOnCheckedChangeListener { _, id ->
            val mode = when (id) {
                binding.rbLight.id -> AppCompatDelegate.MODE_NIGHT_NO
                binding.rbDark.id -> AppCompatDelegate.MODE_NIGHT_YES
                else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
            }
            if (mode != store.nightMode) {
                store.nightMode = mode
                AppCompatDelegate.setDefaultNightMode(mode)
                recreate()
            }
        }
    }

    private fun initColorPicker() {
        val swatches = listOf(
            Pair(binding.colorBlue, 0),
            Pair(binding.colorGreen, 1),
            Pair(binding.colorPurple, 2),
            Pair(binding.colorOrange, 3)
        )
        swatches.forEach { sw ->
            val card = sw.first
            val index = sw.second
            card.isChecked = store.themeColor == index
            card.setOnClickListener {
                if (store.themeColor != index) {
                    store.themeColor = index
                    recreate()
                }
            }
        }
    }

    private fun initLineEnding() {
        val adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_item,
            LineEnding.entries.map { it.label }
        )
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        binding.lineEndingSpinner.adapter = adapter
        val current = runCatching { LineEnding.valueOf(store.defaultLineEnding) }
            .getOrDefault(LineEnding.NONE)
        binding.lineEndingSpinner.setSelection(LineEnding.entries.indexOf(current))
        binding.lineEndingSpinner.onItemSelectedListener =
            object : android.widget.AdapterView.OnItemSelectedListener {
                override fun onItemSelected(
                    parent: android.widget.AdapterView<*>?,
                    view: android.view.View?,
                    position: Int,
                    id: Long
                ) {
                    store.defaultLineEnding = LineEnding.entries[position].name
                }

                override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
            }
    }

    private fun initSwitches() {
        binding.swHex.isChecked = store.defaultHexDisplay
        binding.swHex.setOnCheckedChangeListener { _, checked ->
            store.defaultHexDisplay = checked
        }
        binding.swAutoTerminal.isChecked = store.autoOpenTerminal
        binding.swAutoTerminal.setOnCheckedChangeListener { _, checked ->
            store.autoOpenTerminal = checked
        }
        binding.swAutoSend.isChecked = store.autoSendEnabled
        binding.swAutoSend.setOnCheckedChangeListener { _, checked ->
            store.autoSendEnabled = checked
        }
        binding.swKeepScreen.isChecked = store.keepScreenOn
        binding.swKeepScreen.setOnCheckedChangeListener { _, checked ->
            store.keepScreenOn = checked
        }
        // 发送间隔
        val intervals = listOf(100, 200, 500, 1000, 2000)
        val intervalAdapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_item,
            intervals.map { "${it} ms" }
        )
        intervalAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        binding.intervalSpinner.adapter = intervalAdapter
        val currentIndex = intervals.indexOf(store.autoSendIntervalMs).coerceAtLeast(0)
        binding.intervalSpinner.setSelection(currentIndex)
        binding.intervalSpinner.onItemSelectedListener =
            object : android.widget.AdapterView.OnItemSelectedListener {
                override fun onItemSelected(
                    parent: android.widget.AdapterView<*>?,
                    view: android.view.View?,
                    position: Int,
                    id: Long
                ) {
                    store.autoSendIntervalMs = intervals[position]
                }

                override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
            }
    }
}
