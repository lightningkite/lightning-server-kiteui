@file:OptIn(ExperimentalSerializationApi::class)

package com.lightningkite.kiteui.forms

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.descriptors.StructureKind
import kotlinx.serialization.descriptors.nonNullOriginal

internal fun FormModule.choiceKey(context: RenderContext<*>): ChoiceKey {
    val type = context.serializer.descriptor.nonNullOriginal
    val fields = context.location?.path?.fields.orEmpty()
    val owner = fields.firstOrNull()?.ownerSerialName()
    // A part of the field's value, such as an item of a list field or an option of a sealed one, is located at the
    // field too, so its type tells it apart.
    val part = fields.lastOrNull()?.serializer?.descriptor?.nonNullOriginal?.serialName
        ?.takeIf { it != type.serialName }?.let { "/${type.serialName}" } ?: ""
    val enclosingRenderer = context.enclosing.lastOrNull { it.renderer != null }?.renderer
    if (fields.isNotEmpty() && owner == null && warnedUnknownOwners.add("${context.place} ${fields.first().name}")) {
        println("WARN: The model declaring ${fields.first().name} is not known, so a choice of its renderer at ${context.place} is shared by every ${type.serialName}.")
    }
    val subject = when {
        (context.place == Place.Page || context.place == Place.Section) && context.route != null && type.kind == StructureKind.LIST ->
            "${type.getElementDescriptor(0).nonNullOriginal.serialName}@${context.route}"
        owner != null -> "$owner.${fields.joinToString(".") { it.name }}$part"
        enclosingRenderer != null -> "${type.serialName}/${enclosingRenderer.raw}"
        else -> type.serialName
    }
    return ChoiceKey("${context.place.name}:$subject")
}
