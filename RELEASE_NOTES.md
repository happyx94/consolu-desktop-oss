# Consolu for Windows 1.25.0

Consolu can tell you when a tab's output stops, for the jobs whose last line you don't know.

## New

- **Tell me when it goes quiet.** Right-click a tab and choose **Tell me when it goes quiet**. Once output has started coming, Consolu tells you the first time nothing new has shown for 30 seconds: a notice in the window, or a Windows notification and a flashing taskbar button when you're in another app, and a dot on the tab if it's in the back. It's for builds, installs and copies that print as they go, where **Tell me when text shows** needs the last line in advance, and for places Consolu can't see a command finish, such as inside tmux or another ssh. A progress bar redrawing itself keeps it busy; tmux's status-bar clock doesn't. A **Waiting for quiet** chip above the terminal shows it's waiting, and its × (or **Stop waiting for quiet** in the same menu) stops it. While **Tell me when text shows** is on too, its chip shows and the wait is named in its hint.

## Improved

- In a window too narrow to show even a few letters of the **Watching: …** chip, the chip now hides instead of pushing past the buttons on the right; the tab menu still stops the watch.
- The terminal and the right-click menus now try Windows' Chinese fonts from one list, in the same order.

## Tested on every build

On top of the 1.24.0 checks, each build now also goes through, in the real window in English and 繁體中文:

- the tab menu's **Tell me when it goes quiet**, clicked where it is: the chip shows inside the window; nothing is said while nothing has moved, nor while lines keep coming; it's said once, in the window's language, a few seconds after they stop; a status-bar clock redrawn every second doesn't hold it back; × and the menu's Stop end it, and a tab in the back gets its notice and its dot
- the window checks run on a 1920×1200 and on a 1280×688 screen

## Known issues

- Log times are this PC's local time when the line reached Consolu, not the server's. A log that's already running keeps the format it started with.
- The server glance reads Linux's /proc and `df`, so it shows on Linux servers (and WSL), not on Windows, macOS or BSD servers. After three answers without /proc it stops for that tab and tries again once every 5 minutes (a slow answer doesn't count). It shows the root disk (`/`) only (in a chroot or OpenVZ container without a `/` line, the last disk `df` lists), and load is the 1-minute average. Inside a container, load and memory are usually the host machine's, not the container's. Inside a nested `ssh` it still shows the tab's own server, named in the text (a long name is cut short; the hint has it in full) and amber there only for a full disk. An `ssh` back into the tab's own server by its saved name, its address or the name its shell reported counts as the same server. It runs one short command on the tab's connection every 15 seconds, only for the tab in front while Consolu is the active window; a server set to close idle connections counts that as activity, so the tab may not look idle to it.
- **Tell me when text shows** watches one tab's own output for one piece of text and tells you once, then stops. It matches within a line (text split over two lines doesn't count) and ignores case. The line you're typing is open from your first key until Enter and the end of its echo (the output line that shows what you typed; if the shell never shows it, 200 lines or 30 seconds later); Ctrl+C and Ctrl+U close it. While it's open, a match doesn't count if that line holds the text, or if you used a key that makes the shell redraw the line (↑, Tab, the arrow keys, Ctrl+R and other Ctrl keys), since the shell can then put any text there. So a background job printing the text right then is missed. That includes a stray arrow or Ctrl key pressed while a command such as `tail -f` is running: counting pauses until you press Enter. Keys in a full-screen program (vim, less) don't count as editing a line. It isn't kept when Consolu closes, and text a full-screen program (top, vim) puts on screen piece by piece may not match.
- **Tell me when it goes quiet** waits for a new line, or a line redrawn from its start (a progress bar), and says so once when none has come for 30 seconds. A job that thinks for longer than that without printing (a long link step, a slow mirror) counts as quiet. Full-screen programs that keep redrawing (top, htop, `watch`) may never go quiet, or may go quiet while they're still running. tmux's status-bar clock doesn't keep it busy, but another status bar or clock that redraws with line breaks can. Nothing counts until the output has moved once after you ask, so asking at an idle prompt waits for the next command. The wait keeps going across a reconnect and starts over with the new shell: its login text counts as output, so you're told about 30 seconds after the new shell settles, even if the job ended with the old connection. It isn't kept when Consolu closes.
- Telling a command you typed from its output works best with the lines in Settings → Terminal. Without them (and on bash older than 4.4, which can't mark where output starts), output is coloured as it arrives, but a typed command line can still be coloured once it has run; text at the prompt before Enter never is.
- A localhost address opened with Ctrl+click keeps its port forward until you stop it in Port forwards or the tab closes. A link printed while the shell was inside another ssh opens as it is, since that localhost isn't this tab's server. Only addresses printed as text are forwarded; a link whose target is hidden behind other text (OSC 8) opens as before. An address with a backslash, or with `|` or `{` in the host name, still isn't a link.
- The built-in words are a fixed set (error, failed, fatal, denied, refused, warning, deprecated and a few more, plus 錯誤, 失敗 and 警告); add your own in Settings → Terminal, where the colouring can also be turned off. A line gets one colour: its first red word, or its first yellow word when it has no red one. A word the program printed in its own colour keeps that colour.
- When Connect all holds a host back until the one before it has signed in, a sign-in still open after a minute stops holding up the rest.
- Telling that the shell is inside another ssh is a best guess from what you type and what the shell prints. `ssh host command` (a one-off command) doesn't count as being there, and printing a line that reads exactly like "Connection to host closed." counts as leaving. It can't see an ssh end that prints nothing (`ssh -q`, `LogLevel QUIET`, Ctrl+C at the password or host-key prompt), and it can't see ssh run inside tmux or screen. If the guess is wrong, the notice's buttons still open the path on this server, or clear the guess with **I'm back on …**.
- A relative path is read from the folder the shell last reported when the line was printed. In `cd somewhere && make`, the shell reports the new folder only after the whole line ran, so relative paths that command printed are read from the folder before the `cd`. Absolute and `~/` paths aren't affected.
- Open in default app compares content only for files up to 2 MB (saves) and 64 MB (the server check); bigger files still go by size and time. While the tab is disconnected, saves stay on the PC; they're sent when the tab reconnects, and a closed tab leaves them in the temp folder (Show in folder), where they're removed a week later.
- The installer is not code-signed yet, so Windows SmartScreen may warn on first install. Choose **More info → Run anyway** to continue.
- Keeping the PC awake stops the idle timer, not a closed lid or the power button. On laptops with Modern Standby, Windows may still pause apps once the screen turns off; keep the screen on for a long transfer there.
- Scrollbar marks, command times, Jump and Copy last output only know about commands run since the tab opened, and need the shell to mark them (see Settings → Terminal).
- Copying a wrapped line where a wide character (Chinese, Japanese, Korean) didn't fit in the last column adds a space before it. The terminal stores that empty cell as an ordinary space, so it can't be told apart from one you typed.

# Consolu for Windows 1.25.0（繁體中文）

分頁的輸出停下來時，Consolu 可以通知你，適合那些不知道最後一行會是什麼的工作。

## 新功能

- **輸出停下來時通知我。** 在分頁上按右鍵，選 **輸出停下來時通知我**。輸出開始之後，只要連續 30 秒沒有新內容，Consolu 就會通知你一次：在視窗裡顯示通知；你在用別的程式時，改用 Windows 通知並讓工作列按鈕閃爍；分頁在後面時，分頁上會多一個點。適合邊跑邊印的建置、安裝和複製：**出現指定文字時通知我** 得先知道最後一行，而在 tmux 或另一個 ssh 裡，Consolu 也看不到指令何時結束。進度列在重畫時算是還在忙，tmux 狀態列的時鐘則不算。終端機上方的 **等待輸出停下** 標籤表示正在等待，按它的 ×（或同一個選單裡的 **不再等待輸出停下**）就會停止。**出現指定文字時通知我** 也開著時，會顯示它的標籤，等待輸出停下的事寫在它的提示裡。

## 改進

- 視窗窄到 **等待中：…** 標籤連幾個字都放不下時，標籤會先隱藏，不再擠到右邊的按鈕外面；分頁選單仍然可以停止等待。
- 終端機和右鍵選單現在從同一份清單、依相同順序選用 Windows 的中文字型。

## 每個版本都會測試

除了 1.24.0 的檢查，每個版本現在還會在真實視窗裡（英文和繁體中文）測試：

- 在分頁選單實際點選 **輸出停下來時通知我**：標籤顯示在視窗內；輸出還沒動過時不會通知，一直有新行時也不會；新行停下幾秒後，用視窗的語言通知一次；每秒重畫的狀態列時鐘不會讓它一直等下去；按 × 或選單裡的停止都會結束等待；在後面的分頁也會收到通知並多一個點
- 視窗檢查會在 1920×1200 和 1280×688 兩種螢幕上各跑一次

## 已知問題

- 記錄裡的時間是這台電腦收到那一行時的本地時間，不是伺服器的時間。已經在記錄中的檔案，會維持開始時的格式。
- 伺服器狀況是讀取 Linux 的 /proc 和 `df`，所以只在 Linux 伺服器（和 WSL）上顯示，Windows、macOS、BSD 伺服器不會。連續三次回應裡沒有 /proc 就暫停那個分頁，之後每 5 分鐘再試一次（回應太慢不算）。磁碟只顯示根目錄（`/`；在沒有 `/` 那一行的 chroot 或 OpenVZ 容器裡，顯示 `df` 列出的最後一個磁碟），負載是 1 分鐘平均值。在容器裡，負載和記憶體通常是主機的，不是容器本身的。在分頁裡再 `ssh` 到別台時，顯示的仍是分頁本身的伺服器，文字會標出它的名稱（名稱太長會截短，提示裡有完整名稱），只有磁碟快滿時才會變成琥珀色。用儲存的名稱、位址或它的 shell 回報的名稱 `ssh` 回分頁本身的伺服器，算是同一台。它每 15 秒在分頁的連線上執行一個簡短指令，只針對目前顯示的分頁，而且只在 Consolu 是目前使用中的視窗時；設定成關閉閒置連線的伺服器會把它算成有活動，所以這個分頁可能不會被當成閒置。
- **出現指定文字時通知我** 只看一個分頁自己的輸出、只等一段文字，通知一次後就停止。文字要在同一行裡（分在兩行不算），不分大小寫。你正在輸入的那一行，從第一個按鍵開始，到按下 Enter、它的回顯結束為止都算是「開著」（回顯就是輸出裡顯示你輸入內容的那一行；shell 一直沒有顯示的話，200 行或 30 秒後結束）；按 Ctrl+C 或 Ctrl+U 會結束它。這段期間，如果那一行含有這段文字，或你按了會讓 shell 重畫那一行的鍵（↑、Tab、方向鍵、Ctrl+R 等 Ctrl 組合鍵），比對到的都不算，因為這時 shell 可能把任何文字放上去。所以背景工作剛好在這時印出它會被漏掉。在 `tail -f` 之類的指令執行時不小心按到方向鍵或 Ctrl 組合鍵也一樣：要按一次 Enter 才會重新開始比對。全螢幕程式（vim、less）裡的按鍵不算是在編輯這一行。關閉 Consolu 後不會保留，全螢幕程式（top、vim）一段一段畫在畫面上的文字也可能比對不到。
- **輸出停下來時通知我** 等的是新的一行，或從行首重畫的一行（進度列）；連續 30 秒都沒有，就通知你一次。超過 30 秒都沒印東西的工作（很久的連結步驟、很慢的鏡像站）會被當成停下來了。一直重畫畫面的全螢幕程式（top、htop、`watch`）可能一直不會停下，也可能還在跑就被當成停下。tmux 狀態列的時鐘不會讓它以為還在忙，但其他用換行重畫的狀態列或時鐘可能會。要求之後，輸出要先動過一次才開始算，所以在閒置的提示字元要求時，會等到下一個指令。重新連線後會繼續等，並從新的 shell 重新算起：登入時印出的文字也算輸出，所以新的 shell 安靜下來約 30 秒後就會通知你，即使工作已經隨舊連線結束。關閉 Consolu 後不會保留。
- 要分辨你輸入的指令和它的輸出，最好加上「設定 → 終端機」裡的那幾行。沒有這幾行時（以及 4.4 以前的 bash，它無法標出輸出從哪裡開始），輸出一印出就會上色，但指令執行後那一行仍可能上色；按 Enter 之前在提示字元輸入的文字則一律不會上色。
- 用 Ctrl+點選開啟的 localhost 網址，它的連接埠轉送會一直開著，直到你在「連接埠轉送」停止它或關閉分頁。shell 在另一個 ssh 裡時印出的網址會照原樣開啟，因為那裡的 localhost 不是這個分頁的伺服器。只有以文字印出的網址會轉送；目標藏在其他文字後面的連結（OSC 8）照舊開啟。含有反斜線，或主機名稱裡有 `|`、`{` 的網址仍然不是連結。
- 內建會上色的字是固定的一組（error、failed、fatal、denied、refused、warning、deprecated 等，以及錯誤、失敗、警告）；可以在「設定 → 終端機」加上你自己的字詞，也可以在那裡關閉上色。一行只會有一種顏色：它的第一個紅色字，沒有紅色字時是第一個黃色字。程式自己上色的字維持原本的顏色。
- 「全部連線」讓主機等前一台登入完才連線時，前一台的登入超過一分鐘還沒完成，就不再擋住後面的主機。
- 判斷 shell 是否在另一個 ssh 裡，是依你輸入的內容和 shell 印出的文字推測。`ssh 主機 指令`（一次性指令）不算進去；印出一行和「Connection to 主機 closed.」一模一樣的文字會被當成離開。ssh 結束時什麼都沒印（`ssh -q`、`LogLevel QUIET`、在密碼或主機金鑰提示時按 Ctrl+C）就看不出來，在 tmux 或 screen 裡執行的 ssh 也看不出來。猜錯時，通知上的按鈕仍然可以在這台伺服器開啟路徑，或用 **我已回到 …** 清除判斷。
- 相對路徑是依該行印出時 shell 最後回報的資料夾來解讀。執行 `cd 某處 && make` 時，shell 要等整行指令跑完才回報新資料夾，所以那個指令印出的相對路徑會用 `cd` 之前的資料夾解讀。絕對路徑和 `~/` 路徑不受影響。
- 用預設程式開啟只會比對 2 MB 以內檔案的內容（存檔）和 64 MB 以內的檔案（伺服器檢查）；更大的檔案仍只比對大小和時間。分頁中斷時存檔會留在電腦上，重新連線後才傳送；分頁關閉後留在暫存資料夾（在資料夾中顯示），一週後移除。
- 安裝程式尚未程式碼簽章，第一次安裝時 Windows SmartScreen 可能會警告。請選「其他資訊 → 仍要執行」繼續。
- 保持清醒只會擋住閒置睡眠，闔上筆電或按電源鍵仍會睡眠。支援新式待命（Modern Standby）的筆電在螢幕關閉後，Windows 仍可能暫停應用程式；在這類電腦上長時間傳輸時請讓螢幕保持開啟。
- 捲軸標記、指令耗時、跳到上一個／下一個指令和「複製上一個指令的輸出」只認得分頁開啟後執行的指令，而且需要 shell 標記指令（見「設定 → 終端機」）。
- 複製自動換行的內容時，如果最後一欄放不下中日韓等全形字，那個字前面會多一個空格。終端機把那個空格子存成一般空格，所以無法和你輸入的空格區分。

# Consolu for Windows 1.24.0

Session logs can carry the time of every line, and the find bar shows what you search for in any language.

## New

- **Times in Log to file.** Turn on **Start each line in Log to file with the time** in Settings → Terminal, and every line of a log starts with the date and time it arrived, like `[2027-01-02 09:41:07] deploy done`. A line that arrives in pieces, or a progress bar redrawn for a minute, gets the time it began, and a command typed at a prompt that sat waiting gets the time you typed it. It's off by default and applies to logs started after you change it.

## Improved

- The find bar picks its font from what you type: English stays in the usual font, and Chinese, Korean and other scripts get a font that has them. (In 1.23.0 everyone got a Chinese font there, and Korean still showed as boxes.)
- The Chinese fonts for the right-click menus and the find bar are looked up once, while Consolu starts, so the first right-click or search no longer pauses on a PC with many fonts.
- A long server name cut short in the glance keeps a flag or an emoji joined from several (👨‍👩‍👧) whole.

## Tested on every build

On top of the 1.23.0 checks, each build now also goes through, in the real window in English and 繁體中文:

- Settings → Terminal: the log time switch shows inside the window and turns on with a click; a log then starts every line with today's date and the time; turned off, a new log has none
- the find bar: English search text keeps the usual font, Chinese search text and the count are drawn in a font that has them, and going back to English brings the usual font back
- the 600-pixel window also checks that the glance still shows

## Known issues

- Log times are this PC's local time when the line reached Consolu, not the server's. A log that's already running keeps the format it started with.
- The server glance reads Linux's /proc and `df`, so it shows on Linux servers (and WSL), not on Windows, macOS or BSD servers. After three answers without /proc it stops for that tab and tries again once every 5 minutes (a slow answer doesn't count). It shows the root disk (`/`) only (in a chroot or OpenVZ container without a `/` line, the last disk `df` lists), and load is the 1-minute average. Inside a container, load and memory are usually the host machine's, not the container's. Inside a nested `ssh` it still shows the tab's own server, named in the text (a long name is cut short; the hint has it in full) and amber there only for a full disk. An `ssh` back into the tab's own server by its saved name, its address or the name its shell reported counts as the same server. It runs one short command on the tab's connection every 15 seconds, only for the tab in front while Consolu is the active window; a server set to close idle connections counts that as activity, so the tab may not look idle to it.
- **Tell me when text shows** watches one tab's own output for one piece of text and tells you once, then stops. It matches within a line (text split over two lines doesn't count) and ignores case. The line you're typing is open from your first key until Enter and the end of its echo (the output line that shows what you typed; if the shell never shows it, 200 lines or 30 seconds later); Ctrl+C and Ctrl+U close it. While it's open, a match doesn't count if that line holds the text, or if you used a key that makes the shell redraw the line (↑, Tab, the arrow keys, Ctrl+R and other Ctrl keys), since the shell can then put any text there. So a background job printing the text right then is missed. That includes a stray arrow or Ctrl key pressed while a command such as `tail -f` is running: counting pauses until you press Enter. Keys in a full-screen program (vim, less) don't count as editing a line. It isn't kept when Consolu closes, and text a full-screen program (top, vim) puts on screen piece by piece may not match.
- Telling a command you typed from its output works best with the lines in Settings → Terminal. Without them (and on bash older than 4.4, which can't mark where output starts), output is coloured as it arrives, but a typed command line can still be coloured once it has run; text at the prompt before Enter never is.
- A localhost address opened with Ctrl+click keeps its port forward until you stop it in Port forwards or the tab closes. A link printed while the shell was inside another ssh opens as it is, since that localhost isn't this tab's server. Only addresses printed as text are forwarded; a link whose target is hidden behind other text (OSC 8) opens as before. An address with a backslash, or with `|` or `{` in the host name, still isn't a link.
- The built-in words are a fixed set (error, failed, fatal, denied, refused, warning, deprecated and a few more, plus 錯誤, 失敗 and 警告); add your own in Settings → Terminal, where the colouring can also be turned off. A line gets one colour: its first red word, or its first yellow word when it has no red one. A word the program printed in its own colour keeps that colour.
- When Connect all holds a host back until the one before it has signed in, a sign-in still open after a minute stops holding up the rest.
- Telling that the shell is inside another ssh is a best guess from what you type and what the shell prints. `ssh host command` (a one-off command) doesn't count as being there, and printing a line that reads exactly like "Connection to host closed." counts as leaving. It can't see an ssh end that prints nothing (`ssh -q`, `LogLevel QUIET`, Ctrl+C at the password or host-key prompt), and it can't see ssh run inside tmux or screen. If the guess is wrong, the notice's buttons still open the path on this server, or clear the guess with **I'm back on …**.
- A relative path is read from the folder the shell last reported when the line was printed. In `cd somewhere && make`, the shell reports the new folder only after the whole line ran, so relative paths that command printed are read from the folder before the `cd`. Absolute and `~/` paths aren't affected.
- Open in default app compares content only for files up to 2 MB (saves) and 64 MB (the server check); bigger files still go by size and time. While the tab is disconnected, saves stay on the PC; they're sent when the tab reconnects, and a closed tab leaves them in the temp folder (Show in folder), where they're removed a week later.
- The installer is not code-signed yet, so Windows SmartScreen may warn on first install. Choose **More info → Run anyway** to continue.
- Keeping the PC awake stops the idle timer, not a closed lid or the power button. On laptops with Modern Standby, Windows may still pause apps once the screen turns off; keep the screen on for a long transfer there.
- Scrollbar marks, command times, Jump and Copy last output only know about commands run since the tab opened, and need the shell to mark them (see Settings → Terminal).
- Copying a wrapped line where a wide character (Chinese, Japanese, Korean) didn't fit in the last column adds a space before it. The terminal stores that empty cell as an ordinary space, so it can't be told apart from one you typed.

# Consolu for Windows 1.24.0（繁體中文）

工作階段記錄可以在每一行加上時間；搜尋列也能顯示任何語言的搜尋內容。

## 新功能

- **記錄到檔案加上時間。** 在「設定 → 終端機」開啟 **記錄到檔案時，在每一行前面加上時間**，記錄的每一行開頭就會標出它出現的日期和時間，例如 `[2027-01-02 09:41:07] deploy done`。分好幾次才送完的一行，或重畫了一分鐘的進度列，標的是它開始的時間；在等了一陣子的提示字元後輸入的指令，標的是你輸入的時間。預設關閉，改了之後開始的記錄才會套用。

## 改進

- 搜尋列會依你輸入的內容選字型：英文維持原本的字型，中文、韓文等其他文字會用有那些字的字型。（1.23.0 在那裡一律用中文字型，韓文仍顯示成方框。）
- 右鍵選單和搜尋列用的中文字型，會在 Consolu 啟動時查一次，所以字型很多的電腦第一次按右鍵或搜尋時不會再停頓。
- 伺服器狀況裡截短的長伺服器名稱，不會把國旗或組合而成的表情符號（👨‍👩‍👧）切開。

## 每個版本都會測試

除了 1.23.0 的檢查，每個版本現在還會在真實視窗裡（英文和繁體中文）測試：

- 設定 → 終端機：記錄時間的開關在視窗內，點一下就會開啟；之後的記錄每一行開頭都有今天的日期和時間；關閉後，新的記錄就沒有
- 搜尋列：英文搜尋文字維持原本的字型，中文搜尋文字和結果數會用有那些字的字型顯示，改回英文後字型也會換回來
- 600 像素寬的視窗也會檢查伺服器狀況仍然顯示

## 已知問題

- 記錄裡的時間是這台電腦收到那一行時的本地時間，不是伺服器的時間。已經在記錄中的檔案，會維持開始時的格式。
- 伺服器狀況是讀取 Linux 的 /proc 和 `df`，所以只在 Linux 伺服器（和 WSL）上顯示，Windows、macOS、BSD 伺服器不會。連續三次回應裡沒有 /proc 就暫停那個分頁，之後每 5 分鐘再試一次（回應太慢不算）。磁碟只顯示根目錄（`/`；在沒有 `/` 那一行的 chroot 或 OpenVZ 容器裡，顯示 `df` 列出的最後一個磁碟），負載是 1 分鐘平均值。在容器裡，負載和記憶體通常是主機的，不是容器本身的。在分頁裡再 `ssh` 到別台時，顯示的仍是分頁本身的伺服器，文字會標出它的名稱（名稱太長會截短，提示裡有完整名稱），只有磁碟快滿時才會變成琥珀色。用儲存的名稱、位址或它的 shell 回報的名稱 `ssh` 回分頁本身的伺服器，算是同一台。它每 15 秒在分頁的連線上執行一個簡短指令，只針對目前顯示的分頁，而且只在 Consolu 是目前使用中的視窗時；設定成關閉閒置連線的伺服器會把它算成有活動，所以這個分頁可能不會被當成閒置。
- **出現指定文字時通知我** 只看一個分頁自己的輸出、只等一段文字，通知一次後就停止。文字要在同一行裡（分在兩行不算），不分大小寫。你正在輸入的那一行，從第一個按鍵開始，到按下 Enter、它的回顯結束為止都算是「開著」（回顯就是輸出裡顯示你輸入內容的那一行；shell 一直沒有顯示的話，200 行或 30 秒後結束）；按 Ctrl+C 或 Ctrl+U 會結束它。這段期間，如果那一行含有這段文字，或你按了會讓 shell 重畫那一行的鍵（↑、Tab、方向鍵、Ctrl+R 等 Ctrl 組合鍵），比對到的都不算，因為這時 shell 可能把任何文字放上去。所以背景工作剛好在這時印出它會被漏掉。在 `tail -f` 之類的指令執行時不小心按到方向鍵或 Ctrl 組合鍵也一樣：要按一次 Enter 才會重新開始比對。全螢幕程式（vim、less）裡的按鍵不算是在編輯這一行。關閉 Consolu 後不會保留，全螢幕程式（top、vim）一段一段畫在畫面上的文字也可能比對不到。
- 要分辨你輸入的指令和它的輸出，最好加上「設定 → 終端機」裡的那幾行。沒有這幾行時（以及 4.4 以前的 bash，它無法標出輸出從哪裡開始），輸出一印出就會上色，但指令執行後那一行仍可能上色；按 Enter 之前在提示字元輸入的文字則一律不會上色。
- 用 Ctrl+點選開啟的 localhost 網址，它的連接埠轉送會一直開著，直到你在「連接埠轉送」停止它或關閉分頁。shell 在另一個 ssh 裡時印出的網址會照原樣開啟，因為那裡的 localhost 不是這個分頁的伺服器。只有以文字印出的網址會轉送；目標藏在其他文字後面的連結（OSC 8）照舊開啟。含有反斜線，或主機名稱裡有 `|`、`{` 的網址仍然不是連結。
- 內建會上色的字是固定的一組（error、failed、fatal、denied、refused、warning、deprecated 等，以及錯誤、失敗、警告）；可以在「設定 → 終端機」加上你自己的字詞，也可以在那裡關閉上色。一行只會有一種顏色：它的第一個紅色字，沒有紅色字時是第一個黃色字。程式自己上色的字維持原本的顏色。
- 「全部連線」讓主機等前一台登入完才連線時，前一台的登入超過一分鐘還沒完成，就不再擋住後面的主機。
- 判斷 shell 是否在另一個 ssh 裡，是依你輸入的內容和 shell 印出的文字推測。`ssh 主機 指令`（一次性指令）不算進去；印出一行和「Connection to 主機 closed.」一模一樣的文字會被當成離開。ssh 結束時什麼都沒印（`ssh -q`、`LogLevel QUIET`、在密碼或主機金鑰提示時按 Ctrl+C）就看不出來，在 tmux 或 screen 裡執行的 ssh 也看不出來。猜錯時，通知上的按鈕仍然可以在這台伺服器開啟路徑，或用 **我已回到 …** 清除判斷。
- 相對路徑是依該行印出時 shell 最後回報的資料夾來解讀。執行 `cd 某處 && make` 時，shell 要等整行指令跑完才回報新資料夾，所以那個指令印出的相對路徑會用 `cd` 之前的資料夾解讀。絕對路徑和 `~/` 路徑不受影響。
- 用預設程式開啟只會比對 2 MB 以內檔案的內容（存檔）和 64 MB 以內的檔案（伺服器檢查）；更大的檔案仍只比對大小和時間。分頁中斷時存檔會留在電腦上，重新連線後才傳送；分頁關閉後留在暫存資料夾（在資料夾中顯示），一週後移除。
- 安裝程式尚未程式碼簽章，第一次安裝時 Windows SmartScreen 可能會警告。請選「其他資訊 → 仍要執行」繼續。
- 保持清醒只會擋住閒置睡眠，闔上筆電或按電源鍵仍會睡眠。支援新式待命（Modern Standby）的筆電在螢幕關閉後，Windows 仍可能暫停應用程式；在這類電腦上長時間傳輸時請讓螢幕保持開啟。
- 捲軸標記、指令耗時、跳到上一個／下一個指令和「複製上一個指令的輸出」只認得分頁開啟後執行的指令，而且需要 shell 標記指令（見「設定 → 終端機」）。
- 複製自動換行的內容時，如果最後一欄放不下中日韓等全形字，那個字前面會多一個空格。終端機把那個空格子存成一般空格，所以無法和你輸入的空格區分。

# Consolu for Windows 1.23.0

Pick your own words to colour in the output, and "Tell me when text shows" now knows the commands you didn't type letter by letter.

## New

- **Your own words in colour.** Settings → Terminal now has **Also colour red** and **Also colour yellow** under the error and warning switch. Type words separated by commas (`OOMKilled, out of memory`, or Chinese such as `逾時、失聯`) and they're coloured in the output like the built-in ones, lines already on screen included (a moment after you stop typing). Case doesn't matter, and English words count only as whole words, so `oom` doesn't colour `room` or `/var/log/oom.log`. A phrase with spaces matches however many spaces the output has between its words. Each list takes up to 40 words of up to 60 characters, and a word needs at least one letter or digit. A word in both lists is red, and a word of yours that's also a built-in one (such as `warning` in the red list) takes your colour. They're used only while colouring is on.

## Improved

- **Tell me when text shows** no longer goes off on the echo of a command you didn't type letter by letter: a snippet or the command palette, **Type into all tabs** (in the other tabs too), ↑ history and Tab completion. The output that command prints still counts.
- A multi-line snippet or paste: the echo of each line is skipped, not only the first one's, even when a line before it prints output first.
- Starting a new watch right as the old text arrived no longer ends the new one.
- The text watch reads a long clipboard copy from the server (OSC 52) and GNU screen's window title as the control strings they are, and an escape sequence left open no longer hides the text after it.
- **Log to file** no longer goes quiet for the rest of the session after a stray character from mis-read text (such as `ž` in a Latin-1 file); a control sequence that never ends is given up on.
- In a narrow window, the **Watching: …** chip, the server glance and the hover hint shrink (cut short with …) into the room left, so the tab, **+**, Files, Port forwards and Disconnect stay on screen. When there's too little room to read the glance, it hides until the window is wider.
- The **Watching: …** chip no longer clears another button's hint when it shows up.
- An `ssh` into the name the tab's own shell reported (such as `ip-10-0-0-5`) counts as the same server in the glance, like the saved name and address do.
- A `df` mount point with a space in it (`/srv/my disk`) shows its disk in the glance.
- A long server name with an emoji is cut short without breaking the emoji in half.

## Fixes

- In 繁體中文, the right-click menus of a tab and of the terminal showed boxes instead of Chinese on Windows. They now use a font that has Chinese, and so do the find bar's count and search text and the note shown while dropping files on the terminal.
- Text typed into **Tell me when text shows** didn't show on Windows (the box was too short for its field, which cut the text off). The box is taller now, and small boxes like it (a new folder's name, a port forward) scroll instead of squeezing a field when their text runs taller.

## Tested on every build

On top of the 1.22.0 checks, each build now also goes through, in the real window in English and 繁體中文:

- watching for text, a snippet whose command holds the text: its echo doesn't count, what the next command prints does
- ↑ brings back a command holding the text: the redrawn line and its run don't count, the output after it does
- Tab completes a word into the text: it doesn't count, the command's output does
- Type into all tabs: the echo in the other tab doesn't count, output there does
- Settings → Terminal: both word fields show inside the window; typing into them saves the words; a red and a yellow word of yours, a phrase and a Chinese word are coloured; with `oom` in the list, `room` and `/var/log/oom.log` aren't, while `oom` on its own is; a word added later colours a line already on screen; emptied or with colouring off, the colours go
- the smallest window with the chip, the glance and a hint: Disconnect and the chip's × stay inside the window
- `ssh` into the name the tab's shell reported: the glance isn't named; into another server: named
- the smallest window, and a 600-pixel one, with the chip and the glance: the tab whole and left of the chip, + beside it, Files, Port forwards and Disconnect inside the window
- Tell me when text shows, in the dark theme and the light one: the field keeps its full height and what you type stands out from its background

## Known issues

- The server glance reads Linux's /proc and `df`, so it shows on Linux servers (and WSL), not on Windows, macOS or BSD servers. After three answers without /proc it stops for that tab and tries again once every 5 minutes (a slow answer doesn't count). It shows the root disk (`/`) only (in a chroot or OpenVZ container without a `/` line, the last disk `df` lists), and load is the 1-minute average. Inside a container, load and memory are usually the host machine's, not the container's. Inside a nested `ssh` it still shows the tab's own server, named in the text (a long name is cut short; the hint has it in full) and amber there only for a full disk. An `ssh` back into the tab's own server by its saved name, its address or the name its shell reported counts as the same server. It runs one short command on the tab's connection every 15 seconds, only for the tab in front while Consolu is the active window; a server set to close idle connections counts that as activity, so the tab may not look idle to it.
- **Tell me when text shows** watches one tab's own output for one piece of text and tells you once, then stops. It matches within a line (text split over two lines doesn't count) and ignores case. The line you're typing is open from your first key until Enter and the end of its echo (the output line that shows what you typed; if the shell never shows it, 200 lines or 30 seconds later); Ctrl+C and Ctrl+U close it. While it's open, a match doesn't count if that line holds the text, or if you used a key that makes the shell redraw the line (↑, Tab, the arrow keys, Ctrl+R and other Ctrl keys), since the shell can then put any text there. So a background job printing the text right then is missed. That includes a stray arrow or Ctrl key pressed while a command such as `tail -f` is running: counting pauses until you press Enter. Keys in a full-screen program (vim, less) don't count as editing a line. It isn't kept when Consolu closes, and text a full-screen program (top, vim) puts on screen piece by piece may not match.
- Telling a command you typed from its output works best with the lines in Settings → Terminal. Without them (and on bash older than 4.4, which can't mark where output starts), output is coloured as it arrives, but a typed command line can still be coloured once it has run; text at the prompt before Enter never is.
- A localhost address opened with Ctrl+click keeps its port forward until you stop it in Port forwards or the tab closes. A link printed while the shell was inside another ssh opens as it is, since that localhost isn't this tab's server. Only addresses printed as text are forwarded; a link whose target is hidden behind other text (OSC 8) opens as before. An address with a backslash, or with `|` or `{` in the host name, still isn't a link.
- The built-in words are a fixed set (error, failed, fatal, denied, refused, warning, deprecated and a few more, plus 錯誤, 失敗 and 警告); add your own in Settings → Terminal, where the colouring can also be turned off. A line gets one colour: its first red word, or its first yellow word when it has no red one. A word the program printed in its own colour keeps that colour.
- When Connect all holds a host back until the one before it has signed in, a sign-in still open after a minute stops holding up the rest.
- Telling that the shell is inside another ssh is a best guess from what you type and what the shell prints. `ssh host command` (a one-off command) doesn't count as being there, and printing a line that reads exactly like "Connection to host closed." counts as leaving. It can't see an ssh end that prints nothing (`ssh -q`, `LogLevel QUIET`, Ctrl+C at the password or host-key prompt), and it can't see ssh run inside tmux or screen. If the guess is wrong, the notice's buttons still open the path on this server, or clear the guess with **I'm back on …**.
- A relative path is read from the folder the shell last reported when the line was printed. In `cd somewhere && make`, the shell reports the new folder only after the whole line ran, so relative paths that command printed are read from the folder before the `cd`. Absolute and `~/` paths aren't affected.
- Open in default app compares content only for files up to 2 MB (saves) and 64 MB (the server check); bigger files still go by size and time. While the tab is disconnected, saves stay on the PC; they're sent when the tab reconnects, and a closed tab leaves them in the temp folder (Show in folder), where they're removed a week later.
- The installer is not code-signed yet, so Windows SmartScreen may warn on first install. Choose **More info → Run anyway** to continue.
- Keeping the PC awake stops the idle timer, not a closed lid or the power button. On laptops with Modern Standby, Windows may still pause apps once the screen turns off; keep the screen on for a long transfer there.
- Scrollbar marks, command times, Jump and Copy last output only know about commands run since the tab opened, and need the shell to mark them (see Settings → Terminal).
- Copying a wrapped line where a wide character (Chinese, Japanese, Korean) didn't fit in the last column adds a space before it. The terminal stores that empty cell as an ordinary space, so it can't be told apart from one you typed.

# Consolu for Windows 1.23.0（繁體中文）

現在可以自訂要在輸出裡上色的字詞；「出現指定文字時通知我」也認得不是逐字打出來的指令了。

## 新功能

- **自訂上色字詞。** 「設定 → 終端機」在錯誤和警告的開關下面，多了 **也標成紅色** 和 **也標成黃色**。輸入用逗號或頓號分隔的字詞（`OOMKilled, out of memory`，或 `逾時、失聯` 這樣的中文），它們就會像內建的字一樣在輸出裡上色，已經在畫面上的行也會（停止輸入後稍等一下）。不分大小寫；英文只比對完整的字，所以 `oom` 不會把 `room` 或 `/var/log/oom.log` 上色。含空格的片語，不管輸出裡字和字之間隔了幾個空格都算。每個清單最多 40 個字詞、每個最長 60 個字元，而且每個字詞至少要有一個字母或數字。兩個清單都有的字標成紅色；你的字詞和內建的字相同時（例如把 `warning` 放進紅色清單），以你的顏色為準。只有在上色開啟時才會使用。

## 改進

- **出現指定文字時通知我** 不會再被不是逐字打出來的指令的回顯觸發：程式碼片段或命令面板、**輸入到所有分頁**（其他分頁也是）、↑ 歷史紀錄和 Tab 補全。那個指令印出的輸出仍然算。
- 多行的程式碼片段或貼上：每一行的回顯都會略過，不只第一行；前面的行先印出輸出也一樣。
- 舊的文字剛好出現時開始新的等待，不會再把新的等待結束掉。
- 文字通知會把伺服器送來的長剪貼簿內容（OSC 52）和 GNU screen 的視窗標題當成控制字串，沒有結束的跳脫序列也不會再讓後面的文字被忽略。
- **記錄到檔案** 遇到讀錯編碼的文字裡的零星字元（例如 Latin-1 檔案裡的 `ž`）後，不會再整個工作階段都沒有記錄；一直沒有結束的控制序列會被放棄。
- 視窗很窄時，**等待中：…** 標籤、伺服器狀況和滑鼠提示會縮短（以 … 截斷），只用剩下的空間，分頁、**+**、檔案、連接埠轉送和「中斷連線」都留在畫面上。空間小到看不清伺服器狀況時，它會先隱藏，視窗變寬後再出現。
- **等待中：…** 標籤出現時，不會再清掉其他按鈕的提示。
- `ssh` 到分頁本身的 shell 回報的名稱（例如 `ip-10-0-0-5`），在伺服器狀況裡算是同一台，和儲存的名稱、位址一樣。
- 掛載點含有空格的 `df`（`/srv/my disk`），伺服器狀況也看得到磁碟。
- 含有表情符號的長伺服器名稱截短時，不會把表情符號切成一半。

## 修正

- 在繁體中文下，Windows 上分頁和終端機的右鍵選單把中文顯示成方框。現在改用有中文字形的字型；搜尋列的結果數和搜尋文字、把檔案拖到終端機時的提示也一樣。
- 在 Windows 上，輸入到 **出現指定文字時通知我** 的文字看不到（對話框太矮，把輸入框裡的字切掉了）。現在對話框加高了；類似的小對話框（新資料夾名稱、連接埠轉送）內容變高時會改成捲動，不再把輸入框擠扁。

## 每個版本都會測試

除了 1.22.0 的檢查，每個版本現在還會在真實視窗裡（英文和繁體中文）測試：

- 等待文字時，指令含有那段文字的程式碼片段：它的回顯不算，下一個指令印出的才算
- ↑ 叫回含有那段文字的指令：重畫的那一行和執行它都不算，之後的輸出才算
- Tab 把字補全成那段文字：不算，指令的輸出才算
- 輸入到所有分頁：另一個分頁的回顯不算，那裡的輸出才算
- 設定 → 終端機：兩個字詞欄位都在視窗內；在裡面輸入會儲存；你的紅色字、黃色字、片語和中文字都會上色；清單裡有 `oom` 時，`room` 和 `/var/log/oom.log` 不會上色，單獨的 `oom` 會；之後才加入的字詞，會把畫面上已有的行上色；清空或關閉上色時，顏色會消失
- 最小的視窗加上標籤、伺服器狀況和提示：「中斷連線」和標籤的 × 仍在視窗內
- `ssh` 到分頁的 shell 回報的名稱：伺服器狀況不標名稱；到另一台：標出名稱
- 最小的視窗和 600 像素寬的視窗，加上標籤和伺服器狀況：分頁完整地在標籤左邊，旁邊有 +，檔案、連接埠轉送和「中斷連線」都在視窗內
- 出現指定文字時通知我，深色和淺色主題：輸入框保持完整高度，輸入的文字和背景對比清楚

## 已知問題

- 伺服器狀況是讀取 Linux 的 /proc 和 `df`，所以只在 Linux 伺服器（和 WSL）上顯示，Windows、macOS、BSD 伺服器不會。連續三次回應裡沒有 /proc 就暫停那個分頁，之後每 5 分鐘再試一次（回應太慢不算）。磁碟只顯示根目錄（`/`；在沒有 `/` 那一行的 chroot 或 OpenVZ 容器裡，顯示 `df` 列出的最後一個磁碟），負載是 1 分鐘平均值。在容器裡，負載和記憶體通常是主機的，不是容器本身的。在分頁裡再 `ssh` 到別台時，顯示的仍是分頁本身的伺服器，文字會標出它的名稱（名稱太長會截短，提示裡有完整名稱），只有磁碟快滿時才會變成琥珀色。用儲存的名稱、位址或它的 shell 回報的名稱 `ssh` 回分頁本身的伺服器，算是同一台。它每 15 秒在分頁的連線上執行一個簡短指令，只針對目前顯示的分頁，而且只在 Consolu 是目前使用中的視窗時；設定成關閉閒置連線的伺服器會把它算成有活動，所以這個分頁可能不會被當成閒置。
- **出現指定文字時通知我** 只看一個分頁自己的輸出、只等一段文字，通知一次後就停止。文字要在同一行裡（分在兩行不算），不分大小寫。你正在輸入的那一行，從第一個按鍵開始，到按下 Enter、它的回顯結束為止都算是「開著」（回顯就是輸出裡顯示你輸入內容的那一行；shell 一直沒有顯示的話，200 行或 30 秒後結束）；按 Ctrl+C 或 Ctrl+U 會結束它。這段期間，如果那一行含有這段文字，或你按了會讓 shell 重畫那一行的鍵（↑、Tab、方向鍵、Ctrl+R 等 Ctrl 組合鍵），比對到的都不算，因為這時 shell 可能把任何文字放上去。所以背景工作剛好在這時印出它會被漏掉。在 `tail -f` 之類的指令執行時不小心按到方向鍵或 Ctrl 組合鍵也一樣：要按一次 Enter 才會重新開始比對。全螢幕程式（vim、less）裡的按鍵不算是在編輯這一行。關閉 Consolu 後不會保留，全螢幕程式（top、vim）一段一段畫在畫面上的文字也可能比對不到。
- 要分辨你輸入的指令和它的輸出，最好加上「設定 → 終端機」裡的那幾行。沒有這幾行時（以及 4.4 以前的 bash，它無法標出輸出從哪裡開始），輸出一印出就會上色，但指令執行後那一行仍可能上色；按 Enter 之前在提示字元輸入的文字則一律不會上色。
- 用 Ctrl+點選開啟的 localhost 網址，它的連接埠轉送會一直開著，直到你在「連接埠轉送」停止它或關閉分頁。shell 在另一個 ssh 裡時印出的網址會照原樣開啟，因為那裡的 localhost 不是這個分頁的伺服器。只有以文字印出的網址會轉送；目標藏在其他文字後面的連結（OSC 8）照舊開啟。含有反斜線，或主機名稱裡有 `|`、`{` 的網址仍然不是連結。
- 內建會上色的字是固定的一組（error、failed、fatal、denied、refused、warning、deprecated 等，以及錯誤、失敗、警告）；可以在「設定 → 終端機」加上你自己的字詞，也可以在那裡關閉上色。一行只會有一種顏色：它的第一個紅色字，沒有紅色字時是第一個黃色字。程式自己上色的字維持原本的顏色。
- 「全部連線」讓主機等前一台登入完才連線時，前一台的登入超過一分鐘還沒完成，就不再擋住後面的主機。
- 判斷 shell 是否在另一個 ssh 裡，是依你輸入的內容和 shell 印出的文字推測。`ssh 主機 指令`（一次性指令）不算進去；印出一行和「Connection to 主機 closed.」一模一樣的文字會被當成離開。ssh 結束時什麼都沒印（`ssh -q`、`LogLevel QUIET`、在密碼或主機金鑰提示時按 Ctrl+C）就看不出來，在 tmux 或 screen 裡執行的 ssh 也看不出來。猜錯時，通知上的按鈕仍然可以在這台伺服器開啟路徑，或用 **我已回到 …** 清除判斷。
- 相對路徑是依該行印出時 shell 最後回報的資料夾來解讀。執行 `cd 某處 && make` 時，shell 要等整行指令跑完才回報新資料夾，所以那個指令印出的相對路徑會用 `cd` 之前的資料夾解讀。絕對路徑和 `~/` 路徑不受影響。
- 用預設程式開啟只會比對 2 MB 以內檔案的內容（存檔）和 64 MB 以內的檔案（伺服器檢查）；更大的檔案仍只比對大小和時間。分頁中斷時存檔會留在電腦上，重新連線後才傳送；分頁關閉後留在暫存資料夾（在資料夾中顯示），一週後移除。
- 安裝程式尚未程式碼簽章，第一次安裝時 Windows SmartScreen 可能會警告。請選「其他資訊 → 仍要執行」繼續。
- 保持清醒只會擋住閒置睡眠，闔上筆電或按電源鍵仍會睡眠。支援新式待命（Modern Standby）的筆電在螢幕關閉後，Windows 仍可能暫停應用程式；在這類電腦上長時間傳輸時請讓螢幕保持開啟。
- 捲軸標記、指令耗時、跳到上一個／下一個指令和「複製上一個指令的輸出」只認得分頁開啟後執行的指令，而且需要 shell 標記指令（見「設定 → 終端機」）。
- 複製自動換行的內容時，如果最後一欄放不下中日韓等全形字，那個字前面會多一個空格。終端機把那個空格子存成一般空格，所以無法和你輸入的空格區分。
