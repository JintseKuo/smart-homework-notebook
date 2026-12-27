# Smart Homework Notebook (智慧練習本)

專為孩子使用 **Samsung Galaxy Tab S6 Lite + S Pen** 書寫課本與練習本而設計的 Android App，搭配手機拍課本掃描邊緣做成電子練習本，並透過 Google Drive 同步。

## 主要功能

1. **手機拍課本、自動掃描邊緣做成書**
   - 使用 Google ML Kit Document Scanner（`SCANNER_MODE_FULL`），支援自動偵測課本邊緣、透視拉正、濾鏡清理、多頁連續拍攝與相簿匯入。
2. **S Pen 專注書寫與橡皮擦（無複雜繪畫功能）**
   - 支援防手掌誤觸（Palm Rejection）：預設僅限 S Pen 書寫，手指負責雙指縮放與拖曳移動。
   - 支援 S Pen 筆身按鍵（`BUTTON_STYLUS_PRIMARY`）按住即時切換橡皮擦，以及筆劃級擦除。
   - 精簡筆具：4 種常用色（黑、藍、紅、綠）+ 3 種粗細（細、中、粗）+ 復原 / 重做。
3. **極簡閱讀與書寫介面**
   - 書櫃首頁僅顯示課本封面、名稱與頁數。
   - 書寫頁面支援工具列隱藏（全螢幕模式）與「純閱讀鎖定模式」，避免閱讀時誤觸。
4. **Google Drive 雲端同步**
   - 使用 `drive.file` 最小權限範圍，在 Google Drive 建立 `SmartHomeworkNotebook/<bookId>/` 資料夾，雙向同步課本頁面與 S Pen 筆跡（以時間戳記保留最新筆跡）。

---

## 專案架構（方便 AI 與開發者快速理解與擴充）

```text
app/src/main/java/com/jintse/smarthomework/
├── MainActivity.kt                  # 程式進入點、導航、掃描器與 Google 登入流程整合
├── model/NotebookModels.kt          # Book, BookPage, InkStroke, StrokePoint (正規化座標 0..1)
├── data/BookRepository.kt           # 本機檔案儲存 (files/books/<bookId>/{book.json,pages,strokes})
├── scanner/DocumentScannerHelper.kt # ML Kit Document Scanner 封裝
├── sync/GoogleDriveSyncManager.kt   # Google Sign-In + Drive REST API v3 雙向同步
└── ui/
    ├── bookshelf/BookshelfScreen.kt # 書櫃畫面與雲端同步按鈕
    └── writer/
        ├── InkGeometry.kt           # 正規化座標與筆劃橡皮擦碰撞計算
        ├── InkPageView.kt           # 低延遲 S Pen 自訂 View (防誤觸、懸浮游標、雙指縮放)
        └── ReaderWriterScreen.kt    # 極簡書寫與閱讀工具列
```

---

## Google Drive 同步設定（一次性設定）

由於本專案為公開（Public）儲存庫，請在自己的 Google Cloud Console 完成以下設定，讓手機與平板能登入 Google 帳號同步：

1. 前往 Google Cloud Console 建立或選擇專案，啟用 **Google Drive API**。
2. 設定 **OAuth 同意畫面**（External / Testing 即可，並將家人 Gmail 加入 Test users），加入範圍 `https://www.googleapis.com/auth/drive.file`。
3. 建立 **OAuth 2.0 用戶端 ID（Android）**：
   - 套件名稱：`com.jintse.smarthomework`（若本機除錯版為 `com.jintse.smarthomework.debug`）
   - SHA-1 憑證指紋：填入你的簽章 Keystore SHA-1。

---

## 手動觸發更新、測試與部署 (GitHub Actions)

本專案的所有 GitHub Actions 皆為 **手動觸發（`workflow_dispatch`）**，推送至 `main` 或建立 PR **不會自動觸發**，且 **不產生 GitHub Artifacts**：

1. **套用更新封裝檔（`.github/workflows/apply-patch.yml`）**
   - 支援由 AI 產生的 `.patch` / `.diff` 補丁檔，或 `.zip` / `.tar.gz` 更新封裝檔。
   - 方式 A：將檔案上傳至 repo 的 `patches/` 目錄（例如 `patches/update.patch`），於 Actions 手動執行 **Apply Patch**（套用後會自動移除 `patches/` 暫存檔並提交更新）。
   - 方式 B：直接填入 `https://` 下載連結（例如 GitHub Gist Raw URL），Action 會下載、解開套用、視選項執行單元測試，並自動 `commit` 更新 `main`（或勾選 `open_pr` 建立 PR）。
2. **手動驗證建置（`.github/workflows/android.yml`）**
   - 手動執行單元測試與 `:app:assembleInternal`（不產生 Artifact）。
3. **發布到家人平板（`.github/workflows/internal-release.yml`）**
   - 於 GitHub Actions 頁面手動觸發 **Internal Release**，自動產生遞增版號、簽章驗證並透過 Firebase App Distribution 推送至 `family-tablets` 群組。

