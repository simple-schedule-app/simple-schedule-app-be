package com.geekchat.server.domain.model

import com.geekchat.server.user.domain.model.User
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

/** Which names a chat user may choose (docs/API.md 2.3). Invisible characters are written as escapes. */
class NicknameRuleTest {

    private val user = User(id = "1", nickname = "Before")

    @ParameterizedTest
    @ValueSource(
        strings = [
            "정다은",
            "정 다은 3반",
            "a",
            "aaaaaaaaaaaaaaaaaaaa", // 20
            "😀😀😀😀😀😀😀😀😀😀", // 10 emoji, 2 units each
            "👨\u200D👩\u200D👧", // one family, joined with a format character
            "Jose\u0301", // the accent is a character of its own
            "\uD83E\uDEE9", // an emoji newer than Java 21
            "Deleted",
            "my deleted_user_",
        ],
    )
    fun `is allowed`(name: String) = assertEquals(name, user.withUpdatedProfile(name).nickname)

    @ParameterizedTest
    @ValueSource(strings = ["  정다은 ", "\t정다은\n", "\u00A0정다은\u3000"])
    fun `is stored without the whitespace around it`(name: String) =
        assertEquals("정다은", user.withUpdatedProfile(name).nickname)

    @ParameterizedTest
    @ValueSource(
        strings = [
            "",
            "   ",
            "\u3000\u00A0",
            "aaaaaaaaaaaaaaaaaaaaa", // 21
            "😀😀😀😀😀😀😀😀😀😀a", // 21 units
            "\u200B", // zero width space
            "\u200D \u2060",
            "\u3164", // Hangul filler
            "\u115F\u1160\uFFA0",
            "\u2800", // empty Braille pattern
            "\uFE0F", // variation selector
            "\u034F", // combining grapheme joiner
            "\u2065", // unassigned
            "\uDB40\uDD00", // variation selector 17
            "정\n다은",
            "정\t다은",
            "정\u0000다은",
            "정\u0085다은",
            "정\u2028다은",
            "정다은\uD83D", // half an emoji
            "deleted_user_1a2b3c4",
            " deleted_user_",
        ],
    )
    fun `is refused`(name: String) {
        assertThrows(IllegalArgumentException::class.java) { user.withUpdatedProfile(name) }
    }
}
