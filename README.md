# Wi-Fi-Detection — WiFi分析（Android）

公司內部使用的 Wi-Fi／行動網路診斷工具。Android 8–16，介面可選 English、繁體中文、簡體中文，預設跟隨系統。

## 功能

| 分頁 | 內容 |
|---|---|
| 首頁 | 一鍵診斷（網路＋手機）、健康分數、背景卡頓監測與 24 小時趨勢、提醒記錄 |
| Wi-Fi | 目前連線詳情、即時訊號與掃描、頻道圖（依實際頻寬）、頻道與頻寬建議（可含 DFS）、安全檢查、附近熱點列表、CSV 匯出 |
| 場勘 | 背景記錄、文字或平面圖標記、訊號分布圖、Mesh 切換偵測、PDF 報告 |
| 行動網路 | SIM 1／2：業者、服務基地台、頻段、RSRP/RSRQ/SINR 與評級、鄰近基地台、5G NSA 判斷、記錄 |
| 工具 | 使用中分析、Ping、路由追蹤、DNS 比較、連接埠、MTU、IPv6、主動測速、同網段裝置（可命名、新裝置提示）、下載模式、低延遲模式、歷史記錄、設定與備份 |

所有資料只存在手機（SQLite），不上傳。2.x 的 CSV 記錄、提醒記錄與分析結果在第一次開啟 3.0 時自動匯入。

## 安裝

到本 repo 的 Releases 下載最新的 `WiFiAnalyzer.apk`，直接覆蓋安裝。只有 `main` 分支、而且模擬器測試全部通過才會發布。

## 專案結構

```
app/src/main/java/app/wifianalyzer/
  core/      純 Java 邏輯（診斷判斷、頻道計算、安全分析、下載、CSV、遮蔽…），有單元測試
  net/       量測：連線資訊、Wi-Fi 掃描（含系統頻率限制）、ping/TCP/DNS、基地台、測速
  data/      SQLite 資料庫、設定、備份還原、2.x 資料匯入
  service/   背景服務：監測、記錄、使用中分析、下載；通知；開機自動恢復
  ui/        畫面（5 個分頁＋歷史、記錄內容、平面圖、下載、設定、關於）、PDF 報告
app/src/test/          單元測試（JUnit，含本機 HTTP 伺服器的下載測試）
app/src/androidTest/   模擬器上的整合測試（每個畫面、每個服務、備份、匯入），會截圖
tools/                 CI 腳本、簡體字串產生器
```

## 編譯與測試

需要 JDK 17 與 Android SDK（compileSdk 36）。

    ./gradlew testDebugUnitTest lintDebug assembleRelease

只改純邏輯時，不需要 Android SDK 也能跑單元測試：

    javac -d /tmp/t -cp junit-4.13.2.jar app/src/main/java/app/wifianalyzer/core/*.java app/src/test/java/app/wifianalyzer/core/*.java
    java -cp /tmp/t:junit-4.13.2.jar:hamcrest-core-1.3.jar org.junit.runner.JUnitCore app.wifianalyzer.core.JudgeTest

介面語言：`values`＝English、`values-b+zh+Hant`＝繁體中文（台灣）。改了 `values-b+zh+Hant/strings.xml` 之後要重新產生簡體版：

    pip install opencc-python-reimplemented && python3 tools/gen_zh_cn.py

## CI（GitHub Actions）

每次 push：單元測試 → lint → 編譯 → Android 8、9、12、14、16 模擬器整合測試（含英文與繁中截圖）。
結果（日誌、截圖、測試產生的 PDF）寫到 `ci-logs` 分支的 `runs/<編號>-<commit>/`。
`main` 全部通過才發布 Release。

## 簽章金鑰（重要）

- 套件名稱 `app.wifianalyzer` 一直用同一把金鑰（alias `k`）簽章；金鑰遺失＝已安裝的 App 無法再更新。
- 金鑰**不放在 repo 裡**。CI 從 GitHub Secrets 讀取：
  1. `KEYSTORE_BASE64`：金鑰檔 `base64` 後的文字
  2. `KS_PASS`：金鑰密碼
- 沒有這兩個 Secret 時，CI 仍會測試與編譯，但 release APK 不簽章、也不會發布 Release。
- 本 repo 的版本號（versionCode）= 2000 + CI 執行編號，接續舊 repo 的 1043，所以可直接覆蓋安裝舊版。
- 金鑰與密碼請另外備份兩處，不要放進 repo。

## Android 開發者驗證

Google 的開發者驗證 2027 年起擴大到全球，之後未登記的 App 側載安裝會多一道麻煩的流程。
這支 App 只給內部使用，可用公司的 Android Developer Console 帳號登記套件名稱 `app.wifianalyzer` 與簽章金鑰的憑證。

## 已知限制

- Android 限制前景每 2 分鐘最多掃描 4 次 Wi-Fi，背景每 30 分鐘 1 次（開發人員選項可關閉限制）。
- 螢幕關閉時 Android 可能把背景檢測延到每 10 分鐘左右；可在首頁選「螢幕關閉時也每分鐘檢測」（較耗電）。
- Android 不允許讀取其他裝置的 MAC。
- Android 10 以下的基地台資料可能是系統快取（畫面會顯示資料時間）。
- 下載模式在 Android 15 以上每天背景最多 6 小時，到時會自動暫停，回到 App 按「繼續」即可。
