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
