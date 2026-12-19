# OriginOS-MEMC v1.18.1 リリースノート案

## 日本語

### 端末調査ダンプを開発者へ直接送信
端末調査ダンプの画面に「開発者へ送信」ボタンを追加しました。GitHubアカウントがなくても、ダンプ内容を確認してそのまま送れます。補間が効いたかどうか、補足、XのID（連絡先）は任意入力です。

送信内容は公開されず、対応端末・不具合の調査だけに使われ、90日以内に削除されます。シリアル番号やアカウント情報は含まれません。送信は、同意にチェックして「送信する」を押したときだけ行われます。従来通りコピーしてIssueに貼ることもできます。受付ページ（https://kabukabu.dpdns.org/memc-dump/）への貼り付けでも送れます。

### 更新チェックの修正
インターネット権限が不足していて、新バージョンの更新チェックが実際には動いていなかった問題を修正しました。

---

## English

### Send the device probe dump directly to the developer
The device probe dump sheet now has a "Send to developer" button. No GitHub account is needed: review the dump and send it as-is. Whether interpolation worked, a note, and your X ID (for follow-up) are optional.

Submissions are not published, are used only to investigate device support and bugs, and are deleted within 90 days. They contain no serial numbers or account information. Nothing is sent until you check the consent box and tap Send. Copying the dump into an issue still works, as does pasting it into the intake page (https://kabukabu.dpdns.org/memc-dump/).

### Update check fix
Fixed the new-version update check never actually running because the INTERNET permission was missing.
