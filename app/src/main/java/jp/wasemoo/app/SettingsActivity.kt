package jp.wasemoo.app

import android.os.Bundle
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

        val version = packageManager.getPackageInfo(packageName, 0).versionName
        findViewById<TextView>(R.id.version).text = "WaseMoo $version（非公式・個人用）"
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
}
