package com.example.data.engine

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import com.example.ui.theme.PureWhite
import com.example.ui.theme.SyntaxAnnotation
import com.example.ui.theme.SyntaxAttribute
import com.example.ui.theme.SyntaxComment
import com.example.ui.theme.SyntaxKeyword
import com.example.ui.theme.SyntaxNumber
import com.example.ui.theme.SyntaxString
import com.example.ui.theme.SyntaxTag

object CodeSyntaxHighlighter {

    private val kotlinJavaDartKeywords = Regex(
        """\b(package|import|class|interface|object|enum|sealed|data|fun|val|var|override|private|public|protected|internal|abstract|open|final|static|void|new|return|if|else|when|switch|case|for|while|do|try|catch|finally|throw|throws|extends|implements|const|async|await|suspend|lateinit|by|in|is|as|null|true|false|this|super|plugins|android|dependencies|defaultConfig|buildTypes|implementation|testImplementation|compileSdk|targetSdk|minSdk|namespace|applicationId|def|widget|Widget|State|StatefulWidget|StatelessWidget)\b"""
    )

    private val xmlTagRegex = Regex("""</?[a-zA-Z0-9_:\-]+|/?\s*>""")
    private val xmlAttrRegex = Regex("""\b[a-zA-Z0-9_:\-]+(?=\s*=)""")
    private val stringRegex = Regex(""""(\\.|[^"\\])*"|'(\\.|[^'\\])*'""")
    private val commentRegex = Regex("""(//.*$|#.*$)""")
    private val annotationRegex = Regex("""@[a-zA-Z_][a-zA-Z0-9_]*""")
    private val numberRegex = Regex("""\b\d+(\.\d+)?\b""")

    fun highlightLine(line: String, extension: String): AnnotatedString {
        return buildAnnotatedString {
            append(line)
            if (line.isEmpty()) return@buildAnnotatedString

            when (extension.lowercase()) {
                "xml", "html" -> {
                    xmlTagRegex.findAll(line).forEach { m ->
                        addStyle(SpanStyle(color = SyntaxTag), m.range.first, m.range.last + 1)
                    }
                    xmlAttrRegex.findAll(line).forEach { m ->
                        addStyle(SpanStyle(color = SyntaxAttribute), m.range.first, m.range.last + 1)
                    }
                    stringRegex.findAll(line).forEach { m ->
                        addStyle(SpanStyle(color = SyntaxString), m.range.first, m.range.last + 1)
                    }
                    if (line.trimStart().startsWith("<!--") || line.contains("-->")) {
                        addStyle(SpanStyle(color = SyntaxComment), 0, line.length)
                    }
                }
                "yaml", "yml", "properties", "toml" -> {
                    val colonOrEq = line.indexOfFirst { it == ':' || it == '=' }
                    if (line.trimStart().startsWith("#")) {
                        addStyle(SpanStyle(color = SyntaxComment), 0, line.length)
                    } else {
                        if (colonOrEq > 0) {
                            addStyle(SpanStyle(color = SyntaxTag), 0, colonOrEq)
                        }
                        stringRegex.findAll(line).forEach { m ->
                            addStyle(SpanStyle(color = SyntaxString), m.range.first, m.range.last + 1)
                        }
                        numberRegex.findAll(line).forEach { m ->
                            addStyle(SpanStyle(color = SyntaxNumber), m.range.first, m.range.last + 1)
                        }
                    }
                }
                else -> {
                    val commentStart = findLineCommentStart(line)
                    val codeEnd = if (commentStart >= 0) commentStart else line.length
                    val codePortion = line.substring(0, codeEnd)

                    kotlinJavaDartKeywords.findAll(codePortion).forEach { m ->
                        addStyle(SpanStyle(color = SyntaxKeyword), m.range.first, m.range.last + 1)
                    }
                    annotationRegex.findAll(codePortion).forEach { m ->
                        addStyle(SpanStyle(color = SyntaxAnnotation), m.range.first, m.range.last + 1)
                    }
                    numberRegex.findAll(codePortion).forEach { m ->
                        addStyle(SpanStyle(color = SyntaxNumber), m.range.first, m.range.last + 1)
                    }
                    stringRegex.findAll(codePortion).forEach { m ->
                        addStyle(SpanStyle(color = SyntaxString), m.range.first, m.range.last + 1)
                    }
                    if (commentStart >= 0) {
                        addStyle(SpanStyle(color = SyntaxComment), commentStart, line.length)
                    }
                }
            }
            if (line.trimStart().startsWith("/*") || line.trimStart().startsWith("*")) {
                addStyle(SpanStyle(color = SyntaxComment), 0, line.length)
            }
            addStyle(SpanStyle(color = PureWhite.copy(alpha = 0.94f)), 0, 0)
        }
    }

    private fun findLineCommentStart(line: String): Int {
        var inDouble = false
        var inSingle = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            if (c == '\\' && (inDouble || inSingle)) {
                i += 2
                continue
            }
            if (c == '"' && !inSingle) inDouble = !inDouble
            else if (c == '\'' && !inDouble) inSingle = !inSingle
            else if (c == '/' && i + 1 < line.length && line[i + 1] == '/' && !inDouble && !inSingle) {
                return i
            }
            i++
        }
        return -1
    }
}
