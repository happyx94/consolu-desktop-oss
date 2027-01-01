# Consolu for Windows 1.18.0

Errors stand out in the terminal, and Connect all asks fewer questions.

## New

- **Errors and warnings stand out.** Words like error, failed, fatal, Permission denied and warning are coloured in the terminal output (red for errors, yellow for warnings), on screen and in the scrollback, so a problem in a long log or build is easy to spot. One word per line is coloured: the first error word, or the first warning word if there's no error. Only whole words count: `error.log`, `/srv/errors/` and `--fail-fast` stay as they are, and "0 errors" or "no warnings" isn't flagged. Programs that colour their own output keep their colours, and full-screen programs such as vim, less and htop are left alone. Turn it off in Settings → Terminal.

## Improved

- **Connect all on hosts behind a new jump host** asks for the jump host's key once. Trusting it answers the same question for every other host going through it.
- **Connect all on hosts that need a password** asks one host at a time. The next host only starts connecting once you've answered the one before, so none of them times out on the server while its question waits behind another. A waiting tab shows as connecting and connects at once if you open it.
- Connect all now switches to the first host's own tab (not a duplicate of it), counts the tabs it really opened, asks first only when more than 8 *new* tabs would open, and reconnects a tab that is waiting to retry.
- The Connect all button names its group for screen readers and in its tooltip ("Connect all 3 hosts in Web").

## Fixes

- With a two-line prompt, the blank line above it could disappear when a new pane (Split, Duplicate) changed width right after opening in the same folder.
- 繁體中文: Connect all's notices read more naturally.

## Tested on every build

On top of the 1.17.0 checks, each build now also goes through:

- a search that narrows a group: the header counts the hosts shown, the button names the group, and Connect all opens exactly those, without asking (English and 繁體中文)
- two hosts behind a jump host whose key is new: one Trust connects both
- two hosts that need a password: the second waits until the first is answered, then asks
- error and warning words coloured on screen and in the scrollback, a file name like error.log left alone, and the switch in Settings turning it off and on (English and 繁體中文)
- the blank line above a two-line prompt surviving a width change
- the divider, Move pane and closed-tab memory checks now wait for what they check, so a busy build machine no longer fails them

## Known issues

- Only a fixed set of words is coloured (error, failed, fatal, denied, refused, warning, deprecated and a few more, plus 錯誤, 失敗 and 警告). The list can't be edited yet; the colouring can be turned off in Settings → Terminal. A word the program printed in its own colour keeps that colour.
- When Connect all holds a host back until the one before it has signed in, a sign-in still open after a minute stops holding up the rest.
- Telling that the shell is inside another ssh is a best guess from what you type and what the shell prints. `ssh host command` (a one-off command) doesn't count as being there, and printing a line that reads exactly like "Connection to host closed." counts as leaving. It can't see an ssh end that prints nothing (`ssh -q`, `LogLevel QUIET`, Ctrl+C at the password or host-key prompt), and it can't see ssh run inside tmux or screen. If the guess is wrong, the notice's buttons still open the path on this server, or clear the guess with **I'm back on …**.
- A relative path is read from the folder the shell last reported when the line was printed. In `cd somewhere && make`, the shell reports the new folder only after the whole line ran, so relative paths that command printed are read from the folder before the `cd`. Absolute and `~/` paths aren't affected.
- Open in default app compares content only for files up to 2 MB (saves) and 64 MB (the server check); bigger files still go by size and time. While the tab is disconnected, saves stay on the PC; they're sent when the tab reconnects, and a closed tab leaves them in the temp folder (Show in folder), where they're removed a week later.
- The installer is not code-signed yet, so Windows SmartScreen may warn on first install. Choose **More info → Run anyway** to continue.
- Keeping the PC awake stops the idle timer, not a closed lid or the power button. On laptops with Modern Standby, Windows may still pause apps once the screen turns off; keep the screen on for a long transfer there.
- Scrollbar marks, command times, Jump and Copy last output only know about commands run since the tab opened, and need the shell to mark them (see Settings → Terminal).
- Copying a wrapped line where a wide character (Chinese, Japanese, Korean) didn't fit in the last column adds a space before it. The terminal stores that empty cell as an ordinary space, so it can't be told apart from one you typed.

# Consolu for Windows 1.18.0（繁體中文）

終端機裡的錯誤一眼就看到，「全部連線」也少問幾次。

## 新功能

- **錯誤和警告一眼就看到。** 終端機輸出裡的 error、failed、fatal、Permission denied、warning 等字會上色（錯誤是紅色，警告是黃色），畫面上和捲動紀錄裡都一樣，長長的紀錄或建置輸出裡也能馬上找到問題。每一行只標一個字：第一個錯誤字詞；沒有錯誤時，標第一個警告字詞。只認完整的字：`error.log`、`/srv/errors/`、`--fail-fast` 不會上色，「0 errors」或「no warnings」也不會被標出來。程式自己上色的輸出維持原本的顏色，vim、less、htop 這類全螢幕程式也不受影響。可以在「設定 → 終端機」關閉。

## 改進

- **經由同一台新跳板主機的主機按「全部連線」**，只會問一次跳板主機的金鑰。信任之後，其他經由它的主機也一併回答。
- **需要密碼的主機按「全部連線」**，會一台一台問。前一台回答完，下一台才開始連線，所以不會有主機在等候時被伺服器判定逾時。等候中的分頁顯示為連線中，打開它就會馬上連線。
- 「全部連線」現在會切換到第一台主機本身的分頁（不是它的複製分頁），通知裡的數字是實際開啟的分頁數；只有超過 8 個*新*分頁時才會先問；正在等候重試的分頁會立刻重新連線。
- 「全部連線」按鈕的螢幕報讀文字和提示會寫出群組名稱（「全部連線：Web（3 台）」）。

## 修正

- 使用兩行提示字元時，新窗格（分割、複製分頁）在同一個資料夾開啟後如果馬上改變寬度，提示字元上方的空白行可能會消失。
- 繁體中文：「全部連線」的通知讀起來更自然。

## 每個版本都會測試

除了 1.17.0 的檢查，每個版本現在還會測試：

- 用搜尋縮小群組：標題顯示目前列出的台數，按鈕寫出群組名稱，「全部連線」只開啟這幾台，也不會先問（英文和繁體中文）
- 兩台經由新跳板主機的主機：按一次「信任」兩台都連上
- 兩台需要密碼的主機：第二台等第一台回答完才詢問
- 錯誤和警告字詞在畫面上和捲動紀錄裡都會上色，error.log 這種檔名不會，設定裡的開關可以關閉和開啟（英文和繁體中文）
- 兩行提示字元上方的空白行在寬度改變後仍然保留
- 分隔線、移動窗格和關閉分頁後釋放記憶體的檢查，改成等到要檢查的結果出現，忙碌的建置機器不會再讓它們失敗

## 已知問題

- 只有固定的一組字會上色（error、failed、fatal、denied、refused、warning、deprecated 等，以及錯誤、失敗、警告），目前還不能自訂；可以在「設定 → 終端機」關閉。程式自己上色的字維持原本的顏色。
- 「全部連線」讓主機等前一台登入完才連線時，前一台的登入超過一分鐘還沒完成，就不再擋住後面的主機。
- 判斷 shell 是否在另一個 ssh 裡，是依你輸入的內容和 shell 印出的文字推測。`ssh 主機 指令`（一次性指令）不算進去；印出一行和「Connection to 主機 closed.」一模一樣的文字會被當成離開。ssh 結束時什麼都沒印（`ssh -q`、`LogLevel QUIET`、在密碼或主機金鑰提示時按 Ctrl+C）就看不出來，在 tmux 或 screen 裡執行的 ssh 也看不出來。猜錯時，通知上的按鈕仍然可以在這台伺服器開啟路徑，或用 **我已回到 …** 清除判斷。
- 相對路徑是依該行印出時 shell 最後回報的資料夾來解讀。執行 `cd 某處 && make` 時，shell 要等整行指令跑完才回報新資料夾，所以那個指令印出的相對路徑會用 `cd` 之前的資料夾解讀。絕對路徑和 `~/` 路徑不受影響。
- 用預設程式開啟只會比對 2 MB 以內檔案的內容（存檔）和 64 MB 以內的檔案（伺服器檢查）；更大的檔案仍只比對大小和時間。分頁中斷時存檔會留在電腦上，重新連線後才傳送；分頁關閉後留在暫存資料夾（在資料夾中顯示），一週後移除。
- 安裝程式尚未程式碼簽章，第一次安裝時 Windows SmartScreen 可能會警告。請選「其他資訊 → 仍要執行」繼續。
- 保持清醒只會擋住閒置睡眠，闔上筆電或按電源鍵仍會睡眠。支援新式待命（Modern Standby）的筆電在螢幕關閉後，Windows 仍可能暫停應用程式；在這類電腦上長時間傳輸時請讓螢幕保持開啟。
- 捲軸標記、指令耗時、跳到上一個／下一個指令和「複製上一個指令的輸出」只認得分頁開啟後執行的指令，而且需要 shell 標記指令（見「設定 → 終端機」）。
- 複製自動換行的內容時，如果最後一欄放不下中日韓等全形字，那個字前面會多一個空格。終端機把那個空格子存成一般空格，所以無法和你輸入的空格區分。
