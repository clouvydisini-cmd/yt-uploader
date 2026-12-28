package com.example.ytuploader

object HashtagGenerator {

    private val baseTags = listOf(
        "#minecraft", "#minecraftpe", "#mcpe", "#bedrock", "#minecraftaddon",
        "#addon", "#minecraftmod", "#mcaddon", "#minecraftworld", "#minecraftupdate",
        "#minecrafttips", "#minecraftbuild", "#minecraftsurvival", "#minecraftjava",
        "#gaming", "#gameplay", "#minecraftcontent", "#minecraftcommunity"
    )

    private val addonSuffixes = listOf(
        "addon", "mod", "texture", "map", "world", "skin", "pack", "mcaddon", "mcworld"
    )

    fun generate(keyword: String): List<String> {
        val k = keyword.trim().lowercase().replace(Regex("[^a-z0-9 ]"), "")
        val words = k.split(Regex("\\s+")).filter { it.isNotBlank() }
        val tags = linkedSetOf<String>()
        tags += baseTags
        if (k.isNotBlank()) {
            val joined = k.replace(" ", "")
            tags += "#$joined"
            tags += "#${joined}addon"
            tags += "#${joined}mcpe"
            for (w in words) {
                tags += "#$w"
                for (s in addonSuffixes) tags += "#${w}$s"
            }
            tags += "#minecraft${joined}"
        }
        return tags.toList()
    }

    /** Isi sisa deskripsi dengan tagar sampai mendekati batas YouTube (5000 karakter). */
    fun fillDescription(desc: String, keyword: String, maxChars: Int = 4900): String {
        val tags = generate(keyword)
        if (tags.isEmpty()) return desc
        val sb = StringBuilder(desc.trimEnd())
        var i = 0
        var guard = 0
        while (sb.length < maxChars - 5 && guard < 10000) {
            guard++
            val tag = tags[i % tags.size]
            if (sb.length + 1 + tag.length <= maxChars) {
                sb.append(' ').append(tag)
            } else {
                break
            }
            i++
        }
        return sb.toString()
    }
}