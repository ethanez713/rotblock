package com.ezhou.rotblock.ui

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Formats in the zone and language of this moment. A formatter held in a field keeps the old ones. */
internal fun localTime(atMs: Long, pattern: String): String =
    DateTimeFormatter.ofPattern(pattern).format(Instant.ofEpochMilli(atMs).atZone(ZoneId.systemDefault()))

internal fun clockTime(atMs: Long): String = localTime(atMs, "HH:mm:ss")
