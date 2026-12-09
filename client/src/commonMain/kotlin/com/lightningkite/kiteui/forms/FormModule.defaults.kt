package com.lightningkite.kiteui.forms

/**
 * Registers all built-in renderers to this [FormModule].
 *
 * Call this to get a fully-functional form module with renderers for:
 * - Primitives: Boolean, Int, Long, Double, String
 * - Date/Time: Instant, LocalDateTime, LocalDate, LocalTime, TimeZone, OngoingLocalDateRange, ClosedLocalDateRange
 * - Special types: UUID, EmailAddress, PhoneNumber, GeoCoordinate
 * - Enums: Any enum type
 * - Nullable: Generic wrapper for T? types; a nullable data class as an "Add …" button or a section with "Remove"
 * - Collections: List<T>, Set<T>, Map<K, V>
 * - EnumSets: Set<EnumType> rendered as checkboxes
 * - Objects: Data classes with field-by-field rendering
 * - Wrappers: Value classes
 * - Alternative renderers: JSON (any type), CSV (list of data classes), Hex (numeric types)
 *
 * ## Usage
 * ```kotlin
 * val module = FormModule().apply { defaults() }
 * ```
 */
public fun FormModule.defaults() {
    registeringLibrary = true
    // Specific type renderers (higher priority)
    registerPrimitives()
    registerDateTimes()
    registerDateRanges()
    registerSpecialTypes()
    registerServerFile()
    registerSortPath()
    registerCondition()
    registerModification()

    // Annotation-based renderers
    registerForeignKey()

    // Structural renderers (lower priority, match by kind/structure)
    registerEnum()
    registerWrapper()
    registerMySealed()
    registerVirtualSealed()
    registerNormalSealed()
    registerSingletonObject()
    registerCollections()
    registerSet()
    registerEnumSet()
    registerMap()
    registerTable()
    registerObject()
    registerNullable()
    registerOptionalSection()

    // Alternative renderers (lower priority, selectable via switcher) - by Claude
    registerJson()
    registerHex()
    registerCsv()
    registeringLibrary = false
}
