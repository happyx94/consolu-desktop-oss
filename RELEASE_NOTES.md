# Consolu for Windows 1.16.0

Pin the folders you go to every day in Files, and path links in the terminal now get the details right: long paths, right-click, and paths printed inside another ssh.

## New

- **Pinned folders in Files.** The pin button at the top of the Files panel pins the folder you're looking at (`/var/log`, `/etc/nginx`, a project folder). Open the same menu later and one click takes you back, with no path to type. Pins are kept per saved host and survive restarts. To remove one, go to that folder and choose **Unpin this folder** in the same menu.

## Better

- **Path links that stay right.**
  - A path too long for one row now links as one path on every row it wraps onto. Hover either part and the whole path underlines; Ctrl+click on either part opens all of it.
  - Right-clicking a relative path (Settings → Terminal → Right-click: Paste) now uses the folder the shell was in when the line was printed, the same as Ctrl+click. Before, it used the folder the shell was in when you clicked.
  - Paths printed inside another ssh session no longer open a file of the same name on this tab's server. If you run `ssh`, `mosh` or `telnet` in a tab, or the shell's folder reports start naming another machine, Ctrl+click on a path printed there says which machine it's on, with a button to open it on this server anyway. When that session ends (`exit`, or ssh saying the connection was closed, timed out or broke), paths open as before. If the guess is ever wrong, the notice's **I'm back on …** button clears it and opens the path.
  - Content types like `text/html` or `application/json`, web addresses without `https://` like `example.com/docs`, and Windows switches like `/all`, `/?` or `/s` now stay plain text.
  - The first Ctrl+click on a folder opens Files straight at that folder, without showing your home folder or the shell's folder for a moment first.
- **Open in default app.**
  - If the connection dropped just as a save was being uploaded, the next save after reconnecting no longer says the file "changed on the server" when the server simply has your own upload. Before calling it a change, the server's copy is read back and compared (files up to 64 MB). If it holds exactly your save, nothing is sent again; if it holds something else, you're still asked first.
  - A save that keeps the file's size and its time (a same-length edit within the same second) is now noticed: files up to 2 MB are also compared by content.

## Tested on every build

On top of the 1.15.0 checks, each build now also goes through:

- Ctrl+click on a folder with Follow terminal folder on: Files lists only that folder
- right-click → Copy path on `src/main.c:7` after a `cd`: the folder from when it was printed
- `text/html`, `application/json`, `example.com/foo` and `/all` stay plain next to `conf.d/x.conf`, which links
- a path longer than the terminal is wide: one link on both rows, and Ctrl+click on the second row asks for the whole path
- `ssh` to another machine in the tab: Ctrl+click says where the path is and Open anyway opens this server's file; after `exit` it opens straight away; a folder report from another machine alone is enough, also when this tab's own shell never sent one; after an ssh that ended without a word, **I'm back on …** clears it
- Open in default app: a save the server already holds is not called a conflict and isn't uploaded again; a save that keeps both size and time is still uploaded
- pinned folders: pin, browse away, one click back, kept on disk for this host only, unpin
- the new notices, menu items and What's new in 繁體中文, word for word
- unit tests for ssh command lines (options, `sudo`, one-off commands, `-N`, IPv6), the lines that end a nested session (closed by the remote host, timeouts, broken pipes, one disconnect printed on two lines, git or scp errors inside that don't end it), content hashes, and the new plain-text cases

## Known issues

- Telling that the shell is inside another ssh is a best guess from what you type and what the shell prints. `ssh host command` (a one-off command) doesn't count as being there, and printing a line that reads exactly like "Connection to host closed." counts as leaving. It can't see an ssh end that prints nothing (`ssh -q`, `LogLevel QUIET`, Ctrl+C at the password or host-key prompt), and it can't see ssh run inside tmux or screen. If the guess is wrong, the notice's buttons still open the path on this server, or clear the guess with **I'm back on …**.
- A relative path is read from the folder the shell last reported when the line was printed. In `cd somewhere && make`, the shell reports the new folder only after the whole line ran, so relative paths that command printed are read from the folder before the `cd`. Absolute and `~/` paths aren't affected.
- Open in default app compares content only for files up to 2 MB (saves) and 64 MB (the server check); bigger files still go by size and time. While the tab is disconnected, saves stay on the PC; they're sent when the tab reconnects, and a closed tab leaves them in the temp folder (Show in folder), where they're removed a week later.
- The installer is not code-signed yet, so Windows SmartScreen may warn on first install. Choose **More info → Run anyway** to continue.
- Keeping the PC awake stops the idle timer, not a closed lid or the power button. On laptops with Modern Standby, Windows may still pause apps once the screen turns off; keep the screen on for a long transfer there.
- Scrollbar marks, command times, Jump and Copy last output only know about commands run since the tab opened, and need the shell to mark them (see Settings → Terminal).
- Copying a wrapped line where a wide character (Chinese, Japanese, Korean) didn't fit in the last column adds a space before it. The terminal stores that empty cell as an ordinary space, so it can't be told apart from one you typed.

# Consolu for Windows 1.16.0（繁體中文）

「檔案」現在可以釘選每天都會去的資料夾；終端機裡的路徑連結也更準確了：長路徑、右鍵選單，以及在另一個 ssh 裡印出的路徑。

## 新功能

- **「檔案」可以釘選資料夾。** 「檔案」面板上方的釘選按鈕可以釘選目前看的資料夾（`/var/log`、`/etc/nginx`、專案資料夾）。之後打開同一個選單，按一下就能回去，不用再輸入路徑。釘選依已儲存的主機分開保存，重新啟動後也還在。要移除時，到那個資料夾在同一個選單選 **取消釘選這個資料夾**。

## 改進

- **路徑連結更準確。**
  - 一行放不下、換到下一行的長路徑，現在每一行都屬於同一個連結。滑鼠移到任一段，整個路徑都會加上底線；按住 Ctrl 點任一段都會開啟完整路徑。
  - 在相對路徑上按右鍵（「設定 → 終端機 → 右鍵：貼上」）時，現在和按住 Ctrl 點一樣，使用該行印出時 shell 所在的資料夾；以前用的是按下去當時的資料夾。
  - 在另一個 ssh 工作階段裡印出的路徑，不會再開到這個分頁伺服器上同名的檔案。在分頁裡執行 `ssh`、`mosh` 或 `telnet`，或 shell 回報的資料夾開始指向另一台機器時，按住 Ctrl 點那裡印出的路徑會告訴你它在哪台機器上，並提供按鈕讓你仍在這台伺服器開啟。工作階段結束後（`exit`，或 ssh 說連線已關閉、逾時或中斷）就恢復原本的行為。萬一猜錯，按通知上的 **我已回到 …** 就會清除判斷並開啟路徑。
  - `text/html`、`application/json` 這類內容類型，`example.com/docs` 這類沒有 `https://` 的網址，以及 `/all`、`/?`、`/s` 這類 Windows 參數，現在都保持為一般文字。
  - 第一次按住 Ctrl 點資料夾時，「檔案」會直接開到那個資料夾，不會先閃過家目錄或 shell 所在的資料夾。
- **用預設程式開啟。**
  - 如果存檔正在上傳時連線剛好中斷，重新連線後的下一次存檔不會再因為伺服器上是你自己上傳的版本，就說檔案「在伺服器上已被修改」。判定為修改之前，會先讀回伺服器上的檔案比對內容（64 MB 以內）。內容和你的存檔完全相同就不再重傳；內容不同時仍然會先問你。
  - 大小和時間都沒變的存檔（同一秒內、長度相同的修改）現在也能發現：2 MB 以內的檔案會額外比對內容。

## 每個版本都會測試

除了 1.15.0 的檢查，每個版本現在還會測試：

- 開啟「跟隨終端機資料夾」時按住 Ctrl 點資料夾：「檔案」只列出那個資料夾
- `cd` 之後在 `src/main.c:7` 上按右鍵 →「複製路徑」：使用印出當時的資料夾
- `text/html`、`application/json`、`example.com/foo` 和 `/all` 保持一般文字，旁邊的 `conf.d/x.conf` 仍是連結
- 比終端機還寬的路徑：兩行是同一個連結，按住 Ctrl 點第二行會使用完整路徑
- 在分頁裡 `ssh` 到另一台機器：按住 Ctrl 點會說明路徑在哪裡，「仍要在…開啟」會開啟這台伺服器的檔案；`exit` 後直接開啟；只有另一台機器的資料夾回報也能判斷，這個分頁自己的 shell 從未回報時也一樣；ssh 無聲結束後，**我已回到 …** 可以清除判斷
- 用預設程式開啟：伺服器已經有的存檔不會被當成衝突，也不會重傳；大小和時間都沒變的存檔仍會上傳
- 釘選資料夾：釘選、離開、按一下回去、只為這台主機存到磁碟、取消釘選
- 新的通知、選單項目和「新功能」的繁體中文逐字檢查
- ssh 指令列（參數、`sudo`、一次性指令、`-N`、IPv6）、結束巢狀工作階段的訊息（遠端關閉、逾時、連線中斷、同一次中斷印成兩行，以及裡面 git 或 scp 的錯誤不算結束）、內容雜湊，以及新的一般文字案例的單元測試

## 已知問題

- 判斷 shell 是否在另一個 ssh 裡，是依你輸入的內容和 shell 印出的文字推測。`ssh 主機 指令`（一次性指令）不算進去；印出一行和「Connection to 主機 closed.」一模一樣的文字會被當成離開。ssh 結束時什麼都沒印（`ssh -q`、`LogLevel QUIET`、在密碼或主機金鑰提示時按 Ctrl+C）就看不出來，在 tmux 或 screen 裡執行的 ssh 也看不出來。猜錯時，通知上的按鈕仍然可以在這台伺服器開啟路徑，或用 **我已回到 …** 清除判斷。
- 相對路徑是依該行印出時 shell 最後回報的資料夾來解讀。執行 `cd 某處 && make` 時，shell 要等整行指令跑完才回報新資料夾，所以那個指令印出的相對路徑會用 `cd` 之前的資料夾解讀。絕對路徑和 `~/` 路徑不受影響。
- 用預設程式開啟只會比對 2 MB 以內檔案的內容（存檔）和 64 MB 以內的檔案（伺服器檢查）；更大的檔案仍只比對大小和時間。分頁中斷時存檔會留在電腦上，重新連線後才傳送；分頁關閉後留在暫存資料夾（在資料夾中顯示），一週後移除。
- 安裝程式尚未程式碼簽章，第一次安裝時 Windows SmartScreen 可能會警告。請選「其他資訊 → 仍要執行」繼續。
- 保持清醒只會擋住閒置睡眠，闔上筆電或按電源鍵仍會睡眠。支援新式待命（Modern Standby）的筆電在螢幕關閉後，Windows 仍可能暫停應用程式；在這類電腦上長時間傳輸時請讓螢幕保持開啟。
- 捲軸標記、指令耗時、跳到上一個／下一個指令和「複製上一個指令的輸出」只認得分頁開啟後執行的指令，而且需要 shell 標記指令（見「設定 → 終端機」）。
- 複製自動換行的內容時，如果最後一欄放不下中日韓等全形字，那個字前面會多一個空格。終端機把那個空格子存成一般空格，所以無法和你輸入的空格區分。
