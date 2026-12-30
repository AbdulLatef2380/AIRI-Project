package com.airi.assistant.ai

import com.airi.assistant.ai.CapabilityIntentDetector.Capability
import java.text.Normalizer

/**
 * Creation requests in Spanish and Chinese. Returns null when the text is not such a request,
 * so the Arabic/English detectors decide as before.
 *
 * The deliverable is the head noun: the first one after the verb in Spanish, the last one in
 * Chinese ("关于培训项目的演示文稿" asks for the slides). Chinese is matched without word spacing.
 */
internal object MultilingualIntent {
    private fun words(s: String) = s.split(" ").toSet()

    private val esVerbs = words("crea crear creame genera generar generame haz hazme hacer disena disenar disename dibuja dibujar dibujame compon componer componme desarrolla desarrollar construye construir escribe escribir escribeme prepara preparar exporta exportar")
    private val esQuestions = words("que como por cual quien explica explicame resume analiza compara")
    private val esNouns: Map<String, Capability?> = buildMap {
        fun add(c: Capability?, s: String) = words(s).forEach { put(it, c) }
        add(Capability.IMAGE_GENERATE, "imagen imagenes foto dibujo ilustracion logo logotipo poster cartel icono portada")
        add(Capability.VIDEO_GENERATE, "video videos animacion")
        add(Capability.MUSIC_GENERATE, "musica cancion melodia")
        add(Capability.PRESENTATION_GENERATE, "presentacion diapositivas powerpoint pptx")
        add(Capability.WEBSITE_GENERATE, "web website pagina sitio landing juego videojuego")
        add(Capability.APP_GENERATE, "app aplicacion")
        add(Capability.DOCUMENT_GENERATE, "documento informe pdf word excel")
        add(Capability.CODE_TASK, "codigo script programa")
        add(null, "plan lista correo articulo poema cuento resumen receta rutina")
    }
    private val languages = words("python kotlin java javascript typescript swift rust php html css sql bash dart flutter")

    private val zhVerb = Regex("创建|制作|生成|设计|绘制|开发|编写|搭建|创作|谱写|导出|做|写|(?<![动漫插图])画(?![面廊])")
    // Only a question opener should suppress generation. Matching "如何" anywhere
    // rejected valid prompts whose outline naturally asks how to apply the content.
    private val zhQuestion = Regex("^(?:什么|怎么|如何|为什么|解释|总结|分析|比较)")
    private val zhNouns: List<Pair<String, Capability?>> = buildList {
        fun add(c: Capability?, s: String) = s.split(" ").forEach { add(it to c) }
        add(Capability.IMAGE_GENERATE, "图片 图像 海报 插画 插图 图标 徽标 logo 壁纸 照片 封面")
        add(Capability.VIDEO_GENERATE, "视频 短片 动画")
        add(Capability.MUSIC_GENERATE, "音乐 歌曲 首歌 旋律 配乐")
        add(Capability.PRESENTATION_GENERATE, "演示文稿 幻灯片 ppt 简报")
        add(Capability.WEBSITE_GENERATE, "网站 网页 落地页 主页 游戏")
        add(Capability.APP_GENERATE, "应用 app 小程序")
        add(Capability.DOCUMENT_GENERATE, "文档 报告 pdf word excel 表格")
        add(Capability.CODE_TASK, "代码 脚本 程序")
        // Other things a person can ask to be written; they absorb the topic words before them.
        add(null, "文章 计划 方案 清单 邮件 故事 总结 节目单")
    }
    private val zhNounRegex = Regex(zhNouns.map { it.first }.sortedByDescending { it.length }.joinToString("|"))
    private val zhJoiner = Regex("^(和|与|以及|、|还有)(一个|一款|一张)?$")

    fun detect(input: String): Set<Capability>? {
        val text = input.lowercase()
        return if (text.any { it in '\u4e00'..'\u9fff' }) chinese(text) else spanish(text)
    }

    private fun spanish(text: String): Set<Capability>? {
        val plain = Normalizer.normalize(text, Normalizer.Form.NFD).replace(Regex("\\p{M}"), "")
        val tokens = Regex("[\\p{L}\\p{N}+#]+").findAll(plain).map { it.value }.toList()
        val verb = tokens.indexOfFirst { it in esVerbs }
        if (verb < 0 || tokens.first() in esQuestions) return null
        val head = (verb + 1..minOf(tokens.lastIndex, verb + 4)).firstOrNull { tokens[it] in esNouns } ?: return null
        val found = linkedSetOf<Capability>()
        var index = head
        while (true) {
            var capability = esNouns[tokens[index]]
            val named = tokens.any { it in languages }
            // "programa de entrenamiento" is a schedule; "programa para ..." is software.
            if (tokens[index] == "programa" && tokens.getOrNull(index + 1) == "de" && !named) capability = null
            if (capability == Capability.APP_GENERATE && named) capability = Capability.CODE_TASK
            capability?.let { found += it }
            // "un sitio web y una app" asks for both.
            index = (index + 2..index + 4).firstOrNull { it < tokens.size && tokens[it] in esNouns && "y" in tokens.subList(index + 1, it) }
                ?: break
        }
        return found
    }

    private fun chinese(text: String): Set<Capability>? {
        if (zhQuestion.containsMatchIn(text)) return null
        val verb = zhVerb.find(text) ?: return null
        val clause = text.substring(verb.range.last + 1).split(Regex("[，。！？,.!?\n:：]")).first()
        val nouns = zhNounRegex.findAll(clause).toList()
        if (nouns.isEmpty()) return null
        val found = linkedSetOf<Capability>()
        val named = languages.any { it in text }
        var index = nouns.lastIndex
        while (index >= 0) {
            var capability = zhNouns.first { it.first == nouns[index].value }.second
            if (capability == Capability.APP_GENERATE && named) capability = Capability.CODE_TASK
            capability?.let { found += it }
            val joined = index > 0 &&
                zhJoiner.matches(clause.substring(nouns[index - 1].range.last + 1, nouns[index].range.first))
            index = if (joined) index - 1 else -1
        }
        return found
    }
}
