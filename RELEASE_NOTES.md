# Consolu for Windows 1.5.0

Shell setup lines you can copy, new panes that open without leaving a `cd` behind, and file transfers on the taskbar.

## New

- **Shell setup lines.** **Settings → Terminal** now has **Copy for bash** and **Copy for zsh**. Each copies a few lines that make the server's shell report its folder and when commands finish. Paste them at the end of `~/.bashrc` or `~/.zshrc` on the server and open a new tab: new panes in the same folder, **Follow terminal folder** in Files and finished-command notices then work. Consolu only copies the lines; it never changes files on the server.
- **New panes open quietly.** **Duplicate**, **Split** and reopened tabs still go back to the folder you were in, but the `cd` line is taken off the screen right after it runs. It also waits until the prompt has finished drawing, so it no longer lands in the middle of a slow login banner.
- **Transfers on the taskbar.** Uploads and downloads show a progress bar on Consolu's taskbar button, so you can keep an eye on a big one from another app. It turns yellow while a transfer waits for the connection to come back.
- **Copy folder path.** When the shell has reported its folder, the tab's right-click menu has **Copy folder path**, handy for `scp`, Explorer or a chat.

## Fixed

- A stray `%` in a folder name no longer stops Consolu from following the shell's folder, and folder names with emoji are read correctly.
- Switching back to Consolu no longer takes the show/hide key twice in a row.

## Tested on every build

On top of the 1.4.0 checks, each Windows build now also goes through:

- the `cd` line of a duplicated, split or reopened tab being gone from the screen once it ran
- Copy for bash and Copy for zsh putting their lines on the clipboard, in English and Traditional Chinese
- Copy folder path from the tab menu
- an upload putting a progress bar on the taskbar button and taking it away when done

## Known issues

- The installer is not code-signed yet, so Windows SmartScreen may warn on first install. Choose **More info → Run anyway** to continue.
- When the terminal is very narrow, the shell is still printing, or the `cd` line would take more than three rows, the line stays on screen as before.
- With a two-line prompt, the first prompt line can show twice after a new pane opens.

# Consolu for Windows 1.5.0（繁體中文）

可複製的 Shell 設定、新窗格開啟時不再留下 `cd` 那一行，檔案傳輸也會顯示在工作列上。

## 新功能

- **Shell 設定。** 「設定 → 終端機」新增「複製 bash 版」和「複製 zsh 版」。會複製幾行設定，讓伺服器的 Shell 回報目前的資料夾和指令何時結束。貼到伺服器上 `~/.bashrc` 或 `~/.zshrc` 的最後面，再開一個新分頁，新窗格回到同一個資料夾、檔案面板的「跟隨終端機資料夾」和指令完成通知就能使用。Consolu 只負責複製，不會改動伺服器上的檔案。
- **新窗格安靜地開啟。** 「複製分頁」、「分割」和重新開啟的分頁一樣會回到你原本的資料夾，但那行 `cd` 執行後就會從畫面上清掉。它也會等提示字元畫完才輸入，不會再插進很慢的登入訊息中間。
- **工作列顯示傳輸進度。** 上傳和下載會在 Consolu 的工作列按鈕上顯示進度條，切到其他程式也看得到大檔案的進度。傳輸在等待重新連線時會變成黃色。
- **複製資料夾路徑。** Shell 回報了目前資料夾時，分頁的右鍵選單會有「複製資料夾路徑」，方便用在 `scp`、檔案總管或聊天訊息裡。

## 修正

- 資料夾名稱裡單獨的 `%` 不會再讓 Consolu 停止跟隨 Shell 的資料夾，含有表情符號的資料夾名稱也能正確讀取。
- 切回 Consolu 時，不會再連續兩次重新註冊顯示／隱藏快速鍵。

## 每個版本都會測試

除了 1.4.0 的檢查，每個 Windows 版本現在還會測試：

- 複製、分割或重新開啟的分頁執行完 `cd` 後，畫面上不再留下那一行
- 「複製 bash 版」和「複製 zsh 版」把設定放到剪貼簿，英文和繁體中文都測
- 從分頁選單「複製資料夾路徑」
- 上傳時工作列按鈕出現進度條，完成後消失

## 已知問題

- 安裝程式尚未程式碼簽章，第一次安裝時 Windows SmartScreen 可能會警告。請選「其他資訊 → 仍要執行」繼續。
- 終端機很窄、Shell 還在輸出，或那行 `cd` 會超過三行時，它會像以前一樣留在畫面上。
- 使用兩行的提示字元時，新窗格開啟後第一行提示字元可能會出現兩次。
