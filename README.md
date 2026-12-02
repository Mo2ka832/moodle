# WaseMoo — Waseda Moodle 用 Android アプリ（非公式・個人用）

OpenLMS アプリが使えなくなったため、WasedaMoodle（https://wsdmoodle.waseda.jp）を
スマホで快適に使うための個人用 Android アプリです。

## できること
- **自動ログイン**: Waseda ID とパスワードを端末内に暗号化保存し、ログイン画面で自動入力。
  Microsoft の「サインインの状態を維持しますか？」も自動で「はい」にするので、通常は再入力不要
- **ログイン状態の保持**: アプリを閉じてもログインが続く
- **下部タブ**: ホーム／コース／締切／通知／設定
- **締切一覧（ネイティブ画面）**: 課題の締切を日付ごとに表示、「あと◯時間」を色付きで表示
- **資料ダウンロード**: PDF 等は `Download/WaseMoo/` に保存して自動で開く
- **課題提出**: ファイル選択に対応
- **動画**: 動画のあるページに「速度」「全画面」「MP4保存」ボタンを表示
  - 速度は 0.75〜3倍。選んだ速度は次の動画にも自動で適用（iframe 内の H5P 等にも対応）
  - 全画面は横向き＋画面いっぱいに表示（プレーヤー自身の全画面ボタンも使用可能に）
  - MP4保存は `Download/WaseMoo/` に保存（ストリーミング形式 HLS は未対応）
- **メール内の Moodle リンク**をこのアプリで開ける
- 文字サイズ変更、引っ張って更新、フッター非表示などの表示調整

## インストール方法
1. スマホで このリポジトリの **Releases** を開く
2. 最新の `WaseMoo-◯◯.apk` をタップしてダウンロード
3. 「提供元不明のアプリ」のインストールを許可してインストール
4. 起動したら **設定タブ** で Waseda ID（例: `xxxx@akane.waseda.jp`）とパスワードを保存

> 二段階認証（Authenticator 等）が求められた場合は、その部分だけ手動で操作してください。

## 仕組み
- 画面は WebView で Moodle をそのまま表示（Cookie を永続化）
- 締切一覧は、Moodle の Web 画面自身が使う内部 AJAX
  （`core_calendar_get_action_events_by_timesort`）をログイン中のセッションで呼び出しています。
  モバイルアプリ用 API が無効でも動作します
- パスワードは Android Keystore の鍵で AES-GCM 暗号化し、`*.waseda.jp` と
  `login.microsoftonline.com` のログイン画面にだけ入力します

## ビルド
GitHub Actions が push のたびに APK をビルドし、Release に添付します。
ローカルでは Android Studio で開くか `./gradlew assembleDebug`。

### 上書き更新できるようにする（任意）
署名鍵を固定しないと、新しいビルドを入れる際にアンインストールが必要になることがあります。
固定するには、キーストアを作成し、リポジトリの Settings → Secrets に
`KEYSTORE_BASE64`（キーストアの base64）、`KEYSTORE_PASSWORD`、`KEY_ALIAS`、`KEY_PASSWORD` を登録してください。

## 注意
大学公式のアプリではありません。個人利用の範囲でお使いください。
