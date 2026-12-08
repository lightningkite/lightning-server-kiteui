package com.lightningkite.kiteui.forms

import com.lightningkite.services.database.optics.*
import com.lightningkite.kiteui.navigation.DefaultUriFormat
import com.lightningkite.services.data.titleCase
import com.lightningkite.services.database.*
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.serializer
import kotlin.time.Instant

/**
 * Constants for commonly-used annotation fully-qualified names.
 *
 * Using these constants instead of raw strings provides:
 * - IDE navigation support
 * - Compile-time typo detection
 * - Single point of change if packages are refactored
 */
public object Annotations {
    // Display & Labeling
    public const val DisplayName: String = "com.lightningkite.services.data.DisplayName"
    public const val Description: String = "com.lightningkite.services.data.Description"
    public const val Hint: String = "com.lightningkite.services.data.Hint"
    public const val Sentence: String = "com.lightningkite.services.data.Sentence"
    public const val DoesNotNeedLabel: String = "com.lightningkite.services.data.DoesNotNeedLabel"

    // Field Organization
    public const val Group: String = "com.lightningkite.services.data.Group"
    public const val Importance: String = "com.lightningkite.services.data.Importance"
    public const val Status: String = "com.lightningkite.services.data.Status"

    // Visibility & Access
    public const val AdminHidden: String = "com.lightningkite.services.data.AdminHidden"
    public const val AdminViewOnly: String = "com.lightningkite.services.data.AdminViewOnly"
    public const val Denormalized: String = "com.lightningkite.services.data.Denormalized"

    // String Constraints
    public const val MaxLength: String = "com.lightningkite.services.data.MaxLength"
    public const val Multiline: String = "com.lightningkite.services.data.Multiline"

    // References
    public const val References: String = "com.lightningkite.services.data.References"
    public const val MultipleReferences: String = "com.lightningkite.services.data.MultipleReferences"

    // Indexing
    public const val Index: String = "com.lightningkite.services.data.Index"

    // Admin Configuration
    public const val NaturalSort: String = "com.lightningkite.services.data.NaturalSort"
    public const val AdminTableColumns: String = "com.lightningkite.services.data.AdminTableColumns"
    public const val AdminTitleFields: String = "com.lightningkite.services.data.AdminTitleFields"

    // Layout Control - by Claude
    public const val HorizontalLayout: String = "com.lightningkite.services.data.HorizontalLayout"
}

// ===== RenderContext Annotation Helpers =====

/** Get the display name, falling back to context-appropriate defaults */
public val RenderContext<*>.displayName: String
    get() = annotationString(Annotations.DisplayName, "text")
        ?: serializer.descriptor.serialName
            .substringBefore('<')
            .substringAfterLast('.')
            .titleCase()

/** Get the description text, if any */
public val RenderContext<*>.description: String?
    get() = annotationString(Annotations.Description, "text")

/** Get hint text for input fields, falling back to description or display name */
public val RenderContext<*>.hint: String?
    get() = annotationString(Annotations.Hint, "text")
        ?: description

/** Get the max length constraint, if specified */
public val RenderContext<*>.maxLength: Int?
    get() = annotationInt(Annotations.MaxLength, "size")?.takeIf { it != -1 }

/** Get the average length hint for sizing, if specified */
public val RenderContext<*>.averageLength: Int?
    get() = annotationInt(Annotations.MaxLength, "average")?.takeIf { it != -1 } ?: maxLength?.div(4)

/** Check if this should be rendered as multiline */
public val RenderContext<*>.isMultiline: Boolean
    get() = hasAnnotation(Annotations.Multiline)

/** Check if this field should be hidden */
public val RenderContext<*>.isHidden: Boolean
    get() = hasAnnotation(Annotations.AdminHidden)

/** Check if this field is view-only (not editable) */
public val RenderContext<*>.isViewOnly: Boolean
    get() = hasAnnotation(Annotations.AdminViewOnly) || hasAnnotation(Annotations.Denormalized)

public val KSerializer<*>.displayName: String
    get() = serializableAnnotations.find { it.fqn == Annotations.DisplayName }?.values?.get(
        "text"
    )?.let { it as? SerializableAnnotationValue.StringValue }?.value ?: descriptor.serialName.substringBefore('<')
        .substringAfterLast('.').titleCase()

public val Field<*, *>.description: String?
    get() = this.serializableAnnotations.find { it.fqn == Annotations.Description }?.values?.get(
        "text"
    )?.let { it as? SerializableAnnotationValue.StringValue }?.value
public val KSerializer<*>.description: String?
    get() = serializableAnnotations.find { it.fqn == Annotations.Description }?.values?.get(
        "text"
    )?.let { it as? SerializableAnnotationValue.StringValue }?.value

public val Field<*, *>.descriptionOrDisplayName: String get() = description ?: displayName
public val Field<*, *>.hint: String
    get() = serializableAnnotations.find { it.fqn == Annotations.Hint }?.values?.get(
        "text"
    )?.let { it as? SerializableAnnotationValue.StringValue }?.value
        ?: description
        ?: displayName

public val Field<*, *>.indexed: Boolean
    get() = serializableAnnotations.any {
        it.fqn == Annotations.Index
    }

/**
 * Determines the natural sort order for a type.
 *
 * This function examines the type's metadata to determine how instances should be sorted
 * by default. The priority order is:
 * 1. @NaturalSort annotation (explicit sort configuration)
 * 2. Instant/timestamp field (descending, for time-based data)
 * 3. String-based _id field (ascending, for named identifiers)
 * 4. The [defaultTitleFields] when they are a single text field (ascending)
 * 5. First available field (ascending, as a fallback)
 *
 * ## Usage
 * Used by admin panels and collection views to determine default sort order when displaying lists.
 *
 * @return List of sort parts defining the natural sort order, or empty list if no sortable fields exist
 */
public fun <T> KSerializer<T>.naturalSort(): List<SortPart<T>> {
    return serializableAnnotations.find {
        it.fqn == "com.lightningkite.services.data.NaturalSort"
    }?.values?.entries?.firstOrNull()?.let { it.value as? SerializableAnnotationValue.ArrayValue }?.value?.mapNotNull {
        (it as? SerializableAnnotationValue.StringValue)?.value?.let {
            DefaultUriFormat.decodeFromString(SortPart.serializer(this@naturalSort), it)
        }
    } ?: fields?.find {
        !it.serializer.descriptor.isNullable && it.serializer.descriptor.serialName.substringBefore(
            '/'
        ) == "kotlinx.datetime.Instant"
    }?.let {
        // Timestamps - sort descending (most recent first)
        @Suppress("UNCHECKED_CAST")
        listOf(
            SortPart(
                it as Field<T, Instant>,
                ascending = false
            )
        )
    } ?: fields?.find { it.name == "_id" && it.serializer == String.serializer() }?.let {
        // Named IDs (e.g., usernames, slugs) - sort ascending
        @Suppress("UNCHECKED_CAST")
        listOf(
            SortPart(
                it as Field<T, String>,
                ascending = true
            )
        )
    } ?: defaultTitleFields().singleOrNull()?.takeIf { it.serializer == String.serializer() }?.let {
        @Suppress("UNCHECKED_CAST")
        listOf(SortPart(it as Optic<T, String>, ascending = true))
    } ?: fields?.firstOrNull()?.let {
        // Fallback: use first field, whatever it is
        listOf(
            SortPart(
                it, ascending = true
            )
        )
    } ?: listOf()
}

/**
 * Determines which fields should be shown as columns in a table view.
 *
 * Returns a list of data class paths representing the fields to display as columns.
 * The selection strategy is:
 * 1. Use @AdminTableColumns annotation if present (explicit configuration)
 * 2. Otherwise, select the 5 most important fields based on [importance]
 *
 * ## Usage
 * Used by admin panels to configure which fields are visible in list/table views of this type.
 *
 * @return List of paths to fields that should be displayed as columns
 */
public fun <T> KSerializer<T>.defaultColumns(): List<Optic<T, *>> {
    return serializableAnnotations.find {
        it.fqn == "com.lightningkite.services.data.AdminTableColumns"
    }?.values?.entries?.firstOrNull()?.let { it.value as? SerializableAnnotationValue.ArrayValue }?.value?.mapNotNull {
        (it as? SerializableAnnotationValue.StringValue)?.value?.let {
            DefaultUriFormat.decodeFromString(AnyOptic.serializer(this), it) as Optic<T, *>
        }
    } ?: fields!!.sortedBy {
        it.importance // Lower importance values = more important fields
    }.take(5).map {
        it
    }
}

/**
 * The fields a record is known by: its title, a reference to it, a cell showing it whole, and the natural sort.
 * `@AdminTitleFields` if given; else the first of the fields named name, title, subject, label, email, slug or key, in
 * that order; else a non-Uuid `_id`; else the first field that isn't an ID (its own, a Uuid or a reference); else the
 * first field.
 */
@Suppress("UNCHECKED_CAST")
public fun <T> KSerializer<T>.defaultTitleFields(): List<Optic<T, *>> {
    val fields = fields ?: return emptyList()
    val annotated = serializableAnnotations.find { it.fqn == "com.lightningkite.services.data.AdminTitleFields" }
        ?.values?.get("fields")?.let { it as? SerializableAnnotationValue.ArrayValue }
        ?.value?.mapNotNull { (it as? SerializableAnnotationValue.StringValue)?.value }
    if (annotated != null) {
        val paths = annotated.distinct().mapNotNull { name ->
            try {
                AnyOpticSerializer(this).fromString(name) as Optic<T, *>
            } catch (e: Exception) {
                println("WARN: ${descriptor.serialName}'s @AdminTitleFields names \"$name\", which it doesn't have, so it is left out of the title. $e")
                null
            }
        }
        if (paths.isNotEmpty()) return paths
    }
    titleFieldNames.firstNotNullOfOrNull { name -> fields.find { it.name == name } }?.let { return listOf(it) }
    fields.find { it.name == "_id" && !it.serializer.descriptor.serialName.contains("Uuid") }?.let { return listOf(it) }
    return listOfNotNull(fields.find { !it.isAnId() } ?: fields.firstOrNull())
}

/** What a record is called: its [defaultTitleFields] joined with spaces. */
public fun <T> KSerializer<T>.titleOf(item: T): String =
    defaultTitleFields().joinToString(" ") { it.get(item).toString() }

private val titleFieldNames = listOf("name", "title", "subject", "label", "email", "slug", "key")

private fun Field<*, *>.isAnId(): Boolean {
    val type = serializer.nullElement() ?: serializer
    return name == "_id" || type.descriptor.serialName.contains("Uuid") ||
        ForeignKeyRenderer.referencedTypeName(RenderContext(type, serializableAnnotations)) != null
}


// ===== Utility =====

/**
 * Convert a camelCase or PascalCase string to Title Case with spaces.
 */
public fun String.titleCase(): String = buildString {
    val s = this@titleCase
    s.forEachIndexed { index, c ->
        // A word starts at a capital following a lowercase letter or digit ("userId"), or at the
        // last capital of an acronym that runs into a word ("OTPProof"), so acronyms stay whole.
        if (index > 0 && c.isUpperCase()) {
            val prev = s[index - 1]
            val next = s.getOrNull(index + 1)
            if (!prev.isUpperCase() || (next != null && next.isLowerCase())) append(' ')
        }
        append(if (index == 0) c.uppercaseChar() else c)
    }
}

private val pluralizeRules = listOf(
    // Irregular/Static mappings
    "person" to "people",
    "child" to "children",
    "mouse" to "mice",
    "tooth" to "teeth",
    "goose" to "geese",

    // Regex rules (Pattern to Replacement)
    "(quiz)$" to "$1zes",
    "^(ox)$" to "$1en",
    "([m|l])ouse$" to "$1ice",
    "(matr|vert|ind)ix|ex$" to "$1ices",
    "(x|ch|ss|sh)$" to "$1es",
    "([^aeiouy]|qu)y$" to "$1ies",
    "(hive)$" to "$1s",
    "(?:([^f])fe|([lr])f)$" to "$1$2ves",
    "sis$" to "ses",
    "([ti])um$" to "$1a",
    "(buffal|tomat)o$" to "$1oes",
    "(bu)s$" to "$1ses",
    "(alias|status)$" to "$1es",
    "(octop|vir)us$" to "$1i",
    "(ax|test)is$" to "$1es",
    "s$" to "s"
).map { (pattern, replacement) -> Regex(pattern, RegexOption.IGNORE_CASE) to replacement }

public fun String.pluralize(): String {
    val word = this
    if (word.isBlank()) return word

    // 1. Check for exact matches in our rules first (for things like "person")
    // 2. Otherwise, apply Regex rules
    for ((regex, replacement) in pluralizeRules) {
        if (regex.containsMatchIn(word)) {
            return word.replace(regex, replacement)
        }
    }

    // Default: just add 's'
    return "${word}s"
}

/**
 * Defines the visibility level for fields in forms.
 *
 * - HIDDEN: Field is completely hidden from the UI
 * - READ: Field is shown as read-only (uses view renderer even in forms)
 * - EDIT: Field is editable (uses form renderer)
 */
public enum class FieldVisibility { HIDDEN, READ, EDIT }
