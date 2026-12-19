package com.mengark.yaw.ui

import java.text.Collator
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class AppIndexTest {

    private fun entry(label: String) = AppEntry(pkg = "pkg.$label", label = label)

    @Test
    fun groupsByInitialKeepAlphabeticalOrderAndPutHashLast() {
        val fakeInitial: (String) -> Char = { label ->
            val first = label.first()
            if (first in 'a'..'z' || first in 'A'..'Z') first.uppercaseChar() else '#'
        }
        val sections = appSections(
            listOf(
                entry("chrome"), entry("9game"), entry("calendar"),
                entry("Browser"), entry("android"), entry("Deezer"),
            ),
            initialOf = fakeInitial,
        )
        // 组间 A–Z 递增，# 置尾；组内按字母序而不是列表原序。
        assertEquals(listOf('A', 'B', 'C', 'D', '#'), sections.map { it.letter })
        assertEquals(listOf("android"), sections[0].apps.map { it.label })
        assertEquals(listOf("9game"), sections.last().apps.map { it.label })
    }

    /** 与 UI 用的是同一把中文 Collator：汉字按拼音，而不是 UTF-16 码点。 */
    @Test
    fun chineseCollatorSortsByPinyin() {
        val collator = Collator.getInstance(Locale.CHINESE)
        val sorted = listOf("支付宝", "抖音", "微信", "淘宝", "美团").sortedWith(collator)
        assertEquals(listOf("抖音", "美团", "淘宝", "微信", "支付宝"), sorted)
    }
}
