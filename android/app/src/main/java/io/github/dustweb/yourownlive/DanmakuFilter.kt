package io.github.dustweb.yourownlive

/** Compile once per option change. A conservative regex subset avoids
 * catastrophic backtracking: no group, backreference, lookaround, counted
 * or nested quantifier; at most one variable quantifier per expression.
 * Match only bounded displayed text. */
internal class DanmakuFilter(blocked:String){
    private val plain=ArrayList<String>()
    private val patterns=ArrayList<Regex>()
    init{
        split(blocked.take(2048)).take(80).forEach{term->
            if(term.startsWith(LITERAL_PREFIX)){
                decodeLiteral(term)?.let{plain.add(it)}
            }else if(term.startsWith("/")&&term.length>1){
                if(term.endsWith("/")&&patterns.size<12){
                    val expression=term.substring(1,term.length-1)
                    if(safe(expression))runCatching{Regex(expression,RegexOption.IGNORE_CASE)}.getOrNull()?.let{patterns.add(it)}
                }
            }else if(term.isNotBlank())plain.add(term)
        }
    }
    fun accepts(text:String):Boolean{
        val bounded=text.take(256)
        return plain.none{bounded.contains(it,true)}&&patterns.none{it.containsMatchIn(bounded)}
    }
    companion object{
        private const val LITERAL_PREFIX="literal64:"
        private fun decodeLiteral(rule:String):String?=runCatching{
            java.util.Base64.getUrlDecoder().decode(rule.removePrefix(LITERAL_PREFIX)).toString(Charsets.UTF_8)
        }.getOrNull()?.takeIf{it.isNotBlank()&&it.length<=180}
        /** Preserve delimiters in a selected chat message without treating
         * arbitrary chat text as executable regular expressions. */
        internal fun appendLiteral(blocked:String,text:String):String?{
            val word=text.trim().take(180)
            if(word.isBlank())return null
            if(!DanmakuFilter(blocked).accepts(word))return blocked
            val encoded=if(word.startsWith("/")||word.startsWith(LITERAL_PREFIX)||word.any{it in ",，\n\r"})
                LITERAL_PREFIX+java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(word.toByteArray(Charsets.UTF_8))
            else word
            val terms=split(blocked)
            if(terms.size>=80)return null
            return (terms+encoded).joinToString("\n").takeIf{it.length<=2048}
        }
        internal fun split(input:String):List<String>{
            val result=ArrayList<String>()
            val part=StringBuilder()
            var regex=false
            var escaped=false
            fun flush(){part.toString().trim().takeIf{it.isNotEmpty()}?.let{result.add(it)};part.clear();regex=false;escaped=false}
            for(c in input){
                if(c=='\n'||c=='\r'||(!regex&&c in listOf(',', '，'))){flush();continue}
                if(c=='/'&&!escaped){
                    if(part.isBlank())regex=true
                    else if(regex)regex=false
                }
                part.append(c)
                escaped=regex&&c=='\\'&&!escaped
            }
            flush()
            return result
        }
        internal fun safe(expression:String):Boolean{
            if(expression.isBlank()||expression.length>128)return false
            var escaped=false
            var inClass=false
            var repeated=0
            for(c in expression){
                if(escaped){
                    if(c.isDigit()||c in "pPkKQgGRX")return false
                    escaped=false
                    continue
                }
                if(c=='\\'){escaped=true;continue}
                if(inClass){if(c==']')inClass=false;continue}
                when(c){
                    '['->inClass=true
                    '(',')','{','}'->return false
                    '*','+','?'->{if(++repeated>1)return false}
                }
            }
            return !escaped&&!inClass
        }
    }
}
