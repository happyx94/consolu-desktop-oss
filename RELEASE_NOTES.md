# Consolu for Windows 1.11.0

See how long a command took, and find a finished download in one click.

## New

- **See how long a command took.** Hover a command's mark on the scrollbar and it tells you how long it ran, next to its exit code if it failed. When a long command finishes in another tab, the notice says how long it took too ("Command finished in 2m 14s"). Commands under a second don't get a time, to keep the marks quiet. Like the other marks, this needs the shell setup in Settings → Terminal.
- **Show in folder.** A finished download in the Files panel has a **Show in folder** button that opens File Explorer with the file already selected.

## Improved

- **Keep awake only while something moves.** Transfers that are only queued behind another one no longer count toward keeping the PC awake; only the one actually moving does.
- **Shorter quick connect hint (繁體中文).** The hint on the welcome screen no longer wraps onto a second line.

## Tested on every build

On top of the 1.10.0 checks, each build now also goes through:

- a command that runs for over a second showing its time when you hover its scrollbar mark, and a quick one showing none
- an SFTP download finishing with a Show in folder button that points at the downloaded file
- the real bash prompt checks waiting for the shell's start-up text to finish before they start, so they no longer trip over it

## Known issues

- The installer is not code-signed yet, so Windows SmartScreen may warn on first install. Choose **More info → Run anyway** to continue.
- Keeping the PC awake stops the idle timer, not a closed lid or the power button. On laptops with Modern Standby, Windows may still pause apps once the screen turns off; keep the screen on for a long transfer there.
- Scrollbar marks, command times, Jump and Copy last output only know about commands run since the tab opened, and need the shell to mark them (see Settings → Terminal).
- Copying a wrapped line where a wide character (Chinese, Japanese, Korean) didn't fit in the last column adds a space before it. The terminal stores that empty cell as an ordinary space, so it can't be told apart from one you typed.

# Consolu for Windows 1.11.0（繁體中文）

看得到指令跑了多久，下載完成的檔案一鍵就能找到。

## 新功能

- **看指令跑了多久。** 把滑鼠移到捲軸上的指令標記，就會顯示它執行了多久；失敗的指令會同時顯示結束代碼。其他分頁的長指令完成時，通知也會寫出耗時（例如「指令已完成，耗時 2 分 14 秒」）。不到一秒的指令不顯示時間，讓標記保持簡潔。和其他標記一樣，需要先完成「設定 → 終端機」裡的 shell 設定。
- **在資料夾中顯示。** 檔案面板裡下載完成的項目有「**在資料夾中顯示**」按鈕，會開啟檔案總管並選取該檔案。

## 改進

- **只有傳輸進行中才讓電腦保持清醒。** 只是排隊等前一個傳完的傳輸不再讓電腦保持清醒，只有真正在傳的那個才會。
- **快速連線提示變短了。** 歡迎畫面上的提示文字不再換成兩行。

## 每個版本都會測試

除了 1.10.0 的檢查，每個版本現在還會測試：

- 執行超過一秒的指令，把滑鼠移到它的捲軸標記上會顯示耗時；很快結束的指令不顯示
- SFTP 下載完成後出現「在資料夾中顯示」按鈕，而且指向剛下載的檔案
- 真正的 bash 提示字元測試會等 shell 的啟動訊息印完才開始，不再被它干擾

## 已知問題

- 安裝程式尚未程式碼簽章，第一次安裝時 Windows SmartScreen 可能會警告。請選「其他資訊 → 仍要執行」繼續。
- 保持清醒只會擋住閒置睡眠，闔上筆電或按電源鍵仍會睡眠。支援新式待命（Modern Standby）的筆電在螢幕關閉後，Windows 仍可能暫停應用程式；在這類電腦上長時間傳輸時請讓螢幕保持開啟。
- 捲軸標記、指令耗時、跳到上一個／下一個指令和「複製上一個指令的輸出」只認得分頁開啟後執行的指令，而且需要 Shell 標記指令（見「設定 → 終端機」）。
- 複製自動換行的內容時，如果最後一欄放不下中日韓等全形字，那個字前面會多一個空格。終端機把那個空格子存成一般空格，所以無法和你輸入的空格區分。
