# Consolu for Windows 1.7.0

See where your commands are in a long scrollback, paste a single command without it running, and steadier command marks.

## New

- **Commands on the scrollbar.** The terminal's scrollbar shows a small mark for each command you ran, and a red one for each command that failed, so you can find the build that broke in a long scrollback at a glance. Like Jump between commands, this works with the shell setup lines from **Settings → Terminal** (failed commands need a shell that reports the exit code, as those lines do).
- **Pasting one line doesn't run it.** A single command copied together with its line break (or a blank line before it), from a web page or a chat, used to run the moment you pasted it. Now the line break is dropped and the command waits for you to press **Enter**. Pasting several lines works as before, with the paste card asking first.

## Fixed

- **Steadier command marks.** Jump between commands and Copy last output now stay right when:
  - a pane reconnects while the old connection is still sending its last bytes;
  - the shell marks the start of output before the line break, as some PowerShell prompts do (a new pane's `cd` line is now tidied there too);
  - a new pane's `cd` line is tidied away after earlier prompts left the scrollback.

## Tested on every build

On top of the 1.6.0 checks, each build now also goes through:

- the scrollbar showing a mark per command and exactly one red mark for a failed one, read from the screen in the real app window
- the same marks with a full scrollback, where old lines drop off the top
- a one-line paste waiting for Enter, and a two-line paste still asking first
- reconnects and PowerShell-style prompts in the command-mark tests
- Reopen closed tab, now checked more patiently so a slow test machine doesn't count as a failure

## Known issues

- The installer is not code-signed yet, so Windows SmartScreen may warn on first install. Choose **More info → Run anyway** to continue.
- Scrollbar marks, Jump and Copy last output only know about commands run since the tab opened, and need the shell to mark them (see above).
- When the prompt doesn't start at the left edge, the shell is still printing, or the `cd` itself prints something (a direnv or nvm message, say), the `cd` line of a new pane stays on screen as before.

# Consolu for Windows 1.7.0（繁體中文）

在長長的捲動緩衝區裡看到每個指令的位置、貼上單行指令不會直接執行，指令標記也更穩定。

## 新功能

- **捲軸上的指令標記。** 終端機的捲軸會為你執行的每個指令顯示一個小標記，失敗的指令顯示紅色，在長長的捲動緩衝區裡一眼就能找到出錯的那次編譯。和「跳到上一個／下一個指令」一樣，需要搭配「設定 → 終端機」的 Shell 設定（失敗的指令需要 Shell 回報結束代碼，那幾行設定已包含這項回報）。
- **貼上單行指令不會直接執行。** 從網頁或聊天連同換行（或前面的空行）一起複製的單行指令，以前一貼上就會執行。現在會去掉換行，等你按 **Enter**。貼上多行時和以前一樣，會先跳出貼上確認卡。

## 修正

- **更穩定的指令標記。** 以下情況中，「跳到上一個／下一個指令」和「複製上一個指令的輸出」現在都能照常運作：
  - 窗格重新連線時，舊連線還在送出最後的資料；
  - Shell 在換行前就標記輸出開始，像某些 PowerShell 提示字元（新窗格的 `cd` 那行現在也會整理掉）；
  - 較早的提示字元已經離開捲動緩衝區之後，新窗格的 `cd` 那行也能正確整理掉。

## 每個版本都會測試

除了 1.6.0 的檢查，每個版本現在還會測試：

- 在實際的程式視窗中，從畫面上確認捲軸每個指令都有標記，失敗的指令剛好有一個紅色標記
- 捲動緩衝區已滿、舊的內容從最上面移除時，捲軸標記也一樣正確
- 單行貼上會等你按 Enter，兩行貼上仍會先詢問
- 指令標記測試涵蓋重新連線和 PowerShell 類型的提示字元
- 「重新開啟關閉的分頁」，現在檢查得更有耐心，測試機器慢一點不再算成失敗

## 已知問題

- 安裝程式尚未程式碼簽章，第一次安裝時 Windows SmartScreen 可能會警告。請選「其他資訊 → 仍要執行」繼續。
- 捲軸標記、跳到上一個／下一個指令和「複製上一個指令的輸出」只認得分頁開啟後執行的指令，而且需要 Shell 標記指令（見上方）。
- 提示字元不是從最左邊開始、Shell 還在輸出，或 `cd` 本身印出了訊息（例如 direnv）時，新窗格的 `cd` 那行會像以前一樣留在畫面上。
