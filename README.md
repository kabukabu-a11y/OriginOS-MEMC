# OriginOS-MEMC

**Frame interpolation (MEMC) for any app on vivo / iQOO phones running OriginOS — no root, via Shizuku.**

OriginOS has a built-in MEMC frame interpolation engine, but it only applies to whitelisted games. OriginOS-MEMC switches it on for the apps you choose, and pins the refresh rate while interpolation is active. All refresh-rate lock behaviour is built in, so please remove or stop vivo HiHz if you use it (they conflict). Turning on SolCube's Frame interpolation at the same time also conflicts.

## Features

- Per-app interpolation modes: 30→60 / 45→90 / 48→144 / 55→165 / 60→120 fps, experimental 60→185 (unconfirmed), and Auto (measures the game's FPS for a few seconds, then picks 30→60 / 45→90 / 60→120)
- Refresh-rate lock during interpolation (built in — remove/stop vivo HiHz; do not run SolCube's Frame interpolation at the same time)
- Super-resolution (SR) toggle, global or per app; the original SR setting is restored afterwards
- Pill indicator when interpolation / Hz lock engages (auto-hides)
- Thermal auto-stop (40–50 °C, global or per app), watching battery, CPU, GPU or the highest of them
- Quick Settings tile showing the current mode, FPS overlay, diagnostics view
- One-tap reset to restore stock settings; original values are also restored on the next start if the app or Shizuku was killed mid-game
- Foreground-app detection via Shizuku (recommended), an accessibility service, or automatic switching — use Shizuku if an app (e.g. PayPay) refuses to run with accessibility services enabled
- Export / import settings as JSON, copy diagnostics for bug reports, and send a device probe dump to the developer from inside the app (no GitHub account needed; submissions are not published and contain no serial number or account info)
- UI in Japanese, English, Simplified Chinese, Indonesian, Hindi, Portuguese, Spanish and Russian
- Screen-off release, optional step-by-step thermal throttling (60→120 → 45→90 → 30→60), per-app auto-measure delay and re-measure, per-session SR / Hz-lock toggles from the notification, and a play-session comparison view grouped by mode
- Root mode (via su, no Shizuku restart after reboot), Shizuku disconnect notification with a button to reopen it, remembered auto-mode results for instant start, per-app charging / low-battery modes, home-screen widget, temperature/FPS series graph and CSV export, usage profiles (normal / home / out), test-apply to the foreground app, fixed-mode start delay, and a repeated hot-stop guard

## Intent API (Tasker / MacroDroid)

Send a broadcast with one of these actions to control the app:

- `com.kabukabu.frameinterp.action.START`
- `com.kabukabu.frameinterp.action.STOP`
- `com.kabukabu.frameinterp.action.PAUSE_ONCE` (off for the current session)
- `com.kabukabu.frameinterp.action.CYCLE_MODE`
- `com.kabukabu.frameinterp.action.REMEASURE_AUTO`
- `com.kabukabu.frameinterp.action.TOGGLE_SR` (this session only)
- `com.kabukabu.frameinterp.action.TOGGLE_HZ` (this session only)
- `com.kabukabu.frameinterp.action.RESET`
- `com.kabukabu.frameinterp.action.SWITCH_PROFILE` (extra `profile`: 0/1/2, -1 = cycle)
- `com.kabukabu.frameinterp.action.TEST_FOREGROUND` (test-apply to the foreground app)

Every broadcast must carry the token shown in the app as a string extra named `token`. Example: `adb shell am broadcast -a com.kabukabu.frameinterp.action.START --es token YOUR_TOKEN`

Token authentication is used instead of a permission because Tasker/MacroDroid cannot declare a custom `<uses-permission>`. Broadcasts without the matching token are ignored, so random apps cannot stop or reset interpolation. They only start/stop interpolation with the settings already configured in the app; settings cannot be changed through this API. Actions sent while already running are delivered to the live service. Starting from the background may still be blocked by Android 12+/vivo background limits — if START is refused, a notification says so; allowing auto-start for OriginOS-MEMC helps.

## Requirements

- vivo / iQOO device running OriginOS with MEMC support
- Tested on iQOO Pad Ultra and iQOO 15 Ultra
- [Shizuku](https://shizuku.rikka.app/) running, or root (root mode in the app settings)

## Device compatibility (OriginOS 7 devices)

OriginOS 7 eligibility alone does not mean interpolation works. The device also needs a MEMC chip (vivo V-series / iQOO Q-series) **and** the Picasso stack (libpicasso / jlogic / FrameInterConfigList) in its firmware. The app checks for the Picasso stack at startup and warns if it is missing.

Legend: ✅ = confirmed working · ⭕ = expected to work because a MEMC chip is equipped (not yet tested with this app) · ❌ = does not work · ❓ = unverified

| Device | MEMC chip | Interpolation | Basis |
| --- | --- | --- | --- |
| iQOO Pad Ultra | Q4 | ✅ Works | Tested by the developer |
| iQOO 15 Ultra | Q3 | ✅ Works | Tested by the developer |
| vivo X200 Pro | V3+ | ✅ Works | Confirmed working |
| vivo X300 Ultra | VS1+ Pro | ✅ Works | Confirmed working |
| iQOO Neo12 | Q3 | ✅ Works | Confirmed working |
| iQOO Pad Pro 8.8 | Q3 | ✅ Works | Confirmed working |
| vivo X300 Pro | V3+ (no Picasso stack) | ❌ Does not work | Device dump confirmed: Picasso stack absent, gpu_memc stack instead; interpolation does not engage |
| iQOO 16 | Q4 | ⭕ Expected to work | MEMC chip equipped; not yet tested with this app |
| iQOO 15 | Q3 | ⭕ Expected to work | MEMC chip equipped; not yet tested with this app |
| iQOO 15R | Q2 | ⭕ Expected to work | MEMC chip equipped; not yet tested with this app |
| iQOO 13 | Q2 | ⭕ Expected to work | MEMC chip equipped; not yet tested with this app |
| iQOO Neo11 / Neo11 Ultimate Edition | Q2 | ⭕ Expected to work | MEMC chip equipped; not yet tested with this app |
| iQOO Neo10 / Neo10 Pro / Neo10 Pro+ | Q2 | ⭕ Expected to work | MEMC chip equipped; not yet tested with this app |
| iQOO 12 / 12 Pro | Q1 | ⭕ Expected to work | MEMC chip equipped; not yet tested with this app |
| iQOO Neo9 series | Q1 | ⭕ Expected to work | MEMC chip equipped; not yet tested with this app |
| vivo X200 Ultra | V3+ | ⭕ Expected to work | MEMC chip equipped; not yet tested with this app |
| vivo X100 Pro | V3 | ⭕ Expected to work | Official game frame interpolation support; not yet tested with this app |
| vivo X300 | — (no Picasso stack) | ❌ Does not work | Tested by the developer: values can be written and Hz lock works, but interpolation does not engage |
| vivo X500 series | — (no Picasso stack) | ❌ Does not work | X300 series onward (except Ultra) has no Picasso stack |
| vivo S series | — (no Picasso stack) | ❌ Does not work | Tested on S50 Pro Mini: Picasso stack absent from the firmware |
| vivo X200 | — | ❌ Does not work | No game frame interpolation support |
| vivo V / T / Y series, iQOO Z series (OriginOS 7 models) | None announced | ❌ Probably does not work | No dedicated MEMC chip announced; not verified per model |
| vivo X Fold6 / X Fold5 / X Fold3 Pro, vivo X300 FE, vivo X200 FE / X200T, vivo X100, iQOO 15T, vivo Pad6 Pro / iQOO Pad6 Pro | Unknown | ❓ Unverified | MEMC chip / Picasso stack presence unconfirmed |

Note: an OS update may change the underlying behaviour and stop this from working, even on a device listed as ✅ above.

If your device is not listed, or your result differs from this table, please send a device probe dump from the app (Diagnostics → Device probe dump → Send to developer), or use the [dump intake page](https://kabukabu.dpdns.org/memc-dump/) if you have no GitHub account. Worked / did-not-work reports are both welcome.

## Notes

- Pre-release. Behaviour varies by device and OS version.
- Whether interpolation actually engages depends on the target app and the device. Devices without a MEMC chip (e.g. vivo X300 / X200 base models) cannot use it.
- It does not work in every game. Even if the game center shows interpolation as active, it may not actually be working — please check for yourself.
- The 48→144 mode may not work in some games; 3x interpolation from 48 fps may be too demanding. Try another mode such as 60→120.
- "Lock refresh rate during interpolation" is off by default, because it has been reported to break interpolation on some games. It only pins the panel Hz; interpolation itself works without it.
- It is not completely stable. If it does not work, rebooting the device or reinstalling the app may help, but that is only a possibility, not a guarantee.

## Recommended settings

Applied from the setup screen (or the Settings tab) with Shizuku permission:

- Auto-start (boot / app open) ON, plus allow auto-start and background run for OriginOS-MEMC in the system settings
- Panel refresh-rate auto-detection ON (default): mode output and Hz lock are capped at the panel's real maximum Hz
- Ecosystem switchState rewrite ON (default): needed on devices where GameCube resets interpolation
- Accessibility app detection ON for instant foreground detection (falls back to dumpsys)
- Pill indicator ON
- Remove/stop vivo HiHz and do not run SolCube's Frame interpolation at the same time (they conflict)
- Compatibility is checked at startup: devices without the Picasso stack (libpicasso / jlogic / FrameInterConfigList) cannot use interpolation

## Credits

- The frame interpolation mechanism and the FPS/temperature reading code are based on [SolCube](https://github.com/HerrKaizer/SolCube) by HerrKaizer.
- Refresh-rate lock based on [vivo-HighRefresh-NoRoot](https://github.com/AndroPlus-org/vivo-HighRefresh-NoRoot) (MIT License).
- Background / task-kill tweaks in the Settings tab (cached-process limit, app standby, kill all background apps, force Doze idle) use command specs from [cameleonnbss/originos-toolkit](https://github.com/cameleonnbss/originos-toolkit) (MIT License, Copyright (c) 2026 cameleonnbss), re-implemented here.

### More by the author

- [Hiraku](https://github.com/kabukabu-a11y/hiraku)
- [SecondScreen-Next](https://github.com/kabukabu-a11y/SecondScreen-Next)
- [ColorKeys](https://github.com/kabukabu-a11y/ColorKeys)
- [Force TV Patches](https://github.com/kabukabu-a11y/force-tv-patches)

## License

Apache License 2.0. See [LICENSE](LICENSE).

---

# OriginOS-MEMC（日本語）

vivo / iQOO 端末の内蔵フレーム補間（MEMC）を、Shizuku 経由で任意のアプリに適用するアプリです。Hz固定の全ての動作は組み込んでいるので、vivo HiHz を使っている場合は削除するか停止してください（競合します）。SolCube の Frame interpolation をオンにしても競合します。

## 機能

- アプリごとに補間モードを選択（30→60 / 45→90 / 48→144 / 55→165 / 60→120、60→185は未確認）。「自動」は数秒FPSを測って 30→60 / 45→90 / 60→120 から選ぶ
- 補間中のリフレッシュレート固定（組み込み済み。vivo HiHz は削除/停止、SolCube の補間と同時使用不可）
- 超解像（SR）トグル（全体またはアプリ別）。終了時は元の設定に戻す
- 補間・Hz固定の開始時にピル表示（自動で消える）
- 高温時の自動停止（40〜50℃、全体またはアプリ別）。電池・CPU・GPU・その最大値から選べる
- 現在のモードを表示するクイック設定タイル、FPSオーバーレイ、診断表示
- 「元に戻す」ボタンで設定を初期状態へ復元。ゲーム中にアプリやShizukuが落ちても、次の起動時に元の値へ戻す
- 前面アプリ検出はShizuku（推奨）／ユーザー補助／自動切替から選択可能。PayPayなどユーザー補助ONで動かないアプリがある場合はShizuku検出を使ってください
- 設定のJSON書き出し・読み込み、Issue用の診断情報コピー、アプリからの端末調査ダンプ直接送信（GitHubアカウント不要。送信内容は公開されず、シリアル番号やアカウント情報は含まれません）
- 日本語・英語・簡体字中国語・インドネシア語・ヒンディー語・ポルトガル語・スペイン語・ロシア語UI
- 画面消灯時の即時解放、高温時の段階的モード降格（60→120→45→90→30→60、任意）、アプリごとの自動計測開始ディレイと再計測、通知からの今回だけSR／Hz固定トグル、モード別プレイ記録比較
- rootモード（su経由、再起動後のShizuku起動不要）、Shizuku切断通知（開くボタン付き）、自動モード結果の記憶による即開始、アプリごとの充電中／電池残量少モード、ホーム画面ウィジェット、温度/FPS推移グラフとCSV書き出し、用途別プロファイル（通常／自宅／外出）、前面アプリへのテスト適用、固定モードの起動後ディレイ、高温停止の連続発生ガード

## Intent API（Tasker / MacroDroid）

以下のアクションでブロードキャストを送ると操作できます。

- `com.kabukabu.frameinterp.action.START`
- `com.kabukabu.frameinterp.action.STOP`
- `com.kabukabu.frameinterp.action.PAUSE_ONCE`（今回だけオフ）
- `com.kabukabu.frameinterp.action.CYCLE_MODE`（モード切替）
- `com.kabukabu.frameinterp.action.REMEASURE_AUTO`（自動モード再計測）
- `com.kabukabu.frameinterp.action.TOGGLE_SR`（今回だけSR切替）
- `com.kabukabu.frameinterp.action.TOGGLE_HZ`（今回だけHz固定切替）
- `com.kabukabu.frameinterp.action.RESET`（全部解除）
- `com.kabukabu.frameinterp.action.SWITCH_PROFILE`（extra `profile`: 0/1/2、-1で順送り）
- `com.kabukabu.frameinterp.action.TEST_FOREGROUND`（前面アプリへテスト適用）

全てのブロードキャストに、アプリ内に表示されるトークンを文字列extra `token` で付けてください。例：`adb shell am broadcast -a com.kabukabu.frameinterp.action.START --es token YOUR_TOKEN`

Tasker/MacroDroidはカスタム権限を宣言できないため、権限ではなくトークン認証を使います。トークンが一致しないブロードキャストは無視されるので、関係ないアプリから勝手に停止・解除されません。アプリ内で設定済みの内容で開始・停止するだけで、設定変更はできません。稼働中に送った操作は動いているサービスに渡ります。バックグラウンドからの開始はAndroid 12以降／vivoの制限で止められることがあり、STARTが拒否されたら通知で知らせます。OriginOS-MEMCの自動起動を許可しておくと通りやすくなります。

## 必要なもの

- vivo / iQOO 端末（OriginOS、フレーム補間対応機種）
- iQOO Pad Ultra と iQOO 15 Ultra で動作確認済み
- [Shizuku](https://shizuku.rikka.app/) が起動していること（またはroot。アプリ設定のrootモード）

## 対応機種表（OriginOS 7対応機種）

OriginOS 7に対応しているだけでは補間は効きません。補間チップ（vivo V系／iQOO Q系）に加えて、ファームウェアにPicasso系スタック（libpicasso / jlogic / FrameInterConfigList）が入っている必要があります。アプリは起動時にPicasso系スタックの有無を自動チェックし、無い端末では警告を出します。

凡例：✅＝動作確認済み · ⭕＝補間チップ搭載のため効く見込み（このアプリでは未確認） · ❌＝効かない · ❓＝未確認

| 機種 | 補間チップ | 補間 | 根拠 |
| --- | --- | --- | --- |
| iQOO Pad Ultra | Q4 | ✅ いける | 開発者が実機確認済み |
| iQOO 15 Ultra | Q3 | ✅ いける | 開発者が実機確認済み |
| vivo X200 Pro | V3+ | ✅ いける | 動作確認済み |
| vivo X300 Ultra | VS1+ Pro | ✅ いける | 動作確認済み |
| iQOO Neo12 | Q3 | ✅ いける | 動作確認済み |
| iQOO Pad Pro 8.8 | Q3 | ✅ いける | 動作確認済み |
| vivo X300 Pro | V3+（Picasso系スタック不在） | ❌ いけない | 端末調査ダンプで確認：Picasso系スタックがなくgpu_memc系スタックのため補間が発動しない |
| iQOO 16 | Q4 | ⭕ いける見込み | 補間チップ搭載。このアプリでは未確認 |
| iQOO 15 | Q3 | ⭕ いける見込み | 補間チップ搭載。このアプリでは未確認 |
| iQOO 15R | Q2 | ⭕ いける見込み | 補間チップ搭載。このアプリでは未確認 |
| iQOO 13 | Q2 | ⭕ いける見込み | 補間チップ搭載。このアプリでは未確認 |
| iQOO Neo11 / Neo11 Ultimate Edition | Q2 | ⭕ いける見込み | 補間チップ搭載。このアプリでは未確認 |
| iQOO Neo10 / Neo10 Pro / Neo10 Pro+ | Q2 | ⭕ いける見込み | 補間チップ搭載。このアプリでは未確認 |
| iQOO 12 / 12 Pro | Q1 | ⭕ いける見込み | 補間チップ搭載。このアプリでは未確認 |
| iQOO Neo9シリーズ | Q1 | ⭕ いける見込み | 補間チップ搭載。このアプリでは未確認 |
| vivo X200 Ultra | V3+ | ⭕ いける見込み | 補間チップ搭載。このアプリでは未確認 |
| vivo X100 Pro | V3 | ⭕ いける見込み | 公式にゲームフレーム補間対応。このアプリでは未確認 |
| vivo X300 | なし（Picasso系スタック不在） | ❌ いけない | 開発者が実機確認済み：値は書けてHz固定のみ効き、補間は発動しない |
| vivo X500シリーズ | なし（Picasso系スタック不在） | ❌ いけない | X300シリーズ以降（Ultra除く）はPicasso系スタック不在 |
| vivo Sシリーズ | なし（Picasso系スタック不在） | ❌ いけない | S50 Pro Miniで実機確認済み：ファームウェアにPicasso系スタックがない |
| vivo X200 | なし | ❌ いけない | ゲームフレーム補間に非対応 |
| vivo V / T / Yシリーズ、iQOO Zシリーズ（OriginOS 7対応機種） | 発表なし | ❌ いけない見込み | 専用補間チップの発表なし。機種ごとは未確認 |
| vivo X Fold6 / X Fold5 / X Fold3 Pro、vivo X300 FE、vivo X200 FE / X200T、vivo X100、iQOO 15T、vivo Pad6 Pro / iQOO Pad6 Pro | 不明 | ❓ 未確認 | 補間チップ／Picasso系スタックの有無が未確認 |

※OSアップデートで仕様が変わり、✅の機種でも使えなくなる可能性があります。

表にない機種や、表と違う結果になった場合は、アプリの「診断情報」→「端末調査ダンプ」→「開発者へ送信」で教えてください。GitHubアカウントがない場合は[端末調査ダンプ受付ページ](https://kabukabu.dpdns.org/memc-dump/)からも送れます。効いた報告も効かなかった報告も歓迎です。

## 注意

- プレリリース版です。動作は機種・OSバージョンにより異なります。
- 補間が効くかどうかは対象アプリや端末側の対応状況によります。フレーム補間チップ非搭載の端末（vivo X300 / X200 無印など）では動作しません。
- 必ず全てのゲームで効くとは限りません。ゲームセンター側に補間表示が出ていても実際には効いていないことがあります。自分で使ってみて確かめてください。
- 一部のゲームで144フレーム補間モード（48→144）が動かない場合があります。48fpsの3倍補間は処理的に難しい可能性があります。その場合は60→120など別のモードを試してください。
- 「補間中はリフレッシュレートも固定」は初期状態でオフです。一部のゲームで補間が効かなくなる指摘があるためです。この設定は画面Hzを固定するだけで、オフでも補間自体は動きます。
- 完全に安定して動作するわけではありません。効かない場合は端末の再起動やアプリの入れ直しで動く可能性はありますが、あくまで可能性です。

## おすすめ設定

セットアップ画面（または設定タブ）からShizuku権限で適用できる設定の一覧：

- 自動開始（起動時・アプリを開いた時）オン＋システム設定でOriginOS-MEMCの自動起動・バックグラウンド自動動作を許可
- 画面リフレッシュレート自動判別オン（デフォルト）：補間出力とHz固定をパネル最大Hzに合わせる
- ecosystem switchState書き換えオン（デフォルト）：補間が戻される端末で必要
- ユーザー補助の前面アプリ検出オン（即時検知。オフでもdumpsysで動作）
- ピル表示オン
- vivo HiHzは削除/停止、SolCubeの補間と同時使用不可（競合）
- 起動時に対応可否を自動チェック：Picasso系スタック（libpicasso / jlogic / FrameInterConfigList）がない端末では効かない

## クレジット

- フレーム補間の仕組みとFPS/温度読み取りのコードは、HerrKaizer氏の [SolCube](https://github.com/HerrKaizer/SolCube) 由来です。
- リフレッシュレート固定は [vivo-HighRefresh-NoRoot](https://github.com/AndroPlus-org/vivo-HighRefresh-NoRoot)（MIT License）がベースです。
- 設定タブの「バックグラウンド／タスクキル」（キャッシュプロセス上限・アプリスタンバイ・バックグラウンド全終了・Doze強制アイドル）は、[cameleonnbss/originos-toolkit](https://github.com/cameleonnbss/originos-toolkit)（MIT License, Copyright (c) 2026 cameleonnbss）のコマンド仕様を再実装したものです。

### 作者の他のアプリ

- [Hiraku](https://github.com/kabukabu-a11y/hiraku)
- [SecondScreen-Next](https://github.com/kabukabu-a11y/SecondScreen-Next)
- [ColorKeys](https://github.com/kabukabu-a11y/ColorKeys)
- [Force TV Patches](https://github.com/kabukabu-a11y/force-tv-patches)

## ライセンス

Apache License 2.0。詳細は [LICENSE](LICENSE) を参照してください。
