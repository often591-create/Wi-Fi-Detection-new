# 4.2.6 後續可靠性修復

基準：`56f190a84afe60ebaf8a73d6842910cd4e4b4359`，即已發布的 4.2.5 build 9。本次保留套件名稱、簽章設定、SQLite 第 3 版及既有資料格式，針對已重現的缺陷修正；各項修復由對應的反例測試保護。

## 1. 基準版本的十項確證缺陷

| 問題與觸發方式 | 修復規則 | 回歸測試 |
|---|---|---|
| 一個下載網址重新導向至兩個不同資源，而兩者使用相同強 ETag／長度，原本可以拼出混合內容 | 未提供預期 SHA-256 時，同時檢查最終資源網址及強 ETag；每個回應的重新導向結果都要符合。舊 checkpoint 沒有資源網址則重新下載。提供 SHA-256 才可容許輪換網址，完成後仍必須驗證全檔 | `DownloadIdentityTest`、`DownloadRecoveryTest` |
| 雜湊不符後保留完成區塊，下次續傳不取回資料而重複驗證同一壞檔 | 清除進度並標記重新開始；介面提供「重新下載」，實際從頭傳輸 | `DownloadRecoveryTest`、`DownloadActivityProbeTest` |
| 本機 SAF 目的檔被刪除、失去寫入權限或 force/read 失敗時，誤當網路中斷持續重試 | 只有探測／傳輸的網路故障可以進入網路等待，本機 I/O 立即失敗；跨重試使用單調時鐘限制等待時間，有新進度才重新計算窗口 | `DownloadRecoveryTest`、`DownloadIdentityTest` |
| 自訂測速網址使用 HTTP 或非 443 埠，延遲測試仍固定連 443 | 下載、初始延遲及載入中延遲共用解析後的主機和埠；保留 query，忽略不送往 HTTP 的 fragment | `SpeedEndpointTest` |
| 先遇到附近的新測點會搶走之後唯一同名點的配對，輸入排序改變改善結論 | 先保留全部唯一同名且位置相容的配對，再處理剩餘點的雙向最近距離配對；等距歧義保持未配對 | `CoverageTest` |
| Android 8–10 LTE SINR 原始值 40／50 被當成 40／50 dB，而非 4／5 dB | API 26–29 依十分之一 dB 換算；API 30 以上使用 dB，並保留未知／範圍檢查 | `CellSinrTest`、`CellReaderSinrTest`、`MathTest` |
| 使用中分析的 SQLite insert 返回 -1 或拋出例外，卻清除結果並顯示完成 | 先保留帶唯一識別的復原副本，再冪等寫入；資料庫與副本清理都完成才成功；失敗保留結果供重試 | `ObservationPersistenceTest` |
| 監控在離線或下載暫停分支提前返回，每日保留期清理沒有執行 | 清理在提前返回之前執行，只有成功才更新清理時間；失敗下次重試 | `MonitorMaintenanceTest` |
| 報告仍在產生暫存檔時畫面重建，完成回呼只持有舊 Activity，匯出消失 | 準備與複製工作的 State 跨畫面重建保留；小型 Bundle 保存任務資訊；完整檔才開啟選擇器 | `PickerLifecycleTest`、`ExportRecoveryStateTest` |
| Wi-Fi 名稱等文字以 `=` 等公式前綴開頭，CSV 的一般引號跳脫不能阻止試算表將它當成公式 | 只在匯出的外部文字欄位加入可見的 `text: ` 前綴；數值欄位與 raw CSV API 不變，原始文字仍保留在資料庫及備份 | `CsvSpreadsheetTest`、`SessionCsvTest`、LibreOffice 無害公式實測 |

## 2. 相鄰流程與交叉檢查修復

- **分析副本清理失敗**：即使 SQLite 已寫入，`SharedPreferences.commit()` 返回 false 或拋例外時仍保留 pending 狀態。下一次重試查到原列，只完成副本清理。此時阻擋還原備份及刪除對應紀錄，避免殘留副本在資料庫替換後把舊結果重新插入。
- **儲存失敗提示**：監控樣本、監控警報，以及一次性診斷／測速／連線比較都檢查儲存結果。一次性報告仍留在目前畫面，提醒先保留副本；只有使用中分析有跨程序復原 journal。
- **停止服務的舊工作**：監控狀態、通知與排程的發布與停止使用短臨界區，避免一個舊工作等候 SQLite 後覆蓋新狀態；資料庫與網路操作留在鎖外。分析服務避免舊停止回呼結束新任務。
- **下載等待狀態**：手動暫停／取消不再顯示等待逾時；網路已連上但連續失敗也受到恢復窗口限制。
- **平面圖與熱圖**：處理薄至一個像素的 PNG／PDF；避免零尺寸 bitmap，限制輸出尺寸及熱圖格網。載入以總像素選取採樣，低總像素的細長舊圖保留原尺寸，避免改變既有尺度。若採樣會把短邊壓到不足一像素則拒絕載入，不輸出失真的比例。測試包含 `8192×1` 與 `1×8192`。
- **校正與對話框**：先檢查校正輸入是否有限且在 -20 至 20 內，才四捨五入；離開設定頁後中斷等待並忽略舊回呼。由 `Ui` 建立的對話框隨 Activity 銷毀清理，銷毀後的訊息不再嘗試開視窗。
- **CSV 匯出**：轉到背景逐列寫入，保留既有 UTF-8 BOM、CRLF、欄位順序、引號規則與未知值。`SessionCsvTest` 使用實際 ContentResolver 寫檔核對中文字、逗號、引號、換行、SINR，以及未知座標與真零。
- **CSV 公式注入**：以無害的 `=1+1` 驗證，原本輸出在啟用公式計算的 LibreOffice 中變成公式及數字 2，另存後原名稱也丟失。使用可見的 `text: ` 前綴，讓危險文字保持一般文字，而不是依賴特定試算表如何剝除單引號或 tab。這是匯出顯示格式的明確取捨，匯出頁會告知；不得擅自將前綴去掉後再交給試算表，也不應在舊檔遷移時自動剝除它。訊號、SINR、經緯度等數值仍按原格式輸出。客戶端實測範圍是本機 LibreOfficeDev 26.8，沒有宣稱已在 Excel 上完成驗收。
- **外部備份設定**：拒絕 portable 設定中錯誤的型別，先驗證再換資料庫；舊備份沒有設定檔仍可接受。這是針對損壞或手工修改備份的加固，正常 App 產生的備份並不會自然出現這種錯型別。

## 3. 不可破壞的狀態與鎖規則

### 完成的使用中分析

1. `Store.beginObservation()` 與還原共用 Store 鎖，分析開始與資料庫替換互斥。
2. `PendingObservation.retain()` 在嘗試 SQLite 前保存完整 summary 與 UUID。若 journal 也無法寫入，保留記憶體副本並明確提示。
3. `Store.addObservationOnce()` 在同一 Store 鎖內查找完整 summary／時間組合後寫入，UUID 區分不同分析。
4. 只有 SQLite 成功且 journal 清除確認成功，才移除 pending 並回報完成。重試清理失敗不會再插入同一列。
5. 儲存流程的鎖順序是 PendingObservation → Store。還原與刪除必須在取得 Store 鎖前載入 journal，鎖內只讀已初始化的 volatile 快照，不能倒過來等待 PendingObservation 鎖。

### 匯出

- 工作註冊必須早於背景準備執行緒，`onSaveInstanceState` 才能看見仍在準備的任務。
- `.part` 在 Writer 關閉後同步，再改名為完整 `.export`；只把完整檔交給檔案選擇器。
- 畫面重建由同一 retained State 交接 owner；UI 提示與開啟選擇器只在有效、已恢復的 Activity 上執行。
- 只有檔案選擇器 operation 的第一次有效結果能啟動複製。離開頁面後清理暫存由仍持有檔案的 worker 完成。
- App 程序被終止後，已完成的準備檔可以透過保存的 Bundle 接續；只有 `.part` 或正在複製時會顯示失敗，不宣稱部分外部檔案已匯出成功。

## 4. 驗證方式

完整本機建置閘門：

```sh
gradle --no-daemon testDebugUnitTest lintDebug assembleDebug assembleDebugAndroidTest assembleRelease
```

本次新增加的 Android 測試涵蓋真實 SQLite、Service、ContentResolver、Bitmap／PDF 及 ActivityScenario。它們在編譯成功後，仍須由 GitHub Actions 的 Android API 26、28、31、34、36 模擬器實際執行；不能把編譯或 JVM 替身測試當成裝置測試通過。

| 類別 | 新增案例重點 |
|---|---|
| `DownloadRecoveryTest`、`DownloadActivityProbeTest` | 壞檔重新傳輸、目的檔失效、恢復期限、重新下載按鈕 |
| `ObservationPersistenceTest` | insert 返回 -1、SQLite 拋例外、journal 寫入及清理 false／throw、程序狀態重載、重試冪等、服務通知／guard |
| `MonitorMaintenanceTest` | 離線清理、清理失敗重試、樣本寫入失敗、被停止的舊工作不得發布狀態 |
| `BackupObservationTest` | 錯型別設定不換資料庫、分析中與待存結果阻擋還原 |
| `PickerLifecycleTest`、`ExportRecoveryStateTest` | 準備中重建／離開、完整與部分暫存恢復、選擇器交付一次性 |
| `PlanImageTest`、`HeatmapGeometryTest` | 細長圖、座標範圍、比例尺、PNG／PDF 匯出、舊圖比例 |
| `SessionCsvTest` | UTF-8 BOM、CRLF、CSV 跳脫、未知值與座標 |
| `CsvSpreadsheetTest` | 公式樣式文字、前置空白／控制字元／全形變體的匯出保護，數值及 raw CSV API 不變 |
| `SettingsReliabilityTest` | 非法校正值不改舊值、銷毀後不得開對話框 |

工作流程保存 JVM XML、Lint、各 API instrumentation 結果、logcat、繁中截圖及 PDF。發布只能在 main 的建置與五個模擬器 job 全部成功、且簽章可用後進行。確切執行編號與結果應查該 commit 的 Actions，避免把上一版本的綠燈當成這一版的驗證。

## 5. 剩餘驗證範圍

- 如果儲存空間或權限問題同時使 SQLite 和復原 journal 都無法保存，且 App 程序隨後被終止，只有記憶體中的完成結果仍可能遺失；介面會提示先重試或分享。程式不能保證在無法寫入任何持久儲存時保住資料。
- 模擬器無法代替雙 SIM、OEM 省電策略、真實漫遊、USB 有線與 Wi-Fi 同時存在、不同雲端檔案供應器、以及長時間大檔下載的實機驗收。清單見 `HANDOFF.md`。
- 沒有預期 SHA-256 的下載，仍不能偵測目的檔在 App 外被等長竄改；強 ETag 驗證遠端表示，不是本機完整檔案校驗。
- 圖面覆蓋率、弱區與候選安裝點仍是依量測點的推估；不具備牆體材料與實測回傳品質，不能當成保證。

## 6. 平台依據

- [RFC 9110 §8.8.1](https://www.rfc-editor.org/rfc/rfc9110.html#section-8.8.1)：強 validator 的作用範圍是同一資源的表示，不能因不同資源有相同 ETag 就假定內容相同。
- [Android SQLite 寫入文件](https://developer.android.com/training/data-storage/sqlite)：`insert()` 失敗可回傳 -1，呼叫端必須檢查。
- AOSP `CellSignalStrengthLte`：[Android 10](https://github.com/aosp-mirror/platform_frameworks_base/blob/android-10.0.0_r1/telephony/java/android/telephony/CellSignalStrengthLte.java)、[Android 11](https://github.com/aosp-mirror/platform_frameworks_base/blob/android-11.0.0_r1/telephony/java/android/telephony/CellSignalStrengthLte.java)。前者 RSSNR 以十分之一 dB 保存，後者在 HAL 轉換時除以十，公開 getter 回傳 dB。
- [OWASP CSV Injection](https://community.owasp.org/attacks/CSV_Injection)、[OWASP WSTG](https://wstg.owasp.org/latest/11-Injection/18-CSV_Injection/)：CSV 欄位的格式跳脫不等於公式中和；不同試算表及另存再開可能有不同的處理，不能宣稱某種隱藏 escape 對所有下游流程都適用。
