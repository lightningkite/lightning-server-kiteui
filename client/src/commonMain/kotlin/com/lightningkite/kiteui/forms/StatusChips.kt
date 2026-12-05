@file:OptIn(ExperimentalSerializationApi::class)

package com.lightningkite.kiteui.forms

import com.lightningkite.kiteui.views.ElementWriter
import com.lightningkite.kiteui.views.card
import com.lightningkite.kiteui.views.centered
import com.lightningkite.kiteui.views.direct.rowWrapping
import com.lightningkite.kiteui.views.direct.text
import com.lightningkite.reactive.context.invoke
import com.lightningkite.reactive.context.reactive
import com.lightningkite.reactive.core.Reactive
import com.lightningkite.reactive.core.remember
import com.lightningkite.services.database.nullElement
import com.lightningkite.services.database.optics.Field
import com.lightningkite.services.database.optics.fields
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.SerialKind

/** A chip per @Status field that has something to say: an enum's value, or the field's name when a Boolean is true or a nullable is set. */
context(form: FormModule)
public fun <T> ElementWriter.CanAddTheme.statusChips(on: Reactive<T>, serializer: KSerializer<T>) {
    val statusFields = serializer.fields.orEmpty().filter { it.isStatus }.mapNotNull { field ->
        field.statusWording()?.let { wording -> Triple(field, wording, form.visibility(on, field)) }
    }
    if (statusFields.isEmpty()) return
    val chips = remember {
        val record = on()
        statusFields.mapNotNull { (field, wording, visibility) ->
            if (visibility() == FieldVisibility.HIDDEN) null else wording(field.get(record))
        }
    }
    rowWrapping {
        ::shown { chips().isNotEmpty() }
        reactive {
            clearChildren()
            for (chip in chips()) centered.card.text(chip)
        }
    }
}

internal val Field<*, *>.isStatus: Boolean get() = serializableAnnotations.any { it.fqn == Annotations.Status }

/**
 * What this @Status field says about a value of it: an enum's display name, the field's name for a true Boolean or a
 * set nullable, null for nothing to say.  Null, with a warning, for a type a status can't be read from.
 */
@Suppress("UNCHECKED_CAST")
internal fun Field<*, *>.statusWording(): ((Any?) -> String?)? {
    val inner = serializer.nullElement() ?: serializer
    return when {
        inner.descriptor.kind == SerialKind.ENUM -> {
            val enum = EnumRenderer.getInstance(serializer as KSerializer<Any?>)
            return { value: Any? -> value?.let { enum.toDisplayName(it) } }
        }
        inner.descriptor.serialName == "kotlin.Boolean" -> { value: Any? -> displayName.takeIf { value == true } }
        serializer.descriptor.isNullable -> { value: Any? -> displayName.takeIf { value != null } }
        else -> {
            println("WARN: @Status on $name (${serializer.descriptor.serialName}) is skipped: a status chip needs an enum, a Boolean or a nullable field.")
            null
        }
    }
}
