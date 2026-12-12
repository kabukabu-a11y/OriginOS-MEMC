# OriginOS-MEMC

**Frame interpolation (MEMC) for any app on vivo / iQOO phones running OriginOS — no root, via Shizuku.**

OriginOS has a built-in MEMC frame interpolation engine, but it only applies to whitelisted games. OriginOS-MEMC switches it on for the apps you choose, pins the refresh rate while interpolation is active, and can coexist with vivo HiHz.

## Features

- Per-app interpolation modes: 30→60 / 45→90 / 48→144 / 55→165 / 60→120 / 60→165 fps, plus experimental 60→185 (unconfirmed)
- Refresh-rate lock during interpolation (coexists with vivo HiHz)
- Super-resolution (SR) toggle
- Stock OriginOS island notification when interpolation / Hz lock engages (auto-hides)
- Thermal auto-stop (adjustable 40–50 °C)
- Quick Settings tile, FPS overlay, diagnostics view
- One-tap reset to restore stock settings

## Requirements

- vivo / iQOO device running OriginOS with MEMC support
- Tested on iQOO Pad Ultra
- [Shizuku](https://shizuku.rikka.app/) running

## Notes

- Pre-release. Behaviour varies by device and OS version.
- Whether interpolation actually engages depends on the target app and the device.

## Credits

- Interpolation mechanism inspired by [SolCube](https://github.com/HerrKaizer/SolCube).
- Refresh-rate lock based on [vivo-HighRefresh-NoRoot](https://github.com/AndroPlus-org/vivo-HighRefresh-NoRoot) (MIT License).

---

# OriginOS-MEMC（日本語）

vivo / iQOO 端末の内蔵フレーム補間（MEMC）を、Shizuku 経由で任意のアプリに適用するアプリです。

## 機能

- アプリごとに補間モードを選択（30→60 / 45→90 / 48→144 / 55→165 / 60→120 / 60→165、60→185は未確認）
- 補間中のリフレッシュレート固定（vivo HiHz と共存可能）
- 超解像（SR）トグル
- 補間・Hz固定の開始時に純正の島へ一瞬表示（自動で消える）
- 高温時の自動停止（40〜50℃で調整可）
- クイック設定タイル、FPSオーバーレイ、診断表示
- 「元に戻す」ボタンで設定を初期状態へ復元

## 必要なもの

- vivo / iQOO 端末（OriginOS、フレーム補間対応機種）
- iQOO Pad Ultra で動作確認済み
- [Shizuku](https://shizuku.rikka.app/) が起動していること

## 注意

- プレリリース版です。動作は機種・OSバージョンにより異なります。
- 補間が効くかどうかは対象アプリや端末側の対応状況によります。
- 島表示は [originos-toolkit](https://github.com/cameleonnbss/originos-toolkit) のドキュメントを参考にしています（元は CunnyPlayground の解析）。
