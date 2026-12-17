package com.example.data.model

/**
 * "Full access for Starai": which of her proposed changes are applied without an approval card.
 * Removals always wait for the user's OK (they can be undone for 30 seconds after approving), and an
 * upgrade idea is only a draft for the user to read, so both stay cards.
 */
object FullAccess {
    private val ALWAYS_ASK = setOf(
        ActionType.DELETE_PICTURE,
        ActionType.DELETE_MEMORY,
        ActionType.DELETE_PROGRAM,
        ActionType.PROPOSE_UPGRADE,
        ActionType.GENERATE_SUMMARY
    )

    fun appliesWithoutCard(type: ActionType): Boolean = type !in ALWAYS_ASK
}
