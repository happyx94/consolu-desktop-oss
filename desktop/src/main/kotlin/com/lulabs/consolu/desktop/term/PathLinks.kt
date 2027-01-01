package com.lulabs.consolu.desktop.term

/**
 * 1.15.0: remote paths printed in an SSH tab become links, with the same Ctrl+click rule as web links ([TermLinks]):
 * `/var/log/nginx/error.log`, `/etc/nginx/`, `~/app/.env`, compiler and grep output (`src/main.c:42:7`, the line part is
 * dropped), and relative paths when the tab knows the shell's folder. This file is the pure part (PathLinksTest): what
 * counts as a path and where it points. Opening it (Files panel or editor) is the session's job.
 *
 * Built to stay quiet: prose like "1/2", "and/or", "TCP/IP", dates (2026/12/31), CIDR suffixes (/24), Windows-style
 * switches (/c), a bare "/" or "~", `host:/path`, `PATH=/a:/b` and the path part of a URL are never links.
 */
object PathLinks {
    /** One printed path: where it is in the line, and the path it points to (absolute, or starting with `~/`). */
    data class Found(val range: IntRange, val path: String)

    /** Lines longer than this are left alone (a minified blob or a progress bar gone wild). */
    const val MAX_LINE = 8_192
    private const val MAX_TOKEN = 1_024
    private const val MAX_LINKS = 64

    /** Ends a word: whitespace, quotes, brackets, pipes and the like (a path is taken to have none of these). */
    private fun isStop(c: Char) = c.isWhitespace() || c.isISOControl() || c in "\"'`<>()[]{}|;,=\u2018\u2019\u201C\u201D"

    /** Characters a path segment may hold. */
    private fun isNameChar(c: Char) = c.isLetterOrDigit() || c in "._-+@%#~"

    /** `path:line[:col]` at the start of a word (gcc, grep -n, stack traces); what follows another `:` is the message. */
    private val withLine = Regex("""^([^:]+):(\d{1,7})(?::(\d{1,5}))?(?=:|$)""")

    /** `name.<this>:123` is a host and port, not a file and line. */
    private val hostEnds = setOf("com", "net", "org", "io", "dev", "local", "internal", "lan", "home", "arpa", "edu", "gov",
        "co", "us", "uk", "de", "cn", "tw", "jp", "ai", "cloud", "site", "info", "biz", "me", "xyz", "example", "test", "localhost")

    /**
     * Paths in [line]. [cwd] = the folder the shell reported (absolute, `~` or `~/…`); null = unknown, then only
     * absolute and `~/` paths are links. Anything inside a web link ([TermLinks.find]) is skipped. Linear in the line.
     */
    fun find(line: String, cwd: String?): List<Found> {
        if (line.length > MAX_LINE || ('/' !in line && ':' !in line)) return emptyList()
        val urls = TermLinks.find(line).map { it.first }
        val out = ArrayList<Found>()
        var i = 0
        val n = line.length
        while (i < n && out.size < MAX_LINKS) {
            if (isStop(line[i])) { i++; continue }
            var j = i
            var mark = false
            while (j < n && !isStop(line[j])) { if (line[j] == '/' || line[j] == ':') mark = true; j++ }
            if (j - i <= MAX_TOKEN && mark && urls.none { it.first < j && it.last >= i }) {
                token(line.substring(i, j), cwd)?.let { (len, path) -> out.add(Found(i until i + len, path)) }
            }
            i = j
        }
        return out
    }

    /** The link in one word: (length of the linked text from the word's start, path), or null. */
    internal fun token(word: String, cwd: String?): Pair<Int, String>? {
        // trailing punctuation that ends a sentence or a list ("see /etc/hosts.", "/etc/hosts:")
        val t = word.trimEnd { it in ".,;:!?" }
        withLine.find(t)?.let { m ->
            val body = m.groupValues[1]
            if ('/' !in body && body.substringAfterLast('.', "").lowercase() in hostEnds) return null
            val path = resolve(body, cwd, hasLine = true) ?: return null
            return m.range.last + 1 to path
        }
        val path = resolve(t, cwd) ?: return null
        return t.length to path
    }

    /**
     * The path [text] points to, or null when it doesn't look like one. [hasLine] = it came with a `:line` (a strong
     * hint that a bare `name.ext` is a file).
     */
    fun resolve(text: String, cwd: String?, hasLine: Boolean = false): String? {
        if (text.isEmpty() || ':' in text || "//" in text || '\\' in text) return null
        when {
            text.startsWith("~/") -> {
                val rest = text.substring(2)
                if (rest.isEmpty() || !segmentsOk(rest)) return null
                return normalizeHome(rest)
            }
            text.startsWith("/") -> {
                if (text.length < 2 || !segmentsOk(text.substring(1))) return null
                val segs = text.trim('/').split('/')
                if (segs.none { s -> s.any { it.isLetter() } }) return null              // "/1/2", "/24"
                if (segs.size == 1 && !(text.endsWith("/") && segs[0].length >= 2)) {
                    // one segment: a folder every Linux box has (/etc, /tmp, /srv) or a file at the root (/swap.img).
                    // 1.16.0: anything else stays plain: Windows-style switches (/all, /s, /release, /quiet) look the same.
                    // A trailing slash (`/mystuff/`) is always a folder: switches never end in one.
                    val s = segs[0]
                    if (s.length < 2 || !s.all { it.isLowerCase() || it.isDigit() || it in "._-+" } || !s[0].isLowerCase()) return null
                    if (s !in ROOTS && !(s.lastIndexOf('.') > 0 && s.substringAfterLast('.').any { it.isLetter() })) return null
                }
                return normalize(text)
            }
            text.startsWith("~") -> return null // ~user/…: another user's home, not known here
            else -> {
                val base = cwd?.trim()?.takeIf { it == "~" || it.startsWith("~/") || it.startsWith("/") } ?: return null
                if (!segmentsOk(text)) return null
                val segs = text.trimEnd('/').split('/')
                val explicit = text.startsWith("./") || text.startsWith("../")
                if (text.trim('.', '/').isEmpty()) return null                                // ".", "./", "../.."
                if (!explicit) {
                    val first = segs[0]
                    if (first.isEmpty() || first.all { it.isDigit() }) return null          // 1/2, 2026/12/31
                    if (looksLikeDomain(first)) return null                                 // example.com/docs/a.html
                    if (looksLikeMime(segs)) return null                                    // application/vnd.api+json
                    val last = segs.last()
                    val ext = last.substringAfterLast('.', "").takeIf { last.lastIndexOf('.') > 0 }
                    val fileLike = ext != null && ext.isNotEmpty() && ext.any { it.isLetter() } && ext.length <= 12
                    // a folder as `ls -F` prints it ("logs/"); a sed expression ("s/a/b/") starts with one letter
                    val dirLike = text.endsWith("/") && first.length >= 2 && segs.all { s -> s.any { it.isLetter() } }
                    when {
                        segs.size == 1 -> if (!(hasLine && fileLike) && !dirLike) return null
                        !fileLike && !dirLike -> return null                                 // and/or, TCP/IP, src/main
                    }
                }
                return join(base, text)
            }
        }
    }

    /** 1.16.0: the top-level folders a one-part absolute path may name (`/etc`); `/all`, `/s`, `/release` stay plain. */
    private val ROOTS = setOf("etc", "tmp", "var", "usr", "opt", "srv", "home", "root", "boot", "dev", "proc", "sys", "run",
        "mnt", "media", "bin", "sbin", "lib", "lib32", "lib64", "libx32", "snap", "nix", "data", "app", "apps", "workspace",
        "www", "backup", "backups", "logs", "export", "storage", "volumes", "efi", "cdrom", "scratch", "lost+found",
        // container images, NAS boxes and self-hosted setups (1.16.0 review): /config (linuxserver, Home Assistant),
        // /volume1 (Synology), /share (QNAP), build and source folders
        "config", "volume1", "volume2", "share", "code", "src", "repo", "workdir", "build", "cache", "models", "nfs", "web",
        "public", "certs", "vagrant")

    /** The last label of a domain name: a relative `name.<this>/…` is a web address without its scheme, not a folder. */
    private val DOMAIN_ENDS = hostEnds + setOf("app", "so", "gg", "ly", "tv", "fm", "to", "eu", "ca", "au", "fr", "nl", "ru", "in",
        "br", "kr", "hk", "sg", "ch", "se", "no", "es", "it", "pl", "page", "blog", "tech", "online", "store", "shop", "pub")

    /** `example.com`, `www.example.org`, `docs.python.org` (a dot and a known last label; `conf.d` and `v1.2` aren't). */
    private fun looksLikeDomain(first: String): Boolean {
        if (first.startsWith("www.", ignoreCase = true)) return true
        val dot = first.lastIndexOf('.')
        if (dot <= 0 || dot == first.length - 1) return false
        val end = first.substring(dot + 1)
        return end.all { it in 'a'..'z' } && end in DOMAIN_ENDS && first.substring(0, dot).any { it.isLetter() }
    }

    /** The registered top-level media types (`text/html`, `image/svg+xml`). */
    private val MIME_TOPS = setOf("application", "audio", "font", "image", "message", "model", "multipart", "text", "video", "chemical")

    /**
     * `type/subtype` as in a Content-Type: two parts, a media type first and a subtype that a file name wouldn't have
     * (a vendor or personal tree `vnd.` / `prs.` / `x.` / `x-`, or a `+suffix`). `image/logo.png` stays a path.
     */
    private fun looksLikeMime(segs: List<String>): Boolean {
        if (segs.size != 2 || segs[0].lowercase() !in MIME_TOPS) return false
        val sub = segs[1].lowercase()
        return '+' in sub || sub.startsWith("vnd.") || sub.startsWith("prs.") || sub.startsWith("x.") || sub.startsWith("x-")
    }

    /** Every `/`-separated part is a plain name ("." and ".." included); an empty last part (a trailing slash) is fine. */
    private fun segmentsOk(rest: String): Boolean {
        val parts = rest.split('/')
        for ((k, p) in parts.withIndex()) {
            if (p.isEmpty()) { if (k == parts.size - 1) continue else return false }
            if (!p.all(::isNameChar)) return false
        }
        return true
    }

    /** "/a/./b/../c/" → "/a/c"; ".." at the root stays at the root. */
    fun normalize(abs: String): String {
        val parts = ArrayList<String>()
        for (p in abs.split('/')) when (p) {
            "", "." -> {}
            ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.size - 1)
            else -> parts.add(p)
        }
        return "/" + parts.joinToString("/")
    }

    /** `~/`-relative [rest] tidied; null when it climbs above `~` (the home folder isn't known here). */
    private fun normalizeHome(rest: String): String? {
        val parts = ArrayList<String>()
        for (p in rest.split('/')) when (p) {
            "", "." -> {}
            ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.size - 1) else return null
            else -> parts.add(p)
        }
        return if (parts.isEmpty()) "~" else "~/" + parts.joinToString("/")
    }

    /** [rel] seen from [base] (absolute, `~` or `~/…`). */
    internal fun join(base: String, rel: String): String? = when {
        base == "~" -> normalizeHome(rel)
        base.startsWith("~/") -> normalizeHome(base.substring(2).trimEnd('/') + "/" + rel)
        else -> normalize(base.trimEnd('/') + "/" + rel)
    }

    /**
     * An OSC 8 link's URI (`ls --hyperlink`, some compilers) as a path: `file://host/path` (or `file:///path`), with
     * `%XX` decoded. [hostOk] decides whether the URI's host is this tab's machine (empty host = yes). Null otherwise.
     */
    fun fromFileUri(uri: String, hostOk: (String) -> Boolean): String? {
        if (uri.length > 4_096 || !uri.regionMatches(0, "file://", 0, 7, ignoreCase = true)) return null
        val rest = uri.substring(7)
        val slash = rest.indexOf('/')
        if (slash < 0) return null
        val host = rest.substring(0, slash)
        if (host.isNotEmpty() && !hostOk(host)) return null
        val raw = rest.substring(slash).substringBefore('?').substringBefore('#')
        val p = OscScanner.percentDecode(raw)
        if (p.any { it.isISOControl() } || p.length < 2) return null
        return normalize(p)
    }
}
