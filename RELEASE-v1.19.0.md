# OriginOS-MEMC v1.19.0 リリースノート案

## 日本語

### バックグラウンド／タスクキル設定を追加
設定タブに「バックグラウンド／タスクキル」節を追加しました。キャッシュプロセス上限（64）とアプリスタンバイのトグル（どちらも既定OFF、OFFで元に戻ります）、バックグラウンドアプリ全終了とDoze強制アイドルのボタン（確認ダイアログ付き）です。既存のShizuku経路だけで動作し、新しい権限は増えていません。コマンド仕様は [cameleonnbss/originos-toolkit](https://github.com/cameleonnbss/originos-toolkit)（MIT License）を再実装したものです。

### 補間後fpsの数値を修正
補間後の表示fpsが他のフレーム補間アプリと合っていなかった問題を修正しました。MEMCはSurfaceFlingerの後段でフレームを挿入するため、合成側のカウンタでは補間フレームを数えられません。出力表示は「実測入力fps × 補間倍率」（目標fpsとパネルHzで上限）で出すようにし、入力側もゲーム描画（SurfaceView）レイヤーを優先して測るようにしました。SurfaceFlinger全体数とリフレッシュ設定値は診断表示に残しています。

### fps表示バーがゲーム終了ですぐ消えるように
「選択したアプリでのみ表示」を既定ONにし、ゲームを閉じた瞬間にfps表示バーが消えるようにしました（ユーザー補助が有効なら切り替わった瞬間、Shizuku検出のみでも1〜2秒以内）。ゲームに戻ればすぐ再表示されます。表示設定のトグルで従来の常時表示にも戻せます。

### その他
- 補間チップ判定（Picassoチェック）をライブラリ実在確認に厳密化しました。
- クレジットに作者の他のアプリへのリンクを追加しました。
- 単体テストを追加しました。

実機未確認の項目を含みます。テスト端末: iQOO Pad Ultra。

---

## English

### Background / task-kill settings
The Settings tab now has a "Background / task-kill" section: toggles for the cached-process limit (64) and app standby (both off by default, turning them off reverts), plus buttons to kill all background apps and force Doze idle (with confirmation dialogs). Everything runs through the existing Shizuku path; no new permissions. Command specs are re-implemented from [cameleonnbss/originos-toolkit](https://github.com/cameleonnbss/originos-toolkit) (MIT License).

### Fixed post-interpolation FPS numbers
The displayed output FPS did not match other frame-interpolation apps. MEMC inserts frames after SurfaceFlinger, so compositor counters cannot see interpolated frames. Output is now shown as measured input FPS × interpolation ratio (capped by the target FPS and panel Hz), and input measurement prefers the game's SurfaceView layer. The SurfaceFlinger global count and refresh-rate setting remain in the diagnostics line.

### FPS bar hides as soon as the game closes
"Show only in selected apps" is now on by default, and the FPS bar disappears the moment you leave the game (instantly with accessibility enabled, within 1–2 seconds with Shizuku detection only). It reappears when you return to the game. The display toggle can restore always-on display.

### Other
- Tightened the interpolation-chip check (Picasso) to actual library presence.
- Added links to the author's other apps in the credits.
- Added unit tests.

Includes items not yet verified on a real device. Test device: iQOO Pad Ultra.
