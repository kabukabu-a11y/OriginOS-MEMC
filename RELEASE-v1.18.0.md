# OriginOS-MEMC v1.18.0 リリースノート案

<!-- 公開は本人の指示で2026-12-19中。GitHubリリース作成は親エージェントがクラウドブラウザで行う。
     開いたPR: 0件（2026-12-19確認）。
     注意: 署名済みAPKへの差し替えが済んでから添付すること（未署名は OriginOS-MEMC-1.18.0-unsigned.apk）。 -->

## 日本語

### グローバル版ゲームの名義変換（18件）
GameCubeのフレーム補間白名单は中国版のパッケージ名だけ登録されているゲームが多く、グローバル版では公式対応扱いにならないことがありました。v1.18.0では、グローバル名義から中国名義への変換テーブル（18件）を導入し、補間の書き込みとecosystemのswitchState書き換えを両方の名義に適用します。

対象: ゼンゼロ、崩壊：スターレイル、崩壊3rd（global/SEA/JP）、鳴潮、パニシング：グレイレイヴン、第五人格、Sky、ディアブロ イモータル、Minecraft、CoD Mobile、Arena Breakout、Eggy Party、League of Legends: Wild Rift、クラッシュ・ロワイヤル、ブーム・ビーチ、ヘイ・デイ

※原神のように両名義とも白名单入りのゲーム、白銀の城のようにどちらの名義も白名单にないゲームは変換対象外です。停止時は両名義とも元の値へ復元します。

### 前面アプリ検出方式の切替（既定はShizuku検出）
設定「起動・検出」で検出方式を選べるようになりました: **Shizuku（推奨・既定）** / ユーザー補助 / 自動（ユーザー補助優先）。

ユーザー補助を有効にするとPayPayなど一部のアプリが動かなくなることがあるため、既定をShizuku検出（dumpsysポーリング）に変更しています。Shizuku検出は反応が少し遅れます（開始まで最大約3秒）。ユーザー補助は即時反応しますが、対象アプリ側で問題が出る場合はShizukuへ切り替えてください。

### 端末調査ダンプ
診断カードに「端末調査ダンプ」を追加しました。端末の補間まわり（機種/OS/ビルド、gamecube配下の白名单ファイルと件数、Picassoスタック有無、ecosystem / memc_effectiveキーの有無、レイトレ（XPQ/light_track）関連キー、現在の補間値）を読み取り専用で調べ、ワンタップでコピーしてIssueに貼れるテキストにします。シリアル等の個人情報は含みません。効かない端末の報告に添付してもらえると切り分けが速くなります。

### 対象アプリ一覧の白名单表示
対象アプリごとにバッジで表示します: 「公式対応（白名单入り）」「名義変換で公式対応」「白名单外（名義変換あり）」「白名单外」。端末の白名单ファイルが読める場合は実ファイル基準、読めない場合は名義変換テーブルの有無だけを表示します。

### レイトレ強制トグル（実験的）
設定に「レイトレ強制（実験的・効く保証なし）」を追加しました（デフォルトOFF）。対象アプリをレイトレ白名单（light_track / XPQ）へ追加して強制適用を試みます。元の値は保存し、停止時に必ず戻します。実機で効くかは未検証のため、試した結果をIssueで教えてもらえると助かります。

### 翻訳漏れ修正
海外言語（中文/インドネシア語/ヒンディー語/ポルトガル語/スペイン語/ロシア語）で、新バージョン通知などバージョン番号を含む文が英語のまま表示される問題を修正しました。今回追加した画面の文字列も全言語対応しています。

### 細かな修正
レイトレ強制の元値保存を書き込み前に前倒しし、途中で落ちても復元できるようにしました。元の値が空文字のキーは復元時に削除せず空文字へ戻します。ホーム画面（ランチャー）を前面アプリとして記録しないようにし、テスト適用がランチャーに入らないようにしました。

### 設定インポートの安全対策
共有された設定JSONを読み込んでも、rootモードとIntent APIトークンは取り込まれないようにしました（実行方式は端末側の設定が維持されます）。書き出しにもrootモードを含めません。

### UI改善とAndroid 15対応
ダイアログ類（アプリ選択、セルフテスト、端末調査ダンプなど）を本体デザインに合わせた角丸シートに統一しました。アプリ選択ではアイコンと白名单バッジも表示されます。本体のカード・ボタン・スイッチの見た目も整え、Android 15のedge-to-edge表示と予測型戻るジェスチャに対応しました（targetSdk 35）。

### Android 16/17対応
Android 16以降では、補間中の通知がライブアップデートになります。ステータスバーやロック画面に出力fps（例「120fps」）のチップが表示され、補間が止まると消えます。大画面（タブレット・折りたたみ。Android 16/17では向き固定が無視されます）では、コンテンツと浮遊ナビを840dp上限で中央寄せし、横に伸び切らないようにしました。

---

## English

### Package-name conversion for global games (18 titles)
GameCube's frame-interpolation whitelist often registers only the CN package name, so global builds were not treated as officially supported. v1.18.0 adds a global-to-CN name conversion table (18 entries) and applies both the interpolation writes and the ecosystem switchState rewrite to both names.

Covered: Zenless Zone Zero, Honkai: Star Rail, Honkai Impact 3rd (global/SEA/JP), Wuthering Waves, Punishing: Gray Raven, Identity V, Sky: Children of the Light, Diablo Immortal, Minecraft, Call of Duty: Mobile, Arena Breakout, Eggy Party, League of Legends: Wild Rift, Clash Royale, Boom Beach, Hay Day

Games whitelisted under both names (e.g. Genshin Impact) and under neither (e.g. Silver Palace) are intentionally not converted. Both names are restored to their original values on stop.

### Foreground detection method (Shizuku by default)
Settings → Startup & detection now lets you choose: **Shizuku (recommended, default)** / Accessibility / Auto (accessibility first).

Enabling accessibility can break some apps such as PayPay, so Shizuku detection (dumpsys polling) is now the default. It reacts a little slower (up to about 3 seconds to start). Accessibility is instant, but switch to Shizuku if an app misbehaves.

### Device probe dump
A new "Device probe dump" button in the Diagnostics card inspects this device's interpolation stack read-only (model/OS/build, gamecube whitelist files and entry counts, Picasso stack presence, ecosystem / memc_effective key presence, ray-tracing XPQ/light_track keys, current interpolation values) and produces text you can copy with one tap and paste into an issue. No serial numbers or personal data are included. Attaching it to "does not work" reports helps narrow things down quickly.

### Whitelist badges in the app list
Each target app now shows a badge: "Officially supported (whitelisted)", "Official via name conversion", "Not whitelisted (name conversion available)", or "Not whitelisted". When the device's whitelist file can be read, badges are based on the real file; otherwise only name-conversion availability is shown.

### Force ray tracing toggle (Experimental)
A new "Force ray tracing (Experimental, may not work)" setting (off by default) adds the target app to the ray-tracing whitelist (light_track / XPQ) and tries to force it on. Original values are saved and always restored on stop. This is unverified on real hardware, so reports of your results in issues are very welcome.

### Translation fixes
Fixed version-number sentences (such as the new-version notice) staying in English in Chinese, Indonesian, Hindi, Portuguese, Spanish, and Russian. All strings added in this release are translated into every supported language.

### Small fixes
Ray-tracing original values are now saved before any write, so they can be restored even after a crash mid-write. Keys whose original value was an empty string are restored as empty instead of being deleted. The home screen (launcher) is no longer recorded as the foreground app, so test-apply cannot target the launcher.

### Safer settings import
Importing a shared settings JSON no longer takes over root mode or the Intent API token; the execution backend stays a local decision on each device. Exports no longer include root mode either.

### UI refresh and Android 15 support
All dialogs (app picker, self-test, device probe dump, and more) now use rounded sheets matching the main UI; the app picker also shows icons and whitelist badges. Cards, buttons, and switches were polished, and the app now supports Android 15 edge-to-edge display and the predictive back gesture (targetSdk 35).

### Android 16/17 support
On Android 16 and later, the "Frame interpolation on" notification becomes a Live Update: a promoted ongoing chip showing the output fps (for example "120fps") in the status bar and on the lock screen while interpolation is active, disappearing when it stops. On large screens (tablets and foldables, where Android 16/17 ignore orientation locks), the content column and floating navigation bar are capped at 840dp and centered instead of stretching edge to edge.
