# Consolu for Windows 1.15.0

Paths a command prints in an SSH tab are now links: Ctrl+click a folder to open it in Files, or a file to open it in the editor.

## New

- **Ctrl+click paths in the terminal.** Absolute paths (`/var/log/nginx/error.log`, `/etc/nginx/`) and paths in your home folder (`~/app/.env`) printed in an SSH tab underline when you point at them, like web links. **Ctrl+click** a folder and the Files panel opens on that tab at that folder; Ctrl+click a file and it opens in the built-in editor, the same as a double-click in Files. Compiler and grep output works too: `src/main.c:42:7` opens `src/main.c` (the line and column are left out). Relative paths like `src/main.c` or `./run.sh` are read from the shell's current folder, so they're links only once the shell reports it (the lines from Settings → Terminal → **Copy for bash** / **Copy for zsh** do that). Links from `ls --hyperlink` (OSC 8 `file://` links to the same machine) work the same way. A path that isn't on the server only shows a short notice. A plain click stays a click in the terminal, and right-clicking a path offers **Open**, **Show in Files** and **Copy path**. Text that only looks like a path stays plain: `1/2`, `and/or`, dates like `2026/12/31`, `/24`, a lone `/`, `host:/path` and the path part of a web link.

## Tested on every build

On top of the 1.14.0 checks, each build now also goes through:

- an absolute folder path printed in the terminal: a plain click opens nothing, Ctrl+click opens Files at that folder
- an absolute file path: Ctrl+click opens it in the editor
- `src/main.c:12` printed after `cd`: Ctrl+click opens the file from the folder the shell reported
- a path that isn't on the server: Ctrl+click shows the notice and leaves Files and the editor alone
- the notice and the link menu in 繁體中文, word for word
- what is and isn't a path, unit-tested against a long list of look-alikes (fractions, dates, CIDR, Windows switches, host:port, URLs) and on long lines

## Known issues

- A relative path is read from the folder the shell last reported when the line was printed. In `cd somewhere && make`, the shell reports the new folder only after the whole line ran, so relative paths that command printed are read from the folder before the `cd`: Ctrl+click then says the path isn't there, or opens a file of the same name in that folder. Absolute and `~/` paths aren't affected.
- Open in default app notices a save by checking the file's size and time every second, and tells a change on the server apart the same way (size and time), so a change that keeps both is missed. While the tab is disconnected, saves stay on the PC; they're sent when the tab reconnects, and a closed tab leaves them in the temp folder (Show in folder), where they're removed a week later.
- The installer is not code-signed yet, so Windows SmartScreen may warn on first install. Choose **More info → Run anyway** to continue.
- Keeping the PC awake stops the idle timer, not a closed lid or the power button. On laptops with Modern Standby, Windows may still pause apps once the screen turns off; keep the screen on for a long transfer there.
- Scrollbar marks, command times, Jump and Copy last output only know about commands run since the tab opened, and need the shell to mark them (see Settings → Terminal).
- Copying a wrapped line where a wide character (Chinese, Japanese, Korean) didn't fit in the last column adds a space before it. The terminal stores that empty cell as an ordinary space, so it can't be told apart from one you typed.

# Consolu for Windows 1.15.0（繁體中文）

SSH 分頁中指令印出的路徑現在可以點了：按住 Ctrl 點資料夾會在「檔案」中開啟，點檔案則用編輯器開啟。

## 新功能

- **在終端機按住 Ctrl 點路徑。** SSH 分頁中印出的絕對路徑（`/var/log/nginx/error.log`、`/etc/nginx/`）和家目錄下的路徑（`~/app/.env`），滑鼠移上去時會像網址一樣加上底線。**按住 Ctrl 點**資料夾，這個分頁的「檔案」面板就會開到那個資料夾；按住 Ctrl 點檔案，則會用內建編輯器開啟，和在「檔案」中按兩下一樣。編譯器和 grep 的輸出也可以：`src/main.c:42:7` 會開啟 `src/main.c`（不含行號和欄號）。`src/main.c`、`./run.sh` 這類相對路徑會依 Shell 目前所在的資料夾解讀，所以要等 Shell 回報資料夾後才會變成連結（「設定 → 終端機」的 **複製 bash 版**／**複製 zsh 版** 設定就會回報）。`ls --hyperlink` 產生的連結（指向同一台機器的 OSC 8 `file://` 連結）也一樣。伺服器上沒有的路徑只會顯示簡短通知。直接點一下仍是終端機裡的點擊；在路徑上按右鍵可以選 **開啟**、**在「檔案」中顯示** 和 **複製路徑**。只是看起來像路徑的文字不會變成連結：`1/2`、`and/or`、`2026/12/31` 這類日期、`/24`、單獨的 `/`、`host:/path`，以及網址裡的路徑。

## 每個版本都會測試

除了 1.14.0 的檢查，每個版本現在還會測試：

- 終端機印出絕對路徑的資料夾：直接點一下不會開啟任何東西，按住 Ctrl 點會在「檔案」中開到那個資料夾
- 絕對路徑的檔案：按住 Ctrl 點會用編輯器開啟
- `cd` 之後印出的 `src/main.c:12`：按住 Ctrl 點會依 Shell 回報的資料夾開啟檔案
- 伺服器上沒有的路徑：按住 Ctrl 點會顯示通知，「檔案」和編輯器都不會動
- 通知和連結選單的繁體中文逐字檢查
- 什麼算路徑、什麼不算，以一長串相似文字（分數、日期、CIDR、Windows 參數、主機:連接埠、網址）和很長的行做單元測試

## 已知問題

- 相對路徑是依該行印出時 Shell 最後回報的資料夾來解讀。執行 `cd 某處 && make` 時，Shell 要等整行指令跑完才回報新資料夾，所以那個指令印出的相對路徑會用 `cd` 之前的資料夾解讀：按住 Ctrl 點會顯示找不到路徑，或開到那個資料夾裡同名的檔案。絕對路徑和 `~/` 路徑不受影響。
- 用預設程式開啟是每秒比對檔案的大小和時間來發現存檔，判斷伺服器上的檔案有沒有變也是比對大小和時間，所以兩者都沒變的修改會被漏掉。分頁中斷時存檔會留在電腦上，重新連線後才傳送；分頁關閉後留在暫存資料夾（在資料夾中顯示），一週後移除。
- 安裝程式尚未程式碼簽章，第一次安裝時 Windows SmartScreen 可能會警告。請選「其他資訊 → 仍要執行」繼續。
- 保持清醒只會擋住閒置睡眠，闔上筆電或按電源鍵仍會睡眠。支援新式待命（Modern Standby）的筆電在螢幕關閉後，Windows 仍可能暫停應用程式；在這類電腦上長時間傳輸時請讓螢幕保持開啟。
- 捲軸標記、指令耗時、跳到上一個／下一個指令和「複製上一個指令的輸出」只認得分頁開啟後執行的指令，而且需要 Shell 標記指令（見「設定 → 終端機」）。
- 複製自動換行的內容時，如果最後一欄放不下中日韓等全形字，那個字前面會多一個空格。終端機把那個空格子存成一般空格，所以無法和你輸入的空格區分。
