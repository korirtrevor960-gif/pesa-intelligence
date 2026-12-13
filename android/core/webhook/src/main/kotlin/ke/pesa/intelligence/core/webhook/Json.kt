package ke.pesa.intelligence.core.webhook

/** Minimal JSON model, writer and validator. Keeps the core modules free of JSON libraries. */
sealed interface JsonValue
data class JStr(val value: String) : JsonValue
/** [raw] must already be a valid JSON number literal. */
data class JNum(val raw: String) : JsonValue
data class JBool(val value: Boolean) : JsonValue
data object JNull : JsonValue
data class JObj(val fields: LinkedHashMap<String, JsonValue> = LinkedHashMap()) : JsonValue
data class JArr(val items: List<JsonValue>) : JsonValue

fun jsonObject(vararg pairs: Pair<String, JsonValue>): JObj = JObj(linkedMapOf(*pairs))

object Json {
    fun write(v: JsonValue): String = StringBuilder().also { append(it, v) }.toString()

    private fun append(sb: StringBuilder, v: JsonValue) {
        when (v) {
            is JStr -> sb.append(quote(v.value))
            is JNum -> sb.append(v.raw)
            is JBool -> sb.append(v.value)
            JNull -> sb.append("null")
            is JArr -> v.items.joinTo(sb, ",", "[", "]") { item -> StringBuilder().also { append(it, item) } }
            is JObj -> {
                sb.append('{')
                var first = true
                for ((k, value) in v.fields) {
                    if (!first) sb.append(',')
                    first = false
                    sb.append(quote(k)).append(':')
                    append(sb, value)
                }
                sb.append('}')
            }
        }
    }

    /** JSON string literal including the surrounding quotes. */
    fun quote(s: String): String {
        val sb = StringBuilder("\"")
        for (c in s) {
            when {
                c == '"' -> sb.append("\\\"")
                c == '\\' -> sb.append("\\\\")
                c == '\n' -> sb.append("\\n")
                c == '\r' -> sb.append("\\r")
                c == '\t' -> sb.append("\\t")
                c < ' ' -> sb.append("\\u%04x".format(c.code))
                else -> sb.append(c)
            }
        }
        return sb.append('"').toString()
    }

    /** Escapes text for use inside an existing JSON string (no surrounding quotes). */
    fun escapeInner(s: String): String = quote(s).substring(1, quote(s).length - 1)

    /** Strict structural validation (RFC 8259 grammar, single top-level value). */
    fun isValid(text: String): Boolean = try {
        Validator(text).run()
    } catch (e: IllegalStateException) {
        false
    }

    private class Validator(val s: String) {
        var i = 0
        fun run(): Boolean { ws(); value(0); ws(); return i == s.length }
        fun fail(): Nothing = throw IllegalStateException()
        fun ws() { while (i < s.length && s[i] in " \t\r\n") i++ }
        fun value(depth: Int) {
            if (depth > 64 || i >= s.length) fail()
            when (s[i]) {
                '{' -> obj(depth)
                '[' -> arr(depth)
                '"' -> str()
                't' -> lit("true")
                'f' -> lit("false")
                'n' -> lit("null")
                else -> num()
            }
        }
        fun lit(w: String) { if (!s.startsWith(w, i)) fail(); i += w.length }
        fun obj(d: Int) {
            i++; ws()
            if (peek() == '}') { i++; return }
            while (true) {
                ws(); if (peek() != '"') fail(); str(); ws()
                if (peek() != ':') fail(); i++; ws(); value(d + 1); ws()
                when (peek()) { ',' -> i++; '}' -> { i++; return }; else -> fail() }
            }
        }
        fun arr(d: Int) {
            i++; ws()
            if (peek() == ']') { i++; return }
            while (true) {
                ws(); value(d + 1); ws()
                when (peek()) { ',' -> i++; ']' -> { i++; return }; else -> fail() }
            }
        }
        fun peek(): Char = if (i < s.length) s[i] else fail()
        fun str() {
            i++
            while (true) {
                if (i >= s.length) fail()
                val c = s[i++]
                when {
                    c == '"' -> return
                    c < ' ' -> fail()
                    c == '\\' -> {
                        if (i >= s.length) fail()
                        val e = s[i++]
                        if (e == 'u') {
                            if (i + 4 > s.length || !s.substring(i, i + 4).all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) fail()
                            i += 4
                        } else if (e !in "\"\\/bfnrt") fail()
                    }
                }
            }
        }
        fun num() {
            val m = NUMBER.matchAt(s, i) ?: fail()
            i += m.value.length
        }
    }

    private val NUMBER = Regex("""-?(0|[1-9]\d*)(\.\d+)?([eE][+-]?\d+)?""")
}
