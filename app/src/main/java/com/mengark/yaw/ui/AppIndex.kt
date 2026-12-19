package com.mengark.yaw.ui

import android.icu.text.Transliterator
import java.text.Collator
import java.text.Normalizer
import java.util.Locale

internal data class AppSection(val letter: Char, val apps: List<AppEntry>)

/** 中文标签按拼音排序；组内混排中英文时用同一把中文 Collator。 */
private val appCollator: Collator = Collator.getInstance(Locale.CHINESE)

private val hanLatin by lazy { Transliterator.getInstance("Han-Latin") }

/**
 * 按首字母分组：A–Z 在前，数字/符号/无法音译的归 `#` 放最后。
 * 组内用中文 Collator 排序（汉字按拼音，英文字母按字母序）。
 */
internal fun appSections(
    apps: List<AppEntry>,
    initialOf: (String) -> Char = ::appInitial,
): List<AppSection> {
    if (apps.isEmpty()) return emptyList()
    val grouped = apps.groupBy { initialOf(it.label) }
    val letters = buildList {
        for (letter in 'A'..'Z') if (grouped.containsKey(letter)) add(letter)
        if (grouped.containsKey('#')) add('#')
    }
    val comparator = Comparator<AppEntry> { a, b -> appCollator.compare(a.label, b.label) }
    return letters.map { letter ->
        AppSection(letter, grouped.getValue(letter).sortedWith(comparator))
    }
}

/** 取标签首字符的索引字母：拉丁字母原样、汉字转拼音首字母、其余归 `#`。 */
internal fun appInitial(label: String): Char {
    val first = label.trim().firstOrNull() ?: return '#'
    if (first in 'A'..'Z') return first
    if (first in 'a'..'z') return first.uppercaseChar()
    if (Character.UnicodeScript.of(first.code) != Character.UnicodeScript.HAN) return '#'
    return runCatching {
        val latin = hanLatin.transliterate(first.toString())
        Normalizer.normalize(latin, Normalizer.Form.NFD)
            .firstOrNull { it in 'a'..'z' || it in 'A'..'Z' }
            ?.uppercaseChar()
            ?: '#'
    }.getOrDefault('#')
}
