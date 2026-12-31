# Consolu for Windows 1.12.0

See whether your port forwards are up without opening the panel, and split panes that behave the way you'd expect.

## New

- **Port forwards at a glance.** The Port forwards button above the terminal shows how many forwards are listening, or a red **!** when one failed (its port was taken, say). Hover it to see the ports: ":5432 :8080 listening · :3000 failed". A split tab counts the forwards of all its panes, like the panel does.
- **Move a pane to its own tab.** Right-click the tab, or use the command palette, and pick **Move pane to new tab**. The pane's session keeps running as it is. Nothing reconnects, the pane left behind takes the space, and the new tab gets its own number ("lab (2)") so you can tell them apart.

## Improved

- **Alt+Arrow on a zoomed tab.** With a pane zoomed (Ctrl+Shift+Z), Alt+Arrow now moves the zoom to the next pane in that direction. Before, it did nothing. The opposite arrow takes you straight back to the pane you came from.
- **You can see when a pane is zoomed.** The split mark on the tab turns into a full-size mark while one pane is zoomed, and the tab's hover hint tells you how to show all panes again.
- **Double-click a divider to even it out.** Double-click the line between two panes and they share the space evenly again.
- **Clearer key names.** The Alt+Shift+Arrow keys are now called "Move divider left/right/up/down" in Settings → Keyboard, which is what they do. The old "Grow pane" names were wrong for the pane on the other side.
- **Shorter .ssh line on the welcome screen.** Keys that need a passphrase now show as "1 locked", so the line no longer wraps.

## Tested on every build

On top of the 1.11.0 checks, each build now also goes through:

- a three-pane tab: zoom one, then Alt+Right and Alt+Down move the zoom along (and stop at the edge)
- a single click on a divider leaving the split alone, and a double-click evening it out
- a click followed at once by a drag on a divider moving it, without snapping back to even
- Move pane to new tab from the tab menu: same session, no reconnect, its own tab right after the old one, and Reopen tabs on start seeing both tabs
- a port forward turning the button's badge to 1, a forward whose port is taken turning it to !, the hint naming both ports in English and 繁體中文, and the ! clearing as soon as the failed forward is removed

## Known issues

- The installer is not code-signed yet, so Windows SmartScreen may warn on first install. Choose **More info → Run anyway** to continue.
- Keeping the PC awake stops the idle timer, not a closed lid or the power button. On laptops with Modern Standby, Windows may still pause apps once the screen turns off; keep the screen on for a long transfer there.
- Scrollbar marks, command times, Jump and Copy last output only know about commands run since the tab opened, and need the shell to mark them (see Settings → Terminal).
- Copying a wrapped line where a wide character (Chinese, Japanese, Korean) didn't fit in the last column adds a space before it. The terminal stores that empty cell as an ordinary space, so it can't be told apart from one you typed.

# Consolu for Windows 1.12.0（繁體中文）

不用打開面板就知道連接埠轉送有沒有在運作，分割窗格也更順手。

## 新功能

- **一眼看出連接埠轉送狀態。** 終端機上方的「連接埠轉送」按鈕會顯示有幾個轉送正在監聽；有轉送失敗時（例如連接埠被佔用）會顯示紅色的 **!**。滑鼠移上去就會列出連接埠，例如「:5432 :8080 監聽中 · :3000 失敗」。分割的分頁會把所有窗格的轉送一起算，和面板一樣。
- **把窗格移到自己的分頁。** 在分頁上按右鍵，或用命令面板，選「**把窗格移到新分頁**」。窗格的工作階段照常執行，不會重新連線；留下來的窗格會占滿空出的位置，新分頁也會有自己的編號（例如「lab (2)」），方便區分。

## 改進

- **放大時按 Alt+方向鍵。** 放大一個窗格（Ctrl+Shift+Z）後，Alt+方向鍵會把放大移到那個方向的下一個窗格。以前按了沒有反應。按反方向鍵會直接回到剛才的窗格。
- **看得出有窗格放大了。** 有窗格放大時，分頁上的分割標記會變成放大標記，滑鼠移到分頁上也會提示怎麼顯示全部窗格。
- **雙擊分隔線平分空間。** 在兩個窗格之間的分隔線上雙擊，兩邊就會平分空間。
- **按鍵名稱更清楚。** Alt+Shift+方向鍵在「設定 → 鍵盤」裡改叫「分隔線向左／右／上／下移」，這才是它實際做的事。舊的「窗格加大」名稱對另一邊的窗格來說是錯的。

## 每個版本都會測試

除了 1.11.0 的檢查，每個版本現在還會測試：

- 三個窗格的分頁：放大其中一個後，Alt+右和 Alt+下會讓放大跟著移動（到邊緣就停）
- 在分隔線上按一下不會改變分割，雙擊才會平分；按一下後馬上拖曳，分隔線會跟著移動，不會彈回平分
- 從分頁選單「把窗格移到新分頁」：同一個工作階段、不重新連線、新分頁緊接在原分頁後面，而且「啟動時重新開啟分頁」會記得兩個分頁
- 轉送在監聽時按鈕標記顯示 1，連接埠被佔用的轉送讓標記變成 !，提示會列出兩個連接埠（英文和繁體中文都測），移除失敗的轉送後 ! 會立刻消失

## 已知問題

- 安裝程式尚未程式碼簽章，第一次安裝時 Windows SmartScreen 可能會警告。請選「其他資訊 → 仍要執行」繼續。
- 保持清醒只會擋住閒置睡眠，闔上筆電或按電源鍵仍會睡眠。支援新式待命（Modern Standby）的筆電在螢幕關閉後，Windows 仍可能暫停應用程式；在這類電腦上長時間傳輸時請讓螢幕保持開啟。
- 捲軸標記、指令耗時、跳到上一個／下一個指令和「複製上一個指令的輸出」只認得分頁開啟後執行的指令，而且需要 Shell 標記指令（見「設定 → 終端機」）。
- 複製自動換行的內容時，如果最後一欄放不下中日韓等全形字，那個字前面會多一個空格。終端機把那個空格子存成一般空格，所以無法和你輸入的空格區分。
