# Consolu for Windows 1.8.0

Click a command mark to go straight to it, choose how a pasted line behaves, and a lighter app while a pane sits idle.

## New

- **Click a command mark to jump there.** Click one of the marks on the terminal's scrollbar and that command scrolls into view at the top of the pane, so the build that failed is one click away. Hover a mark to see the command, plus its exit code when it failed. **Ctrl+Shift+Page Up / Page Down** carry on from the command you clicked.
- **Run a pasted line right away (Settings → Terminal).** 1.7.0 made a single pasted line wait for **Enter**. If you liked the old way, turn this on and a pasted command runs as soon as you paste it, as it did before 1.7.0 (shells that hold pasted text until Enter still wait). It's off by default.

## Fixed

- **Lighter when idle.** A pane that had just printed a lot kept redrawing its scrollbar four times a second after it went quiet, and so did a pane showing a full-screen program like vim, less or htop. Both now stay still until something changes.

## Tested on every build

On top of the 1.7.0 checks, each build now also goes through:

- a click on the red mark scrolling to the failed command, and its hover text naming the command and exit code, in the real app window
- no scrollbar redraws from an idle pane, after a big burst of output, and while a full-screen program is open, with the marks back once it closes
- the full-scrollback marks with the scrollback measured at exactly 500 lines
- Run a pasted line right away: the switch fits on screen in English and Chinese, and a pasted line runs at once when it's on
- a resize where the cursor row can't be read first, which lost every command mark in 1.6.0
- copying a selection across a line the terminal wrapped, which comes out as one line

## Known issues

- The installer is not code-signed yet, so Windows SmartScreen may warn on first install. Choose **More info → Run anyway** to continue.
- Scrollbar marks, Jump and Copy last output only know about commands run since the tab opened, and need the shell to mark them (see Settings → Terminal).
- Copying a wrapped line where a wide character (Chinese, Japanese, Korean) didn't fit in the last column adds a space before it.

# Consolu for Windows 1.8.0（繁體中文）

點一下指令標記就跳過去、貼上單行指令的方式由你決定，窗格閒置時也更省資源。

## 新功能

- **點一下指令標記就跳過去。** 點終端機捲軸上的標記，那個指令就會捲到窗格最上方，出錯的那次編譯只要點一下就找到。把滑鼠移到標記上會顯示指令內容，失敗的指令還會顯示結束代碼。**Ctrl+Shift+Page Up／Page Down** 會從你點的那個指令接著跳。
- **貼上單行指令後立即執行（設定 → 終端機）。** 1.7.0 起貼上單行指令會等你按 **Enter**。如果你習慣以前的方式，開啟這個選項，貼上的指令就會像 1.7.0 以前一樣馬上執行（會把貼上內容留到按 Enter 的 Shell 仍會等待）。預設為關閉。

## 修正

- **閒置時更省資源。** 剛輸出大量內容的窗格安靜下來後，捲軸仍會每秒重畫四次；正在顯示 vim、less、htop 等全螢幕程式的窗格也一樣。現在兩種情況都會保持靜止，直到內容有變化。

## 每個版本都會測試

除了 1.7.0 的檢查，每個版本現在還會測試：

- 在實際的程式視窗裡點紅色標記會捲到失敗的指令，滑鼠移上去的提示會顯示指令和結束代碼
- 閒置的窗格、大量輸出之後，以及開著全螢幕程式時，捲軸都不會重畫；程式關閉後標記會回來
- 捲動緩衝區滿載時的標記測試，並確認捲動緩衝區剛好是 500 行
- 「貼上單行指令後立即執行」：中英文介面下這個開關都完整顯示，開啟時貼上的指令會馬上執行
- 調整大小前讀不到游標所在列的情況（1.6.0 會因此遺失所有指令標記）
- 複製跨越自動換行的選取範圍時，會得到完整的一行

## 已知問題

- 安裝程式尚未程式碼簽章，第一次安裝時 Windows SmartScreen 可能會警告。請選「其他資訊 → 仍要執行」繼續。
- 捲軸標記、跳到上一個／下一個指令和「複製上一個指令的輸出」只認得分頁開啟後執行的指令，而且需要 Shell 標記指令（見「設定 → 終端機」）。
- 複製自動換行的內容時，如果最後一欄放不下中日韓等全形字，那個字前面會多一個空格。
