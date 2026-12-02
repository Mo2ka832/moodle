package jp.wasemoo.app

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.ViewGroup
import androidx.activity.result.contract.ActivityResultContracts
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.Slider
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout

class SettingsActivity : AppCompatActivity() {

    private lateinit var prefs: AppPrefs
    private lateinit var creds: CredentialStore
    private lateinit var autoWatchSwitch: MaterialSwitch
    private val notifPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        prefs = AppPrefs(this)
        creds = CredentialStore(this)

        findViewById<MaterialToolbar>(R.id.toolbar).setNavigationOnClickListener { finish() }

        val user = findViewById<TextInputEditText>(R.id.user)
        val pass = findViewById<TextInputEditText>(R.id.pass)
        val passLayout = findViewById<TextInputLayout>(R.id.pass_layout)
        val autoLogin = findViewById<MaterialSwitch>(R.id.auto_login)

        fun refreshCredUi() {
            user.setText(creds.user().orEmpty())
            pass.setText("")
            passLayout.helperText = if (creds.hasCredentials()) "保存済み（変更するときだけ入力）" else null
        }
        refreshCredUi()

        autoLogin.isChecked = prefs.autoLogin
        autoLogin.setOnCheckedChangeListener { _, checked ->
            prefs.autoLogin = checked
            prefs.bumpCredVersion()
        }

        findViewById<MaterialButton>(R.id.save).setOnClickListener {
            val u = user.text?.toString()?.trim().orEmpty()
            val newPass = pass.text?.toString().orEmpty()
            val p = newPass.ifEmpty { creds.load()?.second.orEmpty() }
            if (u.isEmpty() || p.isEmpty()) {
                toast("IDとパスワードを入力してください")
                return@setOnClickListener
            }
            creds.save(u, p)
            prefs.bumpCredVersion()
            refreshCredUi()
            toast("保存しました")
        }

        findViewById<MaterialButton>(R.id.clear_creds).setOnClickListener {
            creds.clear()
            prefs.bumpCredVersion()
            refreshCredUi()
            toast("削除しました")
        }

        val zoomLabel = findViewById<TextView>(R.id.zoom_label)
        val zoom = findViewById<Slider>(R.id.zoom)
        zoom.value = prefs.textZoom.coerceIn(70, 160).toFloat()
        zoomLabel.text = "文字サイズ: ${prefs.textZoom}%"
        zoom.addOnChangeListener { _, value, _ ->
            prefs.textZoom = value.toInt()
            zoomLabel.text = "文字サイズ: ${value.toInt()}%"
        }

        val simplify = findViewById<MaterialSwitch>(R.id.simplify)
        simplify.isChecked = prefs.simplify
        simplify.setOnCheckedChangeListener { _, checked ->
            prefs.simplify = checked
            prefs.requestReload()
        }

        findViewById<MaterialButton>(R.id.logout).setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setTitle("ログアウトしますか？")
                .setMessage("Moodle と Microsoft のログイン状態を消去します。保存したID・パスワードは残ります。")
                .setPositiveButton("ログアウト") { _, _ ->
                    CookieManager.getInstance().removeAllCookies { CookieManager.getInstance().flush() }
                    WebStorage.getInstance().deleteAllData()
                    prefs.bumpCredVersion()
                    prefs.requestReload()
                    toast("ログアウトしました")
                }
                .setNegativeButton("キャンセル", null)
                .show()
        }

        val store = AutoWatchStore(this)
        autoWatchSwitch = findViewById(R.id.auto_watch)
        autoWatchSwitch.isChecked = prefs.autoWatch
        autoWatchSwitch.setOnCheckedChangeListener { _, checked ->
            if (checked && !Settings.canDrawOverlays(this)) {
                autoWatchSwitch.isChecked = false
                MaterialAlertDialogBuilder(this)
                    .setTitle("許可が必要です")
                    .setMessage("自動視聴の小窓を表示するため、次の画面で「他のアプリの上に重ねて表示」をオンにしてください。戻ってきたらもう一度スイッチをオンにしてください。")
                    .setPositiveButton("設定を開く") { _, _ ->
                        startActivity(
                            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
                        )
                    }
                    .setNegativeButton("キャンセル", null)
                    .show()
                return@setOnCheckedChangeListener
            }
            if (checked && Build.VERSION.SDK_INT >= 33) notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            if (checked && !creds.hasCredentials()) toast("ID・パスワードを保存しておくと、ログインが切れても自動で再ログインします")
            prefs.autoWatch = checked
            AutoWatchScheduler.apply(this)
        }
        findViewById<MaterialButton>(R.id.auto_watch_now).setOnClickListener {
            if (!prefs.autoWatch) {
                toast("先に「自動視聴を有効にする」をオンにしてください")
                return@setOnClickListener
            }
            AutoWatchScheduler.runNow(this)
            toast("Wi-Fi接続中かつ充電中になると開始します")
        }
        findViewById<MaterialButton>(R.id.auto_watch_log).setOnClickListener {
            val tv = TextView(this).apply {
                text = store.logText()
                setTextIsSelectable(true)
                textSize = 12f
                setPadding(48, 24, 48, 24)
            }
            val scroll = android.widget.ScrollView(this).apply {
                addView(tv, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                post { fullScroll(android.view.View.FOCUS_DOWN) }
            }
            MaterialAlertDialogBuilder(this)
                .setTitle("自動視聴のログ")
                .setView(scroll)
                .setPositiveButton("閉じる", null)
                .setNeutralButton("ログを消去") { _, _ -> store.clearLog() }
                .show()
        }
        findViewById<MaterialButton>(R.id.auto_watch_reset).setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setMessage("視聴済み・スキップの記録を消去します。未完了の動画は再び自動視聴の対象になります。")
                .setPositiveButton("リセット") { _, _ -> store.resetHistory(); toast("リセットしました") }
                .setNegativeButton("キャンセル", null)
                .show()
        }

        val version = packageManager.getPackageInfo(packageName, 0).versionName
        findViewById<TextView>(R.id.version).text = "WaseMoo $version（非公式・個人用）"
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
}
