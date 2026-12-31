# Consolu for Windows 1.3.0

Copy from the server straight to Windows, paste files to upload them, and a key that brings Consolu up from anywhere.

## New

- **Copy from tmux and Vim straight to Windows.** Programs on the server that copy with OSC 52 (tmux with `set-clipboard on`, Vim's osc52 plugins, Neovim with its osc52 clipboard provider, and many command-line tools) now put the text on your PC's clipboard, even through tmux and jump hosts. It's copy only: a remote program can never read your clipboard, so paste with Ctrl+V as usual. Only the tab you're looking at can copy, while Consolu is in front, and each copy shows a short note saying where it came from. Turn it off in **Settings → Terminal → Let remote programs copy to this PC's clipboard**.
- **Paste files to upload them.** Copy files in File Explorer, click into a terminal and press **Ctrl+V**: they upload to the tab's Files folder, exactly like dragging them onto the terminal (same progress and Replace-or-skip card). Nothing is typed into the shell. Folders, more than 5 files or more than 50 MB ask first.
- **A key to show or hide Consolu from any app.** In **Settings → Keyboard**, pick **Win+`** or **Ctrl+Alt+`** (the key left of 1, whatever your keyboard layout). Press it in any app to bring Consolu to the front; press it again to send it back. It's off until you pick one. Settings tells you if another app (such as Windows Terminal's quake mode) already uses that key, and Consolu tries again when you come back to it. On keyboards where Ctrl+Alt with that key types a character (AltGr, such as Spanish), Consolu leaves it alone.

## Tested on every build

On top of the 1.2.0 checks, each Windows build now also goes through:

- an OSC 52 copy sent in two pieces landing on the clipboard and taken out of the terminal stream, and nothing copied once the setting is off
- Ctrl+V of a file put on the clipboard by another process, the way Explorer does it, uploading it over SFTP; a pasted folder asks first, and Cancel uploads nothing
- the show / hide key restoring a minimised window and minimising it again (reported while it settles in)

## Known issues

- The installer is not code-signed yet, so Windows SmartScreen may warn on first install. Choose **More info → Run anyway** to continue.

# Consolu for Windows 1.3.0（繁體中文）

從伺服器直接複製到 Windows、貼上檔案就能上傳，還有一個在任何地方都能叫出 Consolu 的按鍵。

## 新功能

- **從 tmux 和 Vim 直接複製到 Windows。** 伺服器上用 OSC 52 複製的程式（開啟 `set-clipboard on` 的 tmux、Vim 的 osc52 外掛、使用 osc52 剪貼簿的 Neovim，以及許多命令列工具）現在會把文字放到你電腦的剪貼簿，經過 tmux 或跳板主機也一樣。只能複製：遠端程式永遠無法讀取你的剪貼簿，貼上請照常按 Ctrl+V。只有你正在看的分頁、且 Consolu 在前景時才能複製，每次複製都會顯示一則簡短提示，說明來自哪裡。可以在「設定 → 終端機 → 允許遠端程式複製到這台電腦的剪貼簿」關閉。
- **貼上檔案就能上傳。** 在檔案總管複製檔案，點一下終端機再按 **Ctrl+V**，檔案就會上傳到這個分頁的檔案資料夾，和拖曳到終端機完全一樣（同樣的進度和「取代或略過」卡片）。不會在 shell 裡輸入任何文字。資料夾、超過 5 個檔案或超過 50 MB 時會先詢問。
- **在任何程式裡一鍵顯示或隱藏 Consolu。** 在「設定 → 鍵盤」選擇 **Win+`** 或 **Ctrl+Alt+`**（數字 1 左邊的鍵，不論鍵盤配置）。在任何程式裡按下就會叫出 Consolu，再按一次就收起來。選擇前預設關閉。如果其他程式（例如 Windows Terminal 的 quake 模式）已經佔用這組快速鍵，設定裡會提示，回到 Consolu 時也會再試一次。在 Ctrl+Alt 加這個鍵會輸入字元的鍵盤上（AltGr，例如西班牙文），Consolu 不會使用它。

## 每次建置都會測試

除了 1.2.0 的檢查，每次 Windows 建置還會檢查：

- 分成兩段送出的 OSC 52 複製內容會進到剪貼簿、並從終端機資料中移除，關閉設定後不會複製
- 由另一個程式用檔案總管的方式把檔案放到剪貼簿後按 Ctrl+V，會透過 SFTP 上傳；貼上資料夾會先詢問，按取消不會上傳
- 顯示／隱藏快速鍵能還原最小化的視窗，再按一次會最小化（目前只記錄結果，不會讓建置失敗）

## 已知問題

- 安裝程式尚未進行程式碼簽署，第一次安裝時 Windows SmartScreen 可能會顯示警告。請選擇「其他資訊 → 仍要執行」繼續。

---

# Consolu for Windows 1.2.0

Small things that save time every day, and split shortcuts that work on more keyboards.

## New

- **Reconnect all dropped tabs.** After the PC sleeps for a long time or the network changes, every dropped session comes back with one click, from any tab's right-click menu or the command palette (Ctrl+Shift+P). It shows when two or more tabs have dropped (a split tab counts once).
- **Reopen closed tab.** Closed a tab by mistake? Find **Reopen closed tab** in the palette. It opens the same host again with the same name and route, and a split tab comes back split. It has no shortcut by default; you can give it one in **Settings → Keyboard**. The last 10 closed tabs are remembered until you quit.
- **Save output…** in the tab menu (and **Save output to a file** in the palette) saves what the pane shows, scrollback included, as a plain text file.

## Fixes

- **Split shortcuts on keyboards without a separate - or = key.** Alt+Shift+= and Alt+Shift+- need a key outside the number pad that types = or - without Shift. French AZERTY types - on the 6 key, which counts as the 6 key for shortcuts, so **Alt+Shift+)**, the key in the same place as the US -, now splits down too. The same rule applies to any other layout that lacks those keys. **Settings → Keyboard** and the shortcut sheet (Ctrl+/) show which key it is. German, Belgian, Spanish, UK and US keyboards keep working as before.
- Keys such as ß or ù can now be used in your own shortcuts.

## Tested on every build

On top of the 1.1.0 checks, each Windows build now also goes through:

- the French AZERTY key for Split down (simulated layout), and Settings → Keyboard naming it
- Reconnect all dropped tabs from the tab menu
- Save output writing the file (wide Chinese characters and long wrapped lines included), and Reopen closed tab from the palette bringing back a split tab with both panes
- the What's new card showing once after an upgrade and not again on the next start
- the What's new card and the paste card in Traditional Chinese

## Known issues

- The installer is not code-signed yet, so Windows SmartScreen may warn on first install. Choose **More info → Run anyway** to continue.

# Consolu for Windows 1.2.0（繁體中文）

每天都用得到的小功能，以及在更多鍵盤上都能用的分割快速鍵。

## 新功能

- **全部重新連線。** 電腦睡眠很久或網路變更後，從任一分頁的右鍵選單或命令面板（Ctrl+Shift+P）按一下，就能重新連上所有中斷的工作階段。有兩個以上分頁中斷時才會出現（分割的分頁算一個）。
- **重新開啟已關閉的分頁。** 不小心關掉分頁？在命令面板找「重新開啟已關閉的分頁」。它會用同樣的名稱和路線重新連到同一台主機，分割的分頁也會恢復分割。預設沒有快速鍵，可以在「設定 → 鍵盤」指定。關閉程式前，最近關閉的 10 個分頁都會記得。
- 分頁選單的 **「儲存輸出內容…」**（命令面板裡是「把輸出內容存成檔案」）會把窗格目前的內容（含捲動緩衝區）存成文字檔。

## 修正

- **沒有單獨 - 或 = 鍵的鍵盤也能用分割快速鍵。** Alt+Shift+= 和 Alt+Shift+- 需要數字鍵台以外、不按 Shift 就能打出 = 或 - 的鍵。法文 AZERTY 鍵盤是用 6 鍵打 -，但快速鍵會把它當成 6 鍵，所以現在和美式 - 鍵同位置的 **Alt+Shift+)** 也能向下分割。其他缺少這些鍵的鍵盤配置也適用同樣的規則。「設定 → 鍵盤」和快速鍵一覽（Ctrl+/）會顯示是哪個鍵。德文、比利時、西班牙文、英式和美式鍵盤照舊可用。
- ß、ù 這類按鍵現在也能用在自訂快速鍵。

## 每次建置都會測試

除了 1.1.0 的檢查，每次 Windows 建置還會檢查：

- 法文 AZERTY 鍵盤的向下分割按鍵（模擬鍵盤配置），以及「設定 → 鍵盤」的說明
- 從分頁選單全部重新連線
- 儲存輸出內容（含中文全形字和自動換行的長行），以及從命令面板重新開啟已關閉的分割分頁（兩個窗格都回來）
- 「新功能」卡片在升級後只出現一次，下次啟動不會再出現
- 繁體中文的「新功能」卡片和貼上確認卡片

## 已知問題

- 安裝程式尚未進行程式碼簽署，第一次安裝時 Windows SmartScreen 可能會顯示警告。請選擇「其他資訊 → 仍要執行」繼續。

---

# Consolu for Windows 1.1.0

Polish for split panes, plus a much bigger automated check on every Windows build.

## Fixes

- **The new pane gets the keyboard.** After **Split right** or **Split down** from the tab menu, typing used to keep going to the pane you split from. The new pane now takes the keyboard as soon as it connects, the same as with the Alt+Shift+= and Alt+Shift+- shortcuts. If you click another pane while the new one is still connecting, the keyboard stays where you clicked.

## Tested on every build

Each Windows build now opens the app at 150% scaling against two local SSH servers and goes through, with real mouse and keyboard input:

- splitting from the tab menu and with Alt+Shift+=, then Alt+Arrow between panes
- Alt+Shift+= from the main keyboard and Alt+Shift with the keypad +
- typing into all tabs, and stopping it with Esc three times
- the multi-line paste card, in light and dark themes
- Log to file
- adding your own shortcut in Settings → Keyboard, using it, and resetting it
- importing `~/.ssh/config` (Windows line endings, with ProxyJump)
- connecting through a jump host
- a local port forward: traffic through it, switching it off (the port closes), and the off switch staying easy to see in both themes
- picking a host colour
- the What's new card

## Known issues

- The installer is not code-signed yet, so Windows SmartScreen may warn on first install. Choose **More info → Run anyway** to continue.

# Consolu for Windows 1.1.0（繁體中文）

分割窗格的細節修正，並在每次 Windows 建置時加入更完整的自動檢查。

## 修正

- **新窗格會取得鍵盤輸入。** 以前從分頁選單選「向右分割」或「向下分割」後，打的字還是跑到原本的窗格。現在新窗格一連上就會取得鍵盤輸入，和 Alt+Shift+=、Alt+Shift+- 快速鍵一樣。如果新窗格還在連線時你點了其他窗格，鍵盤輸入會留在你點的窗格。

## 每次建置都會測試

每次 Windows 建置都會以 150% 縮放開啟程式，連到兩台本機 SSH 伺服器，用實際的滑鼠和鍵盤操作檢查：

- 從分頁選單和用 Alt+Shift+= 分割，再用 Alt+方向鍵切換窗格
- 主鍵盤的 Alt+Shift+=，以及 Alt+Shift 加數字鍵盤的 +
- 輸入到所有分頁，以及連按三次 Esc 停止
- 多行貼上確認卡片（淺色和深色主題）
- 記錄到檔案
- 在「設定 → 鍵盤」新增自訂快速鍵、使用後再重設
- 匯入 `~/.ssh/config`（Windows 換行格式 CRLF，含 ProxyJump）
- 經由跳板主機連線
- 本機連接埠轉送：資料能正常傳送、關閉開關後連接埠確實關閉，而且關閉狀態的開關在兩種主題下都清楚可見
- 選擇主機顏色
- 「新功能」卡片

## 已知問題

- 安裝程式尚未進行程式碼簽署，第一次安裝時 Windows SmartScreen 可能會顯示警告。請選擇「其他資訊 → 仍要執行」繼續。

---

# Consolu for Windows 1.0.1

A small bug-fix update to 1.0.0.

## Fixes

- Fixed a dropped first keystroke after switching panes with Alt+Arrow. Moving between split panes and then typing right away no longer loses the first letter.
- After switching to another window in the middle of an Alt shortcut, a single Alt press is no longer ignored once you come back.

## Known issues

- The installer is not code-signed yet, so Windows SmartScreen may warn on first install. Choose **More info → Run anyway** to continue.

# Consolu for Windows 1.0.1（繁體中文）

針對 1.0.0 的小幅修正。

## 修正

- 修正用 Alt+方向鍵切換窗格後，第一個按鍵會漏掉的問題。在分割窗格間切換後立刻打字，不會再少掉第一個字。
- 使用 Alt 快速鍵時切換到其他視窗，回來後單按一次 Alt 不會再被忽略。

## 已知問題

- 安裝程式尚未進行程式碼簽署，第一次安裝時 Windows SmartScreen 可能會顯示警告。請選擇「其他資訊 → 仍要執行」繼續。

---

# Consolu for Windows 1.0.0

The first full release. Everything below is new since 0.1.17.

## Highlights

- **Split panes.** Split a tab right or down and run several sessions side by side. Move between panes, resize and zoom them from the keyboard.
- **Cursor style.** Block, bar or underline, blinking or steady (Settings → Terminal).
- **Your own shortcuts.** Change any app shortcut in Settings → Keyboard. A key that is already in use is pointed out, and every shortcut can go back to its default.
- **Log to file.** Save everything a session prints to a text file.
- **Auto-reconnect.** A dropped connection comes back by itself, with a strip that shows the wait and a Cancel button. It never retries after a sign-in failure or a changed host key, and you can turn it off per host.
- **Resumable large transfers.** A cut-off upload or download keeps what was sent and picks up where it stopped. Before resuming, the end of the partial file is compared, and the size is checked when it finishes.
- **Type into all tabs.** Send the same keys to several sessions at once, and leave out the tabs you don't want.
- **Host colours.** Give a host a colour so its tabs stand out.
- **Jump host chains.** Reach a host through several jump hosts, saved hosts or a typed `user@host:port`. Each hop checks its own host key and signs in on its own, a hop that fails is named on the error, and loops are refused before anything is dialled.
- **Traditional Chinese, reviewed end to end.** Every screen and message checked again for Taiwan usage.
- **What's new.** This list shows once after an upgrade. Reopen it from Settings → About.

## Fixes and polish

- Deleting a host now warns about every host that reaches it, including hosts that go through it as part of another jump host's chain, and names them.
- A jump chain is checked again right before connecting, after the first hop's route is picked, so a route that would loop or repeat a hop is caught and the hop is named.

## Known issues

- The installer is not code-signed, so Windows SmartScreen may warn on first install. Choose **More info → Run anyway** to continue.

---

# Consolu for Windows 1.0.0（繁體中文）

第一個正式版本。以下是自 0.1.17 以來的新功能。

## 重點更新

- **分割窗格。** 把分頁向右或向下分割，並排執行多個工作階段。可以用鍵盤切換、調整大小或放大窗格。
- **游標樣式。** 方塊、直線或底線，可閃爍或固定不動（設定 → 終端機）。
- **自訂快速鍵。** 在「設定 → 鍵盤」更改任何快速鍵。按鍵已被使用時會提醒你，每個快速鍵也都能恢復預設值。
- **記錄到檔案。** 把工作階段輸出的所有內容存成文字檔。
- **自動重新連線。** 連線中斷後會自動恢復，並顯示等待狀態和「取消」按鈕。登入失敗或主機金鑰變更後不會重試，也可以針對個別主機關閉。
- **大型傳輸可續傳。** 中斷的上傳或下載會保留已傳送的部分，從停下的地方繼續；續傳前會比對已傳部分的結尾，完成後會核對檔案大小。
- **同時輸入到所有分頁。** 一次把相同的按鍵送到多個工作階段，也可以排除不需要的分頁。
- **主機顏色。** 幫主機設定顏色，讓它的分頁一眼就能認出來。
- **跳板主機路徑。** 經由多台跳板主機連到主機，可用已儲存的主機或直接輸入「使用者@主機:連接埠」。每台跳板各自檢查主機金鑰、各自登入；連線失敗時會指出是哪一台跳板，形成迴圈的路徑在連線前就會被擋下。
- **繁體中文全面校訂。** 每個畫面和訊息都以台灣用語重新檢查過。
- **新功能介紹。** 升級後會顯示一次這份清單，之後可以從「設定 → 關於」再次開啟。

## 修正與改進

- 刪除主機時，會列出所有經由它連線的主機，包括透過其他跳板主機路徑經過它的主機。
- 連線前，在選好第一台跳板的路線之後會再檢查一次跳板路徑；如果路線會形成迴圈或重複經過同一台跳板，會在連線前擋下並指出是哪一台。

## 已知問題

- 安裝程式沒有程式碼簽章，所以第一次安裝時，Windows SmartScreen 可能會顯示警告。請選擇「其他資訊 → 仍要執行」繼續安裝。
