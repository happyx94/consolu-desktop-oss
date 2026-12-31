# Consolu for Windows 1.10.0

Big transfers finish even when you walk away, an `exit` you paste stays closed, and the Files path survives an alt-tab.

## New

- **Transfers keep the PC awake.** While an upload or download is moving, Windows won't go to sleep on its idle timer, so a big file finishes while you're away from the desk. The screen can still turn off as usual. It lets go the moment nothing is moving, and transfers that are only waiting for a dropped connection to come back don't hold it, so a laptop isn't kept up for nothing.

## Improved

- **An `exit` you paste stays closed.** Since 1.9.0, a quick Enter right after the Enter that ran `exit` doesn't dial straight back. That now also holds when the line ran another way: pasted with **Run a pasted line right away** on, sent from a snippet, or ended with Shift+Enter. Wait a second and Enter reconnects as usual.
- **Alt-tab while typing a path.** Switching to another app while you type in the Files path (Ctrl+L) no longer throws the path away. Come back and keep typing. A click elsewhere in Consolu still puts the path back, as before.

## Fixed

- A build check for the scrollbar marks could fail on a busy machine: it only counted the timer's repaints, while the scrollbar's own repaint had already drawn the new marks. It now checks the marks on the scrollbar. Test only; the app didn't change.

## Tested on every build

On top of the 1.9.0 checks, each build now also goes through:

- an SFTP upload holding Windows awake while it moves (checked against what Windows reports back) and letting go when it's done
- `exit` ended with Shift+Enter, and `exit` pasted with **Run a pasted line right away** on: a quick Enter after either doesn't reconnect, a later one does
- the Files path field keeping its text while another window has the focus, typing carrying on when you come back, and a click elsewhere in the window still putting the path back
- eight tabs opened, filled with output and closed: none of them, their terminal views or their connections are still held in memory afterwards
- a real starship prompt (bash) for the quiet `cd` of new panes, the command marks and Copy last output, where starship is installed
- version 1.10.0 sorting after 1.9.0 everywhere it's compared (What's new, the installer's upgrade)

## Known issues

- The installer is not code-signed yet, so Windows SmartScreen may warn on first install. Choose **More info → Run anyway** to continue.
- Scrollbar marks, Jump and Copy last output only know about commands run since the tab opened, and need the shell to mark them (see Settings → Terminal).
- Copying a wrapped line where a wide character (Chinese, Japanese, Korean) didn't fit in the last column adds a space before it. The terminal stores that empty cell as an ordinary space, so it can't be told apart from one you typed.

# Consolu for Windows 1.10.0（繁體中文）

離開座位時大檔案也能傳完、貼上的 `exit` 不會馬上重新連線，在檔案面板輸入路徑時也能切換視窗。

## 新功能

- **傳輸檔案時電腦不會睡眠。** 上傳或下載進行中，Windows 不會因為閒置而進入睡眠，離開座位時大檔案也能傳完。螢幕仍可照常關閉。傳輸一停就恢復原本的設定；只是在等斷線恢復的傳輸不會讓電腦保持清醒，筆電不會白白耗電。

## 改進

- **貼上的 `exit` 不會馬上重新連線。** 從 1.9.0 起，執行 `exit` 的那次 Enter 之後緊接著按 Enter 不會馬上又連回去。現在用其他方式執行時也一樣：開啟「**貼上單行指令後立即執行**」後貼上、從指令片段送出，或用 Shift+Enter 結束。等一秒後按 Enter，照常重新連線。
- **輸入路徑時可以切換視窗。** 在檔案面板輸入路徑（Ctrl+L）時切到其他程式，打到一半的路徑不會消失，回來就能接著輸入。在 Consolu 裡點其他地方，路徑仍會像以前一樣恢復原狀。

## 修正

- 捲軸標記的一項建置檢查在忙碌的機器上可能失敗：它只計算計時器觸發的重繪，但捲軸自己的重繪早已畫出新標記。現在改為直接檢查捲軸上的標記。只改了測試，應用程式本身沒有變動。

## 每個版本都會測試

除了 1.9.0 的檢查，每個版本現在還會測試：

- SFTP 上傳進行中讓 Windows 保持清醒（以 Windows 回報的狀態確認），傳完後恢復
- 用 Shift+Enter 結束的 `exit`，以及開啟「貼上單行指令後立即執行」後貼上的 `exit`：緊接著按 Enter 都不會重新連線，稍後再按才會
- 其他視窗取得焦點時，檔案面板的路徑欄位保留輸入的內容，回來後可接著輸入；在視窗裡點其他地方仍會恢復原本的路徑
- 開啟八個分頁、印出內容後關閉：分頁本身、終端機畫面和連線都不會再佔用記憶體
- 在有安裝 starship 的環境，用真正的 starship 提示字元（bash）測試新窗格的靜默 `cd`、指令標記和「複製上一個指令的輸出」
- 版本 1.10.0 在所有比較版本的地方都排在 1.9.0 之後（新功能介紹、安裝程式升級）

## 已知問題

- 安裝程式尚未程式碼簽章，第一次安裝時 Windows SmartScreen 可能會警告。請選「其他資訊 → 仍要執行」繼續。
- 捲軸標記、跳到上一個／下一個指令和「複製上一個指令的輸出」只認得分頁開啟後執行的指令，而且需要 Shell 標記指令（見「設定 → 終端機」）。
- 複製自動換行的內容時，如果最後一欄放不下中日韓等全形字，那個字前面會多一個空格。終端機把那個空格子存成一般空格，所以無法和你輸入的空格區分。
