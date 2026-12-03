package com.printstarter.customizer.design

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

class ExprException(message: String) : Exception(message)

/**
 * Arithmetic over named parameters, in OpenSCAD's spirit: + - * / % ^,
 * parentheses, comparisons and && || ! (true = 1, false = 0), `c ? a : b`,
 * PI, and the functions below. Trig works in degrees, as in OpenSCAD.
 */
object Expr {
    fun eval(src: String, vars: Map<String, Double>): Double {
        val p = Parser(src, vars)
        val v = p.ternary()
        p.skipSpace()
        if (p.pos < src.length) throw ExprException("unexpected '${src[p.pos]}' in \"$src\"")
        if (v.isNaN() || v.isInfinite()) throw ExprException("\"$src\" is not a finite number")
        return v
    }

    private val functions: Map<String, (List<Double>) -> Double> = mapOf(
        "sqrt" to { a -> sqrt(a[0]) },
        "abs" to { a -> abs(a[0]) },
        "sin" to { a -> sin(Math.toRadians(a[0])) },
        "cos" to { a -> cos(Math.toRadians(a[0])) },
        "tan" to { a -> tan(Math.toRadians(a[0])) },
        "asin" to { a -> Math.toDegrees(asin(a[0])) },
        "acos" to { a -> Math.toDegrees(acos(a[0])) },
        "atan" to { a -> Math.toDegrees(atan(a[0])) },
        "atan2" to { a -> Math.toDegrees(atan2(a[0], a[1])) },
        "min" to { a -> a.reduce(::min) },
        "max" to { a -> a.reduce(::max) },
        "floor" to { a -> floor(a[0]) },
        "ceil" to { a -> ceil(a[0]) },
        "round" to { a -> round(a[0]) },
        "pow" to { a -> a[0].pow(a[1]) },
    )
    private val arity = mapOf("atan2" to 2, "pow" to 2)

    private class Parser(val s: String, val vars: Map<String, Double>) {
        var pos = 0

        fun skipSpace() { while (pos < s.length && s[pos].isWhitespace()) pos++ }
        fun eat(tok: String): Boolean {
            skipSpace()
            if (s.startsWith(tok, pos)) { pos += tok.length; return true }
            return false
        }
        fun bool(v: Boolean) = if (v) 1.0 else 0.0

        fun ternary(): Double {
            val c = or()
            if (eat("?")) {
                val a = ternary()
                if (!eat(":")) throw ExprException("missing ':' in \"$s\"")
                val b = ternary()
                return if (c != 0.0) a else b
            }
            return c
        }
        fun or(): Double { var v = and(); while (eat("||")) { val r = and(); v = bool(v != 0.0 || r != 0.0) }; return v }
        fun and(): Double { var v = cmp(); while (eat("&&")) { val r = cmp(); v = bool(v != 0.0 && r != 0.0) }; return v }
        fun cmp(): Double {
            var v = add()
            while (true) {
                v = when {
                    eat("<=") -> bool(v <= add())
                    eat(">=") -> bool(v >= add())
                    eat("==") -> bool(abs(v - add()) < 1e-9)
                    eat("!=") -> bool(abs(v - add()) >= 1e-9)
                    eat("<") -> bool(v < add())
                    eat(">") -> bool(v > add())
                    else -> return v
                }
            }
        }
        fun add(): Double {
            var v = mul()
            while (true) v = when {
                eat("+") -> v + mul()
                eat("-") -> v - mul()
                else -> return v
            }
        }
        fun mul(): Double {
            var v = unary()
            while (true) v = when {
                eat("*") -> v * unary()
                eat("/") -> unary().let { d -> if (d == 0.0) throw ExprException("division by zero in \"$s\"") else v / d }
                eat("%") -> v % unary()
                else -> return v
            }
        }
        fun unary(): Double = when {
            eat("-") -> -unary()
            eat("+") -> unary()
            eat("!") -> bool(unary() == 0.0)
            else -> power()
        }
        fun power(): Double {
            val b = atom()
            return if (eat("^")) b.pow(unary()) else b
        }
        fun atom(): Double {
            skipSpace()
            if (pos >= s.length) throw ExprException("expression \"$s\" ends too early")
            val ch = s[pos]
            if (eat("(")) {
                val v = ternary()
                if (!eat(")")) throw ExprException("missing ')' in \"$s\"")
                return v
            }
            if (ch.isDigit() || ch == '.') {
                val start = pos
                while (pos < s.length && (s[pos].isDigit() || s[pos] == '.')) pos++
                if (pos < s.length && (s[pos] == 'e' || s[pos] == 'E')) {
                    pos++
                    if (pos < s.length && (s[pos] == '+' || s[pos] == '-')) pos++
                    while (pos < s.length && s[pos].isDigit()) pos++
                }
                return s.substring(start, pos).toDoubleOrNull() ?: throw ExprException("bad number in \"$s\"")
            }
            if (ch.isLetter() || ch == '_') {
                val start = pos
                while (pos < s.length && (s[pos].isLetterOrDigit() || s[pos] == '_')) pos++
                val name = s.substring(start, pos)
                if (eat("(")) {
                    val fn = functions[name] ?: throw ExprException("unknown function $name()")
                    val args = ArrayList<Double>()
                    if (!eat(")")) {
                        do args += ternary() while (eat(","))
                        if (!eat(")")) throw ExprException("missing ')' after $name(")
                    }
                    val need = arity[name] ?: 1
                    if (args.size < need) throw ExprException("$name() needs $need argument(s)")
                    return fn(args)
                }
                return when (name) {
                    "PI" -> PI
                    "true" -> 1.0
                    "false" -> 0.0
                    else -> vars[name] ?: throw ExprException("unknown name '$name' in \"$s\"")
                }
            }
            throw ExprException("unexpected '$ch' in \"$s\"")
        }
    }
}
