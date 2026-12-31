# Consolu for Windows 1.9.0

Get a dropped session back with one key, type a path straight into Files, and drive the Files list from the keyboard.

## New

- **Press Enter to reconnect.** When a session ends (the PC slept, the Wi‑Fi dropped, or you typed `exit`), press **Enter** in the pane and it connects again. While a dropped session is counting down to its next try, Enter reconnects right away. The button on the strip that does it shows the key. The Enter that ran `exit`, or a quick second tap on it, won't dial straight back.
- **Type a path in Files.** Click the path at the top of the Files panel, or press **Ctrl+L** in the panel, and type where to go: `/var/log`, `~/app`, `../conf`, quotes and all. A file path opens its folder with the file picked. A path that isn't there says so, leaves you where you were and keeps what you typed so you can fix it; **Esc** puts the path back. It's also in the palette as **Go to folder…**.
- **Files from the keyboard.** Click a file (or go to a folder) and the list takes the keys: arrows, Page Up / Page Down, Home / End, **Enter** to open, **Backspace** or **Alt+Up** for the parent folder (with the folder you left picked), **F2** to rename, **Delete** to delete, or type the start of a name to jump to it, as in Explorer.

## Fixed

- A rare error while working out whether a command printed anything could stop its scrollbar mark from being tidied up. It's now handled like any other unreadable row.

## Tested on every build

On top of the 1.8.0 checks, each build now also goes through:

- Enter on a pane after Disconnect (English) and after `exit` (Chinese) connects it again, while an Enter straight after the shell ended doesn't
- Go to folder from a click on the path and Ctrl+L, and from the palette with the app in Chinese: a folder, a relative file path, a missing path (the text stays to fix), and Esc, plus Ctrl+L in the terminal still reaching the shell
- the Files list from the keyboard: Down, type-ahead, Home, Enter into a folder and Backspace back out with that folder picked
- the exact number of command marks kept after a resize where the cursor row can't be read

## Known issues

- The installer is not code-signed yet, so Windows SmartScreen may warn on first install. Choose **More info → Run anyway** to continue.
- Scrollbar marks, Jump and Copy last output only know about commands run since the tab opened, and need the shell to mark them (see Settings → Terminal).
- Copying a wrapped line where a wide character (Chinese, Japanese, Korean) didn't fit in the last column adds a space before it. The terminal stores that empty cell as an ordinary space, so it can't be told apart from one you typed.

# Consolu for Windows 1.9.0（繁體中文）

斷線後按一個鍵就能連回、在檔案面板直接輸入路徑，還能用鍵盤操作檔案清單。

## 新功能

- **按 Enter 重新連線。** 工作階段結束時（電腦睡眠、Wi‑Fi 斷線或輸入 `exit`），在窗格裡按 **Enter** 就會再連上；中斷的工作階段正在倒數下一次重試時，按 Enter 會立即重新連線。狀態列上負責這個動作的按鈕會標出這個按鍵。執行 `exit` 的那次 Enter，或緊接著多按的一下，不會馬上又連回去。
- **在檔案面板直接輸入路徑。** 點一下檔案面板上方的路徑，或在面板裡按 **Ctrl+L**，輸入要去的地方：`/var/log`、`~/app`、`../conf`，含引號也可以。輸入檔案路徑會開啟它所在的資料夾並選取該檔案；路徑不存在時會告訴你，並留在原本的資料夾，輸入的內容也會保留讓你修改；按 **Esc** 會恢復原本的路徑。命令面板裡也有「**前往資料夾…**」。
- **用鍵盤操作檔案面板。** 點一下檔案（或前往某個資料夾）後，清單就能用鍵盤操作：方向鍵、Page Up／Page Down、Home／End、**Enter** 開啟、**Backspace** 或 **Alt+↑** 回上一層（並選取剛離開的資料夾）、**F2** 重新命名、**Delete** 刪除，或像檔案總管一樣輸入名稱開頭直接跳到該項目。

## 修正

- 判斷指令是否有輸出時若發生少見的錯誤，可能讓該指令的捲軸標記無法整理。現在會像其他讀不到的列一樣處理。

## 每個版本都會測試

除了 1.8.0 的檢查，每個版本現在還會測試：

- 中斷連線後（英文介面）及輸入 `exit` 後（中文介面），在窗格按 Enter 會重新連線，而 Shell 剛結束時馬上按的 Enter 不會
- 從點路徑、Ctrl+L，以及中文介面下的命令面板前往資料夾：資料夾、相對的檔案路徑、不存在的路徑（輸入內容會保留）和 Esc，並確認在終端機裡按 Ctrl+L 仍會送給 Shell
- 用鍵盤操作檔案清單：向下鍵、輸入名稱跳轉、Home、Enter 進入資料夾，再用 Backspace 回來並選取該資料夾
- 調整大小前讀不到游標所在列時，保留下來的指令標記數量完全正確

## 已知問題

- 安裝程式尚未程式碼簽章，第一次安裝時 Windows SmartScreen 可能會警告。請選「其他資訊 → 仍要執行」繼續。
- 捲軸標記、跳到上一個／下一個指令和「複製上一個指令的輸出」只認得分頁開啟後執行的指令，而且需要 Shell 標記指令（見「設定 → 終端機」）。
- 複製自動換行的內容時，如果最後一欄放不下中日韓等全形字，那個字前面會多一個空格。終端機把那個空格子存成一般空格，所以無法和你輸入的空格區分。
