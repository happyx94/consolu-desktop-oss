# Consolu for Windows 1.14.0

Open a remote file in your own Windows program and have every save go back to the server, and shared forwards that fail now say why in every pane instead of looking switched off.

## New

- **Open in default app.** A file's menu in Files now has **Open in default app**. Consolu downloads the file, opens it in the program Windows uses for that kind of file (Notepad++, VS Code, Excel…), and watches it: every time you save there, the file goes back to the server, with a short notice when it's uploaded. If the server's copy changed after you opened it, Consolu doesn't overwrite it; it tells you and offers **Upload anyway**. Programs, scripts, Office files with macros and disk images (.exe, .bat, .ps1, .jar, .xlsm, .docm, .iso and the like) are never opened this way; use Download for those. Other files are marked as downloaded from the internet, so Office opens them in Protected View. A file over 200 MB asks first. Saves go back to the server only while the tab is connected: if the tab disconnects or closes with a save not uploaded yet, a notice says so and offers **Show in folder**, and after Enter reconnects the tab the save is sent.

## Fixed

- **Shared start-on-connect forwards that fail say why.** When the pane holding a host's start-on-connect forward couldn't open it (the port taken by another program, for example), the other panes and tabs of that host just said "Stopped" and never tried again. Now every pane of the host shows the reason ("Another tab of this host couldn't start it: Port 8080 is already in use on this PC."), the Port forwards button shows the red **!** in each tab, and the switch is free: flip it on in whichever tab you're in and that tab takes the forward over. The **✕** next to it dismisses the failure in every tab. Closing the pane that failed also hands the retry to another connected pane of the host, skipping panes where you switched it off by hand, as in 1.13.0.

## Tested on every build

On top of the 1.13.0 checks, each build now also goes through:

- a start-on-connect forward on a port another program holds while a split pane and a second tab join: the split tab lists it once as failed with the reason and badge !, the second tab says the other tab couldn't start it and why (not "Stopped"), with badge ! and a switch it can flip
- the port freed and the switch flipped in the second tab: the forward listens there, the port answers, the badge says 1, and the first tab's ! and failed row are gone
- Open in default app on a remote file: the fetched copy holds the server's text, a save there reaches the server with a notice, a change on the server in between stops the upload until Upload anyway, opening it again after the server's copy changed fetches the newer one, and closing the tab with a save not sent names it
- a .bat and an .xlsm file are never opened, and a 210 MB file asks before anything is fetched
- every new string checked in 繁體中文

## Known issues

- Open in default app notices a save by checking the file's size and time every second, and tells a change on the server apart the same way (size and time), so a change that keeps both is missed. While the tab is disconnected, saves stay on the PC; they're sent when the tab reconnects, and a closed tab leaves them in the temp folder (Show in folder), where they're removed a week later.
- The installer is not code-signed yet, so Windows SmartScreen may warn on first install. Choose **More info → Run anyway** to continue.
- Keeping the PC awake stops the idle timer, not a closed lid or the power button. On laptops with Modern Standby, Windows may still pause apps once the screen turns off; keep the screen on for a long transfer there.
- Scrollbar marks, command times, Jump and Copy last output only know about commands run since the tab opened, and need the shell to mark them (see Settings → Terminal).
- Copying a wrapped line where a wide character (Chinese, Japanese, Korean) didn't fit in the last column adds a space before it. The terminal stores that empty cell as an ordinary space, so it can't be told apart from one you typed.

# Consolu for Windows 1.14.0（繁體中文）

遠端檔案可以用你自己的 Windows 程式開啟，每次存檔都會傳回伺服器；共用的轉送失敗時，每個窗格都會顯示原因，不再看起來像被關掉。

## 新功能

- **用預設程式開啟。** 「檔案」中每個檔案的選單多了 **用預設程式開啟**。Consolu 會下載檔案，用 Windows 對應的程式（Notepad++、VS Code、Excel…）開啟，並持續監看：你在那裡每次存檔，檔案就會傳回伺服器，上傳後會有簡短通知。如果伺服器上的檔案在你開啟後被改過，Consolu 不會覆蓋它，而是告訴你並提供 **仍要上傳**。程式、指令碼、含巨集的 Office 檔案和磁碟映像（.exe、.bat、.ps1、.jar、.xlsm、.docm、.iso 等）不會用這個方式開啟，請改用下載。其他檔案會標示為從網路下載，Office 會用受保護的檢視開啟。超過 200 MB 的檔案會先詢問。只有在分頁保持連線時，存檔才會傳回伺服器：如果分頁中斷或關閉時還有存檔沒上傳，會有通知並提供 **在資料夾中顯示**，按 Enter 重新連線後就會傳送。

## 修正

- **共用的自動轉送失敗時會說明原因。** 以前負責主機自動轉送的窗格如果開不起來（例如連接埠被別的程式佔用），這台主機的其他窗格和分頁只會顯示「已停止」，也不會再試。現在主機的每個窗格都會顯示原因（「這台主機的另一個分頁無法啟動這個轉送：這台電腦的連接埠 8080 已被使用。」），每個分頁的「連接埠轉送」按鈕都會顯示紅色的 **!**，開關也可以直接操作：在目前的分頁打開，就由這個分頁接手轉送。旁邊的 **✕** 會在所有分頁移除這個失敗訊息。關掉失敗的窗格時，也會把重試交給這台主機其他已連線的窗格，和 1.13.0 一樣會略過你手動關掉的窗格。

## 每個版本都會測試

除了 1.13.0 的檢查，每個版本現在還會測試：

- 自動轉送的連接埠被別的程式佔用，同時加入分割窗格和第二個分頁：分割的分頁只列一次、顯示失敗原因和 ! 標記；第二個分頁說明另一個分頁無法啟動及原因（不是「已停止」），也有 ! 標記和可以操作的開關
- 連接埠釋出後在第二個分頁打開開關：轉送在那裡開始監聽、連接埠會回應、標記顯示 1，第一個分頁的 ! 和失敗列也消失
- 對遠端檔案用預設程式開啟：取得的副本是伺服器上的內容，在那裡存檔會傳到伺服器並通知，期間伺服器上的檔案被改過就先不上傳、直到按「仍要上傳」，伺服器上的檔案變了之後再開啟會先取得新版本，關閉分頁時還沒上傳的存檔會被列出
- .bat 和 .xlsm 檔一律不開啟，210 MB 的檔案會先詢問、不會先下載
- 所有新字串都以繁體中文檢查過

## 已知問題

- 用預設程式開啟是每秒比對檔案的大小和時間來發現存檔，判斷伺服器上的檔案有沒有變也是比對大小和時間，所以兩者都沒變的修改會被漏掉。分頁中斷時存檔會留在電腦上，重新連線後才傳送；分頁關閉後留在暫存資料夾（在資料夾中顯示），一週後移除。
- 安裝程式尚未程式碼簽章，第一次安裝時 Windows SmartScreen 可能會警告。請選「其他資訊 → 仍要執行」繼續。
- 保持清醒只會擋住閒置睡眠，闔上筆電或按電源鍵仍會睡眠。支援新式待命（Modern Standby）的筆電在螢幕關閉後，Windows 仍可能暫停應用程式；在這類電腦上長時間傳輸時請讓螢幕保持開啟。
- 捲軸標記、指令耗時、跳到上一個／下一個指令和「複製上一個指令的輸出」只認得分頁開啟後執行的指令，而且需要 Shell 標記指令（見「設定 → 終端機」）。
- 複製自動換行的內容時，如果最後一欄放不下中日韓等全形字，那個字前面會多一個空格。終端機把那個空格子存成一般空格，所以無法和你輸入的空格區分。
