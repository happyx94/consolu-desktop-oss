package com.lulabs.consolu.desktop.term

/**
 * 1.5.0: a few lines for the server's shell start-up file (Settings → Terminal → "Copy for bash" / "Copy for zsh").
 * Consolu only copies them; nothing on the server is changed for you. With them, each prompt tells the terminal
 *  - the folder the shell is in (OSC 7 `file://host/path`, `%` and spaces percent-encoded): Same folder (new panes,
 *    reopened tabs) and the Files panel's "Follow terminal folder" then work;
 *  - when a command starts and ends with its exit code (OSC 133 C / D): the "command finished" notice for long
 *    commands in a tab you aren't looking at then works.
 * Sourcing it twice adds nothing twice.
 */
object ShellSetup {
    const val BASH = "bash"
    const val ZSH = "zsh"

    /** The start-up file each shell reads in an interactive session (what the copied notice names). */
    fun rcFile(shell: String): String = if (shell == ZSH) "~/.zshrc" else "~/.bashrc"

    fun snippet(shell: String): String = if (shell == ZSH) zsh else bash

    private const val HEAD = "# Consolu: tell the terminal the current folder and when commands finish\n"

    // PS0 (bash 4.4+) is printed after a command is read, before it runs; PROMPT_COMMAND runs first so $? is the command's
    private val bash = HEAD +
        "__consolu_prompt() { local s=\$? p=\${PWD//[%]/%25}; p=\${p//[ ]/%20}; printf '\\e]133;D;%s\\a\\e]7;file://%s%s\\a' \"\$s\" \"\${HOSTNAME:-localhost}\" \"\$p\"; return \$s; }\n" +
        "[[ \${PROMPT_COMMAND-} == *__consolu_prompt* ]] || PROMPT_COMMAND=\"__consolu_prompt\${PROMPT_COMMAND:+; \$PROMPT_COMMAND}\"\n" +
        "[[ \${PS0-} == *'133;C'* ]] || PS0=\"\${PS0-}\"'\\e]133;C\\a'\n"

    private val zsh = HEAD +
        "__consolu_precmd() { local s=\$? p=\${PWD//[%]/%25}; p=\${p//[ ]/%20}; printf '\\e]133;D;%s\\a\\e]7;file://%s%s\\a' \"\$s\" \"\${HOST:-localhost}\" \"\$p\"; return \$s; }\n" +
        "__consolu_preexec() { printf '\\e]133;C\\a'; }\n" +
        "autoload -Uz add-zsh-hook && add-zsh-hook precmd __consolu_precmd && add-zsh-hook preexec __consolu_preexec\n"
}
