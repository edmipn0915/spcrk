package com.spcrk.app.security

/**
 * MCP stdio 伺服器的啟動政策。
 *
 * 背景：DXT / MCPB / JSON 匯入會把 `command` 與 `args` 原樣帶進資料庫，
 * 舊版直接 `ProcessBuilder(command, *args.split(" "))` 執行 → 任意指令執行（CWE-78）。
 *
 * 這裡把兩件事拆開：
 *  - **命令**只能是「單一可執行檔名」或「絕對路徑」，不含空白、引號、shell 運算子；
 *  - **參數**用不經 shell 的 tokenizer 切分（支援引號，但 `$`、`` ` ``、`*` 全部原樣保留）。
 *
 * 純 Kotlin、無 Android 依賴 → 可直接單元測試。
 */
object McpCommandPolicy {

    private const val MAX_COMMAND_LENGTH = 200
    private const val MAX_ARGS = 64
    private const val MAX_ARG_LENGTH = 4096

    /** 走 PATH 的裸執行檔名。 */
    private val BARE_NAME = Regex("^[A-Za-z0-9._+-]+$")

    /** 絕對路徑（Android 上常見 /system/bin/sh、/data/... 內的可執行檔）。 */
    private val ABSOLUTE_PATH = Regex("^/[A-Za-z0-9._+/-]+$")

    /** 命令中一律不允許出現的字元。 */
    private val FORBIDDEN_IN_COMMAND = charArrayOf(
        ' ', '\t', '\n', '\r', ';', '|', '&', '$', '`', '>', '<',
        '(', ')', '{', '}', '"', '\'', '\\', '\u0000'
    )

    /**
     * 直譯器／萬用執行器黑名單。
     *
     * 只驗證「命令」本身不足以阻止 `sh -c "<payload>"` 這類繞過：
     * `sh` 是合法裸名，而 `-c` 之後的內容仍會被 shell 當成腳本執行。
     * 因此這些名稱（含絕對路徑的最後一段）一律拒絕；若日後確有需求，
     * 應改為「使用者逐一授權的執行檔白名單 + 首次執行確認」。
     */
    private val INTERPRETER_NAMES = setOf(
        "sh", "bash", "dash", "zsh", "ash", "ksh", "csh", "tcsh",
        "busybox", "toybox", "env", "xargs", "eval", "su", "sudo"
    )

    private fun isInterpreter(cmd: String): Boolean {
        val leaf = cmd.substringAfterLast('/')
        return leaf.lowercase() in INTERPRETER_NAMES
    }

    /** 回傳合法命令（原樣）；不合法回 null。 */
    fun normalizeCommand(raw: String?): String? {
        val cmd = raw?.trim().orEmpty()
        if (cmd.isEmpty() || cmd.length > MAX_COMMAND_LENGTH) return null
        if (cmd.any { it in FORBIDDEN_IN_COMMAND }) return null
        if (isInterpreter(cmd)) return null
        return when {
            cmd.startsWith("/") && ABSOLUTE_PATH.matches(cmd) -> cmd
            !cmd.startsWith("/") && BARE_NAME.matches(cmd) -> cmd
            else -> null
        }
    }

    fun isAllowed(command: String?): Boolean = normalizeCommand(command) != null

    /**
     * 把參數字串切成 argv：支援單引號、雙引號與雙引號內的 `\"`；
     * **不做任何展開**（`$HOME`、`*`、`~` 都保持字面值）。
     *
     * 未閉合引號、參數過多、單一參數過長 → [IllegalArgumentException]。
     */
    fun tokenizeArgs(raw: String?): List<String> {
        val text = raw.orEmpty()
        if (text.isEmpty()) return emptyList()

        val out = ArrayList<String>()
        val current = StringBuilder()
        var quote: Char? = null
        var escaped = false
        var hasToken = false

        fun flush() {
            if (hasToken) {
                out.add(current.toString())
                if (out.size > MAX_ARGS) throw IllegalArgumentException("MCP args 數量超過上限")
            }
            current.setLength(0)
            hasToken = false
        }

        for (ch in text) {
            when {
                escaped -> {
                    current.append(ch)
                    hasToken = true
                    escaped = false
                }
                quote == '\'' -> {
                    if (ch == '\'') quote = null else {
                        current.append(ch)
                        hasToken = true
                    }
                }
                quote == '"' -> {
                    when {
                        ch == '"' -> quote = null
                        ch == '\\' -> escaped = true
                        else -> {
                            current.append(ch)
                            hasToken = true
                        }
                    }
                }
                ch == '\'' -> {
                    quote = '\''
                    hasToken = true
                }
                ch == '"' -> {
                    quote = '"'
                    hasToken = true
                }
                ch.isWhitespace() -> flush()
                else -> {
                    current.append(ch)
                    hasToken = true
                }
            }
            if (current.length > MAX_ARG_LENGTH) throw IllegalArgumentException("單一 MCP 參數過長")
        }

        if (escaped) current.append('\\')
        if (quote != null) throw IllegalArgumentException("MCP args 引號未閉合")
        flush()
        return out
    }

    /**
     * 建立程序；命令不合法時在啟動前就丟 [SecurityException]（呼叫端負責回報錯誤狀態）。
     */
    fun start(command: String?, args: String?): Process {
        val cmd = normalizeCommand(command)
            ?: throw SecurityException("MCP 命令被安全政策拒絕：${command.orEmpty().take(80)}")
        return ProcessBuilder(cmd, *tokenizeArgs(args).toTypedArray()).start()
    }
}
