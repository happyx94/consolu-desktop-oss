# Consolu for Windows 1.4.0

Run a command on connect, new panes that open where you were, and a show/hide key that keeps up with your keyboard layout.

## New

- **Run on connect.** Give a host one line to run in each new shell, like `cd /srv/app`, `htop` or `source venv/bin/activate`. It's under **Connection options** in the host editor and runs after every connect and reconnect, after the shell settles at its prompt, so login prompts don't swallow it. Pasting several lines joins them with `;` so they still run in order. It isn't used while **Attach to tmux** is on, since tmux brings back its own windows.
- **New panes open in the same folder.** **Duplicate**, **Split**, **Reopen closed tab**, tabs reopened at start and sessions that reconnect go back to the folder you were in. This needs a shell that reports its folder (OSC 7: fish does by default; bash and zsh do once shell integration is set up); without that report nothing is typed. Turn it off in **Settings → Terminal**.
- **The show/hide key follows your keyboard layout.** After you switch layouts with Win+Space, the show/hide key moves back onto the key left of 1 as soon as you return to Consolu.

## Fixed

- Pressing **Ctrl+V** (or dropping) a copied file that has since been deleted now says so, instead of opening Files with nothing to upload.
- The **Off / Win+` / Ctrl+Alt+`** choice in **Settings → Keyboard** no longer shifts when you change it.

## Tested on every build

On top of the 1.3.0 checks, each Windows build now also goes through:

- a host's Run on connect line running in a new shell, also when Same folder is off
- Duplicate, Split and a reopened tab going back to the shell's folder before Run on connect, with nothing typed once Same folder is off
- Ctrl+V of a file that no longer exists showing a message and leaving Files closed
- the Run on connect field fitting in the host editor in English and Traditional Chinese, and the Settings → Keyboard choices staying in place

## Known issues

- The installer is not code-signed yet, so Windows SmartScreen may warn on first install. Choose **More info → Run anyway** to continue.
- Same folder types a short `cd` line into the new shell, which shows in the terminal.

# Consolu for Windows 1.4.0（繁體中文）

連線後自動執行指令、新窗格回到你原本所在的資料夾，顯示／隱藏快速鍵也會跟著鍵盤配置。

## 新功能

- **連線後執行。** 為主機設定一行指令，每個新的 Shell 都會執行，例如 `cd /srv/app`、`htop` 或 `source venv/bin/activate`。在主機編輯器的「連線選項」裡，每次連線和重新連線、Shell 出現提示字元後才會執行，不會被登入提示吃掉。貼上多行時會用 `;` 串起來，依序執行。開啟「附加到 tmux」時不會執行，因為 tmux 會帶回它自己的視窗。
- **新窗格在同一個資料夾開啟。** 「複製分頁」、「分割」、「重新開啟關閉的分頁」、啟動時重新開啟的分頁，以及重新連線的工作階段，都會回到你原本所在的資料夾。需要會回報目前資料夾的 Shell（OSC 7：fish 預設就會；bash 和 zsh 需要先設定 Shell 整合）；沒有回報時不會輸入任何內容。可以在「設定 → 終端機」關閉。
- **顯示／隱藏快速鍵跟著鍵盤配置。** 用 Win+Space 切換鍵盤配置後，只要回到 Consolu，顯示／隱藏快速鍵就會回到數字 1 左邊那個鍵。

## 修正

- 對已經刪除的檔案按 **Ctrl+V**（或拖曳）時，現在會顯示提示，不會再打開沒有東西可上傳的檔案面板。
- 「設定 → 鍵盤」裡的 **關閉 / Win+` / Ctrl+Alt+`** 選項切換時不會再位移。

## 每次建置都會測試

除了 1.3.0 的檢查，每次 Windows 建置還會檢查：

- 主機的「連線後執行」會在新的 Shell 裡執行，關閉「同一個資料夾」時也一樣
- 複製分頁、分割和重新開啟的分頁會先回到 Shell 的資料夾，再執行「連線後執行」；關閉設定後不會輸入任何內容
- 對已不存在的檔案按 Ctrl+V 會顯示提示，檔案面板保持關閉
- 「連線後執行」欄位在英文和繁體中文的主機編輯器裡都放得下，「設定 → 鍵盤」的選項不會位移

## 已知問題

- 安裝程式尚未進行程式碼簽署，第一次安裝時 Windows SmartScreen 可能會警告。請選擇「其他資訊 → 仍要執行」。
- 「同一個資料夾」會在新的 Shell 裡輸入一行簡短的 `cd`，會顯示在終端機上。
