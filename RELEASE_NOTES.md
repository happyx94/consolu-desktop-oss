# Consolu for Windows 1.21.0

More web addresses open with Ctrl+click, and the server glance tells you why it turned amber.

## New

- **More links open with Ctrl+click.** Addresses with `[ ]`, `|`, `{ }`, `^` or a lone `%` in the path or query (`?filter[status]=open`, `/users/{id}`, `?q=a|b`) used to stay plain text. They're now links. Consolu sends those characters percent-encoded (`[` as `%5B` and so on) so Windows can open the address, and servers read it the same. A localhost one still opens through a port forward to the server.

## Improved

- **The server glance says why it's amber:** "Disk almost full", "Memory almost full" or "Load above core count" comes first in the hint.
- Inside another `ssh` in the tab, the glance now names the tab's own server (`web1: load …`) and stays muted, so its figures aren't read as the other machine's. The hint says whose they are.
- Older Linux servers show their cores and memory too: without `nproc` the cores come from /proc/cpuinfo, and kernels without MemAvailable (before 3.14) use free + buffers + cache.
- A server that gave three answers without /proc is asked again every 5 minutes, instead of never until you reconnect. A reconnect starts counting again.
- The disk figure is read from the right end of `df`'s line, so a device name with a space in it no longer hides it.
- `http://localhost:0/` is no longer forwarded as port 80.

## Tested on every build

On top of the 1.20.0 checks, each build now also goes through, in the real window in English and 繁體中文:

- an old server without `nproc` or MemAvailable: memory and cores still show
- a 96% full disk: the hint starts with why it's amber
- `ssh` to another machine inside the tab: the glance names the tab's server, stays muted and the hint says whose figures they are; after `exit`, back to normal
- a server that refuses three times and then answers again: the glance comes back without a reconnect
- Ctrl+click on a localhost address with `[ ]` and `|`: it opens encoded through a port forward; an address elsewhere with `[ ]` and `{ }` opens encoded without a forward; a `|` in a host name is still no link; in `curl …/x|jq` the link ends before the `|`

## Known issues

- The server glance reads Linux's /proc and `df`, so it shows on Linux servers (and WSL), not on Windows, macOS or BSD servers. After three answers without /proc it stops for that tab and tries again once every 5 minutes (a slow answer doesn't count). It shows the root disk (`/`) only, and load is the 1-minute average. Inside a container, load and memory are usually the host machine's, not the container's. Inside a nested `ssh` it still shows the tab's own server, now named in the text and never amber there. It runs one short command on the tab's connection every 15 seconds, only for the tab in front while Consolu is the active window; a server set to close idle connections counts that as activity, so the tab may not look idle to it.
- Telling a command you typed from its output works best with the lines in Settings → Terminal. Without them (and on bash older than 4.4, which can't mark where output starts), output is coloured as it arrives, but a typed command line can still be coloured once it has run; text at the prompt before Enter never is.
- A localhost address opened with Ctrl+click keeps its port forward until you stop it in Port forwards or the tab closes. A link printed while the shell was inside another ssh opens as it is, since that localhost isn't this tab's server. Only addresses printed as text are forwarded; a link whose target is hidden behind other text (OSC 8) opens as before. An address with a backslash, or with `|` or `{` in the host name, still isn't a link.
- Only a fixed set of words is coloured (error, failed, fatal, denied, refused, warning, deprecated and a few more, plus 錯誤, 失敗 and 警告). The list can't be edited yet; the colouring can be turned off in Settings → Terminal. A word the program printed in its own colour keeps that colour.
- When Connect all holds a host back until the one before it has signed in, a sign-in still open after a minute stops holding up the rest.
- Telling that the shell is inside another ssh is a best guess from what you type and what the shell prints. `ssh host command` (a one-off command) doesn't count as being there, and printing a line that reads exactly like "Connection to host closed." counts as leaving. It can't see an ssh end that prints nothing (`ssh -q`, `LogLevel QUIET`, Ctrl+C at the password or host-key prompt), and it can't see ssh run inside tmux or screen. If the guess is wrong, the notice's buttons still open the path on this server, or clear the guess with **I'm back on …**.
- A relative path is read from the folder the shell last reported when the line was printed. In `cd somewhere && make`, the shell reports the new folder only after the whole line ran, so relative paths that command printed are read from the folder before the `cd`. Absolute and `~/` paths aren't affected.
- Open in default app compares content only for files up to 2 MB (saves) and 64 MB (the server check); bigger files still go by size and time. While the tab is disconnected, saves stay on the PC; they're sent when the tab reconnects, and a closed tab leaves them in the temp folder (Show in folder), where they're removed a week later.
- The installer is not code-signed yet, so Windows SmartScreen may warn on first install. Choose **More info → Run anyway** to continue.
- Keeping the PC awake stops the idle timer, not a closed lid or the power button. On laptops with Modern Standby, Windows may still pause apps once the screen turns off; keep the screen on for a long transfer there.
- Scrollbar marks, command times, Jump and Copy last output only know about commands run since the tab opened, and need the shell to mark them (see Settings → Terminal).
- Copying a wrapped line where a wide character (Chinese, Japanese, Korean) didn't fit in the last column adds a space before it. The terminal stores that empty cell as an ordinary space, so it can't be told apart from one you typed.

# Consolu for Windows 1.21.0（繁體中文）

更多網址可以 Ctrl+點選開啟，伺服器狀況變成琥珀色時也會告訴你原因。

## 新功能

- **更多連結可以 Ctrl+點選。** 路徑或查詢字串裡有 `[ ]`、`|`、`{ }`、`^` 或單獨的 `%` 的網址（`?filter[status]=open`、`/users/{id}`、`?q=a|b`），以前只是文字，現在會變成連結；Consolu 會把這些字元以百分比編碼送出（`[` 變成 `%5B`，其他依此類推），讓 Windows 能開啟網址，伺服器讀起來是一樣的。localhost 的網址一樣會透過連接埠轉送到伺服器開啟。

## 改進

- **伺服器狀況會說明為什麼是琥珀色：** 提示一開頭會寫「磁碟快滿了」、「記憶體快用完了」或「負載超過核心數」。
- 在分頁裡再 `ssh` 到別台時，伺服器狀況會標出分頁本身的伺服器（`web1：負載 …`），並維持淡色，不會被當成另一台的數字；提示也會說明是哪一台的數字。
- 較舊的 Linux 伺服器也看得到核心數和記憶體：沒有 `nproc` 時從 /proc/cpuinfo 讀核心數，3.14 以前的 Linux 核心（kernel）沒有 MemAvailable，改用 free + buffers + cache 計算。
- 連續三次回應裡沒有 /proc 的伺服器，之後每 5 分鐘會再問一次，不再要等重新連線；重新連線後重新計算。
- 磁碟數字改從 `df` 那一行的最右邊往回讀，裝置名稱裡有空格時也不會看不到。
- `http://localhost:0/` 不再被當成 80 連接埠來轉送。

## 每個版本都會測試

除了 1.20.0 的檢查，每個版本現在還會在真實視窗裡（英文和繁體中文）測試：

- 沒有 `nproc` 和 MemAvailable 的舊伺服器：仍然顯示記憶體和核心數
- 磁碟用到 96%：提示一開頭就說明為什麼是琥珀色
- 在分頁裡 `ssh` 到另一台：伺服器狀況標出分頁的伺服器、維持淡色，提示說明是哪一台的數字；`exit` 之後恢復原狀
- 連續拒絕三次、之後又回應的伺服器：不用重新連線，伺服器狀況就會再出現
- Ctrl+點選含有 `[ ]` 和 `|` 的 localhost 網址：編碼後透過連接埠轉送開啟；其他網站含有 `[ ]` 和 `{ }` 的網址編碼後直接開啟、不開轉送；主機名稱裡有 `|` 的仍然不是連結；`curl …/x|jq` 的連結在 `|` 之前結束

## 已知問題

- 伺服器狀況是讀取 Linux 的 /proc 和 `df`，所以只在 Linux 伺服器（和 WSL）上顯示，Windows、macOS、BSD 伺服器不會。連續三次回應裡沒有 /proc 就暫停那個分頁，之後每 5 分鐘再試一次（回應太慢不算）。磁碟只顯示根目錄（`/`），負載是 1 分鐘平均值。在容器裡，負載和記憶體通常是主機的，不是容器本身的。在分頁裡再 `ssh` 到別台時，顯示的仍是分頁本身的伺服器，現在文字會標出它的名稱，而且不會變成琥珀色。它每 15 秒在分頁的連線上執行一個簡短指令，只針對目前顯示的分頁，而且只在 Consolu 是目前使用中的視窗時；設定成關閉閒置連線的伺服器會把它算成有活動，所以這個分頁可能不會被當成閒置。
- 要分辨你輸入的指令和它的輸出，最好加上「設定 → 終端機」裡的那幾行。沒有這幾行時（以及 4.4 以前的 bash，它無法標出輸出從哪裡開始），輸出一印出就會上色，但指令執行後那一行仍可能上色；按 Enter 之前在提示字元輸入的文字則一律不會上色。
- 用 Ctrl+點選開啟的 localhost 網址，它的連接埠轉送會一直開著，直到你在「連接埠轉送」停止它或關閉分頁。shell 在另一個 ssh 裡時印出的網址會照原樣開啟，因為那裡的 localhost 不是這個分頁的伺服器。只有以文字印出的網址會轉送；目標藏在其他文字後面的連結（OSC 8）照舊開啟。含有反斜線，或主機名稱裡有 `|`、`{` 的網址仍然不是連結。
- 只有固定的一組字會上色（error、failed、fatal、denied、refused、warning、deprecated 等，以及錯誤、失敗、警告），目前還不能自訂；可以在「設定 → 終端機」關閉。程式自己上色的字維持原本的顏色。
- 「全部連線」讓主機等前一台登入完才連線時，前一台的登入超過一分鐘還沒完成，就不再擋住後面的主機。
- 判斷 shell 是否在另一個 ssh 裡，是依你輸入的內容和 shell 印出的文字推測。`ssh 主機 指令`（一次性指令）不算進去；印出一行和「Connection to 主機 closed.」一模一樣的文字會被當成離開。ssh 結束時什麼都沒印（`ssh -q`、`LogLevel QUIET`、在密碼或主機金鑰提示時按 Ctrl+C）就看不出來，在 tmux 或 screen 裡執行的 ssh 也看不出來。猜錯時，通知上的按鈕仍然可以在這台伺服器開啟路徑，或用 **我已回到 …** 清除判斷。
- 相對路徑是依該行印出時 shell 最後回報的資料夾來解讀。執行 `cd 某處 && make` 時，shell 要等整行指令跑完才回報新資料夾，所以那個指令印出的相對路徑會用 `cd` 之前的資料夾解讀。絕對路徑和 `~/` 路徑不受影響。
- 用預設程式開啟只會比對 2 MB 以內檔案的內容（存檔）和 64 MB 以內的檔案（伺服器檢查）；更大的檔案仍只比對大小和時間。分頁中斷時存檔會留在電腦上，重新連線後才傳送；分頁關閉後留在暫存資料夾（在資料夾中顯示），一週後移除。
- 安裝程式尚未程式碼簽章，第一次安裝時 Windows SmartScreen 可能會警告。請選「其他資訊 → 仍要執行」繼續。
- 保持清醒只會擋住閒置睡眠，闔上筆電或按電源鍵仍會睡眠。支援新式待命（Modern Standby）的筆電在螢幕關閉後，Windows 仍可能暫停應用程式；在這類電腦上長時間傳輸時請讓螢幕保持開啟。
- 捲軸標記、指令耗時、跳到上一個／下一個指令和「複製上一個指令的輸出」只認得分頁開啟後執行的指令，而且需要 shell 標記指令（見「設定 → 終端機」）。
- 複製自動換行的內容時，如果最後一欄放不下中日韓等全形字，那個字前面會多一個空格。終端機把那個空格子存成一般空格，所以無法和你輸入的空格區分。
