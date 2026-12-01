package jp.wasemoo.app

object Moodle {
    const val HOST = "wsdmoodle.waseda.jp"
    const val BASE = "https://$HOST"
    const val HOME = "$BASE/my/"
    const val COURSES = "$BASE/my/courses.php"
    const val NOTIFICATIONS = "$BASE/message/output/popup/notifications.php"
}

/** どのホストをアプリ内で開き、どこにパスワードを入力してよいかの判定 */
object Hosts {
    private val microsoftLogin = setOf(
        "login.microsoftonline.com",
        "login.microsoft.com",
        "login.live.com",
        "device.login.microsoftonline.com",
        "autologon.microsoftazuread-sso.com",
        "account.activedirectory.windowsazure.com",
        "mysignins.microsoft.com",
    )

    fun isMoodle(host: String?) = host == Moodle.HOST

    fun isWaseda(host: String?) = host != null && (host == "waseda.jp" || host.endsWith(".waseda.jp"))

    /** アプリ内で表示し続けるホスト（それ以外はタップ時に外部ブラウザで開く） */
    fun isInternal(host: String?) = isWaseda(host) || host in microsoftLogin

    /** ID・パスワードを自動入力してよいホスト */
    fun isCredentialHost(host: String?) =
        isWaseda(host) || host == "login.microsoftonline.com" || host == "login.microsoft.com"
}
