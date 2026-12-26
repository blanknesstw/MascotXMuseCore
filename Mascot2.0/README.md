# DeskMascot

Android 懸浮桌娘：浮在所有 App 上方，可以拖曳，點擊、長按、拖曳都有各自的動作。
所有動作都可以在 App 的「動作與外觀設定」畫面匯入自己的 GIF / PNG（也支援 WebP / JPG）。
需要 Android 9（API 28）以上。

## 使用方式

1. 用 Android Studio 開啟這個資料夾（File → Open），等 Gradle 同步完成
2. 手機開啟「開發人員選項 → USB 偵錯」，接上電腦後按 Run
3. 打開 App，先點「授權」去設定頁允許「顯示在其他應用程式上層」，回來再點「啟動桌娘」
4. 關閉：App 內的「關閉桌娘」，或點一下通知列的通知

如果 Gradle 同步失敗（版本不相容），最穩的做法是：
用 Android Studio 新建 Empty Views Activity 專案（Kotlin、package 設 `com.example.deskmascot`、Minimum SDK 28），
再把 `AndroidManifest.xml`、所有 `.kt` 檔、`assets` 資料夾、`res/drawable-nodpi/ic_launcher.png` 複製進去覆蓋。

## 設定畫面

App 首頁 →「動作與外觀設定」。圖片直接從手機的相簿或檔案挑選，不需要重新編譯。

| 動作 | 什麼時候觸發 | 可放幾張 |
| --- | --- | --- |
| 待機 | 平常站著的樣子 | 1 張（新選的取代舊的） |
| 被點擊 | 點一下桌娘 | 多張（隨機挑一張） |
| 被拖曳 | 按住並拖動 | 多張（隨機挑一張） |
| 長按 | 按住不動一小段時間 | 多張（隨機挑一張） |
| 閒置時的隨機動作 | 待機中每隔 15～45 秒自己做 | 多張（隨機挑一張） |

- 沒設定的動作不會觸發（例如沒放長按圖，長按就等於點擊）
- 反應動作如果是 GIF，播完一次就回到待機（至少顯示 1.2 秒）；如果是 PNG，顯示 1.8 秒
- 待機和點擊在沒設定時會使用內建的佔位角色；一旦你設定了自己的待機圖，內建的點擊圖就不會再出現
- 圖片會複製到 App 私有資料夾，原檔可以刪掉；單檔上限 25 MB
- 建議使用透明背景。GIF 只有 1 bit 透明，邊緣會比較鋸齒，想要平滑邊緣可用 PNG 或動態 WebP
- 圖片太大會自動縮小；非正方形的圖會在方框內等比例縮放
- 設定畫面裡也可以調整角色大小，改完立刻套用

## 可以調整的地方（MascotService.kt 最上方）

- `REACTION_MS` / `MIN_REACTION_MS`：反應動作的顯示時間
- `RANDOM_MIN_MS` / `RANDOM_MAX_MS`：隨機動作的間隔
- `CLICK_LINES` / `LONG_PRESS_LINES`：對話泡泡的內容
