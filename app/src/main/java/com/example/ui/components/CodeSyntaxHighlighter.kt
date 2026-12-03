package com.example.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import java.util.Locale

/**
 * VS Code Dark+ / One Dark Pro inspired syntax highlighter for Python, JavaScript/Node,
 * HTML, CSS, JSON, and Shell scripts inside the SCX Termux nano editor.
 */
object VsCodeColors {
    val Keyword = Color(0xFFC586C0)
    val Declaration = Color(0xFF569CD6)
    val StringLit = Color(0xFFCE9178)
    val Comment = Color(0xFF6A9955)
    val NumberLit = Color(0xFFB5CEA8)
    val Function = Color(0xFFDCDCAA)
    val TypeBuiltin = Color(0xFF4EC9B0)
    val Attribute = Color(0xFF9CDCFE)
    val Operator = Color(0xFFD4D4D4)
    val Default = Color(0xFFE2E8F0)
}

class VsCodeSyntaxTransformation(
    private val fileName: String
) : VisualTransformation {

    private val extension = fileName.substringAfterLast('.', "").lowercase(Locale.US)

    override fun filter(text: AnnotatedString): TransformedText {
        val highlighted = try {
            highlightCode(text.text, extension)
        } catch (_: Throwable) {
            AnnotatedString(text.text)
        }
        // Guarantee identical length for OffsetMapping.Identity so TextField never crashes
        val safeAnnotated = if (highlighted.length == text.length) highlighted else AnnotatedString(text.text)
        return TransformedText(safeAnnotated, OffsetMapping.Identity)
    }

    companion object {
        private val pythonControlKeywords = setOf(
            "import", "from", "as", "if", "elif", "else", "for", "while", "break",
            "continue", "return", "yield", "try", "except", "finally", "raise", "with",
            "pass", "assert", "del", "async", "await", "and", "or", "not", "in", "is"
        )
        private val pythonDeclKeywords = setOf(
            "def", "class", "lambda", "global", "nonlocal", "True", "False", "None", "self"
        )
        private val pythonBuiltins = setOf(
            "print", "input", "len", "range", "str", "int", "float", "bool", "list",
            "dict", "set", "tuple", "open", "type", "isinstance", "enumerate", "zip",
            "map", "filter", "sum", "min", "max", "abs", "round", "sorted", "Flask",
            "jsonify", "render_template", "requests", "os", "sys", "json", "time", "math",
            "random", "datetime", "psutil", "telebot", "socket"
        )

        private val jsControlKeywords = setOf(
            "import", "export", "from", "default", "if", "else", "for", "while", "do",
            "switch", "case", "break", "continue", "return", "try", "catch", "finally",
            "throw", "async", "await", "new", "typeof", "instanceof", "of", "in"
        )
        private val jsDeclKeywords = setOf(
            "const", "let", "var", "function", "class", "extends", "this", "super",
            "true", "false", "null", "undefined"
        )
        private val jsBuiltins = setOf(
            "console", "require", "module", "exports", "process", "window", "document",
            "JSON", "Math", "Date", "Promise", "Array", "Object", "String", "Number",
            "http", "express", "fetch", "setTimeout", "setInterval"
        )

        private val shellKeywords = setOf(
            "if", "then", "else", "elif", "fi", "for", "in", "do", "done", "while",
            "case", "esac", "function", "export", "local", "echo", "cd", "ls", "mkdir",
            "rm", "cp", "mv", "cat", "chmod", "python", "python3", "pip", "pkg", "apt",
            "git", "node", "npm", "curl", "wget", "nano"
        )

        private val stringRegex = Regex(
            """\"\"\"[\s\S]*?\"\"\"|'''[\s\S]*?'''|f?\"(?:\\.|[^\"\\])*\"|f?'(?:\\.|[^'\\])*'|`(?:\\.|[^`\\])*`"""
        )
        private val numberRegex = Regex("""\b(?:0x[0-9a-fA-F]+|\d+(?:\.\d+)?)\b""")
        private val decoratorRegex = Regex("""@[A-Za-z_][A-Za-z0-9_.]*""")
        private val wordRegex = Regex("""\b[A-Za-z_][A-Za-z0-9_]*\b""")
        private val funcCallRegex = Regex("""\b([A-Za-z_][A-Za-z0-9_]*)(?=\s*\()""")
        private val htmlTagRegex = Regex("""</?([A-Za-z][A-Za-z0-9:-]*)|/?>""")
        private val htmlAttrRegex = Regex("""\b([A-Za-z_:][A-Za-z0-9_.:-]*)(?=\s*=)""")
        private val jsonKeyRegex = Regex("""\"(?:\\.|[^\"\\])*\"(?=\s*:)""")
        private val cssPropRegex = Regex("""\b([a-z-]+)(?=\s*:)""")
        private val cssHexColorRegex = Regex("""#[0-9a-fA-F]{3,8}\b""")

        fun highlightCode(code: String, extension: String): AnnotatedString {
            if (code.isEmpty()) return AnnotatedString("")
            // Cap highlighting overhead on massive files (> 60KB) for smooth typing
            if (code.length > 60_000) return AnnotatedString(code)

            return buildAnnotatedString {
                append(code)
                addStyle(SpanStyle(color = VsCodeColors.Default), 0, code.length)

                when (extension) {
                    "html", "htm", "xml" -> highlightHtml(code)
                    "json" -> highlightJson(code)
                    "css" -> highlightCss(code)
                    "js", "mjs", "ts", "jsx", "tsx" -> highlightScript(
                        code = code,
                        controlKeywords = jsControlKeywords,
                        declKeywords = jsDeclKeywords,
                        builtins = jsBuiltins,
                        lineCommentPrefix = "//",
                        allowBlockComment = true
                    )
                    "sh", "bash", "zsh" -> highlightScript(
                        code = code,
                        controlKeywords = shellKeywords,
                        declKeywords = emptySet(),
                        builtins = emptySet(),
                        lineCommentPrefix = "#",
                        allowBlockComment = false
                    )
                    else -> highlightScript(
                        code = code,
                        controlKeywords = pythonControlKeywords,
                        declKeywords = pythonDeclKeywords,
                        builtins = pythonBuiltins,
                        lineCommentPrefix = "#",
                        allowBlockComment = false
                    )
                }
            }
        }

        private fun AnnotatedString.Builder.safeAddStyle(style: SpanStyle, start: Int, end: Int, maxLen: Int) {
            val s = start.coerceIn(0, maxLen)
            val e = end.coerceIn(s, maxLen)
            if (e > s) addStyle(style, s, e)
        }

        private fun AnnotatedString.Builder.highlightScript(
            code: String,
            controlKeywords: Set<String>,
            declKeywords: Set<String>,
            builtins: Set<String>,
            lineCommentPrefix: String,
            allowBlockComment: Boolean
        ) {
            val len = code.length
            numberRegex.findAll(code).forEach { m ->
                safeAddStyle(SpanStyle(color = VsCodeColors.NumberLit), m.range.first, m.range.last + 1, len)
            }
            funcCallRegex.findAll(code).forEach { m ->
                val name = m.groupValues[1]
                if (name !in controlKeywords && name !in declKeywords) {
                    safeAddStyle(SpanStyle(color = VsCodeColors.Function), m.range.first, m.range.last + 1, len)
                }
            }
            wordRegex.findAll(code).forEach { m ->
                val word = m.value
                when {
                    word in controlKeywords -> safeAddStyle(
                        SpanStyle(color = VsCodeColors.Keyword, fontWeight = FontWeight.Medium),
                        m.range.first, m.range.last + 1, len
                    )
                    word in declKeywords -> safeAddStyle(
                        SpanStyle(color = VsCodeColors.Declaration, fontWeight = FontWeight.SemiBold),
                        m.range.first, m.range.last + 1, len
                    )
                    word in builtins -> safeAddStyle(
                        SpanStyle(color = VsCodeColors.TypeBuiltin),
                        m.range.first, m.range.last + 1, len
                    )
                }
            }
            decoratorRegex.findAll(code).forEach { m ->
                safeAddStyle(
                    SpanStyle(color = VsCodeColors.Function, fontWeight = FontWeight.SemiBold),
                    m.range.first, m.range.last + 1, len
                )
            }
            stringRegex.findAll(code).forEach { m ->
                safeAddStyle(
                    SpanStyle(color = VsCodeColors.StringLit, fontWeight = FontWeight.Normal),
                    m.range.first, m.range.last + 1, len
                )
            }
            val lineCommentRegex = Regex("""${Regex.escape(lineCommentPrefix)}[^\n]*""")
            lineCommentRegex.findAll(code).forEach { m ->
                safeAddStyle(
                    SpanStyle(color = VsCodeColors.Comment, fontStyle = FontStyle.Italic, fontWeight = FontWeight.Normal),
                    m.range.first, m.range.last + 1, len
                )
            }
            if (allowBlockComment) {
                Regex("""/\*[\s\S]*?\*/""").findAll(code).forEach { m ->
                    safeAddStyle(
                        SpanStyle(color = VsCodeColors.Comment, fontStyle = FontStyle.Italic, fontWeight = FontWeight.Normal),
                        m.range.first, m.range.last + 1, len
                    )
                }
            }
        }

        private fun AnnotatedString.Builder.highlightHtml(code: String) {
            val len = code.length
            htmlAttrRegex.findAll(code).forEach { m ->
                safeAddStyle(SpanStyle(color = VsCodeColors.Attribute), m.range.first, m.range.last + 1, len)
            }
            htmlTagRegex.findAll(code).forEach { m ->
                safeAddStyle(SpanStyle(color = VsCodeColors.Declaration, fontWeight = FontWeight.SemiBold), m.range.first, m.range.last + 1, len)
            }
            stringRegex.findAll(code).forEach { m ->
                safeAddStyle(SpanStyle(color = VsCodeColors.StringLit), m.range.first, m.range.last + 1, len)
            }
            Regex("""<!--[\s\S]*?-->""").findAll(code).forEach { m ->
                safeAddStyle(SpanStyle(color = VsCodeColors.Comment, fontStyle = FontStyle.Italic), m.range.first, m.range.last + 1, len)
            }
        }

        private fun AnnotatedString.Builder.highlightJson(code: String) {
            val len = code.length
            numberRegex.findAll(code).forEach { m ->
                safeAddStyle(SpanStyle(color = VsCodeColors.NumberLit), m.range.first, m.range.last + 1, len)
            }
            Regex("""\b(?:true|false|null)\b""").findAll(code).forEach { m ->
                safeAddStyle(SpanStyle(color = VsCodeColors.Declaration, fontWeight = FontWeight.SemiBold), m.range.first, m.range.last + 1, len)
            }
            stringRegex.findAll(code).forEach { m ->
                safeAddStyle(SpanStyle(color = VsCodeColors.StringLit), m.range.first, m.range.last + 1, len)
            }
            jsonKeyRegex.findAll(code).forEach { m ->
                safeAddStyle(SpanStyle(color = VsCodeColors.Attribute, fontWeight = FontWeight.Medium), m.range.first, m.range.last + 1, len)
            }
        }

        private fun AnnotatedString.Builder.highlightCss(code: String) {
            val len = code.length
            cssPropRegex.findAll(code).forEach { m ->
                safeAddStyle(SpanStyle(color = VsCodeColors.Attribute), m.range.first, m.range.last + 1, len)
            }
            numberRegex.findAll(code).forEach { m ->
                safeAddStyle(SpanStyle(color = VsCodeColors.NumberLit), m.range.first, m.range.last + 1, len)
            }
            cssHexColorRegex.findAll(code).forEach { m ->
                safeAddStyle(SpanStyle(color = VsCodeColors.StringLit, fontWeight = FontWeight.SemiBold), m.range.first, m.range.last + 1, len)
            }
            Regex("""/\*[\s\S]*?\*/""").findAll(code).forEach { m ->
                safeAddStyle(SpanStyle(color = VsCodeColors.Comment, fontStyle = FontStyle.Italic), m.range.first, m.range.last + 1, len)
            }
        }
    }
}
