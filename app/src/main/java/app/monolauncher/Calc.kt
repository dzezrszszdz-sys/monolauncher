package app.monolauncher

import java.math.BigDecimal
import java.math.MathContext
import java.text.DecimalFormatSymbols
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.pow

/** Egyszerű számológép a keresőhöz: + - * / ^ és zárójelek. */
object Calc {
    private val allowed = Regex("^[0-9+\\-*/^().,×÷\\s]+$")

    /** Kiszámolja a kifejezést; ha nem számolható (vagy nem is kifejezés), null. */
    fun eval(input: String): Double? {
        val text = input.trim()
        if (text.isEmpty() || !allowed.matches(text)) return null
        if (!text.any { it.isDigit() } || !text.any { it in "+-*/^×÷" }) return null
        val s = text.replace(" ", "").replace(',', '.').replace('×', '*').replace('÷', '/')
        val value = Parser(s).parse() ?: return null
        return if (value.isNaN() || value.isInfinite()) null else value
    }

    fun format(v: Double): String {
        if (v == floor(v) && abs(v) < 1e15) return v.toLong().toString()
        val plain = BigDecimal(v).round(MathContext(10)).stripTrailingZeros().toPlainString()
        return plain.replace('.', DecimalFormatSymbols.getInstance().decimalSeparator)
    }

    private class Parser(val s: String) {
        var i = 0

        fun parse(): Double? = try {
            val v = expr()
            if (i == s.length) v else null
        } catch (e: Exception) {
            null
        }

        fun expr(): Double {
            var v = term()
            while (i < s.length && (s[i] == '+' || s[i] == '-')) {
                val op = s[i++]
                val t = term()
                v = if (op == '+') v + t else v - t
            }
            return v
        }

        fun term(): Double {
            var v = factor()
            while (i < s.length && (s[i] == '*' || s[i] == '/')) {
                val op = s[i++]
                val f = factor()
                v = if (op == '*') v * f else v / f
            }
            return v
        }

        fun factor(): Double {
            val base = unary()
            if (i < s.length && s[i] == '^') {
                i++
                return base.pow(factor())
            }
            return base
        }

        fun unary(): Double {
            if (s[i] == '-') { i++; return -unary() }
            if (s[i] == '+') { i++; return unary() }
            return primary()
        }

        fun primary(): Double {
            if (s[i] == '(') {
                i++
                val v = expr()
                if (s[i] != ')') throw IllegalStateException()
                i++
                return v
            }
            val start = i
            while (i < s.length && (s[i].isDigit() || s[i] == '.')) i++
            if (start == i) throw IllegalStateException()
            return s.substring(start, i).toDouble()
        }
    }
}
