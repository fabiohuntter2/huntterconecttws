package com.fabiohuntter.huntter.core

/** Mensagens MIDI 1.0 usadas pelo app. Canal de 0 a 15. */
sealed interface MidiMessage {
    data class NoteOn(val channel: Int, val note: Int, val velocity: Int) : MidiMessage
    data class NoteOff(val channel: Int, val note: Int) : MidiMessage
    data class Control(val channel: Int, val controller: Int, val value: Int) : MidiMessage
    data class Program(val channel: Int, val program: Int) : MidiMessage

    fun toBytes(): ByteArray = when (this) {
        is NoteOn -> byteArrayOf((0x90 or channel).toByte(), note.toByte(), velocity.toByte())
        is NoteOff -> byteArrayOf((0x80 or channel).toByte(), note.toByte(), 0)
        is Control -> byteArrayOf((0xB0 or channel).toByte(), controller.toByte(), value.toByte())
        is Program -> byteArrayOf((0xC0 or channel).toByte(), program.toByte())
    }

    companion object {
        private val NAMES = listOf("Dó", "Dó#", "Ré", "Ré#", "Mi", "Fá", "Fá#", "Sol", "Sol#", "Lá", "Lá#", "Si")
        /** Dó central (60) = Dó4. */
        fun noteName(note: Int) = NAMES[note % 12] + (note / 12 - 1)
    }
}

/** Le o fluxo MIDI byte a byte: aceita running status, tempo real no meio da mensagem e ignora SysEx. */
class MidiParser {
    private var status = 0
    private val data = IntArray(2)
    private var count = 0

    fun feed(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size): List<MidiMessage> {
        val out = mutableListOf<MidiMessage>()
        for (i in offset until offset + length) {
            val b = bytes[i].toInt() and 0xFF
            when {
                b >= 0xF8 -> Unit // tempo real
                b >= 0xF0 -> { status = 0; count = 0 }
                b >= 0x80 -> { status = b; count = 0 }
                status != 0 -> {
                    data[count++] = b
                    val kind = status and 0xF0
                    if (count == (if (kind == 0xC0 || kind == 0xD0) 1 else 2)) {
                        count = 0
                        val ch = status and 0x0F
                        when (kind) {
                            0x80 -> out += MidiMessage.NoteOff(ch, data[0])
                            0x90 -> out += if (data[1] == 0) MidiMessage.NoteOff(ch, data[0]) else MidiMessage.NoteOn(ch, data[0], data[1])
                            0xB0 -> out += MidiMessage.Control(ch, data[0], data[1])
                            0xC0 -> out += MidiMessage.Program(ch, data[0])
                        }
                    }
                }
            }
        }
        return out
    }
}
