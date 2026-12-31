# Smart Homework Notebook

一款專注於**紙本掃描建書、觸控筆書寫與閱讀**的 Android 電子練習本應用程式。支援透過手機相機掃描紙本頁面並自動裁切邊緣，搭配支援觸控筆（例如 S Pen）的 Android 平板直接書寫作答，並可透過 Google Drive 在不同裝置間同步資料。

## 主要功能

1. **紙本掃描與自動邊緣偵測**
   - 整合 Google ML Kit Document Scanner（`SCANNER_MODE_FULL`），支援自動偵測頁面邊緣、透視校正、影像清理、多頁連續拍攝與相簿匯入，快速建立電子書本。
2. **觸控筆專注書寫與橡皮擦**
   - **防手掌誤觸（Palm Rejection）**：預設僅接受觸控筆（`TOOL_TYPE_STYLUS` / `TOOL_TYPE_ERASER`）書寫，手指操作專責雙指縮放與畫面拖曳。
   - **直覺擦除**：支援工具列切換橡皮擦，或按住觸控筆側鍵（`BUTTON_STYLUS_PRIMARY`）即時進行筆劃級擦除。
   - **精簡筆具**：提供 4 種常用書寫顏色（黑、藍、紅、綠）、3 種筆劃粗細（細、中、粗）與復原 / 重做功能，介面單純不干擾專注力。
3. **極簡閱讀與書寫介面**
   - 書櫃首頁僅呈現書本封面、名稱與頁數，操作直覺。
   - 閱讀/書寫畫面支援全螢幕隱藏工具列與「純閱讀鎖定模式」，防止閱讀過程中誤觸留下筆跡。
4. **Google Drive 雲端雙向同步**
   - 採用最小權限範圍（`drive.file`），於使用者的 Google Drive 建立專屬資料夾 `SmartHomeworkNotebook/<bookId>/`，依時間戳記雙向同步書本頁面與向量筆跡。

---

## 專案架構

```text
app/src/main/java/com/jintse/smarthomework/
├── MainActivity.kt                  # 應用程式進入點、畫面導航、掃描器與 Google 登入流程整合
├── model/NotebookModels.kt          # Book, BookPage, InkStroke, StrokePoint（正規化座標 0..1）
├── data/BookRepository.kt           # 本機檔案儲存（files/books/<bookId>/{book.json,pages,strokes}）
├── scanner/DocumentScannerHelper.kt # ML Kit Document Scanner 封裝
├── sync/GoogleDriveSyncManager.kt   # Google Sign-In 與 Drive REST API v3 雙向同步
└── ui/
    ├── bookshelf/BookshelfScreen.kt # 書櫃首頁與雲端同步控制
    └── writer/
        ├── InkGeometry.kt           # 正規化座標與筆劃橡皮擦碰撞計算
        ├── InkPageView.kt           # 低延遲觸控筆自訂 View（防誤觸、懸浮游標、雙指縮放）
        └── ReaderWriterScreen.kt    # 極簡書寫與閱讀工具列
```

---

## 建置與環境設定

### 環境需求
- JDK 17
- Gradle 8.9
- Android SDK Platform 35 / Build Tools 35.0.0（`minSdk = 31`, `targetSdk = 35`）

### Google Drive 同步設定（選用）
若需啟用雲端同步功能，請於自己的 Google Cloud Console 完成以下設定：

1. 建立或選擇 Google Cloud 專案，並啟用 **Google Drive API**。
2. 設定 **OAuth 同意畫面**（選擇 External，測試階段可將需要的 Google 帳號加入 Test users），並加入授權範圍 `https://www.googleapis.com/auth/drive.file`。
3. 建立 **OAuth 2.0 用戶端 ID（Android）**：
   - 套件名稱：對應 `app/build.gradle.kts` 中的 `applicationId`（`debug` 建置類型帶有 `.debug` 後綴）。
   - SHA-1 憑證指紋：填入對應簽章 Keystore 的 SHA-1 指紋。

---

## GitHub Actions 工作流程

本專案的 GitHub Actions 皆設定為**手動觸發（`workflow_dispatch`）**，推送程式碼或建立 Pull Request 不會自動觸發執行，亦不會產出 GitHub Artifacts：

1. **套用更新封裝檔（`.github/workflows/apply-patch.yml`）**
   - 支援 `.patch` / `.diff` 補丁檔，或 `.zip` / `.tar.gz` 更新封裝檔。
   - 可透過 repo 內 `patches/` 目錄路徑或 `https://` 下載連結套用更新，並可選擇執行單元測試後建立 Pull Request 進行審查合併。
2. **手動驗證建置（`.github/workflows/android.yml`）**
   - 手動執行單元測試（`testDebugUnitTest`）與封裝建置（`assembleInternal`）。
3. **內部測試發布（`.github/workflows/internal-release.yml`）**
   - 於環境保護審核通過後，手動建置、簽章並透過 Firebase App Distribution 分發測試版本至指定測試群組（預設 `tester-group`）。

### GCP / Firebase 專案設定
- **Project ID**：`smarthomeworknotebook`（對應 `.firebaserc`）
- **Project Number**：`669102085243`
- **Android 套件名稱**：`com.smart.homeworknotebook`（`debug` 為 `.debug`）
- **Firebase Android App ID**：`1:669102085243:android:44c1465fb673c16a303ede`
- **App Distribution 群組**：`tester-group`
- **GitHub Secrets / Variables**：
  - `FIREBASE_APP_ID`：填入上述 Firebase Android App ID
  - `FIREBASE_SERVICE_ACCOUNT_JSON`：填入具備 Firebase App Distribution Admin 權限之 Service Account JSON 金鑰
  - `FIREBASE_TESTER_GROUPS`（Variable）：`tester-group`
  - `ANDROID_CERT_SHA256`（Variable）：發布簽章憑證的 SHA-256 指紋
