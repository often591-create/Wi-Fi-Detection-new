# 交接文件：WiFi分析 4.2.6

> 給接手的人或 AI。先讀 `README.md`（功能、結構、建置），再讀這份（設計決定、驗證方式、待辦）。

## 1. 這一版做了什麼

### 4.2.6 後續可靠性修復

本次以已發布的 `56f190a84afe60ebaf8a73d6842910cd4e4b4359`（4.2.5 build 9）為基準。問題重現、修復規則及測試對照見 [RELIABILITY_FOLLOWUP.md](RELIABILITY_FOLLOWUP.md)。

- 下載的強 ETag 僅在同一最終資源網址下有效；只有完整 SHA-256 驗證可以支援輪換資源網址。雜湊不符後必須清除區塊進度並從頭取得資料，本機 I/O 失敗不能當作網路重試。
- `PendingObservation` 先保留已完成的分析，再由 `Store.addObservationOnce` 冪等寫入 SQLite；只有資料庫寫入與復原副本清理均完成才顯示儲存成功。未完成的分析會阻擋還原與刪除對應紀錄。鎖的順序與失敗情境見後續修復文件。
- 監控每日清理在離線／下載暫停分支之前執行，且只在清理成功後更新時間。停止後的舊工作不能重排程或發布狀態。
- `DocumentExport.State` 保留準備與複製工作，`BaseActivity` 在畫面重建後接手。先關閉並同步 `.part`，再改名為完整匯出；程序被終止時只接續完整的準備檔，不能把部分檔案當成功。
- 覆蓋配對先處理全體唯一同名點，再進行保守的位置配對。LTE SINR 使用 Android API 版本判定單位。平面圖依總像素限制記憶體，同時保護細長圖片比例。
- `Csv.spreadsheetText` 只處理匯出中的明確文字欄位；公式樣式名稱加上可見的 `text: ` 前綴，原資料留在 SQLite／備份。不能將此 helper 套到已格式化的負 SINR、訊號或座標字串，也不能改 raw `Csv.field/line/split` 的資料語意。

### 4.2.5 可靠性修復

本次以 `8c83af4246f3cc9bca83a4d2ccfab38b4dec4995` 為基準，逐項修復可重現的資料、下載、診斷與畫面重建問題。完整範圍、測試對照與實機驗收項目見 [RELIABILITY_REVIEW.md](RELIABILITY_REVIEW.md)。

- `Store` 集中保護錄製中的 session；寫入失敗不再計入即時統計。標記保存同一份取樣快照，SQLite 第 3 版為 Wi-Fi 樣本加入不可重用的持久 ID。
- `Downloader` 的跨請求續傳只接受強 ETag 或已提供的 SHA-256，並核對本機檔案與區塊進度。取消涵蓋檢查、重新導向、等候標頭與傳輸；進度保存必須先確保該快照已寫入磁碟。
- `Coverage.compare` 決定對照報告的證據來源（共同面積、配對測點、不可比較），不能回退到兩組不相干測點的整體比例。配對名稱必須唯一，已知位置也必須足夠接近。
- 匯出先寫入私有暫存檔；`BaseActivity` 保存小型 operation/arguments，而非僅保存記憶體中的 callback。檔案選擇器取消或結果重複送達都不會再次寫入。
- `Analyzer` 分別記錄路由器及外網的有效探測數。缺測不是健康證據；完整的 100% 丟包結果則仍是有效的失敗證據。
- 新增文字需同步英、繁中；`gen_zh_cn.py` 現在處理所有 `strings*.xml`，包含按功能拆分的新字串檔。


2.3 → 3.0 是重寫：從手動 `build.sh`（SDK 23 工具鏈）改成 Gradle 專案，targetSdk 36。
套件名稱 `app.wifianalyzer` 與簽章金鑰不變，所以可直接覆蓋安裝 2.x；2.x 的檔案（`files/logs/*.csv`、`files/cell1|2/*.csv`、`files/alerts.txt`、上次分析報告）第一次啟動時由 `LegacyImport` 匯入資料庫，原檔移到 `files/legacy/`。

### 去除的重複程式

| 原本 | 現在 |
|---|---|
| 3 個服務各自用反射建立通知頻道與通知 | `service/Notify`（頻道、builder、前景服務類型、receiver 註冊） |
| MainActivity／HomePage／CellPage 各一套 text/button/card/scroll/dp/message | `ui/Ui` |
| Wi-Fi 與行動網路各一套歷史清單、開啟、分享、刪除對話框 | `ui/HistoryActivity`、`ui/SessionActivity` |
| 兩套 CSV 記錄器 | `service/RecordService` ＋ `data/Store` |
| `parsePing` 與 `parseProbe` 重複的正規式；未使用的 `NetTools.ping` | `core/Ping.summary` |
| MainActivity.link() 與 Probe.gateway()/wifiNetwork() | `net/NetInfo` |
| WifiMath.quality 與 CellMath.quality | `CellMath.rssiLevel/rsrpLevel` ＋ `Texts.level` |
| 兩處反射讀熱狀態、兩處外網目標清單、四處通知權限檢查 | `Probe.thermal`、`Prefs.targets`、`Notify.allowed`／`BaseActivity.ask` |
| 自寫的左右滑動換頁（約 130 行） | 底部導覽列 |
| repo 裡的 `release/WiFiAnalyzer-2.1.apk`、`build.sh` | 刪除（Release 由 CI 產生） |

## 2. 設計決定（改之前先看）

- **文字不寫死在邏輯裡**：`core/` 的判斷結果是 `Finding`（代碼＋數字），畫面用 `ui/Texts` 轉成文字；資料庫存的也是代碼，所以換語言後舊報告也會跟著換。
- **語言**：英文在 `values/`（預設），繁中在 `values-b+zh+Hant/`；兩種簡體由 `tools/gen_zh_cn.py` 從繁中產生，不要手改。新增文字時英文與繁中都要加。
- **背景服務類型**：監測、記錄、使用中分析用 `specialUse`（＋有權限時加 `location`，才拿得到 BSSID）；下載用 `dataSync`（Android 15 起每天 6 小時，`onTimeout` 會暫停）。從開機或背景啟動時 `location` 類型會被拒，`Notify.foreground` 自動退回只用 `specialUse`。
- **螢幕關閉時的監測**：預設用 `setAndAllowWhileIdle` 鬧鐘，Doze 時會被拉長到約 10 分鐘；使用者可勾「螢幕關閉時也每分鐘檢測」改用 wake lock。每次檢測都寫進 `monitor` 表，空白時段在趨勢圖上看得到。
- **行動網路**：Android 10+ 每次讀取都呼叫 `requestCellInfoUpdate`，畫面顯示資料時間；5G NSA 用 `TelephonyDisplayInfo`（Android 12+）。
- **頻道建議**只列台灣開放的頻道（5 GHz 36–64、100–144、149–165；6 GHz 5925–6425 MHz）。
- **路由器判斷**：ping 不佳時再用 TCP 連 80/443/53 交叉驗證，避免把「路由器把 ping 排最後」誤判成 Wi-Fi 問題。
- **場勘的覆蓋計算**都在 `core/Coverage`（純 Java，有單元測試）：推估格網、達標比例、弱區（相連的未達標格子，小於量測範圍 3% 的忽略）、建議位置（從最近的 ≥ -55 dBm 處往弱區走，停在推估仍 ≥ -62 dBm 的最遠處）、前後對照的點配對（先保留全體唯一同名且座標相容的點；剩餘點再依距離配對，等距歧義不強配）。前後對照的面積只算兩次都有量到的格子。
- **比例尺**存在 `sessions.plan_width`（圖寬公尺）；有比例尺時推估範圍上限 7 m，沒有時用圖高的 0.35。
- **手機校正**存在 `sessions.calib`（量測當時的值），讀數原樣存、報告與平面圖顯示時才加上，改校正值不會動到舊記錄。`sessions.prev` 指向「改善前」那次量測；專案報告每層只取最新一次。
- **資料庫版本 3**：`onUpgrade` 保留 v1/v2 的 session 欄位升級，並在交易內重建 Wi-Fi 樣本表加入 `id INTEGER PRIMARY KEY AUTOINCREMENT`，保存原 rowid 與所有資料。舊備份先在 staging 副本升級再取代現用資料庫。
- **資料庫**用 rollback journal（關閉 WAL），備份是「交易中複製單一檔案」，還原會先驗證版本與資料表。

## 3. 怎麼驗證

| 項目 | 方式 | 狀態 |
|---|---|---|
| 核心邏輯 | `app/src/test`（含覆蓋推估、弱區、建議位置、前後配對；下載用本機 HTTP 伺服器測續傳與檔案變更） | CI |
| lint | `lintDebug`，錯誤即失敗（含 NewApi、字串格式） | CI |
| 模擬器 Android 8／9／12／14／16 | `app/src/androidTest/.../DeviceTest`：每個分頁與畫面、一鍵診斷、Wi-Fi 與行動網路記錄、平面圖、PDF 圖面匯入、比例尺、弱區、改善前後對照 PDF、背景監測、使用中分析、備份還原、2.x 匯入；每步截圖 | CI，結果在 `ci-logs` 分支 |
| 實機 | 見第 4 節 | **尚未做** |

讀 CI 結果：`git fetch origin ci-logs` → `runs/<編號>-<commit>/`：`build-logs/build.txt`、`emulator-<api>/api<api>/instrument.txt`、`logcat.txt`、`screens/*.png`、`screens/report.pdf`。

## 4. 實機驗收清單（模擬器測不到的）

1. 2.x 已安裝的手機直接安裝 3.0 → 舊記錄出現在「歷史記錄」。
2. 帶手機走動 10 分鐘做場勘（有 Mesh 更好）→ 標記點、切換節點有記錄 → 產生 PDF。
3. 開背景監測後關螢幕 30 分鐘、再拔掉路由器網路線 → 有提醒、趨勢圖有紅點。
4. 重新開機 → 監測自動恢復。
5. 行動網路頁：走動中 RSRP 會變、資料時間是秒級；5G 手機顯示 NSA/SA。
6. 下載 1 GB 檔案，中途關 Wi-Fi 60 秒再打開 → 自動續傳；填 SHA-256 → 驗證通過。
7. 小米／OPPO／vivo 手機：照首頁說明設定電池後，背景監測是否持續。
8. 匯入一份真實的建築 PDF（多頁、A3 以上）當平面圖 → 選頁、設比例尺（量一段已知長度）→ 報告上的公尺數合理。
9. 手機校正：兩支不同品牌手機在同一點各量一次，校正後兩者讀數差在 2 dB 內。
10. 改善前後：同一層先量一次、加一台 Mesh 後按「改善後再量一次」→ 對照報告的建議位置與實際好擺的位置是否接近。
11. 公司 Logo 用透明背景 PNG → PDF 封面不出現黑底。
12. 插 USB-C 轉 RJ45 網路線 → 工具頁的有線／Wi-Fi 對比能跑完。

## 5. 待辦與限制

- **4.2.3 外部審查（18 條）核對結果**：成立並已修的有 #1 網路綁定／換網偵測、#2 漫遊斷線只計抓到的、#4 備份還原回滾與上限、#5 下載逾時、#6 舊資料匯入、#8 資料不足、#12 重複排程、#14 每日清理、#15 續傳驗證、#16 裝置清單網路識別、#10 速度測試取消；#3 MTU 的說法不成立（無回應本來就視為失敗），但補了「掉包先重試」；#9 只在外網不佳時才會多試目標，結果是取最佳目標，未逐目標保存。**未動或需要實機／決策的**：#7 判斷門檻是固定值，需累積實測資料才能校準；#11 行動網路取樣的時間戳是讀取時間（年齡只在行動網路頁顯示）；#13 螢幕關閉時的電量需實機量測，現有「省電模式／精準模式」兩段；#17 App 需要明文 HTTP 才能下載 http 連結，已有警告對話框；#18 倉庫公開與否是使用者的決定。
- `Judge.Net.invalid`／`Analyzer.Sample.invalid`：測試期間 `NetInfo.route()`（預設網路＋Wi-Fi 網路＋路由器位址）變了，或預設網路不是這個 Wi-Fi，該次結果不採用。
- **4.2.4**：測速進度只由 `ToolsPage.refreshLog()` 寫到畫面（工作執行緒只設定 `live`／`barValue`，避免兩處搶著改同一個文字框）；`NetInfo.via()` 判斷預設網路類型（測速不指定網路，量的是預設網路）；`WifiMath.setWidth()` 負責把 ScanResult 的頻寬代碼轉成寬度與中心（160 MHz 常以「主 80 MHz＋整個頻道中心，相距 40 MHz」回報；真正的 80+80 以 `center2` 記第二個區塊）；`Coverage.suggest()` 找不到能維持 `BACKHAUL` 的位置就不給建議。
- Actions：預設 `contents: read`，只有 logs（推 ci-logs）與 release 兩個 job 是 `contents: write`；所有使用的 Actions 已釘選官方 tag 解析後的 commit SHA，註解保留對應 tag；更新時需重新驗證來源與測試。
- `Roaming.Event.gapMs` 是兩個取樣之間的間隔（上限），`downMs` 才是抓到斷線的跨度（下限）；判斷與報告只用 `downMs`。

- **關於頁的「檢查更新」**只在使用者按下時向 `api.github.com` 查最新 Release（`core/Update` 比對 tag 的 build 號與 versionCode）；repo 改名或搬家時要改 `Update.API`／`Update.PAGE`。
- **當機記錄**（`data/CrashLog`）只存在手機 `files/crash.txt`，使用者按「分享除錯資訊」才會送出。

- **簽章金鑰**只在 GitHub Secrets（`KEYSTORE_BASE64`、`KS_PASS`），repo 與歷史裡都沒有。沒有這兩個 Secret 時 CI 只測試編譯、不簽章也不發布。versionCode = 2000 + CI 執行編號（舊 repo 最後是 1043）；換 repo 或重建時，新的基數必須大於已發出的最大版本號，否則手機會拒絕更新。
- **Android 開發者驗證**（2027 起全球）：需要用公司帳號在 Android Developer Console 登記本 App。
- targetSdk 37（Android 17）時，Ping／裝置掃描連區域網路需要 `ACCESS_LOCAL_NETWORK` 執行期權限，升版時要一起加。
- 平面圖分布圖是距離加權推估，不是實測；PDF 有註明。弱區的建議位置不知道牆與樓板材質，只是下一次量測的起點。
- 雙重 NAT 只在第二站是 192.168.x.x 時判定（業者內部也會用 10.x、172.16–31.x），漏判比誤判好。
- 裝置清單無法取得 MAC（Android 限制），只靠 IP 與名稱。

## 已知限制（CI 實測）

- Android 6–7 的 PdfDocument 把中文字形存成 Type3 向量字，單頁場勘報告約 8 MB；Android 9 以上約 0.3–0.8 MB。這是系統 PDF 引擎的行為，App 端無法改善。
- GitHub 私有 repo 的 runner 只有 2 核、約 7 GB 可用磁碟；模擬器測試前要先清出空間（workflow 已處理），舊版映像開機後要等套件管理員就緒才能安裝（腳本已處理）。
