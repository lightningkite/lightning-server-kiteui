package com.lightningkite.kiteui.forms

/**
 * Registers all built-in renderers to this [FormModule].
 *
 * Call this to get a fully-functional form module with renderers for:
 * - Primitives: Boolean, Int, Long, Double, String
 * - Date/Time: Instant, LocalDateTime, LocalDate, LocalTime, TimeZone, OngoingLocalDateRange, ClosedLocalDateRange
 * - Special types: UUID, EmailAddress, PhoneNumber, GeoCoordinate
 * - Enums: Any enum type
 * - Nullable: a checkbox beside the value's editor; a nullable record as an "Add …" button or a section with "Remove"
 * - Collections: List<T>, Set<T>, Map<K, V>, and a list of records as a table
 * - EnumSets: Set<EnumType> rendered as checkboxes
 * - Records: their title in a line, their fields elsewhere
 * - Wrappers: Value classes
 * - For developers: JSON (any type), CSV (list of data classes), Hex (numeric types)
 *
 * ## Usage
 * ```kotlin
 * val module = FormModule().apply { defaults() }
 * ```
 */
public fun FormModule.defaults() {
    registeringLibrary = true
    // First, as every other editor of a nullable value at the same level comes before them.
    registerNullable()
    registerOptionalSection()

    registerPrimitives()
    registerDateTimes()
    registerDateRanges()
    registerSpecialTypes()
    registerServerFile()
    registerSortPath()
    registerCondition()
    registerModification()
    registerForeignKey()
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
    registerRecords()

    registerJson()
    registerHex()
    registerCsv()
    registeringLibrary = false
}
