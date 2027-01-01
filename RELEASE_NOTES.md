# Consolu for Windows 1.22.0

Consolu can now tell you when a piece of text shows up in a tab, plus a round of server glance fixes.

## New

- **Tell me when text shows.** Right-click a tab and choose **Tell me when text shows…**, then type something like `Server started`, `BUILD SUCCESSFUL` or `Connection refused`. The first time it appears in that tab's output, Consolu tells you: a notice in the window, or a Windows notification and a flashing taskbar button if you're in another app. A tab in the back gets its dot. Colours and other formatting are ignored, so coloured output still matches, and case doesn't matter. What you type yourself (the shell echoing `grep started`) doesn't count. While it's waiting, a **Watching: …** chip sits above the terminal; its × stops it, and so does **Stop watching for text** in the tab menu. It says so once, then stops. It also works when bell notices are off, since you asked for this one.

## Improved

- **Copy link copies the address as it's printed.** 1.21 copied the percent-encoded form (`%5B` for `[`); opening a link still sends the encoded form.
- Inside another `ssh` in the tab, a full disk on the tab's own server turns the glance amber again (it's still named, so you know whose disk it is). Load and memory stay muted there.
- `ssh` back into the tab's own server (by its saved name or its address) no longer shows "figures for web1, not web1"; the glance reads as usual.
- A long saved server name is cut short in the glance inside another `ssh` (`Production API…: load …`), so the figures stay visible. The hint has the full name.
- A chroot or OpenVZ container with no `/` line in `df` shows its disk now (the last one `df` lists).
- On kernels without MemAvailable, tmpfs (shared memory) is no longer counted as free memory.
- An answer from before a reconnect is no longer counted as a miss against the new connection.

## Tested on every build

On top of the 1.21.0 checks, each build now also goes through, in the real window in English and 繁體中文:

- tab menu → Tell me when text shows → type the text → Enter: the chip shows; typing the text at the prompt doesn't count; the output saying it does, once; the chip goes away; the same text again says nothing
- the chip's ×: watching stops and the text no longer says anything
- a tab in the back: the notice still comes and the tab gets its dot
- a chroot-style `df` and tmpfs memory: the disk shows and memory reads right
- `ssh` to the tab's own server by name and by address: the glance isn't named; to another server with a full disk: named and amber, with room: muted
- a long server name inside another `ssh`: cut short and still inside the window
- closing a tab: its glance is forgotten
- right-click a link with `[ ]` and `{ }` → Copy link: the address as printed

## Known issues

- The server glance reads Linux's /proc and `df`, so it shows on Linux servers (and WSL), not on Windows, macOS or BSD servers. After three answers without /proc it stops for that tab and tries again once every 5 minutes (a slow answer doesn't count). It shows the root disk (`/`) only (in a chroot or OpenVZ container without a `/` line, the last disk `df` lists), and load is the 1-minute average. Inside a container, load and memory are usually the host machine's, not the container's. Inside a nested `ssh` it still shows the tab's own server, named in the text (a long name is cut short; the hint has it in full) and amber there only for a full disk. An `ssh` back into the tab's own server by its saved name or address counts as the same server. It runs one short command on the tab's connection every 15 seconds, only for the tab in front while Consolu is the active window; a server set to close idle connections counts that as activity, so the tab may not look idle to it.
- **Tell me when text shows** watches one tab's own output for one piece of text and tells you once, then stops. It matches within a line (text split over two lines doesn't count), ignores case, and while the line you're typing at the prompt contains the text (from your first key until Enter and the command's first line break), a match doesn't count, so a background job printing it right then is missed. Commands sent without typing them (a snippet, Type into all tabs, ↑ history or Tab completion) aren't known as typed, so their echo can count. It isn't kept when Consolu closes, and text a full-screen program (top, vim) puts on screen piece by piece may not match.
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

# Consolu for Windows 1.22.0（繁體中文）

Consolu 現在可以在分頁出現指定文字時通知你，伺服器狀況也修了一輪。

## 新功能

- **出現指定文字時通知我。** 在分頁上按右鍵，選 **出現指定文字時通知我…**，輸入像 `Server started`、`BUILD SUCCESSFUL` 或 `Connection refused` 這樣的文字。它第一次出現在那個分頁的輸出時，Consolu 會通知你：在視窗裡顯示通知；你在用別的程式時，改用 Windows 通知並讓工作列按鈕閃爍。在背景的分頁會加上圓點。顏色和其他格式都會忽略，所以有顏色的輸出一樣算，也不分大小寫。你自己輸入的內容（shell 回顯的 `grep started`）不算。等待時終端機上方會有 **等待中：…** 標籤，按 × 停止；分頁選單的 **停止等待這段文字** 也可以。它只通知一次就停止。你在設定裡關掉響鈴通知時也一樣會通知，因為這是你要求的。

## 改進

- **「複製連結」會複製畫面上顯示的網址。** 1.21 複製的是百分比編碼後的樣子（`[` 變成 `%5B`）；開啟連結時仍然送出編碼後的網址。
- 在分頁裡再 `ssh` 到別台時，分頁本身的伺服器磁碟快滿了，伺服器狀況會再變成琥珀色（仍然標出名稱，知道是哪一台的磁碟）；負載和記憶體在那裡維持淡色。
- 用儲存的名稱或位址 `ssh` 回分頁本身的伺服器時，不會再顯示「這是 web1 的數字，不是 web1」，伺服器狀況照常顯示。
- 在另一個 `ssh` 裡時，很長的伺服器名稱會截短（`Production API…：負載 …`），數字不會被擠掉；提示裡有完整名稱。
- `df` 沒有 `/` 那一行的 chroot 或 OpenVZ 容器，現在也看得到磁碟（`df` 列出的最後一個）。
- 在沒有 MemAvailable 的核心上，tmpfs（共享記憶體）不再被算成可用記憶體。
- 重新連線之前的回應，不再被算成新連線的一次失敗。

## 每個版本都會測試

除了 1.21.0 的檢查，每個版本現在還會在真實視窗裡（英文和繁體中文）測試：

- 分頁選單 → 出現指定文字時通知我 → 輸入文字 → Enter：出現標籤；在提示字元輸入那段文字不算；輸出出現時通知一次；標籤消失；同樣的文字再出現不會再通知
- 標籤的 ×：停止等待，文字再出現也不通知
- 在背景的分頁：一樣會通知，分頁加上圓點
- chroot 形式的 `df` 和 tmpfs 記憶體：磁碟會顯示、記憶體讀得正確
- 用名稱和位址 `ssh` 回分頁本身的伺服器：不標名稱；到磁碟快滿的另一台：標出名稱並變成琥珀色；磁碟還有空間：維持淡色
- 在另一個 `ssh` 裡的長伺服器名稱：截短，仍在視窗內
- 關閉分頁：它的伺服器狀況會被清掉
- 在含有 `[ ]` 和 `{ }` 的連結上按右鍵 → 複製連結：複製畫面上顯示的網址

## 已知問題

- 伺服器狀況是讀取 Linux 的 /proc 和 `df`，所以只在 Linux 伺服器（和 WSL）上顯示，Windows、macOS、BSD 伺服器不會。連續三次回應裡沒有 /proc 就暫停那個分頁，之後每 5 分鐘再試一次（回應太慢不算）。磁碟只顯示根目錄（`/`；在沒有 `/` 那一行的 chroot 或 OpenVZ 容器裡，顯示 `df` 列出的最後一個磁碟），負載是 1 分鐘平均值。在容器裡，負載和記憶體通常是主機的，不是容器本身的。在分頁裡再 `ssh` 到別台時，顯示的仍是分頁本身的伺服器，文字會標出它的名稱（名稱太長會截短，提示裡有完整名稱），只有磁碟快滿時才會變成琥珀色。用儲存的名稱或位址 `ssh` 回分頁本身的伺服器，算是同一台。它每 15 秒在分頁的連線上執行一個簡短指令，只針對目前顯示的分頁，而且只在 Consolu 是目前使用中的視窗時；設定成關閉閒置連線的伺服器會把它算成有活動，所以這個分頁可能不會被當成閒置。
- **出現指定文字時通知我** 只看一個分頁自己的輸出、只等一段文字，通知一次後就停止。文字要在同一行裡（分在兩行不算），不分大小寫；你在提示字元輸入的那一行含有這段文字時（從第一個按鍵到按下 Enter、指令印出第一個換行為止），比對到的不算，所以背景工作剛好在這時印出它會被漏掉。不是打字送出的指令（程式碼片段、輸入到所有分頁、↑ 歷史紀錄或 Tab 補全）不會被當成你輸入的，它們的回顯可能會算。關閉 Consolu 後不會保留，全螢幕程式（top、vim）一段一段畫在畫面上的文字也可能比對不到。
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
