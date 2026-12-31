# Consolu for Windows 1.13.0

Split panes that share a host's forwards instead of fighting over the port, a host search that understands more than one word, and the ssh command for any host one click away.

## New

- **Copy SSH command.** A host's **⋯** menu (and the command palette, for the tab you're in) copies the ssh command that reaches it, for example `ssh -p 2222 -J ops@bastion.example.com deploy@db.internal`. It uses the route Consolu would use (the pinned one, else the first), turns jump hosts into `-J`, a Cloudflare Access route into a `cloudflared` ProxyCommand, and forwards that start on connect into `-L` / `-D`. Handy for WSL, a script or a README. Keys stay in Consolu; ssh uses its own keys or agent.

## Fixed

- **Split panes and start-on-connect forwards.** Opening a second pane or tab of a host used to try to open that host's start-on-connect forwards again, and fail because the first pane already had the port. Now the panes share them: the first one holds the forward, the panel lists it once, and a second tab says "On in another tab of this host". Close the pane that holds it and another connected pane of the same host picks it up by itself.
- **One-off forwards that fail stay visible.** A forward you start from the panel without saving it used to disappear when it failed, leaving only a passing notice. It now stays in the panel with the reason, and the Port forwards button shows the red **!**, until you switch it on again or dismiss it with the **✕**.

## Improved

- **Host search by any words.** Every word you type has to match somewhere on the host (name, address, group, tags or another route), in any order. "prod db" finds db-1 in the prod group, and so does "db prod". The host list also stops re-sorting on every keystroke, which you'll notice with a long list.
- **A slow name lookup says so.** When finding a host's address takes a while, the tab says "Looking up db.example.com… · 5 s" instead of "Connecting to…", so you can tell a DNS problem from a slow server.

## Checked, no change needed

A pass over what a daily user leans on turned these up as already sound: keep-alive (every 30 s by default, dropped after 3 missed replies, Off/15/30/60 in Settings and per host), name lookups (time out, then each address is tried in turn), long sessions (scrollback capped at the Settings value, command marks capped, closed tabs free their memory), and the "server's key changed" screen (old and new fingerprints side by side, a plain warning, and a separate Replace key and connect button).

## Tested on every build

On top of the 1.12.0 checks, each build now also goes through:

- a host with a start-on-connect forward: connect, split, and the port opens once, the split pane doesn't fail on it, the badge says 1 and the panel lists it once
- a second tab of the same host saying the forward is on in the other tab
- closing the pane that holds the forward: the other pane takes it over and the port still answers
- a one-off forward on a taken port: badge !, listed as failed, gone after Dismiss
- 60 extra hosts: two-word searches in either order, a word that doesn't fit showing nothing, and a tag plus a group finding the right 15
- Copy SSH command from the host's ⋯ menu putting the right command on the clipboard, with every new string checked in 繁體中文

## Known issues

- The installer is not code-signed yet, so Windows SmartScreen may warn on first install. Choose **More info → Run anyway** to continue.
- Keeping the PC awake stops the idle timer, not a closed lid or the power button. On laptops with Modern Standby, Windows may still pause apps once the screen turns off; keep the screen on for a long transfer there.
- Scrollbar marks, command times, Jump and Copy last output only know about commands run since the tab opened, and need the shell to mark them (see Settings → Terminal).
- Copying a wrapped line where a wide character (Chinese, Japanese, Korean) didn't fit in the last column adds a space before it. The terminal stores that empty cell as an ordinary space, so it can't be told apart from one you typed.

# Consolu for Windows 1.13.0（繁體中文）

分割窗格會共用主機的轉送，不再搶同一個連接埠；主機搜尋看得懂多個字詞；任何主機的 ssh 指令一鍵就能複製。

## 新功能

- **複製 SSH 指令。** 主機的 **⋯** 選單（以及命令面板，針對目前的分頁）可以複製連到這台主機的 ssh 指令，例如 `ssh -p 2222 -J ops@bastion.example.com deploy@db.internal`。它會用 Consolu 實際會走的路線（有固定的就用固定的，否則用第一條），跳板主機會變成 `-J`，Cloudflare Access 路線會變成 `cloudflared` 的 ProxyCommand，連線時自動開啟的轉送會變成 `-L`／`-D`。貼到 WSL、腳本或 README 都方便。金鑰仍留在 Consolu 裡，ssh 會用它自己的金鑰或 agent。

## 修正

- **分割窗格與連線時自動開啟的轉送。** 以前開同一台主機的第二個窗格或分頁時，會再開一次那台主機的自動轉送，結果因為第一個窗格已經佔用連接埠而失敗。現在窗格會共用：由第一個窗格負責轉送，面板只列一次，另一個分頁會顯示「已在此主機的另一個分頁開啟」。關掉負責轉送的窗格後，同一台主機其他已連線的窗格會自動接手。
- **失敗的臨時轉送不會消失。** 從面板開啟但沒有儲存的轉送，以前失敗後就從列表消失，只留下一則一閃而過的通知。現在它會留在面板上並顯示原因，「連接埠轉送」按鈕也會顯示紅色的 **!**，直到你重新開啟它或按 **✕** 移除。

## 改進

- **用任何字詞找主機。** 你輸入的每個字詞都要出現在主機的某個欄位（名稱、位址、群組、標籤或其他路線），順序不拘。「prod db」能找到 prod 群組裡的 db-1，「db prod」也可以。主機列表也不會在每次按鍵時重新排序，主機多的時候會感覺得到。
- **查詢位址太久會說明。** 查詢主機位址花比較久時，分頁會顯示「正在查詢 db.example.com 的位址… · 5 秒」，而不是「正在連線到…」，讓你分得出是 DNS 的問題還是伺服器慢。

## 檢查過、不需要更動

這次把每天會用到的部分檢查了一遍，以下都已經沒問題：保持連線（預設每 30 秒一次，連續 3 次沒回應就判定中斷，「設定」和每台主機都能選 關閉／15／30／60）、位址查詢（會逾時，並依序嘗試每個位址）、長時間的工作階段（捲動緩衝依設定上限、指令標記有上限、關閉的分頁會釋放記憶體），以及「伺服器金鑰已變更」畫面（新舊指紋並排、清楚的警告、獨立的「取代金鑰並連線」按鈕）。

## 每個版本都會測試

除了 1.12.0 的檢查，每個版本現在還會測試：

- 有自動轉送的主機：連線、分割後連接埠只開一次，分割出的窗格不會因此失敗，標記顯示 1，面板只列一次
- 同一台主機的第二個分頁會顯示轉送已在另一個分頁開啟
- 關掉負責轉送的窗格：另一個窗格接手，連接埠照常回應
- 佔用中連接埠上的臨時轉送：標記變成 !、列為失敗、按「移除」後消失
- 多 60 台主機：兩個字詞不論順序都能搜到、不符合的字詞什麼都不顯示、標籤加群組剛好找到那 15 台
- 從主機的 ⋯ 選單「複製 SSH 指令」會把正確的指令放到剪貼簿，所有新字串都以繁體中文檢查過

## 已知問題

- 安裝程式尚未程式碼簽章，第一次安裝時 Windows SmartScreen 可能會警告。請選「其他資訊 → 仍要執行」繼續。
- 保持清醒只會擋住閒置睡眠，闔上筆電或按電源鍵仍會睡眠。支援新式待命（Modern Standby）的筆電在螢幕關閉後，Windows 仍可能暫停應用程式；在這類電腦上長時間傳輸時請讓螢幕保持開啟。
- 捲軸標記、指令耗時、跳到上一個／下一個指令和「複製上一個指令的輸出」只認得分頁開啟後執行的指令，而且需要 Shell 標記指令（見「設定 → 終端機」）。
- 複製自動換行的內容時，如果最後一欄放不下中日韓等全形字，那個字前面會多一個空格。終端機把那個空格子存成一般空格，所以無法和你輸入的空格區分。
