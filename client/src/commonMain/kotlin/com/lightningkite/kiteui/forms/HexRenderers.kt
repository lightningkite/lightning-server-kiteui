package com.lightningkite.kiteui.forms

import com.lightningkite.kiteui.models.Align
import com.lightningkite.kiteui.models.Dimension
import com.lightningkite.kiteui.models.rem
import com.lightningkite.kiteui.views.ElementWriter
import com.lightningkite.kiteui.views.direct.text
import com.lightningkite.kiteui.views.direct.textInput
import com.lightningkite.kiteui.views.fieldTheme
import com.lightningkite.optics.lensWithBuffer
import com.lightningkite.reactive.core.Reactive
import com.lightningkite.reactive.lensing.validation.MutableValidated
import kotlinx.serialization.builtins.serializer

/** A whole number in hexadecimal, such as "0x00FF", [digits] long; [parse] reads the digits after "0x". */
internal class HexRenderer<T>(
    private val digits: Int,
    private val width: Dimension,
    private val unsigned: (T) -> String,
    private val parse: (String) -> T,
) : ViewRenderer<T>, EditRenderer<T> {
    override val id = RendererId("hex")
    override val name = "Hex"
    override val intent = "Shows and types the number in hexadecimal, for bit flags and codes."
    override val developer = true
    override fun width(context: RenderContext<T>, module: FormModule): Dimension = width

    private fun format(value: T) = "0x${unsigned(value).uppercase().padStart(digits, '0')}"

    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.view(context: RenderContext<T>, value: Reactive<T>) {
        text { ::content { format(value()) } }
    }

    context(module: FormModule)
    override fun ElementWriter.CanAddTheme.edit(context: RenderContext<T>, value: MutableValidated<T>) {
        fieldTheme.textInput {
            align = Align.End
            content bind value.lensWithBuffer(
                read = { format(it) },
                build = {
                    try {
                        parse(it.trim().removePrefix("0x").removePrefix("0X"))
                    } catch (e: NumberFormatException) {
                        throw IllegalArgumentException("Enter a hexadecimal number")
                    }
                },
            )
        }
    }
}

internal fun FormModule.registerHex() {
    val byte = HexRenderer<Byte>(2, 6.rem, { it.toUByte().toString(16) }, { it.toUByte(16).toByte() })
    val short = HexRenderer<Short>(4, 8.rem, { it.toUShort().toString(16) }, { it.toUShort(16).toShort() })
    val int = HexRenderer<Int>(8, 12.rem, { it.toUInt().toString(16) }, { it.toUInt(16).toInt() })
    val long = HexRenderer<Long>(16, 18.rem, { it.toULong().toString(16) }, { it.toULong(16).toLong() })
    // Above JSON (0.1), so a Byte, which only developer renderers draw, is hex.
    register(RendererMatch.type(Byte.serializer(), priority = 0.5), Place.Line, byte)
    register(RendererMatch.type(Byte.serializer(), priority = 0.5), byte)
    register(RendererMatch.type(Short.serializer(), priority = 0.5), Place.Line, short)
    register(RendererMatch.type(Short.serializer(), priority = 0.5), short)
    register(RendererMatch.type(Int.serializer(), priority = 0.5), Place.Line, int)
    register(RendererMatch.type(Int.serializer(), priority = 0.5), int)
    register(RendererMatch.type(Long.serializer(), priority = 0.5), Place.Line, long)
    register(RendererMatch.type(Long.serializer(), priority = 0.5), long)
}
