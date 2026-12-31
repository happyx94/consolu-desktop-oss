# Consolu for Windows 1.6.0

Jump between commands, copy what the last one printed, and new panes that open with one clean prompt, whatever your prompt looks like.

## New

- **Jump between commands.** **Ctrl+Shift+Page Up** scrolls back to the previous command's prompt, **Ctrl+Shift+Page Down** to the next one, and past the newest one you're back at the bottom. Handy for finding where a long build or log started. Both keys can be changed in **Settings → Keyboard**.
- **Copy last output.** The tab's right-click menu and the command palette have **Copy last output**: it copies what the last command printed, without dragging a selection through the scrollback. Lines the terminal wrapped are joined back into one.

Both work with the shell setup lines from **Settings → Terminal** (or any shell integration that marks prompts and commands, like the one many prompt themes ship).

## Fixed

- **Cleaner new panes.** **Duplicate**, **Split** and reopened tabs go back to your folder and now leave exactly one clean prompt. Consolu no longer guesses how wide your prompt is; it looks at where the prompt actually started. This fixes two-line prompts showing their first line twice, and works with prompts that redraw themselves shorter after Enter (the transient prompt in powerlevel10k and starship setups), a blank line before the prompt, and narrow split panes where the `cd` line wraps.

## Tested on every build

On top of the 1.5.0 checks, each build now also goes through:

- a new pane's `cd` leaving one clean prompt for a one-line, a two-line and a transient prompt in the real app window
- the same with real bash and zsh on Linux, including a zsh transient prompt and a bash prompt redrawn shorter after Enter
- Ctrl+Shift+Page Up / Page Down moving between three commands and back to the bottom
- Copy last output from the tab menu, in English and Traditional Chinese

## Known issues

- The installer is not code-signed yet, so Windows SmartScreen may warn on first install. Choose **More info → Run anyway** to continue.
- Jump and Copy last output only know about commands run since the tab opened, and need the shell to mark them (see above). They keep working after the window or a pane changes size.
- When the prompt doesn't start at the left edge, the shell is still printing, or the `cd` itself prints something (a direnv or nvm message, say), the `cd` line of a new pane stays on screen as before, and so does the message.

# Consolu for Windows 1.6.0（繁體中文）

跳到上一個／下一個指令、複製上一個指令的輸出，新窗格不管你的提示字元長什麼樣子，都只留下一個乾淨的提示字元。

## 新功能

- **跳到上一個／下一個指令。** 按 **Ctrl+Shift+Page Up** 捲回上一個指令的提示字元，**Ctrl+Shift+Page Down** 往下一個，超過最新的一個就回到最底部。很適合找一段長長的編譯或記錄是從哪裡開始的。兩個按鍵都能在「設定 → 鍵盤」更改。
- **複製上一個指令的輸出。** 分頁的右鍵選單和命令面板新增「複製上一個指令的輸出」，直接複製上一個指令印出的內容，不用在捲動緩衝區裡拖曳選取。終端機自動換行的內容會接回同一行。

這兩項功能搭配「設定 → 終端機」的 Shell 設定使用（或任何會標記提示字元和指令的 Shell 整合，很多提示字元主題都有）。

## 修正

- **更乾淨的新窗格。** 「複製分頁」、「分割」和重新開啟的分頁會回到你的資料夾，現在只留下一個乾淨的提示字元。Consolu 不再猜提示字元有多寬，而是看它實際從哪裡開始。修正了兩行提示字元第一行出現兩次的問題，也支援按 Enter 後會把自己重畫得更短的提示字元（暫態提示字元，例如 powerlevel10k、starship 設定中的 transient prompt）、前面有空行的提示字元，以及 `cd` 那行會自動換行的窄分割窗格。

## 每個版本都會測試

除了 1.5.0 的檢查，每個版本現在還會測試：

- 在實際的程式視窗中，新窗格的 `cd` 對單行、兩行和暫態提示字元都只留下一個乾淨的提示字元
- 在 Linux 上用真正的 bash 和 zsh 測同樣的情況，包括 zsh 的暫態提示字元，以及按 Enter 後重畫得更短的 bash 提示字元
- Ctrl+Shift+Page Up／Page Down 在三個指令之間移動，再回到最底部
- 從分頁選單「複製上一個指令的輸出」，英文和繁體中文都測

## 已知問題

- 安裝程式尚未程式碼簽章，第一次安裝時 Windows SmartScreen 可能會警告。請選「其他資訊 → 仍要執行」繼續。
- 跳到上一個／下一個指令和「複製上一個指令的輸出」只認得分頁開啟後執行的指令，而且需要 Shell 標記指令（見上方）。視窗或窗格大小改變後也能照常使用。
- 提示字元不是從最左邊開始、Shell 還在輸出，或 `cd` 本身印出了訊息（例如 direnv）時，新窗格的 `cd` 那行會像以前一樣留在畫面上，訊息也會保留。
