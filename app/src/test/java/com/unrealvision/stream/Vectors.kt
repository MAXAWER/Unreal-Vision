package com.unrealvision.stream

/**
 * The UVLink reference vectors, `docs/uvlink/vectors.json`, which `app/build.gradle.kts` puts on
 * the unit-test classpath. Paths are dotted keys, e.g. `pair.k_pair`.
 */
object Vectors {
    private val root: Map<*, *> by lazy {
        val url = Vectors::class.java.classLoader!!.getResource("vectors.json")
            ?: error("vectors.json is not on the test classpath")
        MiniJson(url.readText()).parse() as Map<*, *>
    }

    fun string(path: String): String = lookup(path) as String

    fun hex(path: String): ByteArray = hexBytes(string(path))

    fun int(path: String): Int = (lookup(path) as Number).toInt()

    fun hexList(path: String): List<ByteArray> = (lookup(path) as List<*>).map { hexBytes(it as String) }

    private fun lookup(path: String): Any? {
        var node: Any? = root
        for (key in path.split('.')) {
            node = (node as? Map<*, *>)?.get(key) ?: error("no vector $path")
        }
        return node
    }
}

fun hexBytes(hex: String): ByteArray {
    require(hex.length % 2 == 0) { "odd hex length" }
    return ByteArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}

fun ByteArray.hex(): String = joinToString("") { "%02x".format(it.toInt() and 0xFF) }

/** Just enough JSON for the vectors file: objects, arrays, strings, numbers, booleans, null. */
private class MiniJson(private val text: String) {
    private var pos = 0

    fun parse(): Any? {
        val value = value()
        skipSpace()
        check(pos == text.length) { "trailing JSON at $pos" }
        return value
    }

    private fun value(): Any? {
        skipSpace()
        return when (val c = text[pos]) {
            '{' -> obj()
            '[' -> array()
            '"' -> string()
            't' -> literal("true", true)
            'f' -> literal("false", false)
            'n' -> literal("null", null)
            else -> if (c == '-' || c.isDigit()) number() else error("bad JSON at $pos")
        }
    }

    private fun obj(): Map<String, Any?> {
        val map = LinkedHashMap<String, Any?>()
        pos++
        skipSpace()
        if (text[pos] == '}') return map.also { pos++ }
        while (true) {
            skipSpace()
            val key = string()
            skipSpace()
            expect(':')
            map[key] = value()
            skipSpace()
            if (text[pos] == ',') pos++ else { expect('}'); return map }
        }
    }

    private fun array(): List<Any?> {
        val list = ArrayList<Any?>()
        pos++
        skipSpace()
        if (text[pos] == ']') return list.also { pos++ }
        while (true) {
            list.add(value())
            skipSpace()
            if (text[pos] == ',') pos++ else { expect(']'); return list }
        }
    }

    private fun string(): String {
        expect('"')
        val out = StringBuilder()
        while (true) {
            val c = text[pos++]
            when (c) {
                '"' -> return out.toString()
                '\\' -> {
                    when (val e = text[pos++]) {
                        'n' -> out.append('\n')
                        't' -> out.append('\t')
                        'r' -> out.append('\r')
                        'b' -> out.append('\b')
                        'f' -> out.append('\u000C')
                        'u' -> { out.append(text.substring(pos, pos + 4).toInt(16).toChar()); pos += 4 }
                        else -> out.append(e)
                    }
                }
                else -> out.append(c)
            }
        }
    }

    private fun number(): Number {
        val start = pos
        while (pos < text.length && (text[pos].isDigit() || text[pos] in "+-.eE")) pos++
        val token = text.substring(start, pos)
        return if (token.any { it in ".eE" }) token.toDouble() else token.toLong()
    }

    private fun literal(word: String, result: Any?): Any? {
        check(text.startsWith(word, pos)) { "bad JSON literal at $pos" }
        pos += word.length
        return result
    }

    private fun expect(c: Char) {
        check(text[pos] == c) { "expected '$c' at $pos" }
        pos++
    }

    private fun skipSpace() {
        while (pos < text.length && text[pos].isWhitespace()) pos++
    }
}
