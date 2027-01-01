# Consolu for Windows 1.20.0

See how busy your server is without typing a command, and errors coloured while a command is still running.

## New

- **Your server at a glance.** Above the terminal, next to Files and Port forwards, a connected tab now shows its server's load, memory in use and how full the disk is, like `load 0.42 · mem 41% · disk 61%`. Hover for the details (cores, GB used of total, GB free). It turns amber when memory or the disk is 90% full or the load is well above the number of cores, so a full disk shows before the build fails. It uses the tab's own connection (no extra sign-in) and updates every 15 seconds for the tab in front. Settings → Terminal turns it off.

## Improved

- **Output is coloured while a command runs, on any shell.** On a shell that reports its folder but doesn't mark where output starts (bash before 4.4 is one), errors and warnings used to be coloured only after the command finished. They're now coloured as they're printed. Text at the prompt still isn't.
- A localhost link reuses a saved forward to that port that another pane of the same server already has open, instead of trying to open a second one, and tells you when it opens on a different port here than on the server.
- `127.999.0.1` and similar addresses that aren't real are no longer taken for the server itself.
- 「v1.0 錯誤」, 「Python 3.0 錯誤」 and 「連線失敗 0.5 秒後重試」 are flagged again: a 0 that is part of a number isn't a count of none.
- A long command that wraps onto more lines after the window gets narrower stays uncoloured on every line.
- Long sessions keep their list of typed commands trimmed oldest first.

## Tested on every build

On top of the 1.19.0 checks, each build now also goes through:

- the server glance in the real window (English and 繁體中文): the load, memory and disk text above the terminal, the hover hint with cores and sizes, the amber colour on a 96% full disk, Off and On in Settings → Terminal with real clicks, and a server without /proc (only `df` answers) that shows nothing and stops being asked
- a command still running on a shell without output marks: its error line is coloured before the command ends, while text typed at the next prompt isn't
- a localhost link reusing a forward: a second Ctrl+click says which port it opened on here, and a link in a split pane opens through the saved forward the other pane holds, without a second forward

## Known issues

- The server glance reads Linux's /proc and `df`, so it shows on Linux servers (and WSL), not on Windows, macOS or BSD servers; after three answers without /proc it stops asking for that tab (a slow answer doesn't count). Inside a nested `ssh` it still shows the tab's own server. It shows the root disk (`/`) only, and load is the 1-minute average. It runs one short command on the tab's connection every 15 seconds, only for the tab in front while Consolu is the active window.
- Telling a command you typed from its output works best with the lines in Settings → Terminal. Without them (and on bash older than 4.4, which can't mark where output starts), output is coloured as it arrives, but a typed command line can still be coloured once it has run; text at the prompt before Enter never is.
- A localhost address opened with Ctrl+click keeps its port forward until you stop it in Port forwards or the tab closes. A link printed while the shell was inside another ssh opens as it is, since that localhost isn't this tab's server. Only addresses printed as text are forwarded; a link whose target is hidden behind other text (OSC 8) opens as before.
- Only a fixed set of words is coloured (error, failed, fatal, denied, refused, warning, deprecated and a few more, plus 錯誤, 失敗 and 警告). The list can't be edited yet; the colouring can be turned off in Settings → Terminal. A word the program printed in its own colour keeps that colour.
- When Connect all holds a host back until the one before it has signed in, a sign-in still open after a minute stops holding up the rest.
- Telling that the shell is inside another ssh is a best guess from what you type and what the shell prints. `ssh host command` (a one-off command) doesn't count as being there, and printing a line that reads exactly like "Connection to host closed." counts as leaving. It can't see an ssh end that prints nothing (`ssh -q`, `LogLevel QUIET`, Ctrl+C at the password or host-key prompt), and it can't see ssh run inside tmux or screen. If the guess is wrong, the notice's buttons still open the path on this server, or clear the guess with **I'm back on …**.
- A relative path is read from the folder the shell last reported when the line was printed. In `cd somewhere && make`, the shell reports the new folder only after the whole line ran, so relative paths that command printed are read from the folder before the `cd`. Absolute and `~/` paths aren't affected.
- Open in default app compares content only for files up to 2 MB (saves) and 64 MB (the server check); bigger files still go by size and time. While the tab is disconnected, saves stay on the PC; they're sent when the tab reconnects, and a closed tab leaves them in the temp folder (Show in folder), where they're removed a week later.
- The installer is not code-signed yet, so Windows SmartScreen may warn on first install. Choose **More info → Run anyway** to continue.
- Keeping the PC awake stops the idle timer, not a closed lid or the power button. On laptops with Modern Standby, Windows may still pause apps once the screen turns off; keep the screen on for a long transfer there.
- Scrollbar marks, command times, Jump and Copy last output only know about commands run since the tab opened, and need the shell to mark them (see Settings → Terminal).
- Copying a wrapped line where a wide character (Chinese, Japanese, Korean) didn't fit in the last column adds a space before it. The terminal stores that empty cell as an ordinary space, so it can't be told apart from one you typed.

# Consolu for Windows 1.20.0（繁體中文）

不用打指令就看得到伺服器忙不忙，指令還在跑時錯誤就會上色。

## 新功能

- **一眼看出伺服器狀況。** 連線中的分頁會在終端機上方、「檔案」和「連接埠轉送」旁邊，顯示伺服器的負載、記憶體用量和磁碟用量，例如 `負載 0.42 · 記憶體 41% · 磁碟 61%`。滑鼠移上去可以看細節（核心數、已用／總共幾 GB、還剩幾 GB）。記憶體或磁碟用到 90%，或負載明顯超過核心數時會變成琥珀色，磁碟快滿時在建置失敗前就看得到。它使用分頁本身的連線（不用再登入一次），前面的分頁每 15 秒更新一次。可以在「設定 → 終端機」關掉。

## 改進

- **指令執行中就上色，任何 shell 都一樣。** 會回報資料夾、但不會標出輸出從哪裡開始的 shell（例如 4.4 以前的 bash），以前要等指令跑完錯誤和警告才會上色，現在一印出就上色。提示字元上輸入的文字仍然不會上色。
- localhost 連結會沿用同一台伺服器的其他窗格已經開著的、轉送到那個連接埠的已存轉送，不會再試著開第二個；在這台電腦用的連接埠和伺服器上不同時也會告訴你。
- `127.999.0.1` 這類不存在的位址不再被當成伺服器本身。
- 「v1.0 錯誤」、「Python 3.0 錯誤」、「連線失敗 0.5 秒後重試」又會標出來了：數字裡的 0 不是「沒有」。
- 視窗變窄後換成好幾行的長指令，每一行都不會上色。
- 長時間的連線裡，記下的已輸入指令會從最舊的開始清掉。

## 每個版本都會測試

除了 1.19.0 的檢查，每個版本現在還會測試：

- 在真實視窗裡的伺服器狀況（英文和繁體中文）：終端機上方的負載、記憶體、磁碟文字，滑鼠移上去的提示裡有核心數和大小，磁碟用到 96% 時變成琥珀色，用真的點擊在「設定 → 終端機」關掉再打開，以及沒有 /proc（只有 `df` 有回應）的伺服器什麼都不顯示、也不再詢問
- 在不標出輸出的 shell 上還在執行的指令：錯誤那一行在指令結束前就上色，下一個提示字元輸入的文字則不會
- 沿用轉送的 localhost 連結：再 Ctrl+點選一次會說在這台電腦用哪個連接埠開啟；分割窗格裡的連結會透過另一個窗格開著的已存轉送開啟，不會多開一個轉送

## 已知問題

- 伺服器狀況是讀取 Linux 的 /proc 和 `df`，所以只在 Linux 伺服器（和 WSL）上顯示，Windows、macOS、BSD 伺服器不會；連續三次回應裡沒有 /proc 就不再詢問那個分頁（回應太慢不算）。在分頁裡再 `ssh` 到別台時，顯示的仍是分頁本身的伺服器。磁碟只顯示根目錄（`/`），負載是 1 分鐘平均值。它每 15 秒在分頁的連線上執行一個簡短指令，只針對前面的分頁，而且只在 Consolu 是目前使用中的視窗時。
- 要分辨你輸入的指令和它的輸出，最好加上「設定 → 終端機」裡的那幾行。沒有這幾行時（以及 4.4 以前的 bash，它無法標出輸出從哪裡開始），輸出一印出就會上色，但指令執行後那一行仍可能上色；按 Enter 之前在提示字元輸入的文字則一律不會上色。
- 用 Ctrl+點選開啟的 localhost 網址，它的連接埠轉送會一直開著，直到你在「連接埠轉送」停止它或關閉分頁。shell 在另一個 ssh 裡時印出的網址會照原樣開啟，因為那裡的 localhost 不是這個分頁的伺服器。只有以文字印出的網址會轉送；目標藏在其他文字後面的連結（OSC 8）照舊開啟。
- 只有固定的一組字會上色（error、failed、fatal、denied、refused、warning、deprecated 等，以及錯誤、失敗、警告），目前還不能自訂；可以在「設定 → 終端機」關閉。程式自己上色的字維持原本的顏色。
- 「全部連線」讓主機等前一台登入完才連線時，前一台的登入超過一分鐘還沒完成，就不再擋住後面的主機。
- 判斷 shell 是否在另一個 ssh 裡，是依你輸入的內容和 shell 印出的文字推測。`ssh 主機 指令`（一次性指令）不算進去；印出一行和「Connection to 主機 closed.」一模一樣的文字會被當成離開。ssh 結束時什麼都沒印（`ssh -q`、`LogLevel QUIET`、在密碼或主機金鑰提示時按 Ctrl+C）就看不出來，在 tmux 或 screen 裡執行的 ssh 也看不出來。猜錯時，通知上的按鈕仍然可以在這台伺服器開啟路徑，或用 **我已回到 …** 清除判斷。
- 相對路徑是依該行印出時 shell 最後回報的資料夾來解讀。執行 `cd 某處 && make` 時，shell 要等整行指令跑完才回報新資料夾，所以那個指令印出的相對路徑會用 `cd` 之前的資料夾解讀。絕對路徑和 `~/` 路徑不受影響。
- 用預設程式開啟只會比對 2 MB 以內檔案的內容（存檔）和 64 MB 以內的檔案（伺服器檢查）；更大的檔案仍只比對大小和時間。分頁中斷時存檔會留在電腦上，重新連線後才傳送；分頁關閉後留在暫存資料夾（在資料夾中顯示），一週後移除。
- 安裝程式尚未程式碼簽章，第一次安裝時 Windows SmartScreen 可能會警告。請選「其他資訊 → 仍要執行」繼續。
- 保持清醒只會擋住閒置睡眠，闔上筆電或按電源鍵仍會睡眠。支援新式待命（Modern Standby）的筆電在螢幕關閉後，Windows 仍可能暫停應用程式；在這類電腦上長時間傳輸時請讓螢幕保持開啟。
- 捲軸標記、指令耗時、跳到上一個／下一個指令和「複製上一個指令的輸出」只認得分頁開啟後執行的指令，而且需要 shell 標記指令（見「設定 → 終端機」）。
- 複製自動換行的內容時，如果最後一欄放不下中日韓等全形字，那個字前面會多一個空格。終端機把那個空格子存成一般空格，所以無法和你輸入的空格區分。
