# OriginOS-MEMC

**Frame interpolation (MEMC) for any app on vivo / iQOO phones running OriginOS — no root, via Shizuku.**

OriginOS has a built-in MEMC frame interpolation engine, but it only applies to whitelisted games. OriginOS-MEMC switches it on for the apps you choose, and pins the refresh rate while interpolation is active. All refresh-rate lock behaviour is built in, so please remove or stop vivo HiHz if you use it (they conflict). Turning on SolCube's Frame interpolation at the same time also conflicts.

## Features

- Per-app interpolation modes: 30→60 / 45→90 / 48→144 / 55→165 / 60→120 / 60→165 fps, plus experimental 60→185 (unconfirmed)
- Refresh-rate lock during interpolation (built in — remove/stop vivo HiHz; do not run SolCube's Frame interpolation at the same time)
- Super-resolution (SR) toggle
- Pill indicator when interpolation / Hz lock engages (auto-hides)
- Thermal auto-stop (adjustable 40–50 °C)
- Quick Settings tile, FPS overlay, diagnostics view
- One-tap reset to restore stock settings

## Requirements

- vivo / iQOO device running OriginOS with MEMC support
- Tested on iQOO Pad Ultra and iQOO 15 Ultra
- [Shizuku](https://shizuku.rikka.app/) running

## Notes

- Pre-release. Behaviour varies by device and OS version.
- Whether interpolation actually engages depends on the target app and the device. Devices without a MEMC chip (e.g. vivo X300 / X200 base models) cannot use it.
- It does not work in every game. Even if the game center shows interpolation as active, it may not actually be working — please check for yourself.
- The 48→144 mode may not work in some games; 3x interpolation from 48 fps may be too demanding. Try another mode such as 60→120.
- Known issue: turning on "Lock refresh rate during interpolation (vivo HiHz integrated)" has been reported to break interpolation. The cause will be fixed in the next version; keep it off for now. It only pins the panel Hz so interpolated frames are actually displayed, and interpolation itself works without it.
- It is not completely stable. If it does not work, rebooting the device or reinstalling the app may help, but that is only a possibility, not a guarantee.

## Credits

- Interpolation mechanism inspired by [SolCube](https://github.com/HerrKaizer/SolCube).
- Refresh-rate lock based on [vivo-HighRefresh-NoRoot](https://github.com/AndroPlus-org/vivo-HighRefresh-NoRoot) (MIT License).

---

# OriginOS-MEMC（日本語）

vivo / iQOO 端末の内蔵フレーム補間（MEMC）を、Shizuku 経由で任意のアプリに適用するアプリです。Hz固定の全ての動作は組み込んでいるので、vivo HiHz を使っている場合は削除するか停止してください（競合します）。SolCube の Frame interpolation をオンにしても競合します。

## 機能

- アプリごとに補間モードを選択（30→60 / 45→90 / 48→144 / 55→165 / 60→120 / 60→165、60→185は未確認）
- 補間中のリフレッシュレート固定（組み込み済み。vivo HiHz は削除/停止、SolCube の補間と同時使用不可）
- 超解像（SR）トグル
- 補間・Hz固定の開始時にピル表示（自動で消える）
- 高温時の自動停止（40〜50℃で調整可）
- クイック設定タイル、FPSオーバーレイ、診断表示
- 「元に戻す」ボタンで設定を初期状態へ復元

## 必要なもの

- vivo / iQOO 端末（OriginOS、フレーム補間対応機種）
- iQOO Pad Ultra と iQOO 15 Ultra で動作確認済み
- [Shizuku](https://shizuku.rikka.app/) が起動していること

## 注意

- プレリリース版です。動作は機種・OSバージョンにより異なります。
- 補間が効くかどうかは対象アプリや端末側の対応状況によります。フレーム補間チップ非搭載の端末（vivo X300 / X200 無印など）では動作しません。
- 必ず全てのゲームで効くとは限りません。ゲームセンター側に補間表示が出ていても実際には効いていないことがあります。自分で使ってみて確かめてください。
- 一部のゲームで144フレーム補間モード（48→144）が動かない場合があります。48fpsの3倍補間は処理的に難しい可能性があります。その場合は60→120など別のモードを試してください。
- 既知の問題:「補間中はリフレッシュレートも固定（vivo HiHz統合）」をオンにすると補間が効かなくなる指摘があります。次バージョンで原因を修正します。それまではオフのまま使うのがおすすめです。この設定は補間フレームを表示するために画面Hzを固定するもので、オフでも補間自体は動きます。
- 完全に安定して動作するわけではありません。効かない場合は端末の再起動やアプリの入れ直しで動く可能性はありますが、あくまで可能性です。
