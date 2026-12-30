package com.geekchat.server.user.domain.model

/** What a user may choose as their name in chat. Two users may have the same one. */
internal object Nickname {

    /** How a withdrawn user is named ([User.anonymize]). The apps may show such a name as "withdrawn", so it cannot be chosen. */
    const val WITHDRAWN_PREFIX = "deleted_user_"

    // Line breaks and other control characters, and half an emoji, which has no UTF-8 form.
    private val FORBIDDEN = setOf(
        Character.CONTROL,
        Character.LINE_SEPARATOR,
        Character.PARAGRAPH_SEPARATOR,
        Character.SURROGATE,
    )

    // Nothing to see on their own. They are fine next to other characters: accents, and what joins emoji such as families.
    private val INVISIBLE_ALONE = setOf(
        Character.FORMAT,
        Character.NON_SPACING_MARK,
        Character.ENCLOSING_MARK,
        Character.UNASSIGNED,
    )

    // Drawn as nothing, although Unicode calls them letters or symbols: Hangul fillers and the empty Braille pattern.
    private val DRAWN_AS_NOTHING = setOf(0x115F, 0x1160, 0x3164, 0xFFA0, 0x2800)

    /** [name] comes without the whitespace around it. Its length counts UTF-16 units, as the apps count it. */
    fun isAllowed(name: String): Boolean {
        val characters = name.codePoints().toArray()
        return name.length <= User.MAX_NICKNAME_LENGTH &&
            characters.any(::isVisible) &&
            characters.none { Character.getType(it).toByte() in FORBIDDEN } &&
            !name.startsWith(WITHDRAWN_PREFIX)
    }

    // Unicode sets code points aside for future emoji. Those newer than this Java are unassigned to it, but phones draw them.
    private fun isVisible(character: Int): Boolean =
        Character.isExtendedPictographic(character) ||
            !Character.isSpaceChar(character) &&
            Character.getType(character).toByte() !in INVISIBLE_ALONE &&
            character !in DRAWN_AS_NOTHING
}
