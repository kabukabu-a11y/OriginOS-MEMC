# フレーム補間 (FrameInterp)

vivo / iQOO 端末の内蔵フレーム補間（MEMC）を、Shizuku 経由で任意のアプリに適用するアプリです。

## 機能

- アプリごとに補間モードを選択（30→60 / 45→90 / 48→144 / 55→165 / 60→120 / 60→165）
- 補間中のリフレッシュレート固定（vivo HiHz と共存可能）
- 超解像（SR）トグル
- 高温時の自動停止（40〜50℃で調整可）
- クイック設定タイル、FPSオーバーレイ、診断表示
- 「元に戻す」ボタンで設定を初期状態へ復元

## 必要なもの

- vivo / iQOO 端末（OriginOS、フレーム補間対応機種）
- [Shizuku](https://shizuku.rikka.app/) が起動していること

## 注意

- プレリリース版です。動作は機種・OSバージョンにより異なります。
- 補間が効くかどうかは対象アプリや端末側の対応状況によります。

## クレジット

- フレーム補間の仕組みは [SolCube](https://github.com/HerrKaizer/SolCube) を参考にしています。
- リフレッシュレート固定は [vivo-HighRefresh-NoRoot](https://github.com/AndroPlus-org/vivo-HighRefresh-NoRoot)（MIT License）の方式を参考にしています。
