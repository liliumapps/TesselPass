package com.liliumapps.tesselpass.ui.design

import com.liliumapps.tesselpass.security.yubikey.OtpStatus
import com.liliumapps.tesselpass.security.yubikey.SlotState

/**
 * The "Slot 1 | Slot 2" toggle for a slot [chosen] and what a connected key's slots hold
 * ([status], null before a key was read): which slots can be chosen, which one to switch to
 * without asking, and what each line under the toggle says. Before a key was read both slots can
 * be chosen; slot 2 is the usual one.
 */
data class YubiKeySlotToggle(val status: OtpStatus?, val chosen: Int) {

    /** Whether [slot] can be chosen: it might answer a challenge, or the key wasn't read yet. */
    fun usable(slot: Int): Boolean = status?.slot(slot)?.mightAnswer ?: true

    /** The slot to switch to by itself: the only one that can answer, when it isn't [chosen] yet. */
    val autoPick: Int? get() = status?.autoPick?.takeIf { it != chosen }

    /** Neither slot can answer: the key has to be set up first. */
    val noneUsable: Boolean get() = status?.noneCanAnswer == true

    /**
     * The lines under the toggle once a key was read, slot 1 first: why each slot that can't be
     * chosen can't, and what the chosen slot holds.
     */
    val lines: List<Pair<Int, SlotState>>
        get() {
            val status = status ?: return emptyList()
            return SLOTS.filter { !usable(it) || it == chosen }.map { it to status.slot(it) }
        }

    companion object {
        /** The toggle's segments, in order. */
        val SLOTS = listOf(1, 2)

        /** The slot chosen before anything is known (KeePassXC's guides set up slot 2). */
        const val USUAL = 2
    }
}
