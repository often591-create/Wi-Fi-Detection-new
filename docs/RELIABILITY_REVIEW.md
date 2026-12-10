# 4.2.5 可靠性修復與驗證

基準：`8c83af4246f3cc9bca83a4d2ccfab38b4dec4995`（4.2.4）。

本次保留 Android 8–16、現有套件名稱、簽章設定與資料格式相容性，修正先前以原始碼與重現案例確認的問題。資料庫由 v2 升至 v3；升級在交易內進行，舊備份先在副本上驗證與升級。

## 修復範圍

| 領域 | 修復後的行為 | 主要回歸測試 |
|---|---|---|
| 錄製刪除及寫入失敗 | Store 集中保護正在錄製的 session；錄製停止且已排程寫入完成後才解除。SQLite 寫入失敗會停止並通知，失敗資料不增加畫面統計。 | `DataIntegrityTest` |
| 場勘標記 | 開啟標記時捕捉一份數值與時間快照；儲存成功才顯示。以持久 ID 刪除，不能因同時間戳或停止錄製而刪錯／刪不掉。 | `DataIntegrityTest` |
| 舊檔匯入 | 單一檔案交易完整，失敗可重試；既有完成旗標不阻止遺留檔案救回；再次執行不重複。 | `DataIntegrityTest` |
| 備份還原 | 逐版核對必要欄位、主鍵及外鍵完整性；v1/v2 在 staging 副本升級；失敗的驗證不取代現有資料。讀寫與換檔使用一致的鎖順序。 | `DataIntegrityTest`、既有 `DeviceTest` 備份案例 |
| 行動網路歷史 | SQL 先過濾 cell1/cell2，再排序與限制數量，較舊的行動記錄不再被新 Wi-Fi 記錄擠掉。 | `DataIntegrityTest` |
| 下載一致性 | 弱 ETag／單獨日期不能證明位元組相同；沒有強 ETag 或預期 SHA 時，重試從頭下載。恢復前核對每塊進度與目的檔真實長度。 | `DownloaderTest`、`DownloaderReliabilityTest`、`DownloadActivityProbeTest` |
| 下載取消 | 在開啟連線時即登記取消，涵蓋初始 probe、重新導向、等待 response headers、傳輸與 hash 驗證。 | `DownloaderReliabilityTest`、`DownloadActivityProbeTest` |
| 測速取消、任務畫面 | 初始延遲探測會檢查取消；任務刷新與取消 token 不能跨任務污染新結果。 | `SpeedTestCancellationTest`、`ToolsPageTaskTest` |
| 選擇檔案與權限 | 保存操作識別與小型參數；匯出內容先完整產生於私有檔案；Activity 重建後可處理結果，取消清理，重複送達不重做。 | `PickerLifecycleTest`、`PermissionLifecycleTest` |
| 有線／Wi-Fi 比較 | 缺少必要測速／探測時標記資料不足；只有有線偏慢時不判定共同寬頻瓶頸；結果文字不把未證實原因寫成事實。 | `CompareTest` |
| 使用中分析 | 分別統計有效路由器／外網測量；缺測與取樣太短不顯示正常；完整的丟包測量仍可產生異常結論。 | `AnalyzerTest`、`ReportTextTest` |
| 漫遊文字 | 只有一次離線取樣時顯示持續時間未知，不虛構至少一秒。 | `ReportTextTest`、既有 roaming 測試 |
| 改善前後報告 | 只有共同量測區域或可靠配對測點能形成改善結論。未配對整體統計僅作描述；不同圖面分開繪製。 | `CoverageTest`、既有 PDF 裝置測試 |
| 場勘摘要與推估語意 | 只有有效標記點時，明確列出標記數與缺少連續取樣，不誤稱完全沒有資料；訊號覆蓋達標與建議安裝位置不直接保證通話或回傳品質。 | `ReportTextTest`、實際 PDF 與畫面檢查 |
| 圖面標籤 | 文字依可用空間避開測點、建議節點、其他標籤與比例尺；名稱過長時保留訊號數值。實際量測與建議位置不變。極密集圖面仍可能沒有完全無重疊的位置。 | 既有 PDF 與場勘畫面產物的視覺檢查 |
| 掃描新鮮度 | 重讀快取不會更新觀測時間；沿用每個 ScanResult 的原始時間。 | `ScanFreshnessTest` |
| TCP 與 DNS | 顯示實際探測次數及 TCP 方法；指定 Network 時，同一 Network 負責 DNS、閘道與外網探測。雙網路同 private gateway 不可借用預設介面的 ICMP 結果；指定網路的閘道無 TCP 回應時保留未知。 | `TcpMeasurementsTest`、`GatewayMeasurementsTest`、網路實機驗收 |
| Android 8 基地台 | 舊 API 的 MCC/MNC 與 operator 正確比對，包含前導零與 unavailable，避免排除正確 SIM 的 serving cell。 | `CellReaderPlmnTest` |
| OWE 安全資訊 | OWE 與 transition 優先於泛用 RSN/WPA2 分類；transition 不宣稱每條連線都已加密。 | `SecurityRegressionTest` |
| 建置與語言 | 既有 Actions tag 解析到官方 commit 並釘選；新增字串同步英、繁中與產生的簡中。 | Gradle lint、資源一致性檢查、CI |

## 自動驗證

使用與 CI 相同的必要 gate：

```sh
./gradlew --no-daemon testDebugUnitTest lintDebug assembleDebug assembleDebugAndroidTest assembleRelease
```

下載測試使用本機 HTTP 伺服器刻意延遲回應標頭、傳回不同版本及不同 Range，檢查完成內容與取消行為。資料測試使用真實 SQLite、舊版 schema、故障注入及 Android service。畫面重建測試使用 ActivityScenario，並驗證保存的 Bundle 可經過 Parcel 邊界。

GitHub Actions 會在 API 26、28、31、34、36 執行所有 instrumentation 測試，再跑既有繁中畫面案例；任何建置、測試或應用程式 crash 都使 gate 失敗。只有 `main` 全部通過且有既有簽章設定時才發布。

實際通過數字、執行 SHA 與工作流程連結以本次 PR 的驗證紀錄為準；新增測試的存在不等於已通過。

## 訊號覆蓋與效能的區別

保留既有 -67 dBm 場勘覆蓋目標及 -62 dBm 候選位置演算法，並修正文案的推論界線。訊號強度達標並不能單獨證明通話順暢或回傳穩定；干擾、訊噪比、容量、延遲及丟包仍須量測。Cisco 的[場勘指引](https://www.cisco.com/c/en/us/support/docs/wireless/5500-series-wireless-controllers/116057-site-survey-guidelines-wlan-00.html)同時要求檢查訊號強度、SNR、覆蓋重疊與終端能力，不能把單一 RSSI 門檻當作完整的效能驗收。

## 實機驗收仍需覆蓋

模擬器不能證明所有實體網卡、基地台及廠商電源策略行為。發布前建議依以下場景驗收：

1. Android 8/8.1 雙 SIM 裝置：比較 SIM1/SIM2 的 serving cell、MCC/MNC、訊號及歷史。
2. 同時有 Wi-Fi／行動網路／USB Ethernet，且各網路有不同 DNS：確認指定介面的名稱解析與量測路徑一致。
3. OWE-only 與 OWE transition AP：比對系統實際 capabilities 與 App 顯示；反覆讀舊掃描不能讓鄰居資料保鮮。
4. SAF 提供者（本機、SD 卡與常用雲端文件服務）：大檔下載暫停／續傳、手動截短檔案、空間不足、移除權限、取消與重新開啟。
5. 場勘走動、命名期間改變訊號、停止後刪點，核對畫面、重新開啟記錄、CSV 與 PDF 一致；再量不同區域不能誤稱改善。
6. 錄製與監測時長時間關螢幕、切換網路，以及廠商省電策略；確認通知、實際資料與服務狀態一致。

SHA-256 為可選完整性驗證；強 ETag 能防止跨版本續傳混檔，不能取代對本機同長度內容遭外部改寫的完整雜湊驗證。備份中的圖面仍採既有逐檔安裝與失敗計數，並非資料庫、圖面和偏好設定的單一原子交易。
