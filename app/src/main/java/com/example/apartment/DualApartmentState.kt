package com.example.apartment

/** Offline preview only. This does not send messages to either AI provider. */
enum class ApartmentCharacter(val id: String, val label: String) {
    STAR("star", "Star"), NOVA("nova", "Nova");
    companion object {
        fun of(id: String?): ApartmentCharacter = entries.firstOrNull { it.id == id } ?: STAR
    }
}

data class DualApartmentState(
    val selected: ApartmentCharacter = ApartmentCharacter.STAR,
    val star: Station = Station.COUCH,
    val nova: Station = Station.BOOKSHELF,
    val starTests: Int = 0,
    val novaTests: Int = 0
) {
    fun station(character: ApartmentCharacter) = if (character == ApartmentCharacter.STAR) star else nova
    fun testCount(character: ApartmentCharacter) = if (character == ApartmentCharacter.STAR) starTests else novaTests
    fun move(character: ApartmentCharacter, station: Station): DualApartmentState {
        val other = if (character == ApartmentCharacter.STAR) nova else star
        if (station == other) return this
        return if (character == ApartmentCharacter.STAR) copy(star = station) else copy(nova = station)
    }
    fun testRoute(): DualApartmentState = if (selected == ApartmentCharacter.STAR)
        copy(starTests = (starTests + 1).coerceAtMost(999))
    else copy(novaTests = (novaTests + 1).coerceAtMost(999))

    companion object {
        fun restore(selected: String?, star: String?, nova: String?): DualApartmentState {
            val s = Station.of(star) ?: Station.COUCH
            val n = Station.of(nova) ?: Station.BOOKSHELF
            return DualApartmentState(ApartmentCharacter.of(selected), s,
                if (n != s) n else Station.entries.first { it != s })
        }
    }
}
