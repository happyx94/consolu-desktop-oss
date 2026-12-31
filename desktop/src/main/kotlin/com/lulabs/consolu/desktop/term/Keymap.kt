package com.lulabs.consolu.desktop.term

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.awt.event.KeyEvent
import java.io.File
import java.util.Properties

/**
 * One key combination: a key code plus Ctrl / Shift / Alt. AltGr (Ctrl+Alt from a European keyboard's right Alt) is
 * never a chord: it types characters. Numpad + / - match the main-row keys.
 */
data class KeyChord(val keyCode: Int, val ctrl: Boolean = false, val shift: Boolean = false, val alt: Boolean = false) {
    val label: String get() = buildString {
        if (ctrl) append("Ctrl+")
        if (alt) append("Alt+")
        if (shift) append("Shift+")
        append(keyName(keyCode))
    }

    /** Stored form: `ctrl+shift+84` (modifiers, then the AWT key code: layout names change, codes don't). */
    fun encode(): String = listOfNotNull("ctrl".takeIf { ctrl }, "alt".takeIf { alt }, "shift".takeIf { shift }, keyCode.toString()).joinToString("+")

    fun toKeyStroke(): javax.swing.KeyStroke = javax.swing.KeyStroke.getKeyStroke(keyCode,
        (if (ctrl) java.awt.event.InputEvent.CTRL_DOWN_MASK else 0) or (if (shift) java.awt.event.InputEvent.SHIFT_DOWN_MASK else 0) or
            (if (alt) java.awt.event.InputEvent.ALT_DOWN_MASK else 0))

    companion object {
        fun decode(s: String): KeyChord? {
            val parts = s.trim().lowercase().split('+').filter { it.isNotBlank() }
            if (parts.isEmpty()) return null
            val code = parts.last().toIntOrNull() ?: return null
            val mods = parts.dropLast(1)
            if (mods.any { it !in setOf("ctrl", "alt", "shift") }) return null
            return KeyChord(normalize(code), "ctrl" in mods, "shift" in mods, "alt" in mods)
        }

        /** The chord of a KEY_PRESSED event, or null (a modifier key alone, AltGr, Windows key). */
        fun of(e: KeyEvent): KeyChord? = of(keyCodeOf(e), e.isControlDown, e.isShiftDown, e.isAltDown, e.isAltGraphDown || e.isMetaDown)

        /**
         * 1.2.0: a key Java has no name for (ß, ù, ´ on European keyboards) reports VK_UNDEFINED; its extended code
         * (0x01000000 + the character) still tells it apart, so it can be a shortcut too.
         */
        fun keyCodeOf(e: KeyEvent): Int = if (e.keyCode == KeyEvent.VK_UNDEFINED && e.extendedKeyCode != KeyEvent.VK_UNDEFINED) e.extendedKeyCode else e.keyCode

        fun of(keyCode: Int, ctrl: Boolean, shift: Boolean, alt: Boolean, altGraphOrMeta: Boolean = false): KeyChord? {
            if (altGraphOrMeta || keyCode in MODIFIER_KEYS || keyCode == KeyEvent.VK_UNDEFINED) return null
            return KeyChord(normalize(keyCode), ctrl, shift, alt)
        }

        val MODIFIER_KEYS = setOf(KeyEvent.VK_SHIFT, KeyEvent.VK_CONTROL, KeyEvent.VK_ALT, KeyEvent.VK_ALT_GRAPH, KeyEvent.VK_META,
            KeyEvent.VK_WINDOWS, KeyEvent.VK_CONTEXT_MENU, KeyEvent.VK_CAPS_LOCK, KeyEvent.VK_NUM_LOCK, KeyEvent.VK_SCROLL_LOCK)

        fun normalize(code: Int): Int = when (code) {
            KeyEvent.VK_ADD -> KeyEvent.VK_PLUS
            KeyEvent.VK_SUBTRACT -> KeyEvent.VK_MINUS
            else -> code
        }

        fun keyName(code: Int): String = when (code) {
            KeyEvent.VK_TAB -> "Tab"
            KeyEvent.VK_PAGE_DOWN -> "PgDn"
            KeyEvent.VK_PAGE_UP -> "PgUp"
            KeyEvent.VK_LEFT -> "Left"
            KeyEvent.VK_RIGHT -> "Right"
            KeyEvent.VK_UP -> "Up"
            KeyEvent.VK_DOWN -> "Down"
            KeyEvent.VK_EQUALS -> "="
            KeyEvent.VK_PLUS -> "Plus"
            KeyEvent.VK_MINUS -> "-"
            KeyEvent.VK_COMMA -> ","
            KeyEvent.VK_PERIOD -> "."
            KeyEvent.VK_SLASH -> "/"
            KeyEvent.VK_BACK_SLASH -> "\\"
            KeyEvent.VK_SEMICOLON -> ";"
            KeyEvent.VK_QUOTE -> "'"
            KeyEvent.VK_BACK_QUOTE -> "`"
            KeyEvent.VK_OPEN_BRACKET -> "["
            KeyEvent.VK_CLOSE_BRACKET -> "]"
            KeyEvent.VK_ENTER -> "Enter"
            KeyEvent.VK_SPACE -> "Space"
            KeyEvent.VK_BACK_SPACE -> "Backspace"
            KeyEvent.VK_DELETE -> "Delete"
            KeyEvent.VK_INSERT -> "Insert"
            KeyEvent.VK_HOME -> "Home"
            KeyEvent.VK_END -> "End"
            KeyEvent.VK_ESCAPE -> "Esc"
            in KeyEvent.VK_F1..KeyEvent.VK_F12 -> "F" + (code - KeyEvent.VK_F1 + 1)
            in KeyEvent.VK_A..KeyEvent.VK_Z, in KeyEvent.VK_0..KeyEvent.VK_9 -> code.toChar().toString()
            in KeyEvent.VK_NUMPAD0..KeyEvent.VK_NUMPAD9 -> "Num" + (code - KeyEvent.VK_NUMPAD0)
            // 1.2.0: keys of other layouts by the character on them (")" rather than "Right Parenthesis")
            KeyEvent.VK_RIGHT_PARENTHESIS -> ")"
            KeyEvent.VK_LEFT_PARENTHESIS -> "("
            KeyEvent.VK_CIRCUMFLEX -> "^"
            KeyEvent.VK_DOLLAR -> "$"
            KeyEvent.VK_EXCLAMATION_MARK -> "!"
            KeyEvent.VK_COLON -> ":"
            KeyEvent.VK_NUMBER_SIGN -> "#"
            KeyEvent.VK_LESS -> "<"
            KeyEvent.VK_GREATER -> ">"
            KeyEvent.VK_ASTERISK -> "*"
            KeyEvent.VK_AMPERSAND -> "&"
            KeyEvent.VK_QUOTEDBL -> "\""
            KeyEvent.VK_UNDERSCORE -> "_"
            KeyEvent.VK_AT -> "@"
            in 0x01000000..0x0100FFFF -> (code - 0x01000000).toChar().uppercaseChar().toString()
            else -> KeyEvent.getKeyText(code)
        }
    }
}

/** The shortcut sheet's / Settings' groups for the rebindable actions. */
enum class KeyGroup(val titleKey: String) { TABS("ux.keys.sec.tabs"), PANES("pane.keys.sec"), TERMINAL("ux.keys.sec.terminal"), APP("ux.keys.sec.app") }

/**
 * 0.1.19: rebindable shortcuts (Settings → Keyboard). Every [AppShortcut] has default keys; the user can replace them
 * (one chord or none), and the change is stored in `keybindings.properties` next to the other prefs (only what differs
 * from the defaults). Both key paths read this: the terminal's key dispatcher ([TerminalShortcuts]) and the window's
 * Compose handler (Shell.handleShortcut); the shortcut sheet, tooltips, tab menu and palette chips show [label].
 *
 * Two actions may share a chord (the list shows a warning); the one changed most recently wins. Keys that copy / paste
 * / zoom / jump tabs in the terminal are reserved and can't be bound; keys the shell needs (Ctrl+letter, Alt+letter …)
 * only after the user confirms a warning ([check]).
 */
object Keymap {
    const val FILE = "keybindings.properties"

    private fun c(code: Int) = KeyChord(code, ctrl = true)
    private fun cs(code: Int) = KeyChord(code, ctrl = true, shift = true)
    private fun a(code: Int) = KeyChord(code, alt = true)
    private fun ca(code: Int) = KeyChord(code, ctrl = true, alt = true)
    private fun asf(code: Int) = KeyChord(code, alt = true, shift = true)

    data class Meta(val labelKey: String, val group: KeyGroup, val defaults: List<KeyChord>, val paneOnly: Boolean = false)

    val META: Map<AppShortcut, Meta> = linkedMapOf(
        AppShortcut.NEW_TAB to Meta("ux.keys.new_tab", KeyGroup.TABS, listOf(cs(KeyEvent.VK_T))),
        AppShortcut.CLOSE_TAB to Meta("ux.keys.close_tab", KeyGroup.TABS, listOf(cs(KeyEvent.VK_W))),
        AppShortcut.NEXT_TAB to Meta("ux.keys.next_tab", KeyGroup.TABS, listOf(c(KeyEvent.VK_TAB), c(KeyEvent.VK_PAGE_DOWN))),
        AppShortcut.PREV_TAB to Meta("ux.keys.prev_tab", KeyGroup.TABS, listOf(cs(KeyEvent.VK_TAB), c(KeyEvent.VK_PAGE_UP))),
        AppShortcut.DUPLICATE to Meta("pane.keys.duplicate", KeyGroup.TABS, emptyList()),
        AppShortcut.DISCONNECT to Meta("ux.keys.disconnect", KeyGroup.TABS, listOf(cs(KeyEvent.VK_D))),
        // 1.2.0: no key unless the user picks one (the palette has it)
        AppShortcut.REOPEN_CLOSED to Meta("ux.keys.reopen", KeyGroup.TABS, emptyList()),
        AppShortcut.SPLIT_RIGHT to Meta("pane.keys.split_right", KeyGroup.PANES, listOf(asf(KeyEvent.VK_EQUALS), asf(KeyEvent.VK_PLUS))),
        AppShortcut.SPLIT_DOWN to Meta("pane.keys.split_down", KeyGroup.PANES, listOf(asf(KeyEvent.VK_MINUS))),
        AppShortcut.FOCUS_LEFT to Meta("pane.keys.focus_left", KeyGroup.PANES, listOf(a(KeyEvent.VK_LEFT), ca(KeyEvent.VK_LEFT)), paneOnly = true),
        AppShortcut.FOCUS_RIGHT to Meta("pane.keys.focus_right", KeyGroup.PANES, listOf(a(KeyEvent.VK_RIGHT), ca(KeyEvent.VK_RIGHT)), paneOnly = true),
        AppShortcut.FOCUS_UP to Meta("pane.keys.focus_up", KeyGroup.PANES, listOf(a(KeyEvent.VK_UP), ca(KeyEvent.VK_UP)), paneOnly = true),
        AppShortcut.FOCUS_DOWN to Meta("pane.keys.focus_down", KeyGroup.PANES, listOf(a(KeyEvent.VK_DOWN), ca(KeyEvent.VK_DOWN)), paneOnly = true),
        AppShortcut.RESIZE_LEFT to Meta("pane.keys.resize_left", KeyGroup.PANES, listOf(asf(KeyEvent.VK_LEFT)), paneOnly = true),
        AppShortcut.RESIZE_RIGHT to Meta("pane.keys.resize_right", KeyGroup.PANES, listOf(asf(KeyEvent.VK_RIGHT)), paneOnly = true),
        AppShortcut.RESIZE_UP to Meta("pane.keys.resize_up", KeyGroup.PANES, listOf(asf(KeyEvent.VK_UP)), paneOnly = true),
        AppShortcut.RESIZE_DOWN to Meta("pane.keys.resize_down", KeyGroup.PANES, listOf(asf(KeyEvent.VK_DOWN)), paneOnly = true),
        AppShortcut.ZOOM_PANE to Meta("pane.keys.zoom", KeyGroup.PANES, listOf(cs(KeyEvent.VK_Z)), paneOnly = true),
        AppShortcut.FIND to Meta("ux.keys.find", KeyGroup.TERMINAL, listOf(cs(KeyEvent.VK_F))),
        // 0.1.20: no key unless the user picks one
        AppShortcut.BROADCAST to Meta("bcast.key", KeyGroup.TERMINAL, emptyList()),
        // 1.6.0: previous / next command (prompts the shell marks); the keys Ghostty uses for the same thing
        AppShortcut.PREV_COMMAND to Meta("mark.keys.prev", KeyGroup.TERMINAL, listOf(cs(KeyEvent.VK_PAGE_UP))),
        AppShortcut.NEXT_COMMAND to Meta("mark.keys.next", KeyGroup.TERMINAL, listOf(cs(KeyEvent.VK_PAGE_DOWN))),
        AppShortcut.PALETTE to Meta("ux.keys.palette", KeyGroup.APP, listOf(cs(KeyEvent.VK_P))),
        AppShortcut.FILES to Meta("ux.keys.files", KeyGroup.APP, listOf(cs(KeyEvent.VK_E))),
        AppShortcut.FORWARDS to Meta("ux.keys.forwards", KeyGroup.APP, listOf(cs(KeyEvent.VK_O))),
        AppShortcut.SETTINGS to Meta("ux.keys.settings", KeyGroup.APP, listOf(c(KeyEvent.VK_COMMA))),
    )

    /** The user's own keys per action (absent = defaults). Most recently changed first (wins a shared chord). */
    var overrides: List<Pair<AppShortcut, List<KeyChord>>> by mutableStateOf(emptyList())
        private set
    private var file: File? = null

    /** A key capture (Settings → Keyboard) is running: no shortcut fires, every key goes to the capture. */
    @Volatile var capturing = false

    @Synchronized fun init(dir: File?) {
        val f = dir?.let { File(it, FILE) }
        if (f != null && file?.absoluteFile == f.absoluteFile) return
        file = f
        overrides = if (f != null) load(f) else emptyList()
    }

    /** Tests: back to the defaults, nothing on disk. */
    @Synchronized fun resetForTest() { file = null; overrides = emptyList() }

    fun bindings(a: AppShortcut): List<KeyChord> = overrides.firstOrNull { it.first == a }?.second ?: defaults(a)

    /** [a]'s default keys on this keyboard: the list in [META] plus, on layouts without that key, the one in its place ([LayoutKeys]). */
    fun defaults(a: AppShortcut): List<KeyChord> {
        val base = META[a]?.defaults.orEmpty()
        val more = LayoutKeys.extras(a)
        return if (more.isEmpty()) base else (base + more).distinct()
    }
    fun isCustom(a: AppShortcut): Boolean = overrides.any { it.first == a }

    /** The first key of [a] as shown in tooltips and chips ("" when it has none). */
    fun label(a: AppShortcut): String = bindings(a).firstOrNull()?.label ?: ""
    /** All keys of [a]. */
    fun labels(a: AppShortcut): List<String> = bindings(a).map { it.label }

    /** The action [chord] runs, or null. Customised actions first (newest first), then the defaults in list order. */
    fun lookup(chord: KeyChord?): AppShortcut? {
        if (chord == null) return null
        // the input language can change while the app runs (Alt+Shift / Win+Space): check it before a split key is looked up
        if (chord.alt && chord.shift) LayoutKeys.refresh()
        for ((a, keys) in overrides) if (chord in keys) return a
        for (a in META.keys) if (overrides.none { it.first == a } && chord in defaults(a)) return a
        return null
    }

    fun lookup(e: KeyEvent): AppShortcut? = if (e.id != KeyEvent.KEY_PRESSED) null else lookup(KeyChord.of(e))

    /** Actions that share a key with another action: action → the other actions (Settings warning). */
    fun conflicts(): Map<AppShortcut, Set<AppShortcut>> {
        val byChord = HashMap<KeyChord, MutableSet<AppShortcut>>()
        for (a in META.keys) for (k in bindings(a)) byChord.getOrPut(k) { LinkedHashSet() }.add(a)
        val out = LinkedHashMap<AppShortcut, MutableSet<AppShortcut>>()
        for (set in byChord.values) if (set.size > 1) for (a in set) out.getOrPut(a) { LinkedHashSet() }.addAll(set - a)
        return out
    }

    /** Who else uses [chord] (besides [except]). */
    fun usersOf(chord: KeyChord, except: AppShortcut? = null): List<AppShortcut> = META.keys.filter { it != except && chord in bindings(it) }

    /** Sets [a]'s keys ([keys] empty = no shortcut). Saved at once. */
    fun set(a: AppShortcut, keys: List<KeyChord>) {
        val rest = overrides.filter { it.first != a }
        // the defaults as shown on this keyboard (with a layout's extra split key); removing that extra key is a real change
        overrides = if (keys == defaults(a)) rest else listOf(a to keys) + rest
        save()
    }

    /** Removes [chord] from [a] (the "Move it here" choice of a conflict). */
    fun take(chord: KeyChord, from: AppShortcut) { set(from, bindings(from) - chord) }

    fun reset(a: AppShortcut) { overrides = overrides.filter { it.first != a }; save() }
    fun resetAll() { overrides = emptyList(); save() }

    // ------------------------------------------------------------------------------------------------ capture checks
    enum class Verdict { OK, SHELL_KEY, TYPING, RESERVED }
    data class Check(val verdict: Verdict, val reservedKey: String? = null)

    private val LETTERS_ETC: Set<Int> = (KeyEvent.VK_A..KeyEvent.VK_Z).toSet() + (KeyEvent.VK_0..KeyEvent.VK_9).toSet() + setOf(
        KeyEvent.VK_SPACE, KeyEvent.VK_OPEN_BRACKET, KeyEvent.VK_CLOSE_BRACKET, KeyEvent.VK_BACK_SLASH, KeyEvent.VK_SLASH, KeyEvent.VK_SEMICOLON,
        KeyEvent.VK_QUOTE, KeyEvent.VK_BACK_QUOTE, KeyEvent.VK_PERIOD, KeyEvent.VK_COMMA, KeyEvent.VK_MINUS, KeyEvent.VK_EQUALS, KeyEvent.VK_PLUS)
    private val EDIT_KEYS = setOf(KeyEvent.VK_ENTER, KeyEvent.VK_BACK_SPACE, KeyEvent.VK_TAB, KeyEvent.VK_ESCAPE, KeyEvent.VK_DELETE, KeyEvent.VK_INSERT,
        KeyEvent.VK_HOME, KeyEvent.VK_END, KeyEvent.VK_PAGE_UP, KeyEvent.VK_PAGE_DOWN, KeyEvent.VK_LEFT, KeyEvent.VK_RIGHT, KeyEvent.VK_UP, KeyEvent.VK_DOWN)

    /**
     * Whether [k] can be a shortcut (pure; KeymapTest):
     *  - RESERVED: the terminal's own copy / paste / zoom / select-all / clear / scroll / tab-jump keys and Alt+F4
     *    ([Check.reservedKey] = the label key of what uses it);
     *  - TYPING: a plain key or Shift+key (letters, digits, Enter, arrows …): typing, never a shortcut;
     *  - SHELL_KEY: keys the remote shell or programs use (Ctrl+letter like Ctrl+D / Ctrl+F, Alt+letter for readline,
     *    Ctrl+Alt+letter = AltGr characters, plain function keys): allowed after a warning;
     *  - OK otherwise.
     */
    fun check(k: KeyChord): Check {
        val code = k.keyCode
        val onlyCtrl = k.ctrl && !k.shift && !k.alt
        val ctrlShift = k.ctrl && k.shift && !k.alt
        val clip = TerminalKeymap.clipAction(code, k.ctrl, k.shift, k.alt, hasSelection = true, ctrlVSendsLiteral = false)
        if (clip == ClipAction.COPY) return Check(Verdict.RESERVED, "ux.keys.copy")
        if (clip == ClipAction.PASTE) return Check(Verdict.RESERVED, "ux.keys.paste")
        if (!k.alt && TerminalKeymap.zoomStep(code, k.ctrl, k.shift, false) != null) return Check(Verdict.RESERVED, "ux.keys.zoom")
        if (onlyCtrl && (code in KeyEvent.VK_1..KeyEvent.VK_9 || code in KeyEvent.VK_NUMPAD1..KeyEvent.VK_NUMPAD9)) return Check(Verdict.RESERVED, "ux.keys.jump_tab")
        if (ctrlShift && code == KeyEvent.VK_A) return Check(Verdict.RESERVED, "ux.keys.select_all")
        if (ctrlShift && code == KeyEvent.VK_K) return Check(Verdict.RESERVED, "ux.keys.clear")
        if (k.shift && !k.ctrl && !k.alt && (code == KeyEvent.VK_PAGE_UP || code == KeyEvent.VK_PAGE_DOWN)) return Check(Verdict.RESERVED, "ux.keys.scroll")
        if (k.alt && !k.ctrl && !k.shift && code == KeyEvent.VK_F4) return Check(Verdict.RESERVED, "ux.keys.quit")
        val fkey = code in KeyEvent.VK_F1..KeyEvent.VK_F24
        if (!k.ctrl && !k.alt) return if (fkey) Check(Verdict.SHELL_KEY) else Check(Verdict.TYPING)
        if (onlyCtrl && (code in LETTERS_ETC || code in EDIT_KEYS) && code != KeyEvent.VK_COMMA && code != KeyEvent.VK_TAB &&
            code != KeyEvent.VK_PAGE_UP && code != KeyEvent.VK_PAGE_DOWN) return Check(Verdict.SHELL_KEY)
        if (k.alt && !k.ctrl && (code in LETTERS_ETC || code == KeyEvent.VK_ENTER || code == KeyEvent.VK_BACK_SPACE) && !(k.shift && code in setOf(KeyEvent.VK_EQUALS, KeyEvent.VK_PLUS, KeyEvent.VK_MINUS))) return Check(Verdict.SHELL_KEY)
        // keys Java names by their character (ß, ù …): Ctrl+Alt types AltGr characters on them too (Ctrl+Alt+ß = \ on German)
        if (k.ctrl && k.alt && (code in LETTERS_ETC || code >= 0x01000000)) return Check(Verdict.SHELL_KEY)
        return Check(Verdict.OK)
    }

    // ---------------------------------------------------------------------------------------------------- storage
    private fun load(f: File): List<Pair<AppShortcut, List<KeyChord>>> = try {
        if (!f.isFile || f.length() > 64 * 1024) emptyList() else {
            val p = Properties().apply { f.reader(Charsets.UTF_8).use { load(it) } }
            val order = p.getProperty("order", "").split(',').map { it.trim() }.filter { it.isNotEmpty() }
            val names = (order + p.stringPropertyNames().filter { it.startsWith("key.") }.map { it.removePrefix("key.") }).distinct()
            names.mapNotNull { n ->
                val a = AppShortcut.entries.firstOrNull { it.name == n } ?: return@mapNotNull null
                if (a !in META) return@mapNotNull null
                val raw = p.getProperty("key.$n") ?: return@mapNotNull null
                val keys = raw.split(',').mapNotNull { loadChord(it) }.distinct()
                // an empty value is a deliberate "no key"; keys that all failed the check fall back to the defaults
                if (keys.isEmpty() && raw.isNotBlank()) null else a to keys
            }
        }
    } catch (_: Exception) { emptyList() }

    /**
     * One stored chord, checked like a capture: reserved keys (copy / paste / clear …) and plain typing keys never load;
     * a key the shell uses (Ctrl+C, Ctrl+D, Alt+letter …) loads only with the `!` the app writes after the user
     * confirmed its warning in Settings → Keyboard. So a hand edit can't take Ctrl+C or the letter C from the terminal.
     */
    internal fun loadChord(s: String): KeyChord? {
        val t = s.trim()
        val confirmed = t.endsWith("!")
        val k = KeyChord.decode(t.removeSuffix("!")) ?: return null
        return when (check(k).verdict) {
            Verdict.OK -> k
            Verdict.SHELL_KEY -> k.takeIf { confirmed }
            Verdict.RESERVED, Verdict.TYPING -> null
        }
    }

    /** Stored form of [k]: a shell key the user bound anyway carries `!` ([loadChord]). */
    internal fun saveChord(k: KeyChord): String = k.encode() + if (check(k).verdict == Verdict.SHELL_KEY) "!" else ""

    /** Tests: the stored text of [list], read back as [load] would. */
    internal fun roundTripForTest(list: List<Pair<AppShortcut, List<KeyChord>>>, dir: File): List<Pair<AppShortcut, List<KeyChord>>> {
        val f = File(dir, FILE)
        val p = Properties()
        p["order"] = list.joinToString(",") { it.first.name }
        for ((a, keys) in list) p["key.${a.name}"] = keys.joinToString(",") { saveChord(it) }
        f.writer(Charsets.UTF_8).use { p.store(it, null) }
        return load(f)
    }

    /** Tests: [load] of a hand-written file. */
    internal fun loadForTest(f: File) = load(f)

    private fun save() {
        val f = file ?: return
        try {
            val p = Properties()
            p["order"] = overrides.joinToString(",") { it.first.name }
            for ((a, keys) in overrides) p["key.${a.name}"] = keys.joinToString(",") { saveChord(it) }
            f.parentFile?.mkdirs()
            val text = java.io.StringWriter().also { p.store(it, "Consolu keyboard shortcuts") }.toString()
            com.lulabs.consolu.data.AtomicFiles.writeText(f, text)
        } catch (_: Exception) { }
    }
}
