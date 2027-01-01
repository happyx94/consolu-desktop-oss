# Consolu for Windows 1.17.0

Open a whole group of hosts in one click, plus steadier test runs and a couple of fixes.

## New

- **Connect all.** Each host group in the Hosts list now has a play button on its header. Click it to open every host in the group, each in its own tab, and Consolu switches to the first one. Hosts that already have a tab keep it (a dropped one reconnects), so clicking again never opens duplicates, and the notice says how many tabs were opened. A group with more than 8 hosts asks first. While a search is typed, it opens the hosts shown in that group.

## Fixes

- Deleting a host now also removes its pinned folders in Files.
- 繁體中文: "shell" is written the same way everywhere in the app.

## Tested on every build

On top of the 1.16.0 checks, each build now also goes through:

- Connect all on a group where one host is already open: one tab per host, the open one keeps its tab, every host connects (the one behind a jump host too), and a second click opens nothing new
- a group of 9 asks first, in English and 繁體中文, and Cancel opens nothing
- deleting a host from the window removes its pinned folders and leaves other hosts' pins alone
- several older checks now wait for what they check instead of a fixed pause (the taskbar progress, Enter to reconnect, the Ctrl+Alt setting, new panes opening in the same folder, prompt marks from a real bash, an SFTP server that quits, and a dropped session reported to a shared tab), so a busy build machine no longer fails them

## Known issues

- Telling that the shell is inside another ssh is a best guess from what you type and what the shell prints. `ssh host command` (a one-off command) doesn't count as being there, and printing a line that reads exactly like "Connection to host closed." counts as leaving. It can't see an ssh end that prints nothing (`ssh -q`, `LogLevel QUIET`, Ctrl+C at the password or host-key prompt), and it can't see ssh run inside tmux or screen. If the guess is wrong, the notice's buttons still open the path on this server, or clear the guess with **I'm back on …**.
- A relative path is read from the folder the shell last reported when the line was printed. In `cd somewhere && make`, the shell reports the new folder only after the whole line ran, so relative paths that command printed are read from the folder before the `cd`. Absolute and `~/` paths aren't affected.
- Open in default app compares content only for files up to 2 MB (saves) and 64 MB (the server check); bigger files still go by size and time. While the tab is disconnected, saves stay on the PC; they're sent when the tab reconnects, and a closed tab leaves them in the temp folder (Show in folder), where they're removed a week later.
- The installer is not code-signed yet, so Windows SmartScreen may warn on first install. Choose **More info → Run anyway** to continue.
- Keeping the PC awake stops the idle timer, not a closed lid or the power button. On laptops with Modern Standby, Windows may still pause apps once the screen turns off; keep the screen on for a long transfer there.
- Scrollbar marks, command times, Jump and Copy last output only know about commands run since the tab opened, and need the shell to mark them (see Settings → Terminal).
- Copying a wrapped line where a wide character (Chinese, Japanese, Korean) didn't fit in the last column adds a space before it. The terminal stores that empty cell as an ordinary space, so it can't be told apart from one you typed.

# Consolu for Windows 1.17.0（繁體中文）

一鍵開啟整個主機群組，測試更穩定，還有幾個修正。

## 新功能

- **全部連線。** 「主機」清單裡每個群組的標題上多了一個播放按鈕。按下去，群組裡的每台主機都會在各自的分頁開啟，並切換到第一台。已經有分頁的主機沿用原本的分頁（中斷的會重新連線），所以再按一次也不會重複開啟；通知會告訴你開了幾個分頁。超過 8 台主機的群組會先問你。輸入搜尋時，會開啟該群組裡目前顯示的主機。

## 修正

- 刪除主機時，也會一併移除它在「檔案」裡釘選的資料夾。
- 繁體中文介面裡的「shell」寫法統一了。

## 每個版本都會測試

除了 1.16.0 的檢查，每個版本現在還會測試：

- 在已經開著一台主機的群組按「全部連線」：每台主機一個分頁，開著的那台沿用原分頁，每台都連得上（包括經由跳板主機的那台），再按一次不會多開
- 9 台主機的群組會先詢問（英文和繁體中文），按「取消」什麼都不開
- 在視窗裡刪除主機會移除它的釘選資料夾，其他主機的釘選不受影響
- 幾個較舊的檢查改成等到要檢查的結果出現，而不是固定等一段時間（工作列進度、按 Enter 重新連線、Ctrl+Alt 設定、新窗格回到同一個資料夾、真實 bash 的提示字元標記、SFTP 伺服器結束，以及共用分頁收到工作階段中斷的通知），忙碌的建置機器不會再讓它們失敗

## 已知問題

- 判斷 shell 是否在另一個 ssh 裡，是依你輸入的內容和 shell 印出的文字推測。`ssh 主機 指令`（一次性指令）不算進去；印出一行和「Connection to 主機 closed.」一模一樣的文字會被當成離開。ssh 結束時什麼都沒印（`ssh -q`、`LogLevel QUIET`、在密碼或主機金鑰提示時按 Ctrl+C）就看不出來，在 tmux 或 screen 裡執行的 ssh 也看不出來。猜錯時，通知上的按鈕仍然可以在這台伺服器開啟路徑，或用 **我已回到 …** 清除判斷。
- 相對路徑是依該行印出時 shell 最後回報的資料夾來解讀。執行 `cd 某處 && make` 時，shell 要等整行指令跑完才回報新資料夾，所以那個指令印出的相對路徑會用 `cd` 之前的資料夾解讀。絕對路徑和 `~/` 路徑不受影響。
- 用預設程式開啟只會比對 2 MB 以內檔案的內容（存檔）和 64 MB 以內的檔案（伺服器檢查）；更大的檔案仍只比對大小和時間。分頁中斷時存檔會留在電腦上，重新連線後才傳送；分頁關閉後留在暫存資料夾（在資料夾中顯示），一週後移除。
- 安裝程式尚未程式碼簽章，第一次安裝時 Windows SmartScreen 可能會警告。請選「其他資訊 → 仍要執行」繼續。
- 保持清醒只會擋住閒置睡眠，闔上筆電或按電源鍵仍會睡眠。支援新式待命（Modern Standby）的筆電在螢幕關閉後，Windows 仍可能暫停應用程式；在這類電腦上長時間傳輸時請讓螢幕保持開啟。
- 捲軸標記、指令耗時、跳到上一個／下一個指令和「複製上一個指令的輸出」只認得分頁開啟後執行的指令，而且需要 shell 標記指令（見「設定 → 終端機」）。
- 複製自動換行的內容時，如果最後一欄放不下中日韓等全形字，那個字前面會多一個空格。終端機把那個空格子存成一般空格，所以無法和你輸入的空格區分。
