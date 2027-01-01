# Consolu for Windows 1.19.0

Open a server's localhost in your browser with one Ctrl+click, and error colouring that only flags real problems.

## New

- **Open a server's localhost in your browser.** When a dev server, Jupyter or any web app on the server prints an address like `http://localhost:5173/` or `http://127.0.0.1:8888/?token=…`, Ctrl+click it in the SSH tab. Consolu forwards that port from the server and opens it in your browser on this PC at 127.0.0.1, path and token included. It uses the same port here when it's free (the next free one if not), reuses a forward you already have to that port, and tells you which port it picked. The forward shows in Port forwards, where you can stop it. Other addresses open as before.

## Improved

- **Commands you type aren't coloured.** `echo build failed`, `grep error app.log` and `git commit -m "fix error"` no longer light up, neither while you type them nor after they ran. Only the output is checked.
- **"No errors" isn't a problem.** 「沒有錯誤」, 「0 個錯誤」, 「錯誤：0」 and "0 errors" style lines aren't coloured. A 0 after a single word ("error: 0 is out of range", "Warning: 0 bytes free") is still flagged, since it's a value there, not a count.
- Connect all: a host behind a jump host that needs a password now waits its turn too, not only hosts that ask for their own password.
- Lines far back in a long scrollback are checked for error words too, a chunk at a time, instead of only the last few thousand lines.

## Fixes

- A session that ends no longer leaves its sign-in questions behind in memory.

## Tested on every build

On top of the 1.18.0 checks, each build now also goes through:

- a command whose output is coloured while the command line itself isn't, and text typed at the prompt staying uncoloured until it's cleared
- 「沒有錯誤」, 「0 個錯誤」 and "Found 0 errors" left alone next to a real Chinese error that is coloured
- a localhost address printed in the terminal, Ctrl+clicked: it opens at 127.0.0.1 on the server's own port when that's free here and on the next port when it isn't, through a forward that really reaches the server's port; a second click reuses it; a link printed inside another ssh and an address elsewhere open unchanged (English and 繁體中文)
- the real-shell prompt tests wait longer on a busy build machine instead of failing

## Known issues

- Telling a command you typed from its output needs the shell to mark where output starts (the lines in Settings → Terminal). Without them, a typed command line can still be coloured once it has run; text at the prompt before Enter never is.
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

# Consolu for Windows 1.19.0（繁體中文）

Ctrl+點一下就能在瀏覽器開啟伺服器的 localhost，錯誤上色也只標出真正的問題。

## 新功能

- **在瀏覽器開啟伺服器的 localhost。** 伺服器上的開發伺服器、Jupyter 或任何網頁應用程式印出 `http://localhost:5173/`、`http://127.0.0.1:8888/?token=…` 這類網址時，在 SSH 分頁裡 Ctrl+點選它。Consolu 會從伺服器轉送那個連接埠，並在這台電腦的瀏覽器以 127.0.0.1 開啟，路徑和 token 都保留。這台電腦的同一個連接埠沒被佔用時就用它（被佔用時改用下一個可用的），已經有轉送到那個連接埠時會直接沿用，也會告訴你用了哪個連接埠。轉送會列在「連接埠轉送」裡，可以在那裡停止。其他網址照舊開啟。

## 改進

- **你輸入的指令不會上色。** `echo build failed`、`grep error app.log`、`git commit -m "fix error"` 不論是輸入中還是執行後都不會再上色，只檢查輸出。
- **「沒有錯誤」不是問題。** 「沒有錯誤」、「0 個錯誤」、「錯誤：0」和「0 errors」這類的行不會上色。單一字詞（非複數）後面接 0（「error: 0 is out of range」、「Warning: 0 bytes free」）仍會標出，因為那裡的 0 是數值，不是數量。
- 「全部連線」：經由需要密碼的跳板主機連線的主機，現在也會排隊等候，不只是自己需要密碼的主機。
- 很長的捲動紀錄裡，較早的內容現在也會檢查錯誤字詞（分批處理），不再只看最後幾千行。

## 修正

- 連線結束後，不會再把它的登入詢問留在記憶體裡。

## 每個版本都會測試

除了 1.18.0 的檢查，每個版本現在還會測試：

- 指令的輸出會上色，指令那一行本身不會；在提示字元輸入的文字在清除前都不會上色
- 「沒有錯誤」、「0 個錯誤」、「Found 0 errors」不會上色，旁邊真正的中文錯誤會上色
- 終端機裡印出的 localhost 網址，Ctrl+點選後：這台電腦的同一個連接埠沒被佔用時就用它、被佔用時改用下一個，以 127.0.0.1 開啟，經由真的連到伺服器連接埠的轉送；再點一次會沿用同一個轉送；在另一個 ssh 裡印出的網址和其他網址照原樣開啟（英文和繁體中文）
- 用真實 shell 的提示字元測試在忙碌的建置機器上會多等一會兒，不會因此失敗

## 已知問題

- 要分辨你輸入的指令和它的輸出，shell 需要標出輸出從哪裡開始（「設定 → 終端機」裡的那幾行）。沒有這幾行時，指令執行後那一行仍可能上色；按 Enter 之前在提示字元輸入的文字則一律不會上色。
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
